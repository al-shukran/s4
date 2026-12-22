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
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.input.KeyboardType

/**
 * Keyboard options for every field that takes seed material (seed words,
 * entropy, shares, passphrase and its location): a password input type and no
 * autocorrect, so a keyboard neither suggests nor learns the words typed (#14).
 * The text stays visible; masking is a separate visual transformation.
 */
val SecretKeyboardOptions = KeyboardOptions(
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
)

/**
 * Sets IME_FLAG_NO_PERSONALIZED_LEARNING on every text field in [content], so
 * a keyboard keeps nothing typed in S4 in its dictionary or history (#14).
 * Compose exposes no keyboard option for this flag.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NoPersonalizedLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            val noLearning = PlatformTextInputMethodRequest { outAttributes ->
                request.createInputConnection(outAttributes).also {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            }
            nextHandler.startInputMethod(noLearning)
        },
        content = content,
    )
}

/**
 * Shields everything under [root] (the activity's decor view):
 * - no autofill: an autofill service never receives the fields or offers to
 *   save what is typed in them (#14);
 * - on Android 14+, accessibility data sensitive: only services that declare
 *   themselves accessibility tools (screen readers such as TalkBack) can read
 *   the shares, seed words and guide on screen; other enabled services cannot
 *   (#26). Older Android versions have no such control.
 */
fun shieldSecretContent(root: View) {
    root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        root.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    }
}

/**
 * A dialog, popup, menu or sheet is its own window, which [shieldSecretContent]
 * on the activity does not cover: call this in the content of each one.
 * ClearAirDialog does it for its callers.
 */
@Composable
fun ShieldDialogWindow() {
    val view = LocalView.current
    SideEffect { shieldSecretContent(view.rootView) }
}
