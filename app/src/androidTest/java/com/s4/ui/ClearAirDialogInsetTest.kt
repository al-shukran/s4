package com.s4.ui

import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.s4.ui.components.CLEAR_AIR_DIALOG_SURFACE
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.theme.S4Theme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regression: the Clear Air dialog surface sits 24 dp from the screen edges. */
@RunWith(AndroidJUnit4::class)
class ClearAirDialogInsetTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dialogSurfaceIsInset24dpFromLeftEdge() {
        composeRule.setContent {
            S4Theme {
                ClearAirDialog(
                    title = "Finish Stamping?",
                    onDismissRequest = {},
                    confirmLabel = "Erase",
                    onConfirm = {},
                    dismissLabel = "Cancel",
                    onDismiss = {},
                    text = "Inset check",
                )
            }
        }
        composeRule.onNodeWithTag(CLEAR_AIR_DIALOG_SURFACE).assertLeftPositionInRootIsEqualTo(24.dp)
    }
}
