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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Split seed phrase entry, one word at a time (Clear Air D6). */
class SeedEntryTest {

    private val valid12 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val valid24 = (List(23) { "abandon" } + "art").joinToString(" ")

    private fun typed(vararg chunks: String): Pair<SeedEntry, String> =
        chunks.fold(SeedEntry() to "") { (entry, field), chunk -> entry.onFieldText(field + chunk) }

    @Test
    fun aWordStaysInTheFieldUntilASpace() {
        val (entry, field) = typed("aban")
        assertEquals(emptyList<String>(), entry.words)
        assertEquals("aban", field)

        val (next, after) = entry.onFieldText("abandon ")
        assertEquals(listOf("abandon"), next.words)
        assertEquals("", after)
    }

    @Test
    fun committedWordsAreTrimmedAndLowercased() {
        val (entry, _) = typed("ABANDON\n")
        assertEquals(listOf("abandon"), entry.words)
    }

    @Test
    fun aPastedPhraseFillsTheGridInOneStep() {
        val (entry, field) = SeedEntry().onFieldText(valid24)
        assertEquals(24, entry.words.size)
        assertEquals("", field)
        assertEquals(valid24, entry.phrase)
        assertFalse("no Word 25 field", entry.showsField)
    }

    @Test
    fun aPasteOfMoreThan24WordsKeepsEveryWord() {
        val (entry, _) = SeedEntry().onFieldText("$valid24 abandon abandon")
        assertEquals(26, entry.words.size)
        assertFalse(entry.showsField)
        assertEquals(SeedHelp.NotLength(26), seedHelp(entry))
    }

    @Test
    fun theFieldIsShownBelow24Words() {
        assertTrue(SeedEntry().showsField)
        assertTrue(SeedEntry(List(23) { "abandon" }).showsField)
    }

    @Test
    fun fixLoadsAWordBackAndASpacePutsItBackInPlace() {
        val entry = SeedEntry(listOf("abandon", "jelous", "about"))
        val (editing, field) = entry.fix(1, "")
        assertEquals(1, editing.editing)
        assertEquals("jelous", field)
        assertTrue(editing.showsField)

        val (fixed, after) = editing.onFieldText("jealous ")
        assertEquals(listOf("abandon", "jealous", "about"), fixed.words)
        assertNull(fixed.editing)
        assertEquals("", after)
    }

    @Test
    fun fixingAWordOfAFullPhraseShowsTheField() {
        val full = SeedEntry(valid24.split(" "))
        val (editing, _) = full.fix(23, "")
        assertTrue(editing.showsField)
    }

    @Test
    fun committingAnEmptyFieldWhileFixingRemovesThatWord() {
        val entry = SeedEntry(listOf("abandon", "jelous", "about"), editing = 1)
        assertEquals(listOf("abandon", "about"), entry.commit("").words)
    }

    @Test
    fun fixCommitsWhatTheFieldHeldFirst() {
        val entry = SeedEntry(listOf("abandon", "ability"))
        val (editing, field) = entry.fix(0, "able")
        assertEquals(listOf("abandon", "ability", "able"), editing.words)
        assertEquals(0, editing.editing)
        assertEquals("abandon", field)
    }

    @Test
    fun backspaceInAnEmptyFieldPullsBackTheLastWord() {
        val entry = SeedEntry(listOf("abandon", "ability"))
        val (pulled, field) = entry.pullBack()!!
        assertEquals(listOf("abandon"), pulled.words)
        assertEquals("ability", field)
        assertNull(SeedEntry().pullBack())
        assertNull(SeedEntry(listOf("abandon"), editing = 0).pullBack())
    }

    @Test
    fun aSuggestionCompletesAndCommitsTheWord() {
        val (entry, _) = typed("abandon ")
        assertEquals(listOf("abandon", "ability"), entry.commit("ability").words)
    }

    // ---- help line ----

    @Test
    fun helpFollowsTheWordCount() {
        assertEquals(SeedHelp.Start, seedHelp(SeedEntry()))
        assertEquals(SeedHelp.Lengths, seedHelp(SeedEntry(List(9) { "abandon" })))
        assertEquals(SeedHelp.NotLength(13), seedHelp(SeedEntry(List(13) { "abandon" })))
        assertEquals(SeedHelp.LengthOk(12), seedHelp(SeedEntry(valid12.split(" "))))
        assertEquals(SeedHelp.LengthOk(24), seedHelp(SeedEntry(valid24.split(" "))))
    }

    /** The checksum check is Bip39.mnemonicToEntropy's, unchanged. */
    @Test
    fun aBadChecksumIsFlagged() {
        val swapped = valid24.split(" ").dropLast(1) + "abandon"
        assertEquals(SeedHelp.Checksum, seedHelp(SeedEntry(swapped)))
    }

    @Test
    fun theFirstUnknownWordIsNamed() {
        val entry = SeedEntry(listOf("abandon", "jelous", "qwzx", "about"))
        assertEquals(1, entry.firstUnknown)
        assertEquals(SeedHelp.Unknown(2, "jelous"), seedHelp(entry))
    }

    @Test
    fun editingWinsOverEveryOtherLine() {
        val entry = SeedEntry(listOf("abandon", "jelous"), editing = 1)
        assertEquals(SeedHelp.Editing(2), seedHelp(entry))
    }
}
