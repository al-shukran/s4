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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinLockoutPolicy
import com.s4.data.repository.PinRepository
import com.s4.ui.ShieldDialogWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PinVerifyDialog(
    repository: PinRepository,
    title: String,
    description: String,
    confirmLabel: String = "Verify",
    onDismiss: () -> Unit,
    onVerified: () -> Unit,
) {
    var pinText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(repository.getMonotonicNow()) }
    var lockoutUntil by remember { mutableLongStateOf(repository.getPinLockoutUntil()) }
    var isVerifying by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val remainingLockedMs = (lockoutUntil - now).coerceAtLeast(0L)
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            ShieldDialogWindow()
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = description,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (isLocked) {
                    Text(
                        text = "Too many failed attempts. PIN locked for $remainingSeconds s.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = { input ->
                            pinText = sanitizePinInput(input)
                            errorMessage = ""
                        },
                        label = { Text("PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        isError = errorMessage.isNotEmpty(),
                        supportingText = if (errorMessage.isNotEmpty()) {
                            { Text(errorMessage, color = MaterialTheme.colorScheme.error) }
                        } else null,
                        modifier = Modifier
                            // Masking hides the digits on screen only (#26).
                            .secretInputSemantics(stringResource(R.string.secret_hidden_format, "PIN"))
                            .fillMaxWidth()
                            .testTag("pinVerifyInput"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isLocked || isVerifying || !isCompletePin(pinText)) return@Button
                    val pinToVerify = pinText
                    val pinManager = PinManager()
                    isVerifying = true
                    scope.launch(Dispatchers.Main) {
                        val result = withContext(Dispatchers.Default) {
                            submitPinAttempt(repository, pinManager::verifyPin, pinToVerify)
                        }
                        isVerifying = false
                        now = repository.getMonotonicNow()
                        lockoutUntil = result.lockoutUntil
                        when (result.decision) {
                            is AuthPinSubmitDecision.NoPinConfigured -> errorMessage = "No PIN configured."
                            is AuthPinSubmitDecision.PinUnreadable -> errorMessage = "PIN data is unreadable. Action blocked."
                            is AuthPinSubmitDecision.Incomplete -> errorMessage = "PIN must be exactly 6 digits."
                            is AuthPinSubmitDecision.Locked -> Unit
                            is AuthPinSubmitDecision.Unrecorded -> errorMessage = "The PIN could not be checked. Please try again."
                            is AuthPinSubmitDecision.IncorrectPin -> {
                                errorMessage = "Incorrect PIN. Attempt ${result.attempts.coerceAtMost(PinLockoutPolicy.MAX_ATTEMPTS)} of ${PinLockoutPolicy.MAX_ATTEMPTS}."
                            }
                            is AuthPinSubmitDecision.Unlock -> onVerified()
                        }
                    }
                },
                enabled = !isLocked && !isVerifying && isCompletePin(pinText),
                modifier = Modifier
                    .height(46.dp)
                    .testTag("pinVerifyConfirm"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(confirmLabel, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
