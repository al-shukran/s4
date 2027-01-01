/*
 * Copyright (C) 2026 The S4 project contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.s4.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.s4.MainActivity
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinRepository
import com.s4.data.repository.SessionRepository
import com.s4.data.session.SessionCodeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end UI flows on-device for the metal-stamping feature: save a split
 * to encrypted storage under a short code, resume it later with just the code +
 * PIN, open it from Settings, and wipe it with "Done stamping".
 */
@RunWith(AndroidJUnit4::class)
class StampFlowInstrumentedTest {

    // v2 rule: the legacy rule uses UnconfinedTestDispatcher, which resumes
    // composition-scope coroutines on the completing background thread; the v2
    // rule uses StandardTestDispatcher and dispatches them to the main thread.
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val pin = "123456"
    private val stampPrefsName = "s4_stamp_prefs"

    private val mnemonic24 =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon " +
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon " +
            "abandon abandon art"

    @Before
    fun clearStateAndUnlock() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // Clear through the shared instances: deleting the files would orphan the
        // activity's already-open instance and let it write stale state back.
        ctx.getSharedPreferences("s4_secure_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(stampPrefsName, Context.MODE_PRIVATE).edit().clear().commit()

        val pm = PinManager()
        val salt = pm.generateSalt()
        val hash = pm.hashPin(pin, salt)
        PinRepository(ctx.getSharedPreferences("s4_secure_prefs", Context.MODE_PRIVATE))
            .savePin(hash, salt, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM)

        composeRule.activity.runOnUiThread { composeRule.activity.recreate() }
        composeRule.waitForIdle()
        Thread.sleep(800)
        waitForText("Enter PIN", substring = true)
        try {
            composeRule.onAllNodesWithText("Enter PIN")[1].performTextReplacement(pin)
            composeRule.onNodeWithText("Unlock").performClick()
            composeRule.waitForIdle()
            Thread.sleep(800)
        } catch (_: Throwable) {
            try {
                composeRule.onAllNodesWithText("Enter PIN", substring = true)[1].performTextReplacement(pin)
                composeRule.onNodeWithText("Unlock").performClick()
                composeRule.waitForIdle()
                Thread.sleep(800)
            } catch (_: Throwable) {}
        }
        waitForText("Split a wallet", substring = true)
    }

    // --- helpers ---

