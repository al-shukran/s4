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

/**
 * The shares on the Restore screen: the folded shares, the share being typed
 * (its words so far), and the word in progress in the Word field. A line
 * break ends a share; a space ends a word. Restore reads every word through
 * [text], one share per line, as the decoder always has.
 *
 * [editing] is the index of a committed word of the active share loaded back
 * into the Word field; the cell keeps its place in the grid until the field is
 * committed.
 */
internal data class RestoreShares(
    val folded: List<List<String>> = emptyList(),
    val active: List<String> = emptyList(),
    val draft: String = "",
    val editing: Int? = null,
) {
    /** Share text for the decoder: every folded share, then the share being typed. */
    val text: String get() = (folded + listOf(active + draftWords))
        .filter { it.isNotEmpty() }
        .joinToString("\n") { it.joinToString(" ") }

    /** A word being edited is still committed in its cell, so the field text is not decoded twice. */
    private val draftWords: List<String> get() = if (editing == null) splitWords(draft) else emptyList()

    /** Index of the first active word outside the SLIP-39 wordlist, or null. */
    val firstUnknown: Int? get() = firstUnknownWord(active)

    /** Index of the first word of folded share [index] outside the SLIP-39 wordlist, or null. */
    fun firstUnknownInFolded(index: Int): Int? = folded.getOrNull(index)?.let(::firstUnknownWord)

    /** Whether every committed word, folded shares included, is in the SLIP-39 wordlist. */
    val canRestore: Boolean get() = (folded.flatten() + active).all(Slip39Wordlist::isValidWord)

    /** The number in the Word field label: the edited word, else the next word. */
    val wordNumber: Int get() = (editing ?: active.size) + 1

    /**
     * New Word field text. A line break ends a share, a space or the end of a
     * pasted text ends a word. The text after the last break or space stays in
     * the Word field until it ends. While a word is being edited, a space or a
     * line break commits the field text into that word's place; a paste of
     * several words puts the first in that place and the rest at the end.
     */
    fun typed(text: String): RestoreShares {
        val k = editing
        if (k != null) {
            if (!hasWordGap(text)) return copy(draft = text)
            return commitEditAt(k, text)
        }
        val lines = text.split('\n')
        var pending = active
        var shares = folded
        for (line in lines.dropLast(1)) {
            val words = pending + splitWords(line)
            if (words.isNotEmpty()) shares = shares + listOf(words)
            pending = emptyList()
        }
        val last = lines.last()
        val done = last.isEmpty() || last.last().isWhitespace()
        val words = splitWords(last)
        return copy(
            folded = shares,
            active = pending + if (done) words else words.dropLast(1),
            draft = if (done) "" else words.lastOrNull().orEmpty(),
        )
    }

    /** Ends the share being typed, if it has any words; a word being edited is committed first. */
    fun next(): RestoreShares {
        val k = editing
        val base = if (k != null) commitEditAt(k, draft) else this
        val words = base.active + splitWords(base.draft)
        return if (words.isEmpty()) base else base.copy(
            folded = base.folded + listOf(words),
            active = emptyList(),
            draft = "",
            editing = null,
        )
    }

    /** Loads folded share [index] back into the share being typed; the share being typed is folded first. */
    fun edit(index: Int): RestoreShares {
        val s = next()
        return s.copy(
            folded = s.folded.filterIndexed { i, _ -> i != index },
            active = s.folded[index],
            draft = "",
            editing = null,
        )
    }

    /**
     * Loads active word [index] into the Word field for editing. What the field
     * holds is committed first, as Split's fix does; tapping a cell or Fix
     * word N both call this.
     */
    fun fix(index: Int): RestoreShares {
        val base = commitDraft()
        return if (index in base.active.indices) base.copy(editing = index, draft = base.active[index]) else base
    }

    /** Opens folded share [index] as the active share and loads its word [word] for editing. */
    fun fixFolded(index: Int, word: Int): RestoreShares = edit(index).fix(word)

    fun remove(index: Int): RestoreShares = copy(folded = folded.filterIndexed { i, _ -> i != index })

    /** Commits the Word field's text into the active share, keeping every cell in place. */
    private fun commitDraft(): RestoreShares {
        val k = editing
        if (k != null) return commitEditAt(k, draft)
        if (draft.isEmpty()) return this
        return copy(active = active + splitWords(draft), draft = "")
    }

    /**
     * Commits [text] into the word being edited at [index]: its first word
     * takes the cell, any further words go to the end of the share, and an
     * empty field leaves the word unchanged. Editing ends either way.
     */
    private fun commitEditAt(index: Int, text: String): RestoreShares {
        if (index !in active.indices) return copy(draft = "", editing = null)
        val typed = splitWords(text)
        val nextActive = if (typed.isEmpty()) active else active.toMutableList().also { it[index] = typed[0] } + typed.drop(1)
        return copy(active = nextActive, draft = "", editing = null)
    }
}

/** Index of the first word outside the SLIP-39 wordlist in [words], or null. */
internal fun firstUnknownWord(words: List<String>): Int? =
    words.indexOfFirst { !Slip39Wordlist.isValidWord(it) }.takeIf { it >= 0 }

/** Up to [limit] SLIP-39 words that start with the typed prefix, as Split suggests. */
internal fun slip39Suggestions(text: String, limit: Int = 4): List<String> {
    val typed = text.trim().lowercase()
    return if (typed.isEmpty()) emptyList() else Slip39Wordlist.words.filter { it.startsWith(typed) }.take(limit)
}

/** Whether [text] holds any separator that splitWords splits on. */
private fun hasWordGap(text: String): Boolean =
    text.any { it.isWhitespace() || Character.isSpaceChar(it) }
