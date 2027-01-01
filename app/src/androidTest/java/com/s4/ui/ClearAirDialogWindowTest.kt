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

import android.os.Build
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.s4.ui.components.CLEAR_AIR_DIALOG_SURFACE
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.theme.S4Theme
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A dialog is its own window, so it carries the activity window's mark itself (#26). */
@RunWith(AndroidJUnit4::class)
class ClearAirDialogWindowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aDialogWithoutAFieldIsAccessibilityDataSensitive() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        composeRule.setContent {
            S4Theme {
                ClearAirDialog(
                    title = "Finish Stamping?",
                    onDismissRequest = {},
                    confirmLabel = "Erase",
                    onConfirm = {},
                    dismissLabel = "Cancel",
                    onDismiss = {},
                    text = "Window check",
                )
            }
        }
        val surface = composeRule.onNodeWithTag(CLEAR_AIR_DIALOG_SURFACE).fetchSemanticsNode()
        val windowRoot = (surface.root as ViewRootForTest).view.rootView
        assertTrue(composeRule.runOnIdle { windowRoot.isAccessibilityDataSensitive })
    }
}
