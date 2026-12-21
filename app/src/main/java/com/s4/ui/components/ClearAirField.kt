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

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type

/**
 * The Clear Air text field: a label above a filled, outlined box, and a
 * supporting line below it. The label is drawn inside the field's decoration,
 * so it stays part of the field's own semantics node.
 *
 * [keyboardOptions] has no default on purpose: every call states what the
 * keyboard may learn, and a source guard checks the fields that take secrets.
 */
@Composable
fun ClearAirField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    label: String,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = S4Theme.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> colors.rose
            focused -> colors.ink
            else -> colors.edge
        },
        animationSpec = tween(100),
        label = "fieldBorder",
    )
    val borderWidth = if (isError || focused) 2.dp else 1.5.dp
    // What a Material text field announces for a field in error.
    val errorAnnouncement = stringResource(R.string.field_error_announcement)

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.semantics { if (isError) error(errorAnnouncement) },
        enabled = enabled,
        readOnly = readOnly,
        textStyle = S4Type.input.copy(color = colors.ink),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
        visualTransformation = visualTransformation,
        interactionSource = source,
        cursorBrush = SolidColor(colors.spark),
        decorationBox = { inner ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = label,
                    style = S4Type.label,
                    color = colors.ink2,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .background(colors.raised, androidx.compose.material3.MaterialTheme.shapes.medium)
                        .border(borderWidth, borderColor, androidx.compose.material3.MaterialTheme.shapes.medium)
                        .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(vertical = 14.5.dp)) {
                        if (placeholder != null && focused && value.text.isEmpty()) {
                            Text(placeholder, style = S4Type.input, color = colors.ink3)
                        }
                        inner()
                    }
                    trailing?.invoke()
                }
                if (supportingText != null) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.Start,
                    ) {
                        if (isError) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = colors.rose,
                                modifier = Modifier.padding(top = 1.dp).size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(supportingText, style = S4Type.small, color = if (isError) colors.rose else colors.ink2)
                    }
                }
            }
        },
    )
}

/** The same field over a plain string, keeping the caret where the user left it. */
@Composable
fun ClearAirField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    var state by remember { mutableStateOf(TextFieldValue(value)) }
    val current = state.copy(text = value)
    ClearAirField(
        value = current,
        onValueChange = {
            state = it
            if (it.text != value) onValueChange(it.text)
        },
        label = label,
        keyboardOptions = keyboardOptions,
        modifier = modifier,
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        singleLine = singleLine,
        minLines = minLines,
        enabled = enabled,
        readOnly = readOnly,
        visualTransformation = visualTransformation,
        trailing = trailing,
    )
}
