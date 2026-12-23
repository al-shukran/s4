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

import com.s4.bip39.Bip39
import com.s4.model.SplitParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.Provider
import java.security.SecureRandomSpi
import java.security.Security

/**
 * JVM-side tests of the [Slip39] facade against the real native bc-slip39 code
 * (a host dylib built by the `buildHostSlip39` Gradle task, loaded via the
 * `slip39.native.library` system property — see `app/build.gradle.kts`).
 *
 * Covers: official trezor vectors at the JNI boundary, all BIP-39 word-count
 * round-trips, error paths, and the no-hex-in-shares contract.
 */
class Slip39Test {

    private val vectors: List<TrezorVector> by lazy {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("slip39-vectors.tsv")) {
            "slip39-vectors.tsv resource missing"
        }
        stream.bufferedReader().readLines().map { line ->
            val parts = line.split('\t')
            TrezorVector(
                description = parts[0],
                mnemonics = parts[1].split(" | ").filter { it.isNotEmpty() },
                secretHex = parts[2],
            )
        }
    }

    @Test
    fun officialTrezorVectors_combineToExactSecret() {
        val valid = vectors.filter { it.secretHex.isNotEmpty() }
        // 11 classic and 4 extendable (issue #37) valid vectors.
        assertTrue("expected 15 valid vectors, got ${valid.size}", valid.size == 15)
        assertTrue(valid.count { it.description.contains("xtendable") } == 4)

        for (v in valid) {
            // The official vectors are generated with the SLIP-39 passphrase b"TREZOR".
            val secret = Slip39.combine(v.mnemonics, "TREZOR")
            assertEquals("${v.description}", v.secretHex, secret.toHex())
        }
    }

    @Test
    fun officialTrezorVectors_invalidCasesError() {
        val invalid = vectors.filter { it.secretHex.isEmpty() }
        assertTrue("expected 30 invalid vectors, got ${invalid.size}", invalid.size == 30)

        for (v in invalid) {
            assertThrows("${v.description}", Slip39Exception::class.java) {
                Slip39.combine(v.mnemonics, "TREZOR")
            }
        }
    }

    @Test
    fun roundTrip_anyThresholdSubsetRecoversExactSecret() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret)

        assertEquals(6, shares.size)
        shares.forEach { assertEquals(33, it.split(' ').size) }

        for (subset in listOf(listOf(0, 1, 2), listOf(1, 3, 5), listOf(0, 4, 5))) {
            assertArrayEquals(secret, Slip39.combine(subset.map { shares[it] }))
        }
    }

    @Test
    fun shares_containOnlySlip39Words_noHex() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret)

        for (share in shares) {
            for (word in share.split(' ')) {
                assertTrue("'$word' must be a SLIP-39 word", Slip39Wordlist.isValidWord(word))
                assertTrue("share word '$word' must not look like hex", !word.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' })
            }
        }
    }

    @Test
    fun shares_doNotContainHexCharacters() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret)
        // SLIP-39 words are real English words; none is a bare hex string of length 2+.
        val hexish = Regex("^[0-9a-f]{2,}\$")
        for (share in shares) {
            for (word in share.split(' ')) {
                assertTrue("'$word' must not be hex", !hexish.matches(word))
            }
        }
    }

    @Test
    fun roundTrip_thresholdOne() {
        val secret = ByteArray(16) { (it + 1).toByte() }
        val shares = Slip39.split(SplitParams(1, 4), secret)
        assertEquals(4, shares.size)
        assertArrayEquals(secret, Slip39.combine(listOf(shares[2])))
    }

    @Test
    fun roundTrip_thresholdOne_moreSharesThanThreshold() {
        val secret = ByteArray(32) { (it * 5 + 1).toByte() }
        val shares = Slip39.split(SplitParams(1, 4), secret)
        for (count in 2..4) {
            assertArrayEquals("$count shares", secret, Slip39.combine(shares.take(count)))
        }
    }

    @Test
    fun roundTrip_16of16() {
        val secret = ByteArray(32) { (0xff - it).toByte() }
        val shares = Slip39.split(SplitParams(16, 16), secret)
        assertEquals(16, shares.size)
        assertArrayEquals(secret, Slip39.combine(shares))
    }

    @Test
    fun roundTrip_smallSecret() {
        val secret = ByteArray(16) { (it * 3).toByte() }
        val shares = Slip39.split(SplitParams(2, 5), secret)
        assertEquals(20, shares[0].split(' ').size) // 16-byte secret -> 20-word shares
        assertArrayEquals(secret, Slip39.combine(listOf(shares[0], shares[4])))
    }

    @Test
    fun tooFewShares_fails() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret)

        val ex = assertThrows(Slip39Exception::class.java) {
            Slip39.combine(shares.take(2))
        }
        assertTrue("expected a negative native code, got ${ex.code}", ex.code < 0)
    }

    @Test
    fun corruptedWord_failsWithChecksumError() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret)

        val words = shares[1].split(' ')
        val corrupted = words.dropLast(1) + Slip39Wordlist.words[(Slip39Wordlist.indexOf(words.last())!! + 1) % 1024]
        val badShare = corrupted.joinToString(" ")

        val ex = assertThrows(Slip39Exception::class.java) {
            Slip39.combine(listOf(shares[0], badShare, shares[2]))
        }
        assertEquals(-2, ex.code) // ERROR_INVALID_MNEMONIC_CHECKSUM
    }

    @Test
    fun mismatchedIdentifiers_fails() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val setA = Slip39.split(SplitParams(3, 6), secret)
        val setB = Slip39.split(SplitParams(3, 6), secret)

        val ex = assertThrows(Slip39Exception::class.java) {
            Slip39.combine(listOf(setA[0], setA[1], setB[2]))
        }
        assertTrue("expected a negative native code, got ${ex.code}", ex.code < 0)
    }

    @Test
    fun wrongWord_fails() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret)

        val words = shares[0].split(' ').toMutableList()
        words[0] = Slip39Wordlist.words[(Slip39Wordlist.indexOf(words[0])!! + 1) % 1024]

        assertThrows(Slip39Exception::class.java) {
            Slip39.combine(listOf(words.joinToString(" "), shares[1], shares[2]))
        }
    }

    @Test
    fun describe_namesExponentAndDigestErrors() {
        assertEquals(
            "unsupported iteration exponent: the shares use a key-stretching setting S4 does not support",
            Slip39Exception.describe(-17),
        )
        assertEquals("share digest mismatch: one or more shares are incorrect", Slip39Exception.describe(-104))
    }

    @Test
    fun split_rejectsOddSecretLength() {
        assertThrows(IllegalArgumentException::class.java) {
            Slip39.split(SplitParams(3, 5), ByteArray(17))
        }
    }

    @Test
    fun split_rejectsSecretTooShort() {
        assertThrows(IllegalArgumentException::class.java) {
            Slip39.split(SplitParams(3, 5), ByteArray(15))
        }
    }

    @Test
    fun split_rejectsSecretTooLong() {
        assertThrows(IllegalArgumentException::class.java) {
            Slip39.split(SplitParams(3, 5), ByteArray(33))
        }
    }

    @Test
    fun combine_rejectsEmptyList() {
        assertThrows(IllegalArgumentException::class.java) {
            Slip39.combine(emptyList())
        }
    }

    @Test
    fun combine_rejectsBlankShare() {
        assertThrows(IllegalArgumentException::class.java) {
            Slip39.combine(listOf("   "))
        }
    }

    @Test
    fun combine_rejectsUnknownWord() {
        assertThrows(IllegalArgumentException::class.java) {
            Slip39.combine(listOf("notaword ${Slip39Wordlist.words.joinToString(" ")}"))
        }
    }

    // #76: words copied to metal are often in capitals.
    @Test
    fun combine_acceptsSharesInAnyLetterCase() {
        val forms = mapOf<String, (String) -> String>(
            "upper case" to { it.uppercase() },
            "capitalized" to { share -> share.split(' ').joinToString(" ") { it.capitalized() } },
            "last letter upper case" to { share -> share.split(' ').joinToString(" ") { it.dropLast(1) + it.last().uppercaseChar() } },
            "upper case, uneven spacing" to { share -> share.uppercase().split(' ').joinToString(" \t\n", "  ", " ") },
        )
        for (size in listOf(16, 20, 24, 28, 32)) {
            val secret = ByteArray(size) { (it * 7 + 3).toByte() }
            val shares = Slip39.split(SplitParams(3, 6), secret)
            for ((name, form) in forms) {
                assertArrayEquals("$size bytes, $name", secret, Slip39.combine(shares.take(3).map(form)))
            }
            assertArrayEquals("$size bytes, one share in capitals", secret, Slip39.combine(listOf(shares[0], shares[1].uppercase(), shares[2])))
        }
    }

    @Test
    fun combine_givesTheSameErrorInAnyLetterCase() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val set = Slip39.split(SplitParams(3, 6), secret)
        val otherSet = Slip39.split(SplitParams(3, 6), secret)
        val words = set[1].split(' ')
        val wrongWord = Slip39Wordlist.words[(Slip39Wordlist.indexOf(words.last())!! + 1) % 1024]
        val bad = mapOf(
            "too few shares" to listOf(set[0], set[1]),
            "the same share twice" to listOf(set[0], set[1], set[1]),
            "a wrong word" to listOf(set[0], (words.dropLast(1) + wrongWord).joinToString(" "), set[2]),
            "a share of another set" to listOf(set[0], otherSet[1], set[2]),
        )
        for ((name, shares) in bad) {
            val lower = assertThrows(name, Slip39Exception::class.java) { Slip39.combine(shares) }
            // Only the second share is in capitals, so the pair of equal shares differs in case.
            val mixed = assertThrows(name, Slip39Exception::class.java) {
                Slip39.combine(shares.mapIndexed { i, share -> if (i == 1) share.uppercase() else share })
            }
            assertEquals(name, lower.code, mixed.code)
        }
    }

    // The passphrase is case sensitive: only the share words are put in lower case.
    @Test
    fun combine_keepsTheCaseOfThePassphrase() {
        for (v in vectors.filter { it.secretHex.isNotEmpty() }) {
            val shares = v.mnemonics.map { it.uppercase() }
            assertEquals(v.description, v.secretHex, Slip39.combine(shares, "TREZOR").toHex())
            assertNotEquals(v.description, v.secretHex, Slip39.combine(shares, "trezor").toHex())
        }
    }

    @Test
    fun restoreFromCapitals_keepsTheCaseOfTheBip39Passphrase() {
        val entropy = ByteArray(32) { (it * 7 + 3).toByte() }
        val splitFp = Bip39.fingerprint(Bip39.deriveSeed(Bip39.entropyToMnemonic(entropy), "Correct Horse"))
        val shares = Slip39.split(SplitParams(3, 6), entropy).take(3).map { it.uppercase() }
        val words = Bip39.entropyToMnemonic(Slip39.combine(shares))
        assertEquals(splitFp, Bip39.fingerprint(Bip39.deriveSeed(words, "Correct Horse")))
        assertNotEquals(splitFp, Bip39.fingerprint(Bip39.deriveSeed(words, "correct horse")))
        assertNotEquals(splitFp, Bip39.fingerprint(Bip39.deriveSeed(words, "CORRECT HORSE")))
    }

    @Test
    fun roundTrip_bip39Words_throughSlip39_allWordCounts() {
        val wordCounts = listOf(12, 15, 18, 21, 24)
        val entropies = listOf(16, 20, 24, 28, 32)
        // SLIP-39 share word count = 7 metadata words + ceil(secretBits / 10).
        val expectedShareWords = listOf(20, 23, 27, 30, 33)
        for ((wordCount, entropySize, shareWords) in wordCounts.zip(entropies).zip(expectedShareWords)
                .map { (a, b) -> Triple(a.first, a.second, b) }) {
            // Deterministic entropy so the recovered words must match exactly.
            val entropy = ByteArray(entropySize) { (it * 7 + 3).toByte() }
            val words = Bip39.entropyToMnemonic(entropy)
            assertEquals(wordCount, words.size)

            val shares = Slip39.split(SplitParams(3, 6), entropy)
            assertEquals(shareWords, shares[0].split(' ').size)

            for (subset in listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(0, 3, 5))) {
                val recovered = Slip39.combine(subset.map { shares[it] })
                val recoveredWords = Bip39.entropyToMnemonic(recovered)
                assertEquals("$wordCount words", words, recoveredWords)
            }
        }
    }

    @Test
    fun roundTrip_bip39Words_anyThreshold() {
        val entropy = ByteArray(32) { (it * 7 + 3).toByte() }
        val words = Bip39.entropyToMnemonic(entropy)
        val shares = Slip39.split(SplitParams(2, 5), entropy)
        val recovered = Bip39.entropyToMnemonic(Slip39.combine(listOf(shares[1], shares[4])))
        assertEquals(words, recovered)
    }

    @Test
    fun fingerprint_stableAcrossSplitAndRestore() {
        val entropy = ByteArray(32) { (it * 7 + 3).toByte() }
        val words = Bip39.entropyToMnemonic(entropy)
        val passphrase = "hunter2 but not sharded"

        val splitFp = Bip39.fingerprint(Bip39.deriveSeed(words, passphrase))

        // Simulate a restore: shares recover the words; user re-enters the passphrase.
        val shares = Slip39.split(SplitParams(3, 6), entropy)
        val recoveredWords = Bip39.entropyToMnemonic(Slip39.combine(shares.take(3)))
        val restoreFp = Bip39.fingerprint(Bip39.deriveSeed(recoveredWords, passphrase))

        assertEquals(splitFp, restoreFp)
    }

    @Test
    fun fingerprint_noPassphraseWalletRecoversWithoutPassphrase() {
        val entropy = ByteArray(32) { (it * 7 + 3).toByte() }
        val words = Bip39.entropyToMnemonic(entropy)
        val shares = Slip39.split(SplitParams(3, 6), entropy)
        val recoveredWords = Bip39.entropyToMnemonic(Slip39.combine(shares.take(3)))

        // No passphrase was set: words alone are the whole wallet, fingerprint matches.
        assertEquals(
            Bip39.fingerprint(Bip39.deriveSeed(words, "")),
            Bip39.fingerprint(Bip39.deriveSeed(recoveredWords, "")),
        )
    }

    private data class TrezorVector(
        val description: String,
        val mnemonics: List<String>,
        val secretHex: String,
    )

    @Test
    fun split_failsWithNoSharesWhenSecureRandomFails() {
        @Suppress("DEPRECATION")
        val provider = object : Provider(FAILING_PROVIDER, 1.0, "SecureRandom that always fails") {
            init {
                put("SecureRandom.Failing", FailingRandomSpi::class.java.name)
            }
        }
        Security.insertProviderAt(provider, 1)
        try {
            assertThrows(IllegalStateException::class.java) {
                Slip39.split(SplitParams(2, 3), ByteArray(16) { it.toByte() })
            }
        } finally {
            Security.removeProvider(FAILING_PROVIDER)
        }
        // The normal source works again once the failing provider is gone.
        assertEquals(3, Slip39.split(SplitParams(2, 3), ByteArray(16) { it.toByte() }).size)
    }

    class FailingRandomSpi : SecureRandomSpi() {
        override fun engineSetSeed(seed: ByteArray) = Unit
        override fun engineNextBytes(bytes: ByteArray): Unit = throw IllegalStateException("no entropy")
        override fun engineGenerateSeed(numBytes: Int): ByteArray = throw IllegalStateException("no entropy")
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.capitalized(): String = replaceFirstChar { it.uppercaseChar() }

    private companion object {
        const val FAILING_PROVIDER = "S4FailingRandom"
    }
}
