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
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
 *
 * For word entry, [unknown] marks a word that is not in the wordlist (rose,
 * outlined, wavy underline), [editing] the word loaded back into the Word
 * field, and [onWordTap] makes each cell a touch target. The tap has no
 * accessibility action, so a service cannot load a word through the tree.
 */
@Composable
fun ShareWords(
    words: List<String>,
    identifierCount: Int,
    modifier: Modifier = Modifier,
    unknown: Int? = null,
    editing: Int? = null,
    onWordTap: ((Int) -> Unit)? = null,
) {
    val colors = S4Theme.colors
    val currentOnWordTap = rememberUpdatedState(onWordTap)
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
                        val bad = i == unknown
                        val shape = MaterialTheme.shapes.small
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    when {
                                        bad -> colors.roseWash
                                        i < identifierCount || i == editing -> colors.raised
                                        else -> Color.Transparent
                                    },
                                    shape,
                                )
                                .then(
                                    when {
                                        bad -> Modifier.border(1.5.dp, colors.rose, shape)
                                        i == editing -> Modifier.border(2.dp, colors.ink, shape)
                                        else -> Modifier
                                    },
                                )
                                .then(
                                    if (onWordTap == null) Modifier
                                    else Modifier.pointerInput(i) { detectTapGestures { currentOnWordTap.value?.invoke(i) } },
                                )
                                // An unknown word keeps 2 dp more below it for its underline.
                                .padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = if (bad) 6.dp else 4.dp)
                                // The word's full 22 sp line: Compose trims a single line's leading.
                                .heightIn(min = with(LocalDensity.current) { S4Type.word.lineHeight.toDp() }),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${i + 1}",
                                style = S4Type.wordIndex,
                                color = if (bad) colors.rose else colors.ink2,
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(min = indexWidth).clearAndSetSemantics {},
                            )
                            Text(
                                text = word,
                                style = S4Type.word,
                                color = if (bad) colors.rose else colors.ink,
                                softWrap = false,
                                modifier = Modifier
                                    .clearAndSetSemantics {}
                                    .then(if (bad) Modifier.wavyUnderline(colors.rose) else Modifier),
                            )
                        }
                    }
                    repeat(columns - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** A rose wavy line under an unknown word: a cue besides colour (1.5 dp, 4 dp below the text). */
private fun Modifier.wavyUnderline(color: Color): Modifier = drawBehind {
    val stroke = 1.5.dp.toPx()
    val wave = 4.dp.toPx()
    val amp = 1.dp.toPx()
    val y = size.height + 1.dp.toPx()
    val path = Path().apply {
        moveTo(0f, y)
        var x = 0f
        var up = true
        while (x < size.width) {
            quadraticTo(x + wave / 2, if (up) y - amp * 2 else y + amp * 2, x + wave, y)
            x += wave
            up = !up
        }
    }
    drawPath(path, color, style = Stroke(width = stroke))
}
