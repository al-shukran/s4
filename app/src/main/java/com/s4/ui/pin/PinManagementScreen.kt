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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinRepository
import com.s4.ui.ErrorBanner
import com.s4.ui.NoteBox
import com.s4.ui.NoteTone
import com.s4.ui.components.ActionTone
import com.s4.ui.components.ClearAirField
import com.s4.ui.components.LockEmblem
import com.s4.ui.components.S4HeaderBar
import com.s4.ui.components.TextAction
import com.s4.ui.secretInputSemantics
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PinManagementScreen(
    repository: PinRepository,
    /** Erases saved stamping sessions; run before a PIN is set without the old one. */
    eraseSessions: () -> Boolean,
    onBack: () -> Unit,
) {
    var newPinText by remember { mutableStateOf("") }
    var confirmPinText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var successMessage by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // An unreadable PIN cannot be verified, so it is replaced as on the unlock
    // screen (#45): saved sessions are erased first.
    var mode by remember { mutableStateOf(resolvePinChangeMode(repository)) }
    val isChange = mode == PinChangeMode.Change

    Scaffold(
        topBar = { S4HeaderBar(showSettings = false, onSettingsClick = {}) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.Top),
        ) {
            LockEmblem(Icons.Outlined.LockReset, Modifier.align(Alignment.CenterHorizontally))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (isChange) "Change PIN" else "Set PIN",
                    style = S4Type.display,
                    color = S4Theme.colors.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = if (isChange) {
                        "Replace the 6-digit PIN used to protect seed material."
                    } else {
                        "Set a 6-digit PIN to protect seed material."
                    },
                    style = S4Type.body,
                    color = S4Theme.colors.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Masking hides the digits on screen only (#26).
                val pinHidden = stringResource(R.string.secret_hidden_format, "PIN")
                ClearAirField(
                    value = newPinText,
                    onValueChange = { input ->
                        newPinText = sanitizePinInput(input)
                        errorMessage = ""
                        successMessage = ""
                    },
                    label = "New PIN (6 digits)",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    isError = errorMessage.isNotEmpty(),
                    modifier = Modifier.secretInputSemantics(pinHidden).fillMaxWidth(),
                )

                ClearAirField(
                    value = confirmPinText,
                    onValueChange = { input ->
                        confirmPinText = sanitizePinInput(input)
                        errorMessage = ""
                        successMessage = ""
                    },
                    label = "Confirm new PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    isError = errorMessage.isNotEmpty(),
                    modifier = Modifier.secretInputSemantics(pinHidden).fillMaxWidth(),
                )

                ErrorBanner(errorMessage)

                ErrorBanner(
                    if (isChange) "" else PIN_REPLACE_WARNING,
                )


                Text(
                    text = "Stored as a PBKDF2-HMAC-SHA256 hash (120,000 rounds). Not recoverable — remember it.",
                    style = S4Type.small,
                    color = S4Theme.colors.ink2,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                if (successMessage.isNotEmpty()) {
                    NoteBox(successMessage, NoteTone.Success)
                }
            }

            var showVerifyDialog by remember { mutableStateOf(false) }

            if (showVerifyDialog) {
                PinVerifyDialog(
                    repository = repository,
                    title = "Verify current PIN",
                    description = "Enter your current PIN to change it.",
                    confirmLabel = "Confirm",
                    onDismiss = { showVerifyDialog = false },
                    onVerified = {
                        showVerifyDialog = false
                        // Proceed to save new PIN after verification
                        val newPin = newPinText
                        val pinManager = PinManager()
                        isSubmitting = true
                        scope.launch {
                            val salt = withContext(Dispatchers.Default) { pinManager.generateSalt() }
                            val hash = withContext(Dispatchers.Default) { pinManager.hashPin(newPin, salt) }
                            val saved = withContext(Dispatchers.Default) {
                                pinManager.verifyPin(
                                    newPin,
                                    salt,
                                    hash,
                                    PinManager.DEFAULT_ITERATIONS,
                                    PinManager.DEFAULT_ALGORITHM,
                                )
                            } && repository.savePin(
                                hash,
                                salt,
                                PinManager.DEFAULT_ITERATIONS,
                                PinManager.DEFAULT_ALGORITHM,
                            )
                            isSubmitting = false
                            if (saved) {
                                repository.resetPinFailedAttempts()
                                repository.setPinLockoutUntil(0L)
                                newPinText = ""
                                confirmPinText = ""
                                errorMessage = ""
                                successMessage = "PIN updated successfully"
                            } else {
                                errorMessage = "Could not save PIN. Please try again."
                                successMessage = ""
                            }
                        }
                    },
                )
            }

            Column {
                com.s4.ui.ActionButton(
                    label = if (isChange) "Update PIN" else "Set PIN",
                    loadingLabel = "Please wait…",
                    busy = isSubmitting,
                    enabled = !isSubmitting,
                    onClick = {
                        if (isSubmitting) return@ActionButton
                        when (val submit = decidePinChangeSubmit(repository, mode, newPinText, confirmPinText)) {
                            PinChangeSubmit.Incomplete -> {
                                errorMessage = "PIN must be exactly 6 digits."
                                successMessage = ""
                            }
                            PinChangeSubmit.Mismatch -> {
                                errorMessage = "PINs do not match."
                                successMessage = ""
                            }
                            is PinChangeSubmit.Refresh -> {
                                mode = submit.mode
                                errorMessage = ""
                                successMessage = ""
                            }
                            // Require current PIN verification before change
                            PinChangeSubmit.VerifyCurrent -> showVerifyDialog = true
                            is PinChangeSubmit.Locked -> {
                                val seconds = (submit.remainingMs / 1000L).coerceAtLeast(1L)
                                errorMessage = "Too many failed attempts. PIN locked for $seconds s."
                                successMessage = ""
                            }
                            PinChangeSubmit.Create -> {
                                // No PIN can be verified: saved sessions are erased
                                // before the new PIN is set (createPin).
                                val newPin = newPinText
                                val pinManager = PinManager()
                                isSubmitting = true
                                scope.launch {
                                    val saved = withContext(Dispatchers.Default) {
                                        createPin(repository, pinManager, newPin, eraseSessions)
                                    }
                                    isSubmitting = false
                                    if (saved) {
                                        mode = resolvePinChangeMode(repository)
                                        newPinText = ""
                                        confirmPinText = ""
                                        errorMessage = ""
                                        successMessage = "PIN set successfully"
                                    } else {
                                        errorMessage = "Could not save PIN. Please try again."
                                        successMessage = ""
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                TextAction(
                    label = "Back",
                    onClick = onBack,
                    tone = ActionTone.Quiet,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
