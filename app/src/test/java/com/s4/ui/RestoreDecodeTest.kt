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

import com.s4.crypto.Slip39
import com.s4.crypto.Slip39Exception
import com.s4.crypto.Slip39Wordlist
import com.s4.model.SplitParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * S4 #106: Restore decodes shares by card boundaries instead of re-chunking
 * the words by legal share length. Runs on the JVM against the real native
 * SLIP-39 code, with no Compose.
 */
class RestoreDecodeTest {

    private val secret16 = ByteArray(16) { (it * 7 + 3).toByte() }
    private val secret24 = ByteArray(24) { (it * 5 + 1).toByte() }

    @Test
    fun firstCardMissingWord_keepsSecondCardAndReportsWordCount() {
        // Three 27-word cards (24-byte secret); 80 words in total, which the
        // old re-chunking split into four 20-word shares.
        val cards = Slip39.split(SplitParams(3, 3), secret24).map { it.split(' ') }
        val incomplete = cards[0].dropLast(1)
        val input = listOf(incomplete, cards[1], cards[2]).joinToString("\n") { it.joinToString(" ") }

        val error = assertThrows(IllegalArgumentException::class.java) { combineShares(input) }
        assertFalse("must not be a decoder checksum error", error is Slip39Exception)
        assertEquals(
            "SLIP-39 shares are 20, 23, 27, 30, or 33 words each — you typed 80 words",
            error.message,
        )

        val mnemonics = parseShares(input)
        assertEquals(listOf(26, 27, 27), mnemonics.map { it.split(' ').size })
        assertEquals("the second card stays its own share", cards[1].joinToString(" "), mnemonics[1])
    }

    @Test
    fun five20WordCards_firstMissingWord_isNotARechunkedChecksumError() {
        // Five 20-word cards with one word missing from the first: 99 words,
        // which the old re-chunking split into three 33-word shares.
        val cards = Slip39.split(SplitParams(3, 5), secret16).map { it.split(' ') }
        val incomplete = cards[0].dropLast(1)
        val input = (listOf(incomplete) + cards.drop(1)).joinToString("\n") { it.joinToString(" ") }

        val error = assertThrows(IllegalArgumentException::class.java) { combineShares(input) }
        assertFalse("must not be a decoder checksum error", error is Slip39Exception)
        assertEquals(
            "SLIP-39 shares are 20, 23, 27, 30, or 33 words each — you typed 99 words",
            error.message,
        )

        val mnemonics = parseShares(input)
        assertEquals(5, mnemonics.size)
        assertEquals("the five cards stay separate shares", cards.drop(1).map { it.joinToString(" ") }, mnemonics.drop(1))
    }

    @Test
    fun incompleteCardRemoved_remainingCardsRestoreTheSeed() {
        val shares = Slip39.split(SplitParams(3, 5), secret16)
        val cards = shares.map { it.split(' ') }
        val input = cards.drop(1).joinToString("\n") { it.joinToString(" ") }

        assertArrayEquals(secret16, combineShares(input))
        assertArrayEquals(secret16, combineShares(shares.take(3).joinToString("\n")))
    }

    @Test
    fun shortInput_keepsInlineWordCountError() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            combineShares("academic acid acne")
        }
        assertEquals(
            "SLIP-39 shares are 20, 23, 27, 30, or 33 words each — you typed 3 words",
            error.message,
        )
    }

    @Test
    fun validCards_singleMultipleAndAnyCase_restoreTheSeed() {
        val shares = Slip39.split(SplitParams(2, 3), secret16)
        assertArrayEquals(secret16, combineShares(shares.take(2).joinToString("\n")))
        assertArrayEquals(secret16, combineShares(shares.take(2).joinToString("\n") { it.uppercase() }))

        val single = Slip39.split(SplitParams(1, 3), secret16)
        assertArrayEquals(secret16, combineShares(single[1]))
    }

    @Test
    fun legalCards_keepDecoderErrors() {
        val shares = Slip39.split(SplitParams(3, 3), secret24)
        val cards = shares.map { it.split(' ') }

        val unknown = listOf(listOf("notaword") + cards[0].drop(1), cards[1])
            .joinToString("\n") { it.joinToString(" ") }
        val unknownError = assertThrows(IllegalArgumentException::class.java) { combineShares(unknown) }
        assertFalse(unknownError is Slip39Exception)
        assertEquals("share contains an unknown word", unknownError.message)

        val lastWord = cards[2].last()
        val wrongWord = Slip39Wordlist.words[(Slip39Wordlist.indexOf(lastWord)!! + 1) % 1024]
        val corrupted = listOf(cards[0], cards[1], cards[2].dropLast(1) + wrongWord)
            .joinToString("\n") { it.joinToString(" ") }
        val checksum = assertThrows(Slip39Exception::class.java) { combineShares(corrupted) }
        assertEquals(-2, checksum.code)

        val other = Slip39.split(SplitParams(3, 3), secret24)
        val mismatch = assertThrows(Slip39Exception::class.java) {
            combineShares(listOf(shares[0], shares[1], other[2]).joinToString("\n"))
        }
        assertEquals(-9, mismatch.code)

        val tooFew = assertThrows(Slip39Exception::class.java) {
            combineShares(shares.take(2).joinToString("\n"))
        }
        assertEquals(-12, tooFew.code)
    }
}
