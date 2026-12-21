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

import com.s4.crypto.Slip39Wordlist
import org.junit.Assert.assertEquals
import org.junit.Ignore
import org.junit.Test
import java.util.Random

/**
 * Seeded property tests of the Restore word entry. Whatever the pasted text's
 * spacing, line endings and blank lines, each non-empty line is one share with its
 * words in order, and the decoder input [RestoreShares.text] keeps every word.
 */
class RestoreSharesPropertyTest {

    private val random = Random(SEED)

    @Test
    fun pastedText_foldsOneShareForEachNonEmptyLine() {
        repeat(CASES) {
            val (text, expected) = pastedText()
            val state = RestoreShares().typed(text).next()
            assertEquals("'$text'", expected, state.folded)
            assertEquals(emptyList<String>(), state.active)
            assertEquals("", state.draft)
        }
    }

    @Test
    fun decoderInput_keepsEveryWordAndRoundTrips() {
        repeat(CASES) {
            val (text, expected) = pastedText()
            val decoderInput = RestoreShares().typed(text).next().text
            assertEquals(expected.joinToString("\n") { it.joinToString(" ") }, decoderInput)
            assertEquals(expected, RestoreShares().typed(decoderInput + "\n").next().folded)
        }
    }

    /** Reproduces S4 #62: a non-breaking space between two words stays inside one token. */
    @Ignore("S4 #62: tokens split on ASCII whitespace only")
    @Test
    fun nonBreakingSpace_separatesWords() {
        val nbsp = Char(160)
        assertEquals(listOf("abandon", "amount"), RestoreShares().typed("abandon" + nbsp + "amount ").active)
    }

    /** Pasted text with random spacing and line endings, and the shares it must fold to. */
    private fun pastedText(): Pair<String, List<List<String>>> {
        val lines = List(1 + random.nextInt(8)) {
            if (random.nextInt(5) == 0) emptyList() else List(1 + random.nextInt(33)) { word() }
        }
        val text = buildString {
            lines.forEachIndexed { i, words ->
                append(pick(LEADING))
                words.forEachIndexed { j, w ->
                    if (j > 0) append(pick(SEPARATORS))
                    append(w)
                }
                append(pick(TRAILING))
                if (i < lines.lastIndex) append(if (random.nextBoolean()) "\n" else "\r\n")
            }
        }
        return text to lines.filter { it.isNotEmpty() }
    }

    private fun word(): String = Slip39Wordlist.words[random.nextInt(Slip39Wordlist.SIZE)]

    private fun pick(options: List<String>): String = options[random.nextInt(options.size)]

    private companion object {
        const val SEED = 20261221L
        const val CASES = 500
        val LEADING = listOf("", " ", "\t")
        val TRAILING = listOf("", " ", "\t ")
        val SEPARATORS = listOf(" ", "  ", "\t", " \t ")
    }
}
