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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Static guards for UI wiring that JVM unit tests cannot compose. */
class SourceGuardsTest {

    private val mainSources: File =
        listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    /**
     * #4: an ErrorBanner removed from composition when its message clears never
     * plays its exit fade. Every call site must call it unconditionally and
     * pass "" for no message.
     */
    @Test
    fun errorBannerIsNeverCalledConditionally() {
        val offenders = mutableListOf<String>()
        mainSources.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val lines = file.readLines()
            lines.forEachIndexed { i, line ->
                if (!line.contains("ErrorBanner(") || line.contains("fun ErrorBanner")) return@forEachIndexed
                val previous = lines.subList(0, i).lastOrNull { it.isNotBlank() }?.trim().orEmpty()
                val guarded = line.contains("?.let") ||
                    Regex("""^(\}\s*else\s+)?if\s*\(.*\)\s*\{$""").matches(previous) ||
                    Regex("""^\}?\s*else\s*\{$""").matches(previous) ||
                    previous.endsWith("?.let {")
                if (guarded) offenders += "${file.name}:${i + 1}: ${line.trim()}"
            }
        }
        assertTrue("ErrorBanner must be called unconditionally:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /**
     * S4 #62: seed and share words are split only by splitWords, so no entry
     * path splits on ASCII whitespace alone and joins words a Unicode space separates.
     */
    @Test
    fun wordsAreSplitOnlyBySplitWords() {
        val offenders = mainSources.walkTopDown().filter { it.extension == "kt" }
            .flatMap { file -> file.readLines().mapIndexedNotNull { i, l -> if (l.contains("\\s")) "${file.name}:${i + 1}" else null } }
            .toList()
        assertTrue("Split words with splitWords, not a \\s regex:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /**
     * Every PIN field keeps input through sanitizePinInput, so setup, change
     * and unlock accept the same characters (a PIN that one field accepts and
     * another strips can never be entered again).
     */
    @Test
    fun pinFieldsShareOneInputFilter() {
        val offenders = File(mainSources, "com/s4/ui/pin").walkTopDown()
            .filter { it.extension == "kt" && it.name != "PinGate.kt" }
            .flatMap { file -> file.readLines().mapIndexedNotNull { i, l -> if (l.contains(".filter {")) "${file.name}:${i + 1}" else null } }
            .toList()
        assertTrue("PIN fields must use sanitizePinInput:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /**
     * #45: Settings decides through decidePinChangeSubmit (never isPinSet(),
     * which is true for an unreadable PIN), and shows the erase warning
     * whenever it sets a PIN without the old one, worded as on the unlock screen.
     */
    @Test
    fun settingsPinScreenUsesThePinChangeDecision() {
        val pin = File(mainSources, "com/s4/ui/pin")
        val screen = File(pin, "PinManagementScreen.kt").readText()
        assertTrue(screen.contains("decidePinChangeSubmit(repository, mode,"))
        assertTrue(!screen.contains("isPinSet()"))
        assertTrue(screen.contains("if (isChange) \"\" else PIN_REPLACE_WARNING"))
        assertTrue(File(pin, "AuthPinScreen.kt").readText().contains("reProvisionMode -> PIN_REPLACE_WARNING"))
    }

    /**
     * #11: the nav controller must be created above the PIN gate, so a re-lock
     * keeps the back stack and unlocking returns to the split results.
     */
    @Test
    fun navControllerOutlivesThePinGate() {
        val main = File(mainSources, "com/s4/MainActivity.kt").readText()
        val controller = main.indexOf("rememberNavController()")
        val gate = main.indexOf("if (!isUnlocked)")
        assertTrue("both must exist", controller >= 0 && gate >= 0)
        assertTrue("rememberNavController() must come before the lock gate", controller < gate)
    }

    /** The argument list of every call to [function] in [text]. */
    private fun calls(text: String, function: String): List<String> {
        val result = mutableListOf<String>()
        var start = text.indexOf("$function(")
        while (start >= 0) {
            var depth = 0
            var end = start + function.length
            do {
                when (text[end]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                end++
            } while (depth > 0)
            result += text.substring(start, end)
            start = text.indexOf("$function(", end)
        }
        return result
    }

    /**
     * #14: every text field outside the PIN screens and the resume-code field
     * takes seed material, so it must use SecretKeyboardOptions. A new field
     * that forgets it fails here.
     */
    @Test
    fun secretTextFieldsUseSecretKeyboardOptions() {
        val pinDir = File(mainSources, "com/s4/ui/pin")
        val offenders = mainSources.walkTopDown()
            .filter { it.extension == "kt" && !it.path.startsWith(pinDir.path) }
            .flatMap { file ->
                val text = file.readText()
                listOf("OutlinedTextField", "BasicTextField", " TextField", "ClearAirField").flatMap { calls(text, it) }
                    .filter { !it.contains("resumeCodeInput") && !it.contains("keyboardOptions = SecretKeyboardOptions") }
                    // The kit field declares the parameter and passes it on; its callers are checked.
                    .filter { file.name != "ClearAirField.kt" || !(it.contains("keyboardOptions = keyboardOptions") || it.contains("keyboardOptions: KeyboardOptions")) }
                    .map { "${file.name}: ${it.lineSequence().first()}" }
            }
            .toList()
        assertTrue("Secret fields must set keyboardOptions = SecretKeyboardOptions:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /** #29: only SecretClipboard writes to the clipboard, so every copy is marked sensitive and cleared. */
    @Test
    fun onlySecretClipboardWritesTheClipboard() {
        val offenders = mainSources.walkTopDown()
            .filter { it.extension == "kt" && it.name != "SecretClipboard.kt" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { i, line ->
                    val writes = listOf("setClipEntry", "setPrimaryClip", "ClipData.new", "LocalClipboard").any { it in line }
                    if (writes) "${file.name}:${i + 1}: ${line.trim()}" else null
                }
            }
            .toList()
        assertTrue("Copy through SecretClipboard.copy:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /**
     * #26: a button that puts a secret on the clipboard acts on a touch only, so
     * an accessibility service cannot press it through the tree. A file that
     * copies through SecretClipboard needs a touch-only ActionButton.
     */
    @Test
    fun secretCopyButtonsAreTouchOnly() {
        val copiers = mainSources.walkTopDown()
            .filter { it.extension == "kt" && it.name != "SecretClipboard.kt" && it.readText().contains("SecretClipboard.copy(") }
            .toList()
        assertTrue("found ${copiers.size} copy screens", copiers.size >= 2)
        val offenders = copiers.filter { file ->
            calls(file.readText(), "ActionButton").none { Regex("""touchOnly\s*=\s*true""").containsMatchIn(it) }
        }.map { it.name }
        assertTrue("Secret copy buttons must pass touchOnly = true: $offenders", offenders.isEmpty())
    }

    /** #28: every Keystore key S4 generates needs an unlocked phone. */
    @Test
    fun everyGeneratedKeyIsBoundToAnUnlockedPhone() {
        val keystore = File(mainSources, "com/s4/data/crypto/KeystoreManager.kt").readText()
        val specs = keystore.split("KeyGenParameterSpec.Builder(").drop(1).map { it.substringBefore(".build()") }
        assertTrue("found ${specs.size} key specs", specs.size >= 2)
        assertTrue("every key spec must call bindToUnlockedDevice()", specs.all { it.contains(".bindToUnlockedDevice()") })
        assertTrue(keystore.contains("setUnlockedDeviceRequired(true)"))
    }

    /** #28, GHSA-3q5x-qqr4-5g5h: the app wiring that the JVM tests cannot run. */
    @Test
    fun appWiringResetsSessionKeysAndSweepsAtUnlock() {
        val main = File(mainSources, "com/s4/MainActivity.kt").readText()
        assertTrue("a PIN reset deletes the session keys", main.contains("sessionRepository.resetForNewPin()"))
        assertEquals("both PIN screens get that reset", 2, main.split("eraseSessions = eraseSessions,").size - 1)
        assertTrue("old keys are migrated at start", main.contains("KeyMigration.migrateLegacyKeys("))
        assertTrue("expired sessions are erased at unlock", main.contains("sessionRepository.sweepExpired()"))
        for (receiver in listOf("SessionExpiryReceiver.kt", "SessionBootReceiver.kt")) {
            val text = File(mainSources, "com/s4/data/session/$receiver").readText()
            assertTrue("$receiver must go through SessionScrub", text.contains("SessionScrub.run(context)"))
        }
    }

    /** The clipboard deadline must count the time the phone sleeps. */
    @Test
    fun clipboardDeadlineCountsSleep() {
        val text = File(mainSources, "com/s4/ui/SecretClipboard.kt").readText()
        assertTrue(text.contains("SystemClock.elapsedRealtime() + CLEAR_AFTER_MS"))
    }

    /** #14: a dialog is its own window, so each one with a text field shields itself. */
    @Test
    fun dialogsWithTextFieldsShieldTheirWindow() {
        val offenders = mainSources.walkTopDown().filter { it.extension == "kt" }
            .flatMap { file ->
                val text = file.readText()
                (calls(text, "AlertDialog") + calls(text, "ClearAirDialog"))
                    .filter { ("TextField(" in it || "ClearAirField(" in it) && "ShieldDialogWindow()" !in it }
                    .map { file.name }
            }
            .toList()
        assertTrue("Call ShieldDialogWindow() in the dialogs of: $offenders", offenders.isEmpty())
    }

    /**
     * A seed or share word is never drawn in a cell that cuts it off: the
     * recovered seed once set 14 sp words in six equal columns with
     * maxLines = 1, which clipped 8-letter words on narrow screens. Word
     * grids use ShareWords, whose column count fits an 8-letter word.
     */
    @Test
    fun secretWordsAreNeverClippedToOneLine() {
        val offenders = mutableListOf<String>()
        mainSources.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            Regex("""\bText\(""").findAll(text).forEach { match ->
                var depth = 0
                var end = match.range.last
                while (end < text.length) {
                    when (text[end]) { '(' -> depth++; ')' -> depth-- }
                    if (depth == 0) break
                    end++
                }
                val call = text.substring(match.range.first, minOf(end + 1, text.length))
                val wordStyle = call.contains("S4Type.word") || call.contains("S4Type.data")
                if (wordStyle && Regex("""maxLines\s*=\s*1\b""").containsMatchIn(call)) {
                    offenders += "${file.name}:${text.substring(0, match.range.first).count { it == '\n' } + 1}"
                }
            }
        }
        assertTrue("Word text must not be clipped to one line:\n" + offenders.joinToString("\n"), offenders.isEmpty())
        val restore = File(mainSources, "com/s4/ui/RestoreScreen.kt").readText()
        assertTrue(Regex("""ShareWords\(\s*words = res\.words""").containsMatchIn(restore))
    }

    /** #57: the PIN check and the MAC check compare with MessageDigest.isEqual, so a plain equality cannot replace them. */
    @Test
    fun secretComparisonsUseMessageDigestIsEqual() {
        val pin = File(mainSources, "com/s4/data/crypto/PinManager.kt").readText()
        assertTrue(
            "PinManager.verifyPin must compare hashes with MessageDigest.isEqual",
            pin.contains("MessageDigest.isEqual(computedHash, expectedHash)"),
        )
        val prefs = File(mainSources, "com/s4/data/repository/ProtectedPrefsStore.kt").readText()
        assertTrue(
            "ProtectedPrefsStore must check the MAC with MessageDigest.isEqual",
            prefs.contains("MessageDigest.isEqual(computed, mac)"),
        )
    }

    /** Sessions have their own key pair, so a PIN reset deletes only the session keys and keeps the lockout record. */
    @Test
    fun sessionsUseTheirOwnKeyPair() {
        val repo = File(mainSources, "com/s4/data/repository/SessionRepository.kt").readText()
        assertTrue("SessionRepository must use KeystoreManager.forSessions()", repo.contains("KeystoreManager.forSessions()"))
        assertFalse("SessionRepository must not use the PIN key pair", repo.contains("forPin()"))
    }

    /** #35: the boot receiver also runs on a clock change, so a clock set back erases sessions before a reboot hides it. */
    @Test
    fun theBootReceiverAlsoRunsOnClockChanges() {
        val receiver = File(mainSources, "com/s4/data/session/SessionBootReceiver.kt").readText()
        assertTrue(
            "SessionBootReceiver must run on ACTION_TIME_CHANGED",
            Regex("""action\s*!=\s*Intent\.ACTION_TIME_CHANGED""").containsMatchIn(receiver),
        )
        val manifest = File(mainSources.parentFile, "AndroidManifest.xml").readText()
        assertTrue(
            "the SessionBootReceiver must be registered for android.intent.action.TIME_SET",
            Regex("""SessionBootReceiver"[\s\S]*?android\.intent\.action\.TIME_SET[\s\S]*?</receiver>""").containsMatchIn(manifest),
        )
    }
}