    /** Splits the 24-word mnemonic, saves it for stamping (PIN-gated), returns the code. */
    private fun splitAndSave(): String {
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic24)
        composeRule.onNodeWithTag("confirmButton").performScrollTo().assertIsEnabled().performClick()
        waitForText("Seed shares", substring = true)
        composeRule.onNodeWithTag("saveForStamping").performScrollTo().performClick()
        waitForText("Enter your PIN", substring = true)
        enterPinInDialog()
        waitForText("Your Stamping Code", substring = true)
        return savedCodeFromPrefs()
    }

    /** Types the PIN into the verification dialog and confirms it. */
    private fun enterPinInDialog() {
        composeRule.onNodeWithTag("pinVerifyInput").performTextReplacement(pin)
        composeRule.onNodeWithTag("pinVerifyConfirm").performClick()
        composeRule.waitForIdle()
    }

    /** Reads the saved session's code from the on-disk pref keys (the code is the pref key). */
    private fun savedCodeFromPrefs(): String = savedCodesFromPrefs().single()

    /** All session codes currently on disk, derived from the pref key names. */
    private fun savedCodesFromPrefs(): List<String> =
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences(stampPrefsName, Context.MODE_PRIVATE)
            .all.keys
            .map { it.removePrefix("stamp_session_") }
            .filter { SessionCodeGenerator.isValidCode(it) } // excludes the registry key (…_codes)

    private fun sessionRepository(): SessionRepository =
        SessionRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun waitForText(text: String, substring: Boolean = false) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            if (composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()) return
            composeRule.waitForIdle()
        }
        // Diagnostics: dump everything currently on screen.
        val dump = composeRule.onAllNodesWithText("", substring = true)
            .fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { t -> t.text } }
            .filter { it.isNotBlank() }
            .distinct()
        throw AssertionError("Timed out waiting for '$text' (substring=$substring). On screen: $dump")
    }

    // --- #11: a re-lock on the results page returns to the same page ---

    @Test
    fun relockOnSplitResults_unlockReturnsToTheResults() {
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic24)
        composeRule.onNodeWithTag("confirmButton").performScrollTo().assertIsEnabled().performClick()
        waitForText("Seed shares", substring = true)

        // Screen off / app switch: ON_STOP re-locks the app.
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForText("Unlock S4 with your PIN", substring = true)
        assertTrue(
            "the shares must be hidden while locked",
            composeRule.onAllNodesWithText("Seed shares", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onAllNodesWithText("Enter PIN")[1].performTextReplacement(pin)
        composeRule.onNodeWithText("Unlock").performClick()
        composeRule.waitForIdle()
        Thread.sleep(800)

        waitForText("Seed shares", substring = true)
        composeRule.onNodeWithText("Share 1").assertExists()
        assertTrue(
            "unlock must return to the results, not the Split screen",
            composeRule.onAllNodesWithText("Split a wallet", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    // --- save + resume ---

    @Test
    fun saveSession_persistsShares_andResumeRestoresThem() {
        val code = splitAndSave()

        // Durable on disk: a fresh repository over the real prefs reads it back.
        val loaded = sessionRepository().load(code)
        assertNotNull("saved session must be on disk", loaded)
        assertEquals(6, loaded!!.shares.size)

        // Dismiss back to Split, then resume with just the code + PIN.
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)

        composeRule.onNodeWithTag("resumeButton").performScrollTo().performClick()
        waitForText("Resume a Stamped Session", substring = true)
        composeRule.onNodeWithTag("resumeCodeInput").performTextReplacement(code)
        composeRule.onNodeWithTag("resumeSubmit").performClick()
        waitForText("Enter your PIN", substring = true)
        enterPinInDialog()

        waitForText("Seed shares", substring = true)
        composeRule.onNodeWithText("Share 1").assertExists()
        composeRule.onNodeWithText("Share 6").assertExists()
    }

    @Test
    fun resume_wrongCode_showsNotFound() {
        // A well-formed code is validated first, then the PIN is requested, and
        // only then is the code looked up — so the "not found" error appears
        // after the PIN is verified.
        composeRule.onNodeWithTag("resumeButton").performScrollTo().performClick()
        waitForText("Resume a Stamped Session", substring = true)
        composeRule.onNodeWithTag("resumeCodeInput").performTextReplacement("ZZZZZZ")
        composeRule.onNodeWithTag("resumeSubmit").performClick()
        waitForText("Enter your PIN", substring = true)
        enterPinInDialog()

        waitForText("No saved session matches this code", substring = true)
    }

    // --- multiple sessions coexist ---

    @Test
    fun twoSavedSessions_coexistAndAreIndependentlyListed() {
        val codeA = splitAndSave()

        // Split a different seed and save it as a second session.
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)
        composeRule.onNodeWithTag("seedInput").performTextReplacement(
            "abandon amount liar amount expire adjust cage candy arch gather drum bullet " +
                "absurd math era live bid rhythm alien crouch range attend journey unaware",
        )
        composeRule.onNodeWithTag("confirmButton").performScrollTo().performClick()
        waitForText("Seed shares", substring = true)
        composeRule.onNodeWithTag("saveForStamping").performScrollTo().performClick()
        waitForText("Enter your PIN", substring = true)
        enterPinInDialog()
        waitForText("Your Stamping Code", substring = true)
        val codes = savedCodesFromPrefs()
        assertTrue("expected two sessions total, was $codes", codes.size == 2)
        val codeB = codes.first { it != codeA }
        assertEquals(setOf(codeA, codeB), sessionRepository().codes().toSet())
    }

    // --- wipe ---

    @Test
    fun doneStamping_wipesSessionFromDisk() {
        val code = splitAndSave()

        composeRule.onNodeWithTag("doneStamping").performScrollTo().performClick()
        waitForText("Finish Stamping?", substring = true)
        composeRule.onNodeWithText("Erase").performClick()
        waitForText("Split a wallet", substring = true)

        assertNull("the wiped session must be gone from disk", sessionRepository().load(code))
        assertTrue(sessionRepository().codes().isEmpty())
    }

    @Test
    fun doneStamping_cancel_keepsSession() {
        val code = splitAndSave()

        composeRule.onNodeWithTag("doneStamping").performScrollTo().performClick()
        waitForText("Finish Stamping?", substring = true)
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        assertNotNull("cancelling must keep the session", sessionRepository().load(code))
    }

    // --- settings ---

    @Test
    fun settings_listsSavedSession_andOpensIt() {
        splitAndSave()

        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)

        composeRule.onNodeWithTag("settingsButton").performScrollTo().performClick()
        waitForText("Settings")
        waitForText("SAVED STAMPING SESSIONS")
        composeRule.onNodeWithText("any 3 of 6 shares", substring = true).assertExists()

        composeRule.onNodeWithText("Open").performClick()
        // #15: a saved session holds every share, so Open asks for the PIN first.
        waitForText("Confirm Your PIN")
        composeRule.onNodeWithText("Share 1").assertDoesNotExist()
        // #14: the dialog is its own window; autofill must not see it either.
        val dialogField = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode().root as ViewRootForTest
        composeRule.runOnUiThread { assertFalse(dialogField.view.isImportantForAutofill) }
        enterPinInDialog()
        waitForText("Seed shares", substring = true)
        composeRule.onNodeWithText("Share 1").assertExists()
    }

    @Test
    fun settings_open_cancelledPinCheck_showsNoShares() {
        splitAndSave()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)

        composeRule.onNodeWithTag("settingsButton").performScrollTo().performClick()
        waitForText("SAVED STAMPING SESSIONS")
        composeRule.onNodeWithText("Open").performClick()
        waitForText("Confirm Your PIN")
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Share 1").assertDoesNotExist()
        composeRule.onNodeWithText("SAVED STAMPING SESSIONS").assertExists()
    }

    // --- a missing PIN record never opens or keeps saved sessions ---

    /** Removes the PIN record from disk while the app is unlocked. */
    private fun removePinRecord() {
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("s4_secure_prefs", Context.MODE_PRIVATE)
            .edit().remove("pin_record").commit()
    }

    private fun waitForNoSessions() {
        val deadline = System.currentTimeMillis() + 15_000
        while (savedCodesFromPrefs().isNotEmpty() && System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            Thread.sleep(100)
        }
    }

    @Test
    fun missingPinRecord_settingsOpenStillAsksForThePin() {
        splitAndSave()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)
        removePinRecord()

        composeRule.onNodeWithTag("settingsButton").performScrollTo().performClick()
        waitForText("SAVED STAMPING SESSIONS")
        composeRule.onNodeWithText("Open").performClick()

        waitForText("Confirm Your PIN")
        composeRule.onNodeWithText("Share 1").assertDoesNotExist()
    }

    @Test
    fun missingPinRecord_resumeByCodeStillAsksForThePin() {
        val code = splitAndSave()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)
        removePinRecord()

        composeRule.onNodeWithTag("resumeButton").performScrollTo().performClick()
        waitForText("Resume a Stamped Session", substring = true)
        composeRule.onNodeWithTag("resumeCodeInput").performTextReplacement(code)
        composeRule.onNodeWithTag("resumeSubmit").performClick()

        waitForText("Enter your PIN", substring = true)
        composeRule.onNodeWithText("Share 1").assertDoesNotExist()
    }

    @Test
    fun missingPinRecord_savingStillAsksForThePin() {
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic24)
        composeRule.onNodeWithTag("confirmButton").performScrollTo().assertIsEnabled().performClick()
        waitForText("Seed shares", substring = true)
        removePinRecord()

        composeRule.onNodeWithTag("saveForStamping").performScrollTo().performClick()

        waitForText("Enter your PIN", substring = true)
        assertTrue(savedCodesFromPrefs().isEmpty())
    }

    @Test
    fun missingPinRecord_settingsCannotSetAPinDuringALockout() {
        splitAndSave()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)
        composeRule.onNodeWithTag("settingsButton").performScrollTo().performClick()
        waitForText("SAVED STAMPING SESSIONS")
        val repository = PinRepository(InstrumentationRegistry.getInstrumentation().targetContext)
        repository.setPinLockoutUntil(repository.getMonotonicNow() + 600_000L)
        removePinRecord()
        composeRule.onNodeWithText("Change PIN").performScrollTo().performClick()
        waitForText("Confirm new PIN")

        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("654321")
        fields[1].performTextReplacement("654321")
        composeRule.onNode(hasText("Set PIN") and hasClickAction()).performScrollTo().performClick()

        waitForText("PIN locked", substring = true)
        assertFalse(repository.isPinSet())
        assertEquals("saved sessions stay until a PIN is set", 1, savedCodesFromPrefs().size)
    }

    @Test
    fun aPinSetFinishingAfterBackgroundingDoesNotUnlock() {
        splitAndSave()
        removePinRecord()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForText("Create PIN", substring = true)
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("654321")
        fields[1].performTextReplacement("654321")
        val button = composeRule.onNode(hasText("Set PIN & Continue") and hasClickAction()).performScrollTo()

        // The app is stopped while the PIN is still being hashed.
        button.performClick()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(5_000)
        // The v2 dispatcher queues the continuation resumed after
        // withContext(Dispatchers.Default) on the test scheduler; pump it while
        // the activity is still stopped so the production timing holds.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        waitForText("Enter PIN", substring = true)
        assertTrue(composeRule.onAllNodesWithText("Seed shares", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun missingPinRecord_relocks_andTheNewPinErasesSavedSessions() {
        splitAndSave()
        removePinRecord()

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForText("Create PIN", substring = true)
        assertTrue(
            "the shares must be hidden while no PIN is set",
            composeRule.onAllNodesWithText("Seed shares", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("654321")
        fields[1].performTextReplacement("654321")
        composeRule.onNode(hasText("Set PIN & Continue") and hasClickAction()).performScrollTo().performClick()
        waitForNoSessions()

        assertTrue("a PIN set without the old one must erase saved sessions", savedCodesFromPrefs().isEmpty())
        // The session erased from disk must not come back from memory.
        waitForText("Seed shares", substring = true)
        composeRule.onNodeWithText("Share 1").assertDoesNotExist()
    }

    @Test
    fun missingPinRecord_settingANewPinInSettingsErasesSavedSessions() {
        splitAndSave()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)
        composeRule.onNodeWithTag("settingsButton").performScrollTo().performClick()
        waitForText("SAVED STAMPING SESSIONS")
        removePinRecord()
        composeRule.onNodeWithText("Change PIN").performScrollTo().performClick()
        waitForText("Confirm new PIN")

        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("654321")
        fields[1].performTextReplacement("654321")
        composeRule.onNode(hasText("Set PIN") and hasClickAction()).performScrollTo().performClick()
        waitForText("PIN set successfully")

        assertTrue("a PIN set without the old one must erase saved sessions", savedCodesFromPrefs().isEmpty())
    }

    // --- secret handling ---

    /** The Compose host view of the activity. */
    private fun composeView(): View {
        fun find(view: View): View? = if (view is ViewRootForTest) view else
            (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return checkNotNull(find(composeRule.activity.window.decorView)) { "no Compose view" }
    }

    /** Focuses each text field on screen and checks what the keyboard is told about it (#14). */
    private fun assertEveryFieldIsSecret(minimum: Int) {
        val fields = composeRule.onAllNodes(hasSetTextAction())
        val count = fields.fetchSemanticsNodes().size
        assertTrue("expected at least $minimum text fields, found $count", count >= minimum)
        for (i in 0 until count) {
            fields[i].performScrollTo().performClick()
            composeRule.waitForIdle()
            val info = EditorInfo()
            var connection: InputConnection? = null
            composeRule.runOnUiThread { connection = composeView().onCreateInputConnection(info) }
            assertNotNull("field $i opened no input connection", connection)
            assertEquals(
                "field $i must use a password input type",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                info.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION),
            )
            assertEquals("field $i must not autocorrect", 0, info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
            assertTrue(
                "field $i must ask the keyboard not to learn",
                info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0,
            )
        }
    }

    @Test
    fun secretFields_askTheKeyboardNotToLearnOrSuggest() {
        composeRule.onNodeWithTag("passphraseField").performScrollTo().performTextReplacement("p")
        composeRule.waitForIdle()
        assertEveryFieldIsSecret(minimum = 3) // seed words, passphrase, passphrase location

        composeRule.onNodeWithTag("toggleInputMode").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entropyInput").assertExists()
        assertEveryFieldIsSecret(minimum = 3) // entropy, passphrase, passphrase location

        composeRule.onNodeWithTag("tabRestore").performClick()
        waitForText("Restore", substring = true)
        composeRule.onNodeWithTag("sharesInput").assertExists()
        assertEveryFieldIsSecret(minimum = 2) // shares, passphrase
    }

    @Test
    fun window_excludesAutofill_andHidesContentFromNonToolAccessibilityServices() {
        composeRule.runOnUiThread {
            val view = composeView()
            assertFalse("autofill must not see the app's fields (#14)", view.isImportantForAutofill)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                assertTrue("only accessibility tools may read the screen (#26)", view.isAccessibilityDataSensitive)
            }
        }
    }

    @Test
    fun backFromSplitResults_dropsTheSplit() {
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic24)
        composeRule.onNodeWithTag("confirmButton").performScrollTo().assertIsEnabled().performClick()
        waitForText("Seed shares", substring = true)

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Split a wallet", substring = true)

        var session: SplitSession? = null
        composeRule.runOnUiThread {
            session = ViewModelProvider(composeRule.activity)[SplitViewModel::class.java].session.value
        }
        assertNull("#27: Back must drop the split like Done", session)
    }

    @Test
    fun doneOnSplitResults_dropsTheSplit() {
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic24)
        composeRule.onNodeWithTag("confirmButton").performScrollTo().assertIsEnabled().performClick()
        waitForText("Seed shares", substring = true)

        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)

        var session: SplitSession? = null
        composeRule.runOnUiThread {
            session = ViewModelProvider(composeRule.activity)[SplitViewModel::class.java].session.value
        }
        assertNull("#27: Done must drop the split like Back", session)
    }

    @Test
    fun backFromRecoveryGuide_dropsTheSplit() {
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic24)
        composeRule.onNodeWithTag("confirmButton").performScrollTo().assertIsEnabled().performClick()
        waitForText("Seed shares", substring = true)

        composeRule.onNodeWithText("Recovery Guide").performScrollTo().performClick()
        composeRule.waitUntil(15_000) { composeRule.onAllNodesWithTag("guideText").fetchSemanticsNodes().isNotEmpty() }

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitUntil(15_000) { composeRule.onAllNodesWithTag("guideText").fetchSemanticsNodes().isEmpty() }

        var session: SplitSession? = null
        composeRule.runOnUiThread {
            session = ViewModelProvider(composeRule.activity)[SplitViewModel::class.java].session.value
        }
        assertNull("Back from the Recovery Guide must drop the split (#27)", session)
    }

    @Test
    fun copiedSecrets_areMarkedSensitive_andCleared() {
        val clipboard = composeRule.activity.getSystemService(ClipboardManager::class.java)
        composeRule.runOnUiThread { SecretClipboard.copy(composeRule.activity, "S4 seed shares", "secret words") }
        composeRule.runOnUiThread {
            val description = checkNotNull(clipboard.primaryClipDescription)
            assertTrue(description.extras?.getBoolean(SecretClipboard.EXTRA_IS_SENSITIVE) == true)

            SecretClipboard.clear(clipboard, "S4 seed shares")
            assertFalse("the copied secret must be cleared", clipboard.hasPrimaryClip())

            clipboard.setPrimaryClip(ClipData.newPlainText("other", "not ours"))
            SecretClipboard.clear(clipboard, "S4 seed shares")
            assertEquals("a later, unrelated copy stays", "other", clipboard.primaryClipDescription?.label)
            clipboard.clearPrimaryClip()
        }
    }

    @Test
    fun settings_erase_removesSession() {
        val code = splitAndSave()

        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Split a wallet", substring = true)

        composeRule.onNodeWithTag("settingsButton").performScrollTo().performClick()
        waitForText("Settings")
        waitForText("SAVED STAMPING SESSIONS")
        composeRule.onNodeWithText("Erase").performClick()
        waitForText("Erase this session?", substring = true)
        composeRule.onNodeWithTag("confirmEraseSession").performClick()
        composeRule.waitForIdle()

        assertNull(sessionRepository().load(code))
        composeRule.onNodeWithText("No saved sessions", substring = true).assertExists()
    }
}