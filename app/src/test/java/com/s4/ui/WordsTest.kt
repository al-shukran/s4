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

class WordsTest {

    /** S4 #62: every character that ends a word in the entry fields also splits words. */
    @Test
    fun splitsAtEveryWhitespaceCharacterAndNothingElse() {
        for (code in 0..0xFFFF) {
            val c = code.toChar()
            val expected = if (c.isWhitespace()) listOf("abandon", "amount") else listOf("abandon" + c + "amount")
            assertEquals("U+%04X".format(code), expected, splitWords("abandon" + c + "amount"))
        }
    }

    @Test
    fun dropsLeadingTrailingAndRepeatedGaps() {
        val text = Char(0x3000) + " abandon" + Char(160) + Char(0x2003) + "\tamount\r\n" + Char(0x2028)
        assertEquals(listOf("abandon", "amount"), splitWords(text))
        assertEquals(emptyList<String>(), splitWords(" " + Char(160) + "\n"))
    }
}
