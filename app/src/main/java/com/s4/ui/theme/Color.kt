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

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The S4 Clear Air palette, day and night: paper and ink, flat surfaces, one
 * accent at a time. [spark] marks the active tab and the caret, [vault] marks
 * what is saved, [rose] marks what is wrong or destructive.
 */
@Immutable
data class S4Palette(
    val paper: Color,
    val island: Color,
    val raised: Color,
    val hairline: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val edge: Color,
    val primary: Color,
    val onPrimary: Color,
    val spark: Color,
    val sparkText: Color,
    val sparkWash: Color,
    val vault: Color,
    val rose: Color,
    val roseWash: Color,
    val onRose: Color,
    val brandTile: Color,
    val onBrandTile: Color,
    val scrimAlpha: Float,
)

internal val S4DayPalette = S4Palette(
    paper = Color(0xFFFBF6EC),
    island = Color(0xFFFFFDF8),
    raised = Color(0xFFF2ECE0),
    hairline = Color(0xFFE6DDCC),
    ink = Color(0xFF2B2530),
    ink2 = Color(0xFF665E6B),
    ink3 = Color(0xFF8E8692),
    edge = Color(0xFF8E8692),
    primary = Color(0xFF2B2530),
    onPrimary = Color(0xFFFBF6EC),
    spark = Color(0xFFF2A14A),
    sparkText = Color(0xFF94500C),
    sparkWash = Color(0xFFFAE8D2),
    vault = Color(0xFF2A56A8),
    rose = Color(0xFFB3261E),
    roseWash = Color(0xFFF8E1DE),
    onRose = Color(0xFFFFFDF8),
    brandTile = Color(0xFF1E1B4B),
    onBrandTile = Color(0xFFFFFFFF),
    scrimAlpha = 0.34f,
)

internal val S4NightPalette = S4Palette(
    paper = Color(0xFF151317),
    island = Color(0xFF1F1C22),
    raised = Color(0xFF2A262E),
    hairline = Color(0xFF36313B),
    ink = Color(0xFFF5EFE4),
    ink2 = Color(0xFFABA3AE),
    ink3 = Color(0xFF8A828D),
    edge = Color(0xFF8A828D),
    primary = Color(0xFFFBF6EC),
    onPrimary = Color(0xFF2B2530),
    spark = Color(0xFFF2A14A),
    sparkText = Color(0xFFF2A14A),
    sparkWash = Color(0xFF382A1F),
    vault = Color(0xFF8DBBFF),
    rose = Color(0xFFFF8A80),
    roseWash = Color(0xFF3A1F22),
    onRose = Color(0xFF2B2530),
    brandTile = Color(0xFF5B57E0),
    onBrandTile = Color(0xFFFFFFFF),
    scrimAlpha = 0.58f,
)

internal val LocalS4Palette = staticCompositionLocalOf { S4DayPalette }
