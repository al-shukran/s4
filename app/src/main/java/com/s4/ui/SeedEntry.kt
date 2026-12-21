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

import com.s4.bip39.Bip39

/**
 * The Split seed phrase as it is typed one word at a time: the committed
 * words of the numbered grid, and which of them is loaded back into the Word
 * field to be fixed. The field's own text is kept by the screen. Split
 * receives [phrase], the same space-joined words the old free-text field gave.
 */
internal data class SeedEntry(val words: List<String> = emptyList(), val editing: Int? = null) {

    val phrase: String get() = words.joinToString(" ")

    /** The Word field is shown until the longest phrase, and while a word is being fixed. */
    val showsField: Boolean get() = editing != null || words.size < MAX_WORDS

    /** Index of the first word that is not in the BIP-39 wordlist, or null. */
    val firstUnknown: Int? get() = words.indexOfFirst { !Bip39.isValidWord(it) }.takeIf { it >= 0 }

    /**
     * New Word field text. Text with no space stays in the field. Space, a
     * line break or a paste commits every word in it: a word being fixed is
     * put back in place, other words go to the end of the grid.
     * Returns the new entry and the field's new text.
     */
    fun onFieldText(text: String): Pair<SeedEntry, String> =
        if (text.none { it.isWhitespace() }) this to text else commit(text) to ""

    /**
     * Commits [text] (the IME action, a chip, or a space). While a word is
     * being fixed, an empty [text] removes that word.
     */
    fun commit(text: String): SeedEntry {
        val typed = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }.map { it.lowercase() }
        val k = editing ?: return if (typed.isEmpty()) this else copy(words = words + typed)
        return copy(words = words.take(k) + typed + words.drop(k + 1), editing = null)
    }

    /** Backspace in an empty Word field: the last word goes back into the field. */
    fun pullBack(): Pair<SeedEntry, String>? =
        if (editing != null || words.isEmpty()) null else copy(words = words.dropLast(1)) to words.last()

    /**
     * Fix word [index] (the action or a cell tap): what the field holds is
     * committed first, then that word is loaded into the field.
     */
    fun fix(index: Int, fieldText: String): Pair<SeedEntry, String> {
        val base = if (fieldText.isBlank()) copy(editing = null) else commit(fieldText)
        return if (index in base.words.indices) base.copy(editing = index) to base.words[index] else base to ""
    }

    companion object {
        val MAX_WORDS = Bip39.VALID_WORD_COUNTS.max()
        private val WHITESPACE = Regex("\\s+")
    }
}

/** What the help line under the seed phrase card says. */
internal sealed interface SeedHelp {
    data object Start : SeedHelp
    data object Lengths : SeedHelp
    data class NotLength(val count: Int) : SeedHelp
    data class LengthOk(val count: Int) : SeedHelp
    data object Checksum : SeedHelp
    data class Unknown(val number: Int, val word: String) : SeedHelp
    data class Editing(val number: Int) : SeedHelp
}

internal fun seedHelp(entry: SeedEntry): SeedHelp {
    val n = entry.words.size
    val unknown = entry.firstUnknown
    return when {
        entry.editing != null -> SeedHelp.Editing(entry.editing + 1)
        unknown != null -> SeedHelp.Unknown(unknown + 1, entry.words[unknown])
        n == 0 -> SeedHelp.Start
        n in Bip39.VALID_WORD_COUNTS ->
            if (runCatching { Bip39.mnemonicToEntropy(entry.words) }.isSuccess) SeedHelp.LengthOk(n) else SeedHelp.Checksum
        n > Bip39.VALID_WORD_COUNTS.min() -> SeedHelp.NotLength(n)
        else -> SeedHelp.Lengths
    }
}
