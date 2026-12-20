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

import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinRepository

internal sealed class PinGateDecision {
    data object NoPinConfigured : PinGateDecision()
    data object PinUnreadable : PinGateDecision()
    data class Verify(
        val expectedHash: ByteArray,
        val salt: ByteArray,
        val iterations: Int,
        val algorithm: String,
    ) : PinGateDecision()
}

internal fun resolvePinGate(repository: PinRepository): PinGateDecision {
    if (!repository.isPinSet()) return PinGateDecision.NoPinConfigured
    val pinData = repository.getPinData() ?: return PinGateDecision.PinUnreadable
    return PinGateDecision.Verify(
        expectedHash = pinData.hash,
        salt = pinData.salt,
        iterations = pinData.iterations,
        algorithm = pinData.algorithm,
    )
}

internal sealed class AuthPinSubmitDecision {
    data object Unlock : AuthPinSubmitDecision()
    data object IncorrectPin : AuthPinSubmitDecision()
    data object NoPinConfigured : AuthPinSubmitDecision()
    data object PinUnreadable : AuthPinSubmitDecision()

    /** Not exactly [PIN_LENGTH] digits: never verified, never counted. */
    data object Incomplete : AuthPinSubmitDecision()

    /** A lockout is in force: never verified, never counted. */
    data object Locked : AuthPinSubmitDecision()

    /** The attempt could not be stored, so the PIN was not checked. */
    data object Unrecorded : AuthPinSubmitDecision()
}

/** The PIN is exactly this many digits (setup enforces it). */
internal const val PIN_LENGTH = 6

/**
 * True for a whole PIN: exactly [PIN_LENGTH] digits. A digit is any Unicode
 * decimal digit ([Char.isDigit]), as setup has always accepted, so a PIN set
 * with a keyboard that types other digit scripts can still be entered.
 */
internal fun isCompletePin(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it.isDigit() }

/** What a PIN field keeps of typed [input]: digits only, at most [PIN_LENGTH]. */
internal fun sanitizePinInput(input: String): String = input.filter { it.isDigit() }.take(PIN_LENGTH)

internal fun decideAuthPinSubmit(
    repository: PinRepository,
    verifyPin: (String, ByteArray, ByteArray, Int, String) -> Boolean,
    typedPin: String,
): AuthPinSubmitDecision {
    if (!isCompletePin(typedPin)) return AuthPinSubmitDecision.Incomplete
    return when (val decision = resolvePinGate(repository)) {
        is PinGateDecision.NoPinConfigured -> AuthPinSubmitDecision.NoPinConfigured
        is PinGateDecision.PinUnreadable -> AuthPinSubmitDecision.PinUnreadable
        is PinGateDecision.Verify ->
            if (verifyPin(typedPin, decision.salt, decision.expectedHash, decision.iterations, decision.algorithm)) {
                AuthPinSubmitDecision.Unlock
            } else {
                AuthPinSubmitDecision.IncorrectPin
            }
    }
}

/** The outcome of one PIN submission and the throttle state after it. */
internal data class PinAttemptResult(
    val decision: AuthPinSubmitDecision,
    val attempts: Int,
    val lockoutUntil: Long,
)

/**
 * The one path every PIN entry point (unlock screen, verify dialog) submits
 * through, so they count attempts the same way: only a complete PIN checked
 * against a readable verifier while no lockout is in force can change the
 * counter. The attempt is counted as wrong on disk before the PIN is checked,
 * so no PIN is checked unless its failure is stored (a failed write returns
 * [AuthPinSubmitDecision.Unrecorded]); a right PIN then clears the counter and
 * the lockout.
 */
internal fun submitPinAttempt(
    repository: PinRepository,
    verifyPin: (String, ByteArray, ByteArray, Int, String) -> Boolean,
    typedPin: String,
): PinAttemptResult {
    fun current(decision: AuthPinSubmitDecision) =
        PinAttemptResult(decision, repository.getPinFailedAttempts(), repository.getPinLockoutUntil())

    if (repository.getPinLockoutRemainingMs() > 0L) return current(AuthPinSubmitDecision.Locked)
    if (!isCompletePin(typedPin)) return current(AuthPinSubmitDecision.Incomplete)
    val gate = when (val decision = resolvePinGate(repository)) {
        PinGateDecision.NoPinConfigured -> return current(AuthPinSubmitDecision.NoPinConfigured)
        PinGateDecision.PinUnreadable -> return current(AuthPinSubmitDecision.PinUnreadable)
        is PinGateDecision.Verify -> decision
    }
    val counted = repository.recordFailedPinAttempt() ?: return current(AuthPinSubmitDecision.Unrecorded)
    return if (verifyPin(typedPin, gate.salt, gate.expectedHash, gate.iterations, gate.algorithm)) {
        repository.resetPinFailedAttempts()
        PinAttemptResult(AuthPinSubmitDecision.Unlock, 0, 0L)
    } else {
        PinAttemptResult(AuthPinSubmitDecision.IncorrectPin, counted.attempts, counted.lockoutUntil)
    }
}

