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

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.s4.R

// Three faces: Archivo at width 114 for headings and actions, Archivo at width
// 92 for reading, JetBrains Mono for secrets, codes and data, so that
// look-alike characters stay distinct when copied by hand.

@OptIn(ExperimentalTextApi::class)
private fun archivo(width: Float) = FontFamily(
    listOf(400, 600, 700).map { weight ->
        Font(
            R.font.archivo_variable,
            FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
        )
    },
)

@OptIn(ExperimentalTextApi::class)
private fun jetBrainsMono() = FontFamily(
    listOf(400, 500, 600, 700).map { weight ->
        Font(
            R.font.jetbrains_mono_variable,
            FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
        )
    },
)

/** The Clear Air type scale. */
object S4Type {
    private val wide = archivo(width = 114f)
    private val narrow = archivo(width = 92f)
    private val mono = jetBrainsMono()

    private fun style(family: FontFamily, weight: Int, size: Double, line: Int, tracking: Double = 0.0) = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight(weight),
        fontSize = size.sp,
        lineHeight = line.sp,
        letterSpacing = tracking.em,
        // A ligature draws "==" or "--" as one mark, which a hand copy gets wrong.
        fontFeatureSettings = if (family == mono) "\"liga\" 0, \"calt\" 0" else null,
    )

    val display = style(wide, 700, 30.0, 34, -0.03)
    val titleL = style(wide, 700, 20.0, 25, -0.02)
    val rowTitle = style(wide, 600, 15.0, 20)
    val button = style(wide, 600, 15.5, 20)
    val body = style(narrow, 400, 15.0, 22)
    val small = style(narrow, 400, 13.0, 18)
    val label = style(narrow, 600, 13.0, 18)
    val tab = style(narrow, 600, 11.0, 13)
    val eyebrow = style(narrow, 600, 11.0, 14, 0.09)
    val input = style(mono, 400, 15.0, 24)
    val data = style(mono, 400, 14.0, 24)
    val word = style(mono, 500, 14.0, 22)
    val wordIndex = style(mono, 500, 11.0, 16)
    val guide = style(mono, 400, 13.0, 20)
    val meta = style(mono, 500, 12.0, 16)
    val value = style(mono, 600, 15.0, 20, 0.02)
    val code = style(mono, 700, 26.0, 32, 0.12)
    val brand = style(mono, 700, 13.0, 16)
}

/** The same scale on the Material 3 roles the stock components read. */
val S4Typography = Typography().run {
    copy(
        headlineMedium = S4Type.display,
        headlineSmall = S4Type.titleL,
        titleLarge = S4Type.titleL,
        titleMedium = S4Type.rowTitle,
        titleSmall = S4Type.rowTitle,
        bodyLarge = S4Type.input,
        bodyMedium = S4Type.body,
        bodySmall = S4Type.small,
        labelLarge = S4Type.button,
        labelMedium = S4Type.label,
        labelSmall = S4Type.tab,
    )
}
