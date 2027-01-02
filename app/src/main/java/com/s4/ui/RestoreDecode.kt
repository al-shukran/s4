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

import com.s4.crypto.Slip39

/**
 * The SLIP-39 decoder input built from the Restore cards: one mnemonic per
 * non-empty card, in order. A line break ends a card, so a missing word in one
 * card never shifts the words of the next card into it.
 */
internal fun parseShares(input: String): List<String> =
    shareCards(input).map { it.joinToString(" ") }

/**
 * Combines the shares in the Restore cards with the native SLIP-39 decoder.
 * Every card must hold one legal share length of words, all the same length;
 * short input keeps the existing word-count error instead of reaching the
 * decoder with shifted words.
 */
internal fun combineShares(input: String): ByteArray {
    val cards = shareCards(input)
    val length = cards.first().size
    require(length in LEGAL_SHARE_WORDS && cards.all { it.size == length }) {
        "SLIP-39 shares are 20, 23, 27, 30, or 33 words each — you typed ${cards.sumOf { it.size }} words"
    }
    return Slip39.combine(cards.map { it.joinToString(" ") })
}

/** The words of each non-empty Restore card, in order; a line break ends a card. */
private fun shareCards(input: String): List<List<String>> {
    val cards = input.lines().map(::splitWords).filter { it.isNotEmpty() }
    require(cards.isNotEmpty()) { "enter at least one share" }
    return cards
}

/** Legal SLIP-39 share lengths in words (7 metadata + ceil(bits*8/10)). */
private val LEGAL_SHARE_WORDS = listOf(20, 23, 27, 30, 33)
