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

package com.s4.ui.pin

import com.s4.ui.secretInputSemantics
import com.s4.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinLockoutPolicy
import com.s4.data.repository.PinRepository
import com.s4.ui.ErrorBanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AuthPinScreen(
    repository: PinRepository,
    onAuthenticated: () -> Unit,
    /** Erases saved stamping sessions; run before a PIN is set without the old one. */
    eraseSessions: () -> Boolean,
) {
    var pinSet by remember { mutableStateOf(repository.isPinSet()) }
    val isSetupMode = !pinSet
    var reProvisionMode by remember { mutableStateOf(false) }
    val inSetupMode = isSetupMode || reProvisionMode
    val pinUnreadable = !inSetupMode && !repository.isPinUsable()
    var pinText by remember { mutableStateOf("") }
    var confirmPinText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(repository.getMonotonicNow()) }
    var lockoutUntil by remember { mutableLongStateOf(repository.getPinLockoutUntil()) }
    var isSubmitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val mode = when {
        inSetupMode -> AuthPinMode.Setup
        pinUnreadable -> AuthPinMode.Unreadable
        else -> AuthPinMode.Unlock
    }
    val remainingLockedMs = (lockoutUntil - now).coerceAtLeast(0L)
    // The lockout holds in every mode: an unreadable PIN or re-provisioning
    // must not skip it.
    val isLocked = remainingLockedMs > 0

    LaunchedEffect(isLocked) {
        while (lockoutUntil > repository.getMonotonicNow()) {
            delay(1000)
            now = repository.getMonotonicNow()
        }
        // Reading the deadline once it has passed clears it from storage.
        lockoutUntil = repository.getPinLockoutUntil()
    }

    val remainingSeconds = (remainingLockedMs / 1000L).coerceAtLeast(1L)

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(20.dp),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (inSetupMode) "Create PIN" else "Enter PIN",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = if (inSetupMode) {
                        "Set a 6-digit PIN to protect seed material. It is required every time the app opens."
                    } else {
                        "Unlock S4 with your PIN."
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Masking hides the digits on screen only (#26).
                val pinHidden = stringResource(R.string.secret_hidden_format, "PIN")
                OutlinedTextField(
                    value = pinText,
                    onValueChange = { input ->
                        pinText = sanitizePinInput(input)
                        errorMessage = ""
                    },
                    label = { Text(if (inSetupMode) "New PIN (6 digits)" else "Enter PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    isError = errorMessage.isNotEmpty() || isLocked || pinUnreadable,
                    readOnly = isLocked || pinUnreadable,
                    modifier = Modifier.secretInputSemantics(pinHidden).fillMaxWidth(),
                )

                if (inSetupMode) {
                    OutlinedTextField(
                        value = confirmPinText,
                        onValueChange = { input ->
                            confirmPinText = sanitizePinInput(input)
                            errorMessage = ""
                        },
                        label = { Text("Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        isError = errorMessage.isNotEmpty(),
                        modifier = Modifier.secretInputSemantics(pinHidden).fillMaxWidth(),
                    )
                }

                ErrorBanner(errorMessage)

                ErrorBanner(
                    when {
                        pinUnreadable -> "PIN data is unreadable. App entry is blocked — this can happen if the protected storage was corrupted. Re-provision the PIN to continue."
                        reProvisionMode -> "Your previous PIN could not be read, so a new one is being set. Saved stamping sessions are erased when it is saved."
                        else -> ""
                    },
                )

                if (isLocked) {
                    Text(
                        text = "Too many failed attempts. PIN locked for $remainingSeconds s.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (inSetupMode) {
                Text(
                    text = "Stored as a PBKDF2-HMAC-SHA256 hash (120,000 rounds). Not recoverable — remember it. If you forget it, you must reinstall the app.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp,
                )
            }

            com.s4.ui.ActionButton(
                label = when {
                    isLocked -> "Locked ($remainingSeconds s)"
                    inSetupMode -> "Set PIN & Continue"
                    pinUnreadable -> "Re-provision PIN"
                    else -> "Unlock"
                },
                loadingLabel = "Please wait…",
                busy = isSubmitting,
                enabled = canSubmitAuthPin(mode, remainingLockedMs, pinText) && !isSubmitting,
                onClick = {
                    if (!canSubmitAuthPin(mode, remainingLockedMs, pinText) || isSubmitting) return@ActionButton
                    val pinManager = PinManager()
                    if (inSetupMode) {
                        if (!isCompletePin(pinText)) {
                            errorMessage = "PIN must be exactly 6 digits."
                        } else if (pinText != confirmPinText) {
                            errorMessage = "PINs do not match."
                        } else {
                            val newPin = pinText
                            isSubmitting = true
                            scope.launch {
                                // The counter and lockout stay as they are: only a
                                // verified PIN clears them.
                                val saved = withContext(Dispatchers.Default) {
                                    createPin(repository, pinManager, newPin, eraseSessions)
                                }
                                isSubmitting = false
                                if (saved) {
                                    // The gate stays up if the app was stopped
                                    // meanwhile; it must then ask for this PIN.
                                    pinSet = true
                                    reProvisionMode = false
                                    pinText = ""
                                    confirmPinText = ""
                                    onAuthenticated()
                                } else {
                                    errorMessage = "Could not save PIN. Please try again."
                                }
                            }
                        }
                    } else if (pinUnreadable) {
                        reProvisionMode = true
                    } else {
                        if (isSubmitting) return@ActionButton
                        val pinToVerify = pinText
                        isSubmitting = true
                        scope.launch {
                            val result = withContext(Dispatchers.Default) {
                                submitPinAttempt(repository, pinManager::verifyPin, pinToVerify)
                            }
                            isSubmitting = false
                            now = repository.getMonotonicNow()
                            lockoutUntil = result.lockoutUntil
                            when (result.decision) {
                                is AuthPinSubmitDecision.NoPinConfigured,
                                is AuthPinSubmitDecision.PinUnreadable -> {
                                    reProvisionMode = true
                                    errorMessage = ""
                                }
                                is AuthPinSubmitDecision.Incomplete -> {
                                    errorMessage = "PIN must be exactly 6 digits."
                                }
                                is AuthPinSubmitDecision.Locked -> Unit
                                is AuthPinSubmitDecision.Unrecorded -> {
                                    errorMessage = "The PIN could not be checked. Please try again."
                                }
                                is AuthPinSubmitDecision.IncorrectPin -> {
                                    errorMessage = "Incorrect PIN. Attempt ${result.attempts.coerceAtMost(PinLockoutPolicy.MAX_ATTEMPTS)} of ${PinLockoutPolicy.MAX_ATTEMPTS}."
                                }
                                is AuthPinSubmitDecision.Unlock -> onAuthenticated()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )


        }
    }
}
