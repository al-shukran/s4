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

/** The Clear Air Restore round (#63): unknown words, tap-to-fix, and the Restore gate. */
class RestoreClearAirTest {

    private val valid = listOf("academic", "acid", "acne", "acquire", "acrobat")
    private val bad = "xyzzy"

    // ---- unknown words ----

    @Test
    fun firstUnknownFindsTheFirstUnknownInTheActiveShare() {
        val s = RestoreShares(active = listOf("academic", bad, "alsobad", bad))
        assertEquals(1, s.firstUnknown)
        assertNull(RestoreShares(active = valid).firstUnknown)
        assertNull(RestoreShares().firstUnknown)
    }

    @Test
    fun firstUnknownFindsTheFirstUnknownInAFoldedShare() {
        val s = RestoreShares(folded = listOf(listOf("academic", bad, "alsobad"), listOf("acid", "acne")))
        assertEquals(1, s.firstUnknownInFolded(0))
        assertNull(s.firstUnknownInFolded(1))
        assertNull(s.firstUnknownInFolded(2))
        assertEquals(1, firstUnknownWord(listOf("academic", bad, "alsobad")))
    }

    @Test
    fun unknownWordMarkingIsCaseInsensitiveLikeTheWordlist() {
        assertNull(RestoreShares(active = listOf("ACADEMIC")).firstUnknown)
        assertEquals(0, RestoreShares(active = listOf("NOTAWORD")).firstUnknown)
        assertEquals(0, firstUnknownWord(listOf("NOTAWORD")))
    }

    // ---- Restore-enabled predicate ----

    @Test
    fun restoreStaysEnabledForValidOrEmptyShares() {
        assertTrue(RestoreShares().canRestore)
        assertTrue(RestoreShares(active = listOf("academic", "acid")).canRestore)
        assertTrue(RestoreShares(folded = listOf(valid), active = listOf("acne")).canRestore)
    }

    @Test
    fun restoreIsDisabledForAnUnknownWordInTheActiveShare() {
        assertFalse(RestoreShares(active = listOf("academic", bad)).canRestore)
    }

    @Test
    fun restoreIsDisabledForAnUnknownWordInAFoldedShare() {
        assertFalse(RestoreShares(folded = listOf(listOf("academic", bad)), active = listOf("acid")).canRestore)
    }

    @Test
    fun restorePredicateIgnoresTheUncommittedDraft() {
        assertTrue(RestoreShares(active = listOf("academic"), draft = bad).canRestore)
        assertTrue(RestoreShares().typed(bad).canRestore)
        assertTrue(RestoreShares().typed("academic $bad").canRestore)
        // The word being edited is still committed in its cell.
        assertFalse(RestoreShares(active = listOf("academic", bad)).fix(1).canRestore)
        assertTrue(RestoreShares(active = listOf("academic", "acid")).fix(1).canRestore)
    }

    // ---- tap-to-fix / editing ----

    @Test
    fun fixLoadsTheWordIntoTheFieldAndKeepsItsIndex() {
        val s = RestoreShares(active = valid).fix(1)
        assertEquals(1, s.editing)
        assertEquals("acid", s.draft)
        assertEquals(valid, s.active)
        assertEquals(2, s.wordNumber)

        val next = RestoreShares(active = valid).fix(4)
        assertEquals(4, next.editing)
        assertEquals("acrobat", next.draft)
        assertEquals(5, next.wordNumber)
    }

    @Test
    fun wordLabelIsTheNextWordWhenNotEditing() {
        assertEquals(1, RestoreShares().wordNumber)
        assertEquals(4, RestoreShares(active = listOf("academic", "acid", "acne")).wordNumber)
    }

    @Test
    fun fixCommitsTheFieldTextFirstThenLoadsTheTappedWord() {
        val s = RestoreShares(active = listOf("academic", "acid"), draft = "acne")
        val fixed = s.fix(0)
        assertEquals(listOf("academic", "acid", "acne"), fixed.active)
        assertEquals(0, fixed.editing)
        assertEquals("academic", fixed.draft)

        val editing = RestoreShares(active = listOf("academic", "acid", "acne"), editing = 1, draft = "acrobat")
        val fixedOther = editing.fix(0)
        assertEquals(listOf("academic", "acrobat", "acne"), fixedOther.active)
        assertEquals(0, fixedOther.editing)
        assertEquals("academic", fixedOther.draft)
    }

    @Test
    fun spaceCommitsInPlaceAtTheSameIndex() {
        val s = RestoreShares(active = listOf("academic", "acid", "acne"), editing = 1, draft = "acrobat")
        val typed = s.typed("acrobat ")
        assertEquals(listOf("academic", "acrobat", "acne"), typed.active)
        assertNull(typed.editing)
        assertEquals("", typed.draft)
    }

    @Test
    fun enterCommitsInPlaceAtTheSameIndex() {
        val s = RestoreShares(active = listOf("academic", "acid", "acne"), editing = 1, draft = "acrobat")
        val typed = s.typed("acrobat\n")
        assertEquals(listOf("academic", "acrobat", "acne"), typed.active)
        assertNull(typed.editing)
        assertEquals("", typed.draft)
    }

