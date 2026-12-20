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

package com.s4.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG contrast of the pairs the screens draw, day and night: warnings and secrets must stay readable. */
class PaletteContrastTest {

    private fun ratio(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun check(pairs: S4Palette.() -> List<Triple<String, Color, Color>>, minimum: Float) {
        val failures = listOf("day" to S4DayPalette, "night" to S4NightPalette).flatMap { (theme, palette) ->
            palette.pairs().filter { ratio(it.second, it.third) < minimum }
                .map { "$theme ${it.first}: ${ratio(it.second, it.third)}" }
        }
        assertTrue("below $minimum:1 $failures", failures.isEmpty())
    }

    @Test
    fun textPairsReadAtFourAndAHalfToOne() = check(
        {
            listOf(
                Triple("ink on paper", ink, paper),
                Triple("ink on island", ink, island),
                Triple("ink on raised", ink, raised),
                Triple("ink2 on paper", ink2, paper),
                Triple("ink2 on island", ink2, island),
                Triple("ink2 on raised", ink2, raised),
                Triple("rose warning on paper", rose, paper),
                Triple("rose warning on island", rose, island),
                Triple("rose on rose wash", rose, roseWash),
                Triple("ink on amber wash", ink, sparkWash),
                Triple("capsule label", onPrimary, primary),
                Triple("destructive capsule label", onRose, rose),
                Triple("saved code", vault, island),
                Triple("brand tile", onBrandTile, brandTile),
            )
        },
        4.5f,
    )

    @Test
    fun boundariesAndGlyphsReadAtThreeToOne() = check(
        {
            listOf(
                Triple("field edge on paper", edge, paper),
                Triple("field edge on island", edge, island),
                Triple("warning glyph", sparkText, sparkWash),
                Triple("saved glyph", vault, raised),
            )
        },
        3f,
    )
}
