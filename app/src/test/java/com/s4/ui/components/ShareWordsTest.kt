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

package com.s4.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareWordsTest {

    @Test
    fun identifierWordsAreTheCommonStartOfTheSet() {
        assertEquals(3, identifierWordCount(listOf("a b c d e", "a b c x y", "a b c d z")))
        assertEquals(0, identifierWordCount(listOf("a b c", "z b c")))
    }

    @Test
    fun aSingleShareHasNoneAndAWholeShareIsNeverMarked() {
        assertEquals(0, identifierWordCount(listOf("a b c")))
        assertEquals(0, identifierWordCount(emptyList()))
        assertEquals(2, identifierWordCount(listOf("a b c", "a b c")))
    }

    @Test
    fun columnsDropBeforeAWordWouldBreak() {
        assertEquals(3, wordColumns(340.dp, 100.dp, 8.dp))
        assertEquals(2, wordColumns(300.dp, 100.dp, 8.dp))
        assertEquals(1, wordColumns(200.dp, 100.dp, 8.dp))
    }
}
