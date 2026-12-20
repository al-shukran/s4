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

package com.s4.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type

/** SLIP-39 and BIP-39 words are at most eight letters long. */
private const val LONGEST_WORD = 8

/** Advance width of one JetBrains Mono character, in em. */
private const val MONO_ADVANCE_EM = 0.6f

/**
 * How many words the shares of one set begin with in common (the identifier
 * words). Zero for a single share, and never a whole share.
 */
internal fun identifierWordCount(shares: List<String>): Int {
    if (shares.size < 2) return 0
    val words = shares.map { it.split(' ') }
    val shortest = words.minOf { it.size }
    var n = 0
    while (n < shortest - 1 && words.all { it[n] == words[0][n] }) n++
    return n
}

/** Three columns when every word fits unbroken in a cell, else two, else one. */
internal fun wordColumns(available: Dp, cell: Dp, gap: Dp): Int =
    (3 downTo 2).firstOrNull { cell * it.toFloat() + gap * (it - 1).toFloat() <= available } ?: 1

/**
 * A share as a numbered word grid, read left to right, so that each word has a
 * fixed place while it is copied by hand. The grid is drawing only: it offers
 * nothing to accessibility services, and the caller gives the node around it
 * the share's text or hides it.
 */
@Composable
fun ShareWords(words: List<String>, identifierCount: Int, modifier: Modifier = Modifier) {
    val colors = S4Theme.colors
    val wordWidth = with(LocalDensity.current) { (S4Type.word.fontSize.value * MONO_ADVANCE_EM * LONGEST_WORD).sp.toDp() }
    val indexWidth = with(LocalDensity.current) { (S4Type.wordIndex.fontSize.value * MONO_ADVANCE_EM * 2).sp.toDp() }
    val gap = 8.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Cell padding (4 each side), the number, a 4 dp gap and the word.
        val columns = wordColumns(maxWidth, wordWidth + indexWidth + 12.dp, gap)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            words.withIndex().chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { (i, word) ->
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (i < identifierCount) colors.raised else Color.Transparent,
                                    MaterialTheme.shapes.small,
                                )
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${i + 1}",
                                style = S4Type.wordIndex,
                                color = colors.ink2,
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(min = indexWidth).clearAndSetSemantics {},
                            )
                            Text(
                                text = word,
                                style = S4Type.word,
                                color = colors.ink,
                                softWrap = false,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                    repeat(columns - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
