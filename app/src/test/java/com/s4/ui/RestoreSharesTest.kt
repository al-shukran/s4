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
import org.junit.Test

class RestoreSharesTest {

    @Test
    fun spaceCommitsWord_andFieldClears() {
        val s = RestoreShares().typed("abandon ").typed("amount ")
        assertEquals(listOf("abandon", "amount"), s.active)
        assertEquals("", s.draft)
    }

    @Test
    fun wordInProgressStaysInField() {
        val s = RestoreShares().typed("abandon am")
        assertEquals(listOf("abandon"), s.active)
        assertEquals("am", s.draft)
        assertEquals("abandon am", s.text)
    }

    @Test
    fun lineBreakEndsShare() {
        val s = RestoreShares().typed("w1 w2\n")
        assertEquals(listOf(listOf("w1", "w2")), s.folded)
        assertEquals(emptyList<String>(), s.active)
        assertEquals("", s.draft)
    }

    @Test
    fun pastedSharesFoldAllButTheLastWord() {
        val s = RestoreShares().typed("w1 w2\nw3 w4\nw5")
        assertEquals(listOf(listOf("w1", "w2"), listOf("w3", "w4")), s.folded)
        assertEquals(emptyList<String>(), s.active)
        assertEquals("w5", s.draft)
    }

    @Test
    fun textHasOneShareAndOneLinePerShare() {
        val s = RestoreShares().typed("w1 w2\nw3 w4\nw5 w6")
        assertEquals("w1 w2\nw3 w4\nw5 w6", s.text)
    }

    @Test
    fun nextSharesActiveWords() {
        val s = RestoreShares().typed("w1 w2 ").next()
        assertEquals(listOf(listOf("w1", "w2")), s.folded)
        assertEquals(emptyList<String>(), s.active)
    }

    @Test
    fun nextWithNothingTypedChangesNothing() {
        val s = RestoreShares().typed("w1\n")
        assertEquals(s, s.next())
    }

    @Test
    fun editLoadsFoldedShareBackAndFoldsTheTypedOne() {
        val s = RestoreShares(folded = listOf(listOf("a", "b"), listOf("c", "d")), active = listOf("e"))
            .edit(0)
        assertEquals(listOf(listOf("c", "d"), listOf("e")), s.folded)
        assertEquals(listOf("a", "b"), s.active)
    }

    @Test
    fun removeDropsOneFoldedShare() {
        val s = RestoreShares(folded = listOf(listOf("a"), listOf("b"), listOf("c"))).remove(1)
        assertEquals(listOf(listOf("a"), listOf("c")), s.folded)
    }
}
