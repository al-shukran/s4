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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Static guards for UI wiring that JVM unit tests cannot compose. */
class SourceGuardsTest {

    @get:Rule
    val temp = TemporaryFolder()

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
            val lines = code(file).lines()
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
        val screen = code(File(pin, "PinManagementScreen.kt"))
        assertTrue(screen.contains("decidePinChangeSubmit(repository, mode,"))
        assertTrue(!screen.contains("isPinSet()"))
        assertTrue(screen.contains("if (isChange) \"\" else PIN_REPLACE_WARNING"))
        assertTrue(code(File(pin, "AuthPinScreen.kt")).contains("reProvisionMode -> PIN_REPLACE_WARNING"))
    }

    /**
     * #11: the nav controller must be created above the PIN gate, so a re-lock
     * keeps the back stack and unlocking returns to the split results.
     */
    @Test
    fun navControllerOutlivesThePinGate() {
        val main = code(File(mainSources, "com/s4/MainActivity.kt"))
        val controller = main.indexOf("rememberNavController()")
        val gate = main.indexOf("if (!isUnlocked)")
        assertTrue("both must exist", controller >= 0 && gate >= 0)
        assertTrue("rememberNavController() must come before the lock gate", controller < gate)
    }

    private val importAlias = Regex("""(?m)^import\s+(?:\w+\.)*(\w+)\s+as\s+(\w+)""")

    /**
     * The Kotlin of [file] as the guards match it: comments and the text of
     * string and character literals blanked, line breaks kept, and each import
     * alias replaced by the name it stands for.
     */
    private fun code(file: File): String {
        val source = file.readText()
        val out = StringBuilder(source)
        var i = 0
        while (i < source.length) {
            var from = i
            val to: Int
            when {
                source.startsWith("//", i) -> {
                    i = source.indexOf('\n', i).takeIf { it >= 0 } ?: source.length
                    to = i
                }
                source.startsWith("/*", i) -> {
                    i = commentEnd(source, i)
                    to = i
                }
                source[i] == '"' || source[i] == '\'' -> {
                    i = literalEnd(source, i)
                    // The quotes stay, so "" still reads as an empty string.
                    from++
                    to = i - 1
                }
                else -> {
                    i++
                    continue
                }
            }
            for (j in from until to) if (out[j] != '\n') out.setCharAt(j, ' ')
        }
        return importAlias.findAll(out).fold(out.toString()) { text, alias ->
            val (name, other) = alias.destructured
            text.replace(Regex("""\b$other\b"""), name)
        }
    }

    /** The index after the block comment that opens at [start]; Kotlin comments nest. */
    private fun commentEnd(source: String, start: Int): Int {
        var depth = 0
        var i = start
        do {
            when {
                source.startsWith("/*", i) -> { depth++; i += 2 }
                source.startsWith("*/", i) -> { depth--; i += 2 }
                else -> i++
            }
        } while (depth > 0 && i < source.length)
        return i
    }

    /** The index after the string or character literal that opens at [start], templates included. */
    private fun literalEnd(source: String, start: Int): Int {
        val raw = source.startsWith("\"\"\"", start)
        val quote = if (raw) "\"\"\"" else source[start].toString()
        var i = start + quote.length
        var braces = 0
        while (i < source.length) {
            val c = source[i]
            if (braces > 0) {
                if (c == '"' || c == '\'') {
                    i = literalEnd(source, i)
                    continue
                }
                if (c == '{') braces++
                if (c == '}') braces--
            } else if (source.startsWith(quote, i) && !(raw && source.startsWith("\"", i + 3))) {
                return i + quote.length
            } else if (c == '\\' && !raw) {
                i++
            } else if (source.startsWith("\${", i)) {
                braces++
                i++
            }
            i++
        }
        return source.length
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
                val text = code(file)
                listOf("OutlinedTextField", "BasicTextField", " TextField", "ClearAirField").flatMap { calls(text, it) }
                    .filter { !it.contains("value = resumeCode,") && !it.contains("keyboardOptions = SecretKeyboardOptions") }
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
            .filter { it.extension == "kt" && it.name != "SecretClipboard.kt" && code(it).contains("SecretClipboard.copy(") }
            .toList()
        assertTrue("found ${copiers.size} copy screens", copiers.size >= 2)
        val offenders = copiers.filter { file ->
            calls(code(file), "ActionButton").none { Regex("""touchOnly\s*=\s*true""").containsMatchIn(it) }
        }.map { it.name }
        assertTrue("Secret copy buttons must pass touchOnly = true: $offenders", offenders.isEmpty())
    }

    /** #28: every Keystore key S4 generates needs an unlocked phone. */
    @Test
    fun everyGeneratedKeyIsBoundToAnUnlockedPhone() {
        val keystore = code(File(mainSources, "com/s4/data/crypto/KeystoreManager.kt"))
        val specs = keystore.split("KeyGenParameterSpec.Builder(").drop(1).map { it.substringBefore(".build()") }
        assertTrue("found ${specs.size} key specs", specs.size >= 2)
        assertTrue("every key spec must call bindToUnlockedDevice()", specs.all { it.contains(".bindToUnlockedDevice()") })
        assertTrue(keystore.contains("setUnlockedDeviceRequired(true)"))
    }

    /** #28, GHSA-3q5x-qqr4-5g5h: the app wiring that the JVM tests cannot run. */
    @Test
    fun appWiringResetsSessionKeysAndSweepsAtUnlock() {
        val main = code(File(mainSources, "com/s4/MainActivity.kt"))
        assertTrue("a PIN reset deletes the session keys", main.contains("sessionRepository.resetForNewPin()"))
        assertEquals("both PIN screens get that reset", 2, main.split("eraseSessions = eraseSessions,").size - 1)
        assertTrue("old keys are migrated at start", main.contains("KeyMigration.migrateLegacyKeys("))
        assertTrue("expired sessions are erased at unlock", main.contains("sessionRepository.sweepExpired()"))
        for (receiver in listOf("SessionExpiryReceiver.kt", "SessionBootReceiver.kt")) {
            val text = code(File(mainSources, "com/s4/data/session/$receiver"))
            assertTrue("$receiver must go through SessionScrub", text.contains("SessionScrub.run(context)"))
        }
    }

    /** The clipboard deadline must count the time the phone sleeps. */
    @Test
    fun clipboardDeadlineCountsSleep() {
        val text = code(File(mainSources, "com/s4/ui/SecretClipboard.kt"))
        assertTrue(text.contains("SystemClock.elapsedRealtime() + CLEAR_AFTER_MS"))
    }

    /**
     * A call that opens a window of its own: dialogs, popups, menus, sheets,
     * tooltips, expanded search bars and the modal rail of Compose, the
     * navigation dialog destination, and the platform's dialogs and popups.
     */
    private val windowCall = Regex(
        """\b(\w*(?:[dD]ialog|Popup|PopupWindow|PopupMenu|DropdownMenu|[bB]ottomSheet|TooltipBox|ModalWideNavigationRail)|""" +
            """Label|Expanded\w*SearchBar\w*)(?:\.Builder|<[^>]*>)?(?=\(|\s*\{)""",
    )

    /** The arguments that begin at [start], with the lambda that follows them. */
    private fun argumentsAndLambda(text: String, start: Int): String {
        var depth = 0
        var end = start
        do {
            when (text[end++]) {
                '(', '{' -> depth++
                ')', '}' -> depth--
            }
        } while (depth > 0 || text.substring(end).trimStart().startsWith("{"))
        return text.substring(start, end)
    }

    /** Each call under [root] that opens a window, and whether its content has ShieldDialogWindow(). */
    private fun windows(root: File): List<Pair<String, Boolean>> {
        val files = root.walkTopDown().filter { it.extension == "kt" }.map { it.name to code(it) }.toList()
        val declared = files.flatMap { (_, text) -> Regex("""\bfun (\w+)\(""").findAll(text).map { it.groupValues[1] } }.toSet()
        return files.flatMap { (name, text) ->
            windowCall.findAll(text).filter { it.groupValues[1] !in declared }.map { call ->
                val line = text.substring(0, call.range.first).count { it == '\n' } + 1
                val content = argumentsAndLambda(text, call.range.last + 1)
                // A window opened inside shields itself only, so its content does not count here.
                val own = windowCall.findAll(content).fold(content) { rest, inner ->
                    rest.replace(inner.value + argumentsAndLambda(content, inner.range.last + 1), "")
                }
                "$name:$line: ${call.value}" to ("ShieldDialogWindow()" in own)
            }
        }
    }

    private fun unshielded(windows: List<Pair<String, Boolean>>) = windows.filterNot { it.second }.map { it.first }

    /**
     * #14, #26: a dialog, popup, menu or sheet is its own window, which the
     * activity's shield does not cover, so each call that opens one has
     * ShieldDialogWindow() in its content, with or without a text field. A
     * composable declared in S4, such as ClearAirDialog, is checked where it
     * opens the window, not where it is called.
     */
    @Test
    fun everySeparateWindowIsShielded() {
        val windows = windows(mainSources)
        assertTrue("found no call that opens a window", windows.isNotEmpty())
        val offenders = unshielded(windows)
        assertTrue("Call ShieldDialogWindow() in the content of:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /** What the window guard reports for a temporary source file that holds [source]. */
    private fun reported(source: String): List<String> {
        temp.newFile("Case.kt").writeText(source.trimIndent())
        return unshielded(windows(temp.root))
    }

    @Test
    fun windowGuardReportsAnAliasedWindowCall() {
        val source = """
            import androidx.compose.ui.window.Dialog as Win

            fun Screen() {
                Win(onDismissRequest = {}) { Body() }
            }
        """
        assertEquals(listOf("Case.kt:4: Dialog"), reported(source))
    }

    @Test
    fun windowGuardIgnoresAShieldNamedInACommentOrString() {
        val source = """
            fun Screen() {
                Dialog(onDismissRequest = {}) {
                    // ShieldDialogWindow()
                    /* outer /* inner */ ShieldDialogWindow() */
                    Text("ShieldDialogWindow() ${'$'}{label("ShieldDialogWindow()")}")
                }
            }
        """
        assertEquals(listOf("Case.kt:2: Dialog"), reported(source))
    }

    @Test
    fun windowGuardReportsADialogShieldedOnlyByThePopupInside() {
        val source = """
            fun Screen() {
                Dialog(onDismissRequest = {}) {
                    Popup { ShieldDialogWindow() }
                }
            }
        """
        assertEquals(listOf("Case.kt:2: Dialog"), reported(source))
    }

    @Test
    fun windowGuardAcceptsAWindowAndAPopupThatEachShieldThemselves() {
        val source = """
            import androidx.compose.ui.window.Dialog as Win

            fun Screen() {
                Win(onDismissRequest = { log("}") }) {
                    ShieldDialogWindow() // the dialog's own )
                    Popup { ShieldDialogWindow() }
                }
            }
        """
        assertEquals(emptyList<String>(), reported(source))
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
            val text = code(file)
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
        val restore = code(File(mainSources, "com/s4/ui/RestoreScreen.kt"))
        assertTrue(Regex("""ShareWords\(\s*words = res\.words""").containsMatchIn(restore))
    }

    /** #57: the PIN check and the MAC check compare with MessageDigest.isEqual, so a plain equality cannot replace them. */
    @Test
    fun secretComparisonsUseMessageDigestIsEqual() {
        val pin = code(File(mainSources, "com/s4/data/crypto/PinManager.kt"))
        assertTrue(
            "PinManager.verifyPin must compare hashes with MessageDigest.isEqual",
            pin.contains("MessageDigest.isEqual(computedHash, expectedHash)"),
        )
        val prefs = code(File(mainSources, "com/s4/data/repository/ProtectedPrefsStore.kt"))
        assertTrue(
            "ProtectedPrefsStore must check the MAC with MessageDigest.isEqual",
            prefs.contains("MessageDigest.isEqual(computed, mac)"),
        )
    }

    /** Sessions have their own key pair, so a PIN reset deletes only the session keys and keeps the lockout record. */
    @Test
    fun sessionsUseTheirOwnKeyPair() {
        val repo = code(File(mainSources, "com/s4/data/repository/SessionRepository.kt"))
        assertTrue("SessionRepository must use KeystoreManager.forSessions()", repo.contains("KeystoreManager.forSessions()"))
        assertFalse("SessionRepository must not use the PIN key pair", repo.contains("forPin()"))
    }

    /** #35: the boot receiver also runs on a clock change, so a clock set back erases sessions before a reboot hides it. */
    /**
     * #63: the Restore screen wires the three new help strings, unknown and
     * editing state into the grid, the Restore-enabled gate, accessible
     * unknown help on active and folded shares, and Fix word N.
     */
    @Test
    fun restoreWiresUnknownWordsAndTapToFix() {
        val restore = code(File(mainSources, "com/s4/ui/RestoreScreen.kt"))
        for (name in listOf("restore_help_unknown", "restore_help_unknown_spoken", "restore_help_editing")) {
            assertTrue("RestoreScreen.kt must use $name", Regex("""R\.string\.$name\b""").containsMatchIn(restore))
        }

        val gridCalls = calls(restore, "ShareWords")
        assertTrue(
            "the active ShareWords passes unknown, editing and onWordTap",
            gridCalls.any {
                Regex("""\bunknown\s*=""").containsMatchIn(it) &&
                    Regex("""\bediting\s*=""").containsMatchIn(it) &&
                    Regex("""\bonWordTap\s*=""").containsMatchIn(it)
            },
        )

        val buttons = calls(restore, "ActionButton")
        assertTrue(
            "Restore wallet is enabled only while every committed word is known",
            buttons.any { Regex("""\benabled\s*=\s*shares\.canRestore\b""").containsMatchIn(it) },
        )

        assertTrue(
            "the unknown help line clears its semantics for restore_help_unknown_spoken",
            restore.contains("clearAndSetSemantics") &&
                restore.contains("contentDescription = spoken") &&
                restore.contains("liveRegion = LiveRegionMode.Polite") &&
                restore.contains("Modifier.clearAndSetSemantics {}"),
        )
        val helpCalls = calls(restore, "RestoreHelpLine")
        assertTrue(
            "active and folded unknown help use the spoken text without the word",
            helpCalls.count {
                Regex("""text\s*=\s*stringResource\(R\.string\.restore_help_unknown\b""").containsMatchIn(it) &&
                    Regex("""spoken\s*=\s*stringResource\(R\.string\.restore_help_unknown_spoken\b""").containsMatchIn(it)
            } >= 2,
        )

        assertTrue(
            "a folded row opens its share and loads the word for fixing",
            Regex("""shares\.fixFolded\(""").containsMatchIn(restore),
        )
        assertTrue(
            "folded rows pass their unknown index and fix action",
            calls(restore, "FoldedShare").any {
                Regex("""\bunknown\s*=""").containsMatchIn(it) && Regex("""\bonFix\s*=""").containsMatchIn(it)
            },
        )
        assertTrue(
            "Fix word N is wired on the active card and on a folded row",
            Regex("""R\.string\.fix_word\b""").findAll(restore).count() >= 2,
        )
    }

    /**
     * #63 review: ShareWords' tap handler reads the latest onWordTap through
     * rememberUpdatedState, so a re-tap or a tap after Edit/Fix word N never
     * calls a stale closure holding old share state. Split and Restore both
     * route their grid taps through ShareWords.
     */
    @Test
    fun shareWordsTapAreaReadsLatestCallback() {
        val grid = code(File(mainSources, "com/s4/ui/components/ShareWords.kt"))
        assertTrue(
            "ShareWords must read the latest onWordTap through rememberUpdatedState",
            Regex("""rememberUpdatedState\s*\(\s*onWordTap\s*\)""").containsMatchIn(grid),
        )
        assertTrue(
            "the tap gesture must invoke the updated callback state",
            Regex("""\.value\s*\??\.invoke\(\s*i\s*\)""").containsMatchIn(grid),
        )
        assertFalse(
            "the pointerInput must not call the captured onWordTap directly",
            Regex("""\bonWordTap\s*\(""").containsMatchIn(grid),
        )
    }

    @Test
    fun theBootReceiverAlsoRunsOnClockChanges() {
        val receiver = code(File(mainSources, "com/s4/data/session/SessionBootReceiver.kt"))
        assertTrue(
            "SessionBootReceiver must run on ACTION_TIME_CHANGED",
            Regex("""action\s*!=\s*Intent\.ACTION_TIME_CHANGED""").containsMatchIn(receiver),
        )
        val manifest = File(mainSources.parentFile, "AndroidManifest.xml").readText().replace(Regex("""<!--[\s\S]*?-->"""), "")
        assertTrue(
            "the SessionBootReceiver must be registered for android.intent.action.TIME_SET",
            Regex("""SessionBootReceiver"[\s\S]*?android\.intent\.action\.TIME_SET[\s\S]*?</receiver>""").containsMatchIn(manifest),
        )
    }
}
