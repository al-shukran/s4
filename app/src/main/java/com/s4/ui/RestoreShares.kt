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

/**
 * The shares on the Restore screen: the folded shares, the share being typed
 * (its words so far), and the word in progress in the Word field. A line
 * break ends a share; a space ends a word. Restore reads every word through
 * [text], one share per line, as the decoder always has.
 */
internal data class RestoreShares(
    val folded: List<List<String>> = emptyList(),
    val active: List<String> = emptyList(),
    val draft: String = "",
) {
    /** Share text for the decoder: every folded share, then the share being typed. */
    val text: String get() = (folded + listOf(active + tokens(draft)))
        .filter { it.isNotEmpty() }
        .joinToString("\n") { it.joinToString(" ") }

    /**
     * New Word field text. A line break ends a share, a space or the end of a
     * pasted text ends a word. The text after the last break or space stays in
     * the Word field until it ends.
     */
    fun typed(text: String): RestoreShares {
        val lines = text.split('\n')
        var pending = active
        var shares = folded
        for (line in lines.dropLast(1)) {
            val words = pending + tokens(line)
            if (words.isNotEmpty()) shares = shares + listOf(words)
            pending = emptyList()
        }
        val last = lines.last()
        val done = last.isEmpty() || last.last().isWhitespace()
        val words = tokens(last)
        return copy(
            folded = shares,
            active = pending + if (done) words else words.dropLast(1),
            draft = if (done) "" else words.lastOrNull().orEmpty(),
        )
    }

    /** Ends the share being typed, if it has any words. */
    fun next(): RestoreShares {
        val words = active + tokens(draft)
        return if (words.isEmpty()) this else copy(folded = folded + listOf(words), active = emptyList(), draft = "")
    }

    /** Loads folded share [index] back into the share being typed; the share being typed is folded first. */
    fun edit(index: Int): RestoreShares {
        val s = next()
        return s.copy(folded = s.folded.filterIndexed { i, _ -> i != index }, active = s.folded[index], draft = "")
    }

    fun remove(index: Int): RestoreShares = copy(folded = folded.filterIndexed { i, _ -> i != index })

    private companion object {
        val WHITESPACE = Regex("\\s+")
        fun tokens(text: String): List<String> = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }
    }
}