/** Unlock-screen modes. */
internal enum class AuthPinMode { Setup, Unlock, Unreadable }

/**
 * Whether the unlock screen's button may act. A lockout blocks every mode,
 * including re-provisioning an unreadable PIN and setup, so a lockout cannot
 * be skipped by making the PIN unreadable. Unlock also needs a complete PIN.
 */
internal fun canSubmitAuthPin(mode: AuthPinMode, lockoutRemainingMs: Long, typedPin: String): Boolean = when {
    lockoutRemainingMs > 0L -> false
    mode == AuthPinMode.Unlock -> isCompletePin(typedPin)
    else -> true
}

/** What the Settings PIN screen does with a new PIN. */
internal enum class PinChangeMode {
    /** No PIN is set: the new PIN is set. */
    Set,

    /** The PIN is readable: the current PIN is verified before it is replaced. */
    Change,

    /**
     * The PIN is set but unreadable, so it cannot be verified: the new PIN
     * replaces it as on the unlock screen ([createPin]), which erases saved
     * stamping sessions first and keeps the lockout.
     */
    Replace,
}

internal fun resolvePinChangeMode(repository: PinRepository): PinChangeMode = when (resolvePinGate(repository)) {
    PinGateDecision.NoPinConfigured -> PinChangeMode.Set
    PinGateDecision.PinUnreadable -> PinChangeMode.Replace
    is PinGateDecision.Verify -> PinChangeMode.Change
}

/**
 * Shown wherever a PIN is set without verifying the old one ([createPin]).
 * [createPin] erases sessions before it saves, so they are gone even if the
 * save then fails.
 */
internal const val PIN_REPLACE_WARNING =
    "Your previous PIN could not be read, so a new one is being set. " +
        "Saved stamping sessions are erased first, even if the new PIN cannot be saved."

/** What the Settings PIN screen does when the new PIN is submitted. */
internal sealed class PinChangeSubmit {
    data object Incomplete : PinChangeSubmit()
    data object Mismatch : PinChangeSubmit()

    /** The PIN state differs from the [mode] the screen showed: show it again, act on nothing. */
    data class Refresh(val mode: PinChangeMode) : PinChangeSubmit()

    /** A readable PIN: verify the current PIN first. */
    data object VerifyCurrent : PinChangeSubmit()

    /** A lockout is in force: nothing is erased or set. */
    data class Locked(val remainingMs: Long) : PinChangeSubmit()

    /** No PIN can be verified: set it with [createPin], which erases sessions first. */
    data object Create : PinChangeSubmit()
}

/**
 * Decides a Settings PIN submission. The mode is resolved again here, so a
 * PIN that became readable is never replaced unverified, and one that became
 * unreadable never erases sessions before the warning was shown.
 */
internal fun decidePinChangeSubmit(
    repository: PinRepository,
    shownMode: PinChangeMode,
    newPin: String,
    confirmPin: String,
): PinChangeSubmit {
    if (!isCompletePin(newPin)) return PinChangeSubmit.Incomplete
    if (newPin != confirmPin) return PinChangeSubmit.Mismatch
    val mode = resolvePinChangeMode(repository)
    if (mode != shownMode) return PinChangeSubmit.Refresh(mode)
    if (mode == PinChangeMode.Change) return PinChangeSubmit.VerifyCurrent
    val remainingMs = repository.getPinLockoutRemainingMs()
    if (!canSubmitAuthPin(AuthPinMode.Setup, remainingMs, newPin)) return PinChangeSubmit.Locked(remainingMs)
    return PinChangeSubmit.Create
}

/**
 * Hashes and saves [newPin] as the PIN when no old PIN can be verified (first
 * setup, or replacing a missing or unreadable PIN).
 *
 * Saved stamping sessions are erased first ([eraseSessions]); if that fails,
 * no PIN is set. A session saved under the old PIN must never become readable
 * under a PIN set without it. On a first setup there is nothing to erase.
 *
 * The failed-attempt counter and lockout are left as they are: they are
 * cleared only by a verified PIN, so replacing an unreadable PIN never resets
 * them.
 */
internal fun createPin(
    repository: PinRepository,
    pinManager: PinManager,
    newPin: String,
    eraseSessions: () -> Boolean,
): Boolean {
    if (!isCompletePin(newPin)) return false
    if (!eraseSessions()) return false
    val salt = pinManager.generateSalt()
    val hash = pinManager.hashPin(newPin, salt)
    return pinManager.verifyPin(newPin, salt, hash, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM) &&
        repository.savePin(hash, salt, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM)
}
