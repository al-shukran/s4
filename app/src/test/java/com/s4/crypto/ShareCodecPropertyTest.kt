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

package com.s4.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Seeded property tests of the share text codec and the SLIP-39 word lookup.
 * Inputs are random with a fixed seed, so a failure reproduces; each property is
 * checked against an independent oracle.
 */
class ShareCodecPropertyTest {

    private val random = Random(SEED)

    @Test
    fun hex_roundTripsRandomBytes_plainAndReadable() {
        repeat(ITERATIONS) {
            val bytes = randomBytes(random.nextInt(MAX_BYTES + 1))
            assertArrayEquals(bytes, ShareCodec.fromHex(ShareCodec.toHex(bytes)))
            assertArrayEquals(bytes, ShareCodec.fromHex(ShareCodec.toReadableHex(bytes)))
        }
    }

    @Test
    fun fromHex_acceptsExactlyEvenLengthHexIgnoringWhitespace() {
        repeat(ITERATIONS) {
            val text = randomText(random.nextInt(24), "0123456789abcdefABCDEFgG:x \n\t")
            val digits = text.filterNot { it.isWhitespace() }
            val wellFormed = digits.length % 2 == 0 && digits.all { it in HEX_DIGITS }
            if (wellFormed) {
                assertEquals(digits.lowercase(), ShareCodec.toHex(ShareCodec.fromHex(text)))
            } else {
                assertThrows(IllegalArgumentException::class.java) { ShareCodec.fromHex(text) }
            }
        }
    }

    @Test
    fun decode_onlyRejectsMalformedLinesWithIllegalArgument() {
        repeat(ITERATIONS) {
            val line = randomText(random.nextInt(20), "0123456789:-+ \tabcdefABé")
            try {
                val (index, bytes) = ShareCodec.decode(line)
                assertTrue("index $index in '$line'", index >= 1)
                assertTrue("empty share from '$line'", bytes.isNotEmpty())
            } catch (expected: IllegalArgumentException) {
                // A malformed line is rejected with the documented exception type.
            }
        }
    }

    @Test
    fun encodeThenDecode_roundTripsRandomIndexAndShare() {
        repeat(ITERATIONS) {
            val index = 1 + random.nextInt(Int.MAX_VALUE - 1)
            val share = randomBytes(1 + random.nextInt(MAX_BYTES))
            val (decodedIndex, decodedShare) = ShareCodec.decode(ShareCodec.encode(index, share))
            assertEquals(index, decodedIndex)
            assertArrayEquals(share, decodedShare)
        }
    }

    @Test
    fun wordLookup_findsEveryWordWhateverItsCaseAndPadding() {
        Slip39Wordlist.words.forEachIndexed { index, word ->
            for (form in listOf(word, word.uppercase(), " $word\t", " ${word.uppercase()} ")) {
                assertEquals("'$form'", index, Slip39Wordlist.indexOf(form))
                assertTrue("'$form'", Slip39Wordlist.isValidWord(form))
            }
        }
    }

    @Test
    fun wordLookup_agreesWithListForRandomAndNearMissText() {
        repeat(ITERATIONS) {
            val candidate = when (random.nextInt(2)) {
                0 -> randomText(random.nextInt(10), "abcdefghijklmnopqrstuvwxyz -\t")
                else -> {
                    val word = Slip39Wordlist.words[random.nextInt(Slip39Wordlist.SIZE)]
                    if (random.nextBoolean()) word.dropLast(1) else word + ('a' + random.nextInt(26))
                }
            }
            val listed = candidate.trim().lowercase() in Slip39Wordlist.words
            assertEquals("'$candidate'", listed, Slip39Wordlist.isValidWord(candidate))
            assertEquals(
                "'$candidate'",
                if (listed) Slip39Wordlist.words.indexOf(candidate.trim().lowercase()) else null,
                Slip39Wordlist.indexOf(candidate),
            )
        }
    }

    private fun randomBytes(length: Int): ByteArray = ByteArray(length).also { random.nextBytes(it) }

    private fun randomText(length: Int, alphabet: String): String = buildString {
        repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
    }

    private companion object {
        const val SEED = 20261221L
        const val ITERATIONS = 2000
        const val MAX_BYTES = 64
        const val HEX_DIGITS = "0123456789abcdefABCDEF"
    }
}
