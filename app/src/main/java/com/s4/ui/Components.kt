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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.inputText
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.ui.theme.MonoMeta

// ─────────────────────────────────────────────────────────────────────────────
// ScreenHeader
// ─────────────────────────────────────────────────────────────────────────────

/** Screen hero: title + one-line subtitle. */
@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        subtitle?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ActionButton
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Primary action button with a busy/loading state.
 *
 * [touchOnly] is for a button that puts a secret on the clipboard (#26): it
 * keeps its label and button role in the accessibility tree but offers no
 * click action there, so a service cannot press it through the tree. A touch
 * on the screen still presses it.
 */
@Composable
fun ActionButton(
    label: String,
    loadingLabel: String,
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touchOnly: Boolean = false,
) {
    val alpha by animateFloatAsState(
        targetValue = if (enabled && !busy) 1f else 0.5f,
        animationSpec = tween(200),
        label = "buttonAlpha",
    )
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor   = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.primary,
            disabledContentColor   = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = modifier
            .then(
                // Ahead of the button's own semantics, so it also clears its click action.
                if (touchOnly) {
                    Modifier.clearAndSetSemantics {
                        role = Role.Button
                        text = AnnotatedString(if (busy) loadingLabel else label)
                        if (!enabled || busy) disabled()
                    }
                } else Modifier,
            )
            .height(52.dp)
            .alpha(alpha),
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier  = Modifier.size(18.dp),
                color     = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(10.dp))
            Text(loadingLabel, style = MaterialTheme.typography.labelLarge)
        } else {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ErrorBanner
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Animated inline error message — error-tinted banner. Call it
 * unconditionally and pass "" for no message, so clearing the message plays
 * the exit fade (a caller that removes the banner from composition cuts it).
 * Once fully hidden it emits nothing, so it adds no gap to a spaced layout.
 */
@Composable
fun ErrorBanner(text: String, modifier: Modifier = Modifier) {
    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = text.isNotEmpty()
    // The last message stays on screen while the banner fades out.
    val lastText = remember { arrayOf(text) }
    if (text.isNotEmpty()) lastText[0] = text
    val shownText = text.ifEmpty { lastText[0] }
    if (!visibleState.currentState && !visibleState.targetState) return
    AnimatedVisibility(
        visibleState = visibleState,
        enter   = fadeIn(tween(200)) + slideInVertically(tween(200)) { -8 },
        exit    = fadeOut(tween(150)),
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color    = MaterialTheme.colorScheme.errorContainer,
            shape    = MaterialTheme.shapes.small,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text  = shownText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// TextField colours
// ─────────────────────────────────────────────────────────────────────────────

/** Hairline text-field colors — transparent container, single-pixel border. */
@Composable
fun s4TextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor         = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor       = MaterialTheme.colorScheme.outline,
    focusedLabelColor          = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor        = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedTextColor           = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor         = MaterialTheme.colorScheme.onSurface,
    cursorColor                = MaterialTheme.colorScheme.primary,
    focusedContainerColor      = Color.Transparent,
    unfocusedContainerColor    = Color.Transparent,
    errorBorderColor           = MaterialTheme.colorScheme.error,
    errorLabelColor            = MaterialTheme.colorScheme.error,
    errorSupportingTextColor   = MaterialTheme.colorScheme.error,
    errorContainerColor        = Color.Transparent,
    unfocusedSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedSupportingTextColor   = MaterialTheme.colorScheme.onSurfaceVariant,
)

// ─────────────────────────────────────────────────────────────────────────────
// PassphraseField
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Optional BIP-39 passphrase field with a masked/reveal toggle.
 * The passphrase is never stored or sharded by the app.
 */
@Composable
fun PassphraseField(
    value: String,
    visible: Boolean,
    onValueChange: (String) -> Unit,
    onToggleVisible: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value           = value,
        onValueChange   = onValueChange,
        enabled         = enabled,
        label           = { Text(stringResource(R.string.passphrase_label)) },
        placeholder     = { Text(stringResource(R.string.passphrase_placeholder)) },
        supportingText  = { Text(stringResource(R.string.passphrase_supporting)) },
        singleLine      = true,
        keyboardOptions = SecretKeyboardOptions,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon    = {
            TextButton(onClick = onToggleVisible, enabled = enabled) {
                Text(
                    text  = if (visible) stringResource(R.string.hide) else stringResource(R.string.show),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        shape   = MaterialTheme.shapes.small,
        colors  = s4TextFieldColors(),
        // Shown or masked, it stays out of the accessibility tree (#26): a
        // service can press Show itself.
        modifier = Modifier
            .secretInputSemantics(
                stringResource(R.string.secret_hidden_format, stringResource(R.string.passphrase_label)),
            )
            .then(modifier)
            .testTag("passphraseField"),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// SuggestionChip
// ─────────────────────────────────────────────────────────────────────────────

/** A tappable word-suggestion pill (BIP-39 or SLIP-39). */
@Composable
fun SuggestionChip(word: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick  = onClick,
        shape    = MaterialTheme.shapes.extraSmall,
        color    = MaterialTheme.colorScheme.surfaceContainerHigh,
        border   = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        // A suggestion repeats the secret being typed (#26).
        modifier = Modifier.clearAndSetSemantics {}.then(modifier),
    ) {
        Text(
            text     = word,
            modifier = Modifier.clearAndSetSemantics {}.padding(horizontal = 12.dp, vertical = 7.dp),
            style    = MonoMeta.value,
            color    = MaterialTheme.colorScheme.primary,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// InfoRow  (new — used inside cards for labelled data)
// ─────────────────────────────────────────────────────────────────────────────

/** A labelled row: "Label" on the left, `value` on the right with mono treatment. */
@Composable
fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = Color.Unspecified,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.Top,
    ) {
        Text(
            text  = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text  = value,
            style = MonoMeta.value,
            color = if (valueColor == Color.Unspecified) MaterialTheme.colorScheme.onSurface else valueColor,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ShareIndexBadge  (new — numbered circle for share cards)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * A small filled circle with a share index number — used as a visual anchor
 * on each share card to make scanning and counting shares effortless.
 */
@Composable
fun ShareIndexBadge(index: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text  = "$index",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// SectionCard  (new — wraps a content block with a labelled top-left eyebrow)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * A card container with an optional mono-style eyebrow label.
 * Used for the T/N config card, passphrase card, and result cards.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape    = MaterialTheme.shapes.medium,
        color    = MaterialTheme.colorScheme.surfaceContainer,
        border   = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            eyebrow?.let {
                Text(
                    text  = it.uppercase(),
                    style = MonoMeta.value,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            content()
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// WarningBanner
// ─────────────────────────────────────────────────────────────────────────────

/** Amber-tinted informational panel — less severe than ErrorBanner. */
@Composable
fun WarningBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color    = MaterialTheme.colorScheme.tertiaryContainer,
        shape    = MaterialTheme.shapes.small,
    ) {
        Text(
            text     = text,
            style    = MaterialTheme.typography.bodySmall,
            color    = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ClipboardRiskDialog  (secret-material copy confirmation)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Confirmation dialog shown before copying secret material (the full share set)
 * to the system clipboard. The
 * clipboard is readable by other apps (IMEs, accessibility services) and
 * persists after this app closes, so the copy is gated behind an explicit
 * "Copy anyway" confirm.
 */
@Composable
fun ClipboardRiskDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick  = onConfirm,
                modifier = Modifier.testTag("confirmClipboardCopy"),
            ) {
                Text(stringResource(R.string.copy_anyway))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Secrets and the accessibility tree
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Keeps a secret shown on screen out of the accessibility tree until it is
 * tapped (#26). Accessibility services read that tree, and FLAG_SECURE does
 * not cover it. Until [revealed], this node and everything under it expose
 * only [description]. The reveal is a touch handler with no accessibility
 * action, so a service cannot run it through the tree. A service allowed to
 * inject gestures can still tap the screen; Android gives no way to tell.
 * Copy buttons for secrets follow the same rule (ActionButton touchOnly).
 */
fun Modifier.secretSemantics(
    revealed: Boolean,
    description: String,
    onReveal: () -> Unit,
): Modifier = if (revealed) this else {
    pointerInput(onReveal) { detectTapGestures { onReveal() } }
        .clearAndSetSemantics { contentDescription = description }
}

/**
 * For a secret text field: it stays editable, but its text is always replaced
 * by [description] in the accessibility tree. Typing needs a tap on the field,
 * so a tap cannot also mean "reveal". Must come before the field's own
 * modifiers so it overrides them.
 */
fun Modifier.secretInputSemantics(description: String): Modifier = semantics {
    editableText = AnnotatedString("")
    inputText = AnnotatedString("")
    contentDescription = description
}
