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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.s4.ui.ActionButton
import com.s4.ui.ShieldDialogWindow
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import com.s4.ui.theme.pressScale

/** Which ink a text action is written in. */
enum class ActionTone { Ink, Quiet, Danger }

/** A secondary action: text only, at least 48 dp tall. */
@Composable
fun TextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: ActionTone = ActionTone.Ink,
    style: TextStyle = S4Type.button,
) {
    val colors = S4Theme.colors
    val source = remember { MutableInteractionSource() }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = source,
        contentPadding = PaddingValues(horizontal = 12.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = when (tone) {
                ActionTone.Ink -> colors.ink
                ActionTone.Quiet -> colors.ink2
                ActionTone.Danger -> colors.rose
            },
            disabledContentColor = colors.ink3,
        ),
        modifier = modifier.heightIn(min = 48.dp).pressScale(source),
    ) {
        Text(label, style = style)
    }
}

/** An icon on a raised tile: the emblem of the PIN screens. */
@Composable
fun LockEmblem(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(56.dp).background(S4Theme.colors.raised, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = S4Theme.colors.ink, modifier = Modifier.size(24.dp))
    }
}

/** A 1 dp rule inside an island. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(S4Theme.colors.hairline))
}

/** "Fingerprint: 0123abcd" with the value in the data face, as one text node. */
@Composable
fun FingerprintLine(prefix: String, fingerprint: String) {
    Text(
        text = buildAnnotatedString {
            append(prefix)
            withStyle(
                SpanStyle(
                    fontFamily = S4Type.value.fontFamily,
                    fontWeight = S4Type.value.fontWeight,
                    letterSpacing = S4Type.value.letterSpacing,
                ),
            ) { append(fingerprint) }
        },
        style = S4Type.rowTitle,
        color = S4Theme.colors.ink,
    )
}

/**
 * A slider with a 4 dp track, a stop dot for every value still to the right and
 * an ink thumb. Semantics are the Material slider's own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StopSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    modifier: Modifier = Modifier,
) {
    val colors = S4Theme.colors
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        modifier = modifier,
        thumb = {
            Box(
                Modifier.size(30.dp).background(colors.island, CircleShape).padding(4.dp).background(colors.ink, CircleShape),
            )
        },
        track = { state ->
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                val span = state.valueRange.endInclusive - state.valueRange.start
                val fraction = if (span > 0f) ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f) else 0f
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                fun x(f: Float) = if (rtl) size.width * (1f - f) else size.width * f
                val y = size.height / 2
                drawLine(colors.hairline, Offset(x(0f), y), Offset(x(1f), y), 4.dp.toPx(), StrokeCap.Round)
                drawLine(colors.ink, Offset(x(0f), y), Offset(x(fraction), y), 4.dp.toPx(), StrokeCap.Round)
                val intervals = steps + 1
                for (i in 0..intervals) {
                    val f = i / intervals.toFloat()
                    if (f > fraction) drawCircle(colors.ink3, 3.dp.toPx(), Offset(x(f), y))
                }
            }
        },
    )
}

/** Test tag of the dialog surface; its left edge sits 24 dp from the screen edge. */
const val CLEAR_AIR_DIALOG_SURFACE = "clearAirDialogSurface"

/**
 * The Clear Air dialog: title, text, an optional field, then the confirm
 * capsule above a text action. It shields its own window with
 * [ShieldDialogWindow], so callers do not.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClearAirDialog(
    title: String,
    onDismissRequest: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String,
    onDismiss: () -> Unit,
    text: String? = null,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    confirmTestTag: String? = null,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = S4Theme.colors
    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ShieldDialogWindow()
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(colors.scrimAlpha) }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).testTag(CLEAR_AIR_DIALOG_SURFACE),
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.island,
            border = BorderStroke(1.dp, colors.hairline),
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp),
            ) {
                Text(title, style = S4Type.titleL, color = colors.ink)
                if (text != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(text, style = S4Type.body, color = colors.ink2)
                }
                if (content != null) {
                    Spacer(Modifier.height(20.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
                }
                Spacer(Modifier.height(24.dp))
                ActionButton(
                    label = confirmLabel,
                    loadingLabel = confirmLabel,
                    busy = false,
                    enabled = confirmEnabled,
                    destructive = destructive,
                    onClick = onConfirm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (confirmTestTag != null) Modifier.testTag(confirmTestTag) else Modifier),
                )
                Spacer(Modifier.height(4.dp))
                TextAction(dismissLabel, onDismiss, Modifier.fillMaxWidth())
            }
        }
    }
}
