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

import android.content.ClipboardManager
import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.s4.MainActivity
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Shares, recovered words, the guide and seed entry stay out of the
 * accessibility tree until each is revealed on its own (#26). The tree is read
 * twice: the Compose semantics tree, and the AccessibilityNodeInfo tree an
 * accessibility service receives.
 */
@RunWith(AndroidJUnit4::class)
class SecretSemanticsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val mnemonic =
        "abandon amount liar amount expire adjust cage candy arch gather drum bullet " +
            "absurd math era live bid rhythm alien crouch range attend journey unaware"

    @Before
    fun unlock() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = ctx.getSharedPreferences("s4_secure_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val pm = PinManager()
        val salt = pm.generateSalt()
        PinRepository(prefs).savePin(pm.hashPin("123456", salt), salt, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM)
        composeRule.activity.runOnUiThread { composeRule.activity.recreate() }
        composeRule.waitForIdle()
        waitUntil { composeRule.onAllNodesWithText("Enter PIN").fetchSemanticsNodes().size > 1 }
        composeRule.onAllNodesWithText("Enter PIN")[1].performTextReplacement("123456")
        composeRule.onNodeWithText("Unlock").performClick()
        waitUntil { composeRule.onAllNodesWithText("Split a wallet", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun secretsStayOutOfTheTreeUntilEachIsRevealed() {
        // Seed entry.
        composeRule.onNodeWithTag("seedInput").performTextReplacement(mnemonic)
        assertHidden("seed phrase", mnemonic)

        // Shares: each is revealed on its own.
        composeRule.onNodeWithTag("confirmButton").performScrollTo().performClick()
        waitUntil { composeRule.onAllNodesWithText("Seed shares", substring = true).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Copy all").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirmClipboardCopy").performClick()
        composeRule.waitForIdle()
        val shares = readClipboardLines()
        assertTrue("expected several shares, got ${shares.size}", shares.size > 2)
        shares.forEachIndexed { i, share -> assertHidden("share ${i + 1}", share) }

        reveal("share_1")
        assertExposed("share 1 after its reveal", shares[0])
        shares.drop(1).forEachIndexed { i, share -> assertHidden("share ${i + 2} after share 1's reveal", share, skip = 4) }

        // Share entry and recovered words.
        composeRule.onNodeWithTag("tabRestore").performClick()
        composeRule.onNodeWithTag("sharesInput").performTextReplacement(shares.joinToString("\n"))
        shares.forEachIndexed { i, share -> assertHidden("typed share ${i + 1}", share, skip = 4) }
        composeRule.onNodeWithTag("restoreButton").performScrollTo().performClick()
        waitUntil { composeRule.onAllNodes(hasTestTag("recoveredWords")).fetchSemanticsNodes().isNotEmpty() }
        assertHidden("recovered words", mnemonic)
        reveal("recoveredWords")
        assertExposed("recovered words after their reveal", mnemonic)

        // The recovery guide text.
        composeRule.onNodeWithTag("openGuideRestore").performScrollTo().performClick()
        waitUntil { composeRule.onAllNodes(hasTestTag("guideText")).fetchSemanticsNodes().isNotEmpty() }
        val guide = composeRule.onNodeWithTag("guideText").fetchSemanticsNode()
        assertEquals("guide text before its reveal", null, guide.config.getOrNull(SemanticsProperties.Text))
        reveal("guideText")
        assertTrue(
            "guide text after its reveal",
            composeRule.onNodeWithTag("guideText").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text) != null,
        )
    }

    @Test
    fun entropyEntryStaysOutOfTheTree() {
        val hex = "0f1e2d3c4b5a69788796a5b4c3d2e1f0"
        composeRule.onNodeWithTag("toggleInputMode").performScrollTo().performClick()
        composeRule.onNodeWithTag("entropyInput").performTextReplacement(hex)
        assertTrue("entropy reaches the tree", exposedStrings().none { it.contains(hex.substring(0, 12)) })
    }

    @Test
    fun aMaskedPassphraseStaysOutOfTheTree() {
        val passphrase = "quartz-meadow-71"
        composeRule.onNodeWithTag("passphraseField").performScrollTo().performTextReplacement(passphrase)
        assertTrue("the masked passphrase reaches the tree", exposedStrings().none { it.contains(passphrase) })
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private fun reveal(tag: String) {
        composeRule.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /**
     * Any three consecutive words of [secret] in the tree count as exposure.
     * Shares of one set begin with the same metadata words, so [skip] leaves
     * those out when other shares of the set may be revealed.
     */
    private fun windows(secret: String, skip: Int): List<String> =
        secret.split(' ').filter { it.isNotEmpty() }.drop(skip).windowed(3).map { it.joinToString(" ") }

    private fun assertHidden(what: String, secret: String, skip: Int = 0) {
        val exposed = exposedStrings()
        val leak = windows(secret, skip).firstOrNull { w -> exposed.any { it.contains(w) } }
        assertTrue("$what reaches the accessibility tree ('$leak')", leak == null)
    }

    private fun assertExposed(what: String, secret: String) {
        val exposed = exposedStrings()
        assertTrue("$what is not in the accessibility tree", exposed.any { it.contains(secret) })
    }

    /** Every value in the semantics tree, and every text an accessibility service is given. */
    private fun exposedStrings(): List<String> {
        composeRule.waitForIdle()
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.forEach { entry -> out += entry.value.toString() }
            node.children.forEach(::walk)
        }
        composeRule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)

        fun walkInfo(info: AccessibilityNodeInfo?) {
            if (info == null) return
            listOf(info.text, info.contentDescription, info.hintText, info.stateDescription, info.tooltipText)
                .filterNotNull().forEach { out += it.toString() }
            for (i in 0 until info.childCount) walkInfo(info.getChild(i))
        }
        walkInfo(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow)
        return out
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            if (runCatching(condition).getOrDefault(false)) return
            composeRule.waitForIdle()
            Thread.sleep(100)
        }
        throw AssertionError("timed out")
    }

    private fun readClipboardLines(): List<String> {
        val cm = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java)
        val text = cm.primaryClip?.getItemAt(0)?.text?.toString() ?: throw AssertionError("clipboard is empty")
        return text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }
}