    @Test
    fun typingWithoutASeparatorOnlyChangesTheField() {
        val s = RestoreShares(active = listOf("academic", "acid", "acne")).fix(1).typed("acq")
        assertEquals(1, s.editing)
        assertEquals("acq", s.draft)
        assertEquals(listOf("academic", "acid", "acne"), s.active)
    }

    @Test
    fun aSuggestionCompletesAndCommitsInPlace() {
        val s = RestoreShares(active = listOf("academic", "acid", "acne")).fix(1).typed("acq")
        val completed = completeWord(s.draft, s.draft.length, "acquire")
        val done = s.typed(completed.text)
        assertEquals(listOf("academic", "acquire", "acne"), done.active)
        assertNull(done.editing)
        assertEquals("", done.draft)
    }

    @Test
    fun anEmptyCommitKeepsTheWordAndEndsEditing() {
        val s = RestoreShares(active = listOf("academic", bad, "acne"), editing = 1, draft = bad)
        val cleared = s.typed("")
        assertEquals(1, cleared.editing)
        assertEquals("", cleared.draft)
        assertEquals(listOf("academic", bad, "acne"), cleared.active)

        val committed = cleared.typed(" ")
        assertEquals(listOf("academic", bad, "acne"), committed.active)
        assertNull(committed.editing)
        assertEquals("", committed.draft)

        val enter = cleared.typed("\n")
        assertEquals(listOf("academic", bad, "acne"), enter.active)
        assertNull(enter.editing)
    }

    @Test
    fun aMultiWordPasteReplacesTheCellAndAppendsTheRest() {
        val s = RestoreShares(active = listOf("academic", "acid", "acne"), editing = 1, draft = "acid")
        val pasted = s.typed("acquire again")
        assertEquals(listOf("academic", "acquire", "acne", "again"), pasted.active)
        assertNull(pasted.editing)
        assertEquals("", pasted.draft)

        val withNewline = s.typed("acquire\nagain")
        assertEquals(listOf("academic", "acquire", "acne", "again"), withNewline.active)
    }

    @Test
    fun nextShareWhileEditingCommitsFirstThenFolds() {
        val s = RestoreShares(active = listOf("academic", "acid", "acne"), editing = 1, draft = "acrobat")
        val next = s.next()
        assertEquals(listOf(listOf("academic", "acrobat", "acne")), next.folded)
        assertEquals(emptyList<String>(), next.active)
        assertEquals("", next.draft)
        assertNull(next.editing)

        val empty = RestoreShares(active = listOf("academic", "acid"), editing = 1, draft = "").next()
        assertEquals(listOf(listOf("academic", "acid")), empty.folded)
        assertNull(empty.editing)
    }

    @Test
    fun fixFoldedOpensTheShareActiveAndLoadsItsWord() {
        val share0 = listOf("academic", "acid")
        val share1 = listOf("acne", "acquire", "acrobat")
        val s = RestoreShares(folded = listOf(share0, share1), active = listOf("adapt"))
        val opened = s.fixFolded(1, 1)
        assertEquals(share1, opened.active)
        assertEquals(listOf(share0, listOf("adapt")), opened.folded)
        assertEquals(1, opened.editing)
        assertEquals("acquire", opened.draft)
    }

    @Test
    fun editOpensTheShareWithNoWordLoaded() {
        val s = RestoreShares(folded = listOf(listOf("academic", "acid")), active = listOf("acne"))
        val opened = s.edit(0)
        assertEquals(listOf("academic", "acid"), opened.active)
        assertNull(opened.editing)
        assertEquals("", opened.draft)
    }

    @Test
    fun decodingTextWhileEditingDoesNotDuplicateTheLoadedWord() {
        val base = RestoreShares(folded = listOf(listOf("adapt", "adult")), active = listOf("academic", "acid", "acne"))
        val editing = base.fix(1)
        assertEquals("adapt adult\nacademic acid acne", editing.text)
        assertEquals("adapt adult\nacademic acid acne", editing.typed("acq").text)
        assertEquals("adapt adult\nacademic acid acne", editing.typed("").text)
        // Once committed, the replacement is decoded in place.
        assertEquals("adapt adult\nacademic acquire acne", editing.typed("acquire ").text)
    }

    @Test
    fun suggestionsComeFromTheSlip39Prefix() {
        assertEquals(listOf("liberty", "library", "license", "lift"), slip39Suggestions("li"))
        assertEquals(
            listOf("academic", "acid", "acne", "acquire"),
            slip39Suggestions("AC"),
        )
        assertEquals(emptyList<String>(), slip39Suggestions(""))
        assertEquals(emptyList<String>(), slip39Suggestions("   "))
        assertEquals(emptyList<String>(), slip39Suggestions("xyzzy"))
        assertEquals(listOf("liberty"), slip39Suggestions("liberty", limit = 1))
    }
}
