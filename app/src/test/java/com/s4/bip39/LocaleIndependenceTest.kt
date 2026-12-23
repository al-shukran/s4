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

package com.s4.bip39

import com.s4.crypto.Slip39
import com.s4.crypto.Slip39Wordlist
import com.s4.data.session.SessionCodeGenerator
import com.s4.model.SplitParams
import com.s4.ui.SeedEntry
import com.s4.ui.currentTypedWord
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * #23: word and code normalization must not depend on the device locale. In
 * Turkish, a locale-aware lowercase turns "I" into dotless "ı" and uppercase
 * turns "i" into dotted "İ", so "INDEX" would not be a BIP-39 word.
 */
class LocaleIndependenceTest {

    private lateinit var saved: Locale

    @Before
    fun turkish() {
        saved = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
    }

    @After
    fun restore() = Locale.setDefault(saved)

    @Test
    fun bip39WordsWithCapitalIAreValidInTurkish() {
        assertTrue(Bip39.isValidWord("INDEX"))
        assertTrue(Bip39.isValidWord("Island"))
        val upper = "LEGAL WINNER THANK YEAR WAVE SAUSAGE WORTH USEFUL LEGAL WINNER THANK YELLOW".split(" ")
        assertArrayEquals(Bip39.mnemonicToEntropy(upper.map { it.lowercase(Locale.ROOT) }), Bip39.mnemonicToEntropy(upper))
    }

    @Test
    fun seedDerivationIgnoresTheLocale() {
        // Upper case words that contain I: a locale-aware lowercase changes them under tr-TR.
        val words = "LEGAL WINNER THANK YEAR WAVE SAUSAGE WORTH USEFUL LEGAL WINNER THANK YELLOW".split(" ")
        val turkish = Bip39.deriveSeed(words, "")
        Locale.setDefault(Locale.ROOT)
        assertArrayEquals(Bip39.deriveSeed(words, ""), turkish)
    }

    @Test
    fun seedEntryLowercasesWordsIgnoringTheLocale() {
        val typed = "LEGAL WINNER THANK YEAR WAVE SAUSAGE WORTH USEFUL LEGAL WINNER THANK YELLOW"
        assertEquals(
            listOf("legal", "winner", "thank", "year", "wave", "sausage", "worth", "useful", "legal", "winner", "thank", "yellow"),
            SeedEntry().commit(typed).words,
        )
    }

    @Test
    fun slip39WordsWithCapitalIAreValidInTurkish() {
        val word = Slip39Wordlist.words.first { 'i' in it }
        assertTrue(Slip39Wordlist.isValidWord(word.uppercase(Locale.ROOT)))
        assertEquals(Slip39Wordlist.indexOf(word), Slip39Wordlist.indexOf(word.uppercase(Locale.ROOT)))
    }

    @Test
    fun sharesInCapitalsRestoreInTurkish() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val shares = Slip39.split(SplitParams(3, 6), secret).take(3).map { it.uppercase(Locale.ROOT) }
        assertTrue(shares.any { 'I' in it })
        assertArrayEquals(secret, Slip39.combine(shares))
    }

    @Test
    fun wordSuggestionsWithCapitalIWorkInTurkish() {
        assertEquals("idea", currentTypedWord("academic IDEA"))
    }

    @Test
    fun sessionCodesWithLowercaseIAreNormalizedInTurkish() {
        assertEquals("ABCI", SessionCodeGenerator.normalize(" abci "))
    }
}
