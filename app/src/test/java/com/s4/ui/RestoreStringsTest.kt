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
import java.security.MessageDigest

/** #63: the three new Restore help strings match the handoff spec and nothing else moved. */
class RestoreStringsTest {

    private val stringsFile: File =
        listOf(File("src/main/res/values/strings.xml"), File("app/src/main/res/values/strings.xml"))
            .first { it.isFile }

    private val resources: Map<String, String> =
        Regex("""<string name="([^"]+)">(.*?)</string>""").findAll(stringsFile.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    private val newNames = setOf(
        "restore_help_unknown",
        "restore_help_unknown_spoken",
        "restore_help_editing",
    )

    @Test
    fun theThreeNewStringsMatchTheSpec() {
        assertEquals(
            "Word %1\$d, \u201c%2\$s\u201d, is not in the SLIP-39 wordlist.",
            resources["restore_help_unknown"],
        )
        assertEquals(
            "Word %1\$d is not in the SLIP-39 wordlist.",
            resources["restore_help_unknown_spoken"],
        )
        assertEquals(
            "Editing word %1\$d. Space or enter puts it back in place.",
            resources["restore_help_editing"],
        )
    }

    @Test
    fun spokenUnknownHelpHasOnePlaceholderAndNeverTheWord() {
        val spoken = resources["restore_help_unknown_spoken"].orEmpty()
        assertTrue("restore_help_unknown_spoken must exist", resources.containsKey("restore_help_unknown_spoken"))
        val placeholders = Regex("""%[0-9]+\$[sd]""").findAll(spoken).map { it.value }.toList()
        assertEquals(listOf("%1\$d"), placeholders)
        assertFalse("the spoken help must not carry the typed word", spoken.contains("%2"))
        assertFalse("the spoken help must not have a bare word placeholder", Regex("""%s""").containsMatchIn(spoken))

        val drawn = resources["restore_help_unknown"].orEmpty()
        assertEquals(listOf("%1\$d", "%2\$s"), Regex("""%[0-9]+\$[sd]""").findAll(drawn).map { it.value }.toList())
        assertTrue(drawn.contains("SLIP-39 wordlist"))
    }

    @Test
    fun onlyTheThreeNewStringsWereAddedToMaster() {
        val lines = stringsFile.readText().split("\n")
        val added = lines.filter { line -> newNames.any { line.contains("name=\"$it\"") } }
        assertEquals(3, added.size)
        assertEquals(
            newNames,
            added.map { Regex("""name="([^"]+)"""").find(it)!!.groupValues[1] }.toSet(),
        )
        val withoutNew = lines.filterNot { line -> newNames.any { line.contains("name=\"$it\"") } }.joinToString("\n")
        assertEquals(
            "only the three new strings may differ from master 2c83136",
            MASTER_STRINGS_SHA256,
            sha256(withoutNew),
        )
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        /** SHA-256 of app/src/main/res/values/strings.xml at master 2c83136. */
        const val MASTER_STRINGS_SHA256 = "b58d12f103acb253ac19be12e4a11457d3e7178b15479a00ce97db5bd4d41cf2"
    }
}
