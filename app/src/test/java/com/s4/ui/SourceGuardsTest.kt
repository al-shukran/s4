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
                listOf("OutlinedTextField", "BasicTextField", " TextField").flatMap { calls(text, it) }
                    .filter { !it.contains("resumeCodeInput") && !it.contains("keyboardOptions = SecretKeyboardOptions") }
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
}
