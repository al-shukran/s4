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

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

/** The S4 tokens that Material 3 has no role for. */
object S4Theme {
    val colors: S4Palette
        @Composable @ReadOnlyComposable
        get() = LocalS4Palette.current
}

/** Maps the palette onto the Material 3 roles the stock components read. */
private fun S4Palette.scheme(base: ColorScheme): ColorScheme = base.copy(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = raised,
    onPrimaryContainer = ink,
    inversePrimary = vault,
    secondary = ink2,
    onSecondary = paper,
    secondaryContainer = raised,
    onSecondaryContainer = ink,
    tertiary = ink2,
    onTertiary = paper,
    tertiaryContainer = sparkWash,
    onTertiaryContainer = ink,
    error = rose,
    onError = onRose,
    errorContainer = roseWash,
    onErrorContainer = rose,
    background = paper,
    onBackground = ink,
    surface = paper,
    onSurface = ink,
    surfaceVariant = raised,
    onSurfaceVariant = ink2,
    surfaceContainerLowest = island,
    surfaceContainerLow = island,
    surfaceContainer = island,
    surfaceContainerHigh = island,
    surfaceContainerHighest = raised,
    outline = edge,
    outlineVariant = hairline,
    inverseSurface = ink,
    inverseOnSurface = paper,
)

/**
 * S4 theme. Dynamic colour is intentionally disabled: the palette must be the
 * same on every device and wallpaper for a security-critical app.
 */
@Composable
fun S4Theme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) S4NightPalette else S4DayPalette
    CompositionLocalProvider(LocalS4Palette provides palette) {
        MaterialTheme(
            colorScheme = palette.scheme(if (darkTheme) darkColorScheme() else lightColorScheme()),
            typography = S4Typography,
            shapes = S4Shapes,
            content = content,
        )
    }
}
