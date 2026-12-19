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

import com.s4.crypto.Slip39Wordlist
import com.s4.data.session.SessionCodeGenerator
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
        val words = "ABANDON ABANDON ABANDON ABANDON ABANDON ABANDON ABANDON ABANDON ABANDON ABANDON ABANDON ABOUT".split(" ")
        val turkish = Bip39.deriveSeed(words, "")
        Locale.setDefault(Locale.ROOT)
        assertArrayEquals(Bip39.deriveSeed(words, ""), turkish)
    }

    @Test
    fun slip39WordsWithCapitalIAreValidInTurkish() {
        val word = Slip39Wordlist.words.first { 'i' in it }
        assertTrue(Slip39Wordlist.isValidWord(word.uppercase(Locale.ROOT)))
        assertEquals(Slip39Wordlist.indexOf(word), Slip39Wordlist.indexOf(word.uppercase(Locale.ROOT)))
    }

    @Test
    fun sessionCodesWithLowercaseIAreNormalizedInTurkish() {
        assertEquals("ABCI", SessionCodeGenerator.normalize(" abci "))
    }
}
