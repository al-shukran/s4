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

import com.s4.model.SplitParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random

/**
 * Seeded fuzz tests of the SLIP-39 combine path, against the real native code
 * (host dylib, see app/build.gradle.kts). A valid share set recovers its secret
 * from any threshold subset. A damaged share set is rejected with [Slip39Exception]:
 * never another exception type, and never a secret. The secrets and shares come
 * from SecureRandom inside split, so each run differs; the mutations are seeded.
 */
class Slip39CombineFuzzTest {

    private val random = Random(SEED)

    @Test
    fun randomShareSets_recoverTheSecretFromAnyThresholdSubset() {
        repeat(CASES) {
            val secret = randomSecret()
            val (threshold, count) = randomParams()
            val shares = Slip39.split(SplitParams(threshold, count), secret)
            assertArrayEquals(secret, Slip39.combine(shares.shuffled(random).take(threshold), ""))
        }
    }

    @Test
    fun substitutedWord_isAlwaysRejected() {
        repeat(CASES) {
            val used = pickShares(randomSecret())
            val victim = random.nextInt(used.size)
            val words = words(used[victim])
            val at = random.nextInt(words.size)
            words[at] = Slip39Wordlist.words.filter { it != words[at] }.let { it[random.nextInt(it.size)] }
            used[victim] = words.joinToString(" ")
            assertThrows("share $victim word $at", Slip39Exception::class.java) { Slip39.combine(used, "") }
        }
    }

    @Test
    fun transposedAdjacentWords_areAlwaysRejected() {
        repeat(CASES) {
            val used = pickShares(randomSecret())
            val victim = random.nextInt(used.size)
            val words = words(used[victim])
            val at = random.nextInt(words.size - 1)
            if (words[at] == words[at + 1]) return@repeat
            words[at] = words[at + 1].also { words[at + 1] = words[at] }
            used[victim] = words.joinToString(" ")
            assertThrows("share $victim swap $at", Slip39Exception::class.java) { Slip39.combine(used, "") }
        }
    }

    /**
     * A share with a word missing is refused before decoding, by the JNI's input
     * validation (IllegalArgumentException, not Slip39Exception; see slip39_jni.cpp).
     */
    @Test
    fun truncatedShare_isAlwaysRejected() {
        repeat(CASES) {
            val used = pickShares(randomSecret())
            val victim = random.nextInt(used.size)
            used[victim] = words(used[victim]).dropLast(1).joinToString(" ")
            assertThrows("share $victim truncated", IllegalArgumentException::class.java) { Slip39.combine(used, "") }
        }
    }

    @Test
    fun repeatedShare_isRejectedWhenMoreThanOneShareIsNeeded() {
        repeat(CASES) {
            val (threshold, count) = randomParams().let { (t, c) -> maxOf(t, 2) to maxOf(c, 2) }
            val shares = Slip39.split(SplitParams(threshold, count), randomSecret())
            val repeated = List(threshold) { shares[0] }
            assertThrows("threshold $threshold", Slip39Exception::class.java) { Slip39.combine(repeated, "") }
        }
    }

    @Test
    fun randomWordSequences_areRejectedWithSlip39Exception() {
        repeat(CASES) {
            val phrase = List(1 + random.nextInt(40)) { Slip39Wordlist.words[random.nextInt(Slip39Wordlist.SIZE)] }
                .joinToString(" ")
            assertThrows(phrase, Slip39Exception::class.java) { Slip39.combine(listOf(phrase), "") }
        }
    }

    /** Splits a fresh random secret and returns a threshold-sized subset as mutable share strings. */
    private fun pickShares(secret: ByteArray): MutableList<String> {
        val (threshold, count) = randomParams()
        val shares = Slip39.split(SplitParams(threshold, count), secret)
        return shares.shuffled(random).take(threshold).toMutableList()
    }

    private fun words(share: String): MutableList<String> = share.trim().split(WHITESPACE).toMutableList()

    private fun randomParams(): Pair<Int, Int> {
        val count = 1 + random.nextInt(16)
        return (1 + random.nextInt(count)) to count
    }

    /** A 16 to 32 byte secret of even length, as Slip39.split requires. */
    private fun randomSecret(): ByteArray = ByteArray(16 + 2 * random.nextInt(9)).also { random.nextBytes(it) }

    private companion object {
        const val SEED = 20261221L
        const val CASES = 40
        val WHITESPACE = Regex("\\s+")
    }
}
