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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.components.ClearAirField
import com.s4.ui.components.TextAction
import com.s4.ui.theme.CapsuleShape
import com.s4.ui.theme.S4Motion
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import com.s4.ui.theme.pressScale

// ─────────────────────────────────────────────────────────────────────────────
// ScreenHeader
// ─────────────────────────────────────────────────────────────────────────────

/** Screen hero: title and one-line subtitle. */
@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = S4Type.display,
            color = S4Theme.colors.ink,
        )
        subtitle?.let {
            Text(
                text = it,
                style = S4Type.body,
                color = S4Theme.colors.ink2,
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
    destructive: Boolean = false,
) {
    val colors = S4Theme.colors
    val live = enabled && !busy
    val container by animateColorAsState(
        targetValue = when {
            !live -> colors.raised
            destructive -> colors.rose
            else -> colors.primary
        },
        animationSpec = tween(S4Motion.STATE_MILLIS),
        label = "buttonContainer",
    )
    val content by animateColorAsState(
        targetValue = when {
            !live -> colors.ink3
            destructive -> colors.onRose
            else -> colors.onPrimary
        },
        animationSpec = tween(S4Motion.STATE_MILLIS),
        label = "buttonContent",
    )
    val source = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = live,
        shape = CapsuleShape,
        interactionSource = source,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = container,
            disabledContentColor = content,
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
            .heightIn(min = 56.dp)
            .pressScale(source),
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = content,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(10.dp))
            Text(loadingLabel, style = S4Type.button, textAlign = TextAlign.Center)
        } else {
            Text(label, style = S4Type.button, textAlign = TextAlign.Center)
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
        NoteBox(shownText, NoteTone.Error)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// NoteBox
// ─────────────────────────────────────────────────────────────────────────────

enum class NoteTone { Error, Warning, Success }

/** A tinted note with a glyph, so its tone never rests on colour alone. */
@Composable
fun NoteBox(text: String, tone: NoteTone, modifier: Modifier = Modifier) {
    val colors = S4Theme.colors
    val (fill, textColor, glyphColor) = when (tone) {
        NoteTone.Error -> Triple(colors.roseWash, colors.rose, colors.rose)
        NoteTone.Warning -> Triple(colors.sparkWash, colors.ink, colors.sparkText)
        NoteTone.Success -> Triple(colors.raised, colors.ink, colors.vault)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(fill, MaterialTheme.shapes.medium)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = when (tone) {
                NoteTone.Error -> Icons.Outlined.ErrorOutline
                NoteTone.Warning -> Icons.Outlined.WarningAmber
                NoteTone.Success -> Icons.Outlined.CheckCircle
            },
            contentDescription = null,
            tint = glyphColor,
            modifier = Modifier.padding(top = 1.dp).size(20.dp),
        )
        Text(text = text, style = S4Type.body, color = textColor)
    }
}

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
    ClearAirField(
        value           = value,
        onValueChange   = onValueChange,
        enabled         = enabled,
        label           = stringResource(R.string.passphrase_label),
        placeholder     = stringResource(R.string.passphrase_placeholder),
        supportingText  = stringResource(R.string.passphrase_supporting),
        singleLine      = true,
        keyboardOptions = SecretKeyboardOptions,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailing        = {
            TextAction(
                label = if (visible) stringResource(R.string.hide) else stringResource(R.string.show),
                onClick = onToggleVisible,
                enabled = enabled,
            )
        },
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
    val colors = S4Theme.colors
    Surface(
        onClick  = onClick,
        shape    = CapsuleShape,
        color    = colors.island,
        border   = BorderStroke(1.dp, colors.hairline),
        // A suggestion repeats the secret being typed (#26).
        modifier = Modifier.clearAndSetSemantics {}.then(modifier),
    ) {
        Box(Modifier.heightIn(min = 36.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(
                text     = word,
                modifier = Modifier.clearAndSetSemantics {},
                style    = S4Type.data,
                color    = colors.ink,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ShareIndexBadge
// ─────────────────────────────────────────────────────────────────────────────

/** The share number in a raised disc, the anchor for counting share cards. */
@Composable
fun ShareIndexBadge(index: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(32.dp)
            .background(S4Theme.colors.raised, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = "$index", style = S4Type.value, color = S4Theme.colors.ink)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// SectionCard
// ─────────────────────────────────────────────────────────────────────────────

/**
 * An island: a rounded, hairline-edged block with an optional eyebrow. A
 * stronger [edge] sets one share apart from the next.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    edge: BorderStroke = BorderStroke(1.dp, S4Theme.colors.hairline),
    spacing: Dp = 12.dp,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape    = MaterialTheme.shapes.large,
        color    = S4Theme.colors.island,
        border   = edge,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            eyebrow?.let {
                Text(
                    text  = it.uppercase(),
                    style = S4Type.eyebrow,
                    color = S4Theme.colors.ink2,
                )
                Spacer(Modifier.height(12.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                content()
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// WarningBanner
// ─────────────────────────────────────────────────────────────────────────────

/** Amber warning note, less severe than ErrorBanner. */
@Composable
fun WarningBanner(text: String, modifier: Modifier = Modifier) {
    NoteBox(text, NoteTone.Warning, modifier)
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
    ClearAirDialog(
        title = title,
        text = message,
        onDismissRequest = onDismiss,
        confirmLabel = stringResource(R.string.copy_anyway),
        onConfirm = onConfirm,
        confirmTestTag = "confirmClipboardCopy",
        dismissLabel = stringResource(R.string.cancel),
        onDismiss = onDismiss,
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
