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

import androidx.compose.ui.text.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A ligature draws "==" or "--" as one mark, which a hand copy gets wrong: the mono face draws none. */
class TypeTest {

    @Test
    fun everyMonoStyleTurnsLigaturesOff() {
        val mono = S4Type::class.java.declaredFields
            .filter { it.type == TextStyle::class.java }
            .map { field -> field.name to field.apply { isAccessible = true }.get(S4Type) as TextStyle }
            .filter { (_, style) -> style.fontFamily == S4Type.guide.fontFamily }
        assertTrue("the guide style is not among $mono", mono.any { it.first == "guide" })
        for ((name, style) in mono) assertEquals(name, "\"liga\" 0, \"calt\" 0", style.fontFeatureSettings)
    }
}
