/*
 * Copyright (C) 2026 The Airgate project contributors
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

import com.s4.data.crypto.JvmPrefsCrypto
import com.s4.data.crypto.JvmThrottleKeys
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinLockoutPolicy
import com.s4.data.repository.PinRepository
import com.s4.data.repository.ProtectedPrefsStore
import com.s4.data.session.SessionStore
import com.s4.model.StampingSession
import com.s4.testutil.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Branch coverage for the unlock-screen submit decision. The unlock screen and
 * the verify dialog share [resolvePinGate], so they can never disagree about a
 * PIN's state. The contract under test:
 *
 *  1. no PIN configured       -> NoPinConfigured, verification never runs
 *  2. PIN set, unreadable     -> PinUnreadable, verification never runs
 *     (never an empty-hash verify, never a counted failure)
 *  3. PIN set, readable, OK   -> Unlock
 *  4. PIN set, readable, bad  -> IncorrectPin
 */
class AuthPinSubmitDecisionTest {

    private val prefs = InMemorySharedPreferences()
    private val repository = PinRepository(prefs, JvmPrefsCrypto(), JvmThrottleKeys()) { 0L }

    private val acceptAll: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> true }
    private val rejectAll: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> false }

    private fun corruptPinMaterial() {
        prefs.edit()
            .putString("pin_record", "enc:broken")
            .apply()
    }

    private fun setReadablePin(pin: String = "123456") {
        val pinManager = PinManager()
        val salt = pinManager.generateSalt()
        repository.savePin(pinManager.hashPin(pin, salt), salt, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM)
    }

    @Test
    fun `no configured pin resolves to NoPinConfigured`() {
        assertFalse(repository.isPinSet())
        assertEquals(
            AuthPinSubmitDecision.NoPinConfigured,
            decideAuthPinSubmit(repository, acceptAll, "123456")
        )
    }

    @Test
    fun `no configured pin never reaches verification`() {
        var verified = false
        val spy: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ ->
            verified = true
            true
        }

        decideAuthPinSubmit(repository, spy, "123456")

        assertFalse("nothing to verify against when no PIN is configured", verified)
    }

    @Test
    fun `unreadable pin material resolves to PinUnreadable`() {
        corruptPinMaterial()
        assertTrue(repository.isPinSet())
        assertFalse(repository.isPinUsable())

        assertEquals(
            AuthPinSubmitDecision.PinUnreadable,
            decideAuthPinSubmit(repository, acceptAll, "123456")
        )
    }

    @Test
    fun `unreadable pin material never verifies against an empty hash`() {
        corruptPinMaterial()
        var verified = false
        val spy: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ ->
            verified = true
            true
        }

        val outcome = decideAuthPinSubmit(repository, spy, "123456")

        assertEquals(AuthPinSubmitDecision.PinUnreadable, outcome)
        assertFalse(
            "an unreadable store must never be verified against an empty hash",
            verified
        )
    }

    @Test
    fun `unreadable pin material is neither an unlock nor a counted failure`() {
        corruptPinMaterial()

        val outcome = decideAuthPinSubmit(repository, acceptAll, "123456")

        assertTrue(outcome is AuthPinSubmitDecision.PinUnreadable)
        assertTrue(outcome !is AuthPinSubmitDecision.Unlock)
        assertTrue(outcome !is AuthPinSubmitDecision.IncorrectPin)
    }

    @Test
    fun `plaintext pin material fails closed as PinUnreadable`() {
        // A plaintext (non-"enc:") value under a protected key carries no
        // integrity binding and is indistinguishable from tampering, so it must
        // fail closed exactly like a corrupt blob.
        prefs.edit()
            .putString("pin_hash", "not-a-blob")
            .putString("pin_salt", "also-not-a-blob")
            .apply()

        assertTrue(repository.isPinSet())
        assertFalse(repository.isPinUsable())
        assertEquals(
            AuthPinSubmitDecision.PinUnreadable,
            decideAuthPinSubmit(repository, acceptAll, "123456")
        )
    }

    @Test
    fun `a partially corrupted pin store fails closed as PinUnreadable`() {
        setReadablePin("123456")
        // Break the single credential record; incomplete/unreadable material is
        // still unreadable — never a wrong guess.
        prefs.edit().putString("pin_record", "enc:broken").apply()

        assertTrue(repository.isPinSet())
        assertFalse(repository.isPinUsable())
        assertEquals(
            AuthPinSubmitDecision.PinUnreadable,
            decideAuthPinSubmit(repository, acceptAll, "123456")
        )
    }

    @Test
    fun `correct pin on a readable store resolves to Unlock`() {
        setReadablePin("123456")
        val pinManager = PinManager()

        assertEquals(
            AuthPinSubmitDecision.Unlock,
            decideAuthPinSubmit(repository, pinManager::verifyPin, "123456")
        )
    }

    @Test
    fun `incorrect pin on a readable store resolves to IncorrectPin`() {
        setReadablePin("123456")
        val pinManager = PinManager()

        assertEquals(
            AuthPinSubmitDecision.IncorrectPin,
            decideAuthPinSubmit(repository, pinManager::verifyPin, "000000")
        )
    }

    @Test
    fun `a readable store with a rejecting verifier is IncorrectPin`() {
        setReadablePin("123456")

        assertEquals(
            AuthPinSubmitDecision.IncorrectPin,
            decideAuthPinSubmit(repository, rejectAll, "123456")
        )
    }

    @Test
    fun `the stored material is what a correct pin is verified against`() {
        val pinManager = PinManager()
        val salt = pinManager.generateSalt()
        val hash = pinManager.hashPin("246810", salt)
        repository.savePin(hash, salt, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM)

        var capturedSalt: ByteArray? = null
        var capturedHash: ByteArray? = null
        val spy: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, s, h, _, _ ->
            capturedSalt = s
            capturedHash = h
            true
        }

        assertEquals(
            AuthPinSubmitDecision.Unlock,
            decideAuthPinSubmit(repository, spy, "246810")
        )
        assertEquals(salt.toList(), capturedSalt?.toList())
        assertEquals(hash.toList(), capturedHash?.toList())
    }

    @Test
    fun `short typed pin is Incomplete, never a wrong PIN`() {
        // #2: a short entry was never a PIN guess, so it is not decided (or
        // counted) as an incorrect PIN.
        setReadablePin("123456")
        val pinManager = PinManager()

        assertEquals(
            AuthPinSubmitDecision.Incomplete,
            decideAuthPinSubmit(repository, pinManager::verifyPin, "12")
        )
    }

    // --- #2: only a complete 6-digit PIN is verified or counted ---

    private val notAPin = listOf("", "1", "12345", "1234567", "12345a")

    @Test
    fun `an entry that is not exactly 6 digits is Incomplete and never verified`() {
        setReadablePin()
        var verified = false
        val spy: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> verified = true; false }

        for (entry in notAPin) {
            assertEquals("'$entry'", AuthPinSubmitDecision.Incomplete, decideAuthPinSubmit(repository, spy, entry))
        }
        assertFalse(verified)
    }

    @Test
    fun `an empty, short or over-length entry does not change the failed-attempt counter`() {
        setReadablePin()

        repeat(PinLockoutPolicy.MAX_ATTEMPTS) {
            for (entry in notAPin) submitPinAttempt(repository, rejectAll, entry)
        }

        assertEquals(0, repository.getPinFailedAttempts())
        assertEquals(0L, repository.getPinLockoutRemainingMs())
    }

    @Test
    fun `a complete wrong PIN is counted and locks at the threshold`() {
        setReadablePin()

        repeat(PinLockoutPolicy.MAX_ATTEMPTS - 1) {
            assertEquals(AuthPinSubmitDecision.IncorrectPin, submitPinAttempt(repository, rejectAll, "000000").decision)
        }
        val last = submitPinAttempt(repository, rejectAll, "000000")

        assertEquals(PinLockoutPolicy.MAX_ATTEMPTS, last.attempts)
        assertTrue(repository.getPinLockoutRemainingMs() > 0L)
    }

    @Test
    fun `no PIN is verified or counted while a lockout is in force`() {
        setReadablePin()
        repeat(PinLockoutPolicy.MAX_ATTEMPTS) { submitPinAttempt(repository, rejectAll, "000000") }
        var verified = false
        val spy: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> verified = true; true }

        val result = submitPinAttempt(repository, spy, "123456")

        assertEquals(AuthPinSubmitDecision.Locked, result.decision)
        assertFalse(verified)
        assertEquals(PinLockoutPolicy.MAX_ATTEMPTS, repository.getPinFailedAttempts())
    }

    @Test
    fun `a right PIN clears the counter`() {
        setReadablePin()
        submitPinAttempt(repository, rejectAll, "000000")

        assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(repository, acceptAll, "123456").decision)
        assertEquals(0, repository.getPinFailedAttempts())
    }

    @Test
    fun `a PIN is not checked when its attempt cannot be stored`() {
        setReadablePin()
        var verified = false
        val spy: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> verified = true; false }
        prefs.failingCommits = setOf(prefs.commits + 1)

        val result = submitPinAttempt(repository, spy, "000000")

        assertEquals(AuthPinSubmitDecision.Unrecorded, result.decision)
        assertFalse("a guess must not be checked unless its failure is on disk", verified)
    }

    @Test
    fun `a PIN typed in another digit script, as setup accepts, can be entered`() {
        val pin = "١٢٣٤٥٦" // Arabic-Indic digits 1 to 6
        setReadablePin(pin)

        assertEquals(pin, sanitizePinInput(pin))
        assertTrue(isCompletePin(pin))
        assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(repository, PinManager()::verifyPin, pin).decision)
    }

    @Test
    fun `PIN input keeps digits only and at most 6 of them`() {
        assertEquals("123456", sanitizePinInput("1234567"))
        assertEquals("123", sanitizePinInput("1a2b3"))
        assertTrue(isCompletePin("123456"))
        assertFalse(isCompletePin("1234567"))
    }

    @Test
    fun `Unlock is enabled only for a complete PIN`() {
        assertFalse(canSubmitAuthPin(AuthPinMode.Unlock, 0L, ""))
        assertFalse(canSubmitAuthPin(AuthPinMode.Unlock, 0L, "12345"))
        assertTrue(canSubmitAuthPin(AuthPinMode.Unlock, 0L, "123456"))
    }

    // --- #6: an unreadable PIN does not skip or reset the lockout ---

    @Test
    fun `a lockout blocks re-provisioning and setup as well as unlocking`() {
        assertFalse(canSubmitAuthPin(AuthPinMode.Unreadable, 1_000L, ""))
        assertFalse(canSubmitAuthPin(AuthPinMode.Setup, 1_000L, "123456"))
        assertFalse(canSubmitAuthPin(AuthPinMode.Unlock, 1_000L, "123456"))
        assertTrue(canSubmitAuthPin(AuthPinMode.Unreadable, 0L, ""))
    }

    @Test
    fun `re-provisioning an unreadable PIN keeps the counter and the lockout`() {
        setReadablePin()
        repeat(PinLockoutPolicy.MAX_ATTEMPTS) { submitPinAttempt(repository, rejectAll, "000000") }
        val lockedUntil = repository.getPinLockoutUntil()
        corruptPinMaterial()

        assertTrue(createPin(repository, PinManager(), "654321") { true })

        assertTrue(repository.isPinUsable())
        assertEquals(PinLockoutPolicy.MAX_ATTEMPTS, repository.getPinFailedAttempts())
        assertEquals(lockedUntil, repository.getPinLockoutUntil())
        assertTrue(repository.getPinLockoutRemainingMs() > 0L)
    }

    // --- GHSA-3q5x-qqr4-5g5h: a PIN set without the old one never opens old sessions ---

    private fun sessionStore() = SessionStore(prefs, ProtectedPrefsStore(prefs, JvmPrefsCrypto()), nowProvider = { 1_000L })

    private val stampingSession = StampingSession(
        threshold = 2,
        shareCount = 3,
        shares = listOf("a", "b", "c"),
        seedWordCount = 12,
        fingerprint = "f",
        passphraseUsed = false,
        passphraseLocation = "",
        createdAt = 1_000L,
    )

    @Test
    fun `replacing an unreadable PIN erases the sessions saved under the old one`() {
        setReadablePin()
        val sessions = sessionStore()
        val code = sessions.save(stampingSession)!!
        corruptPinMaterial()

        assertTrue(createPin(repository, PinManager(), "654321", sessions::wipeAll))

        assertNull("a session saved under the old PIN must not open under the new one", sessions.load(code))
        assertTrue(sessions.storedCodes().isEmpty())
    }

    @Test
    fun `setting a PIN over a missing PIN record erases leftover sessions`() {
        val sessions = sessionStore()
        val code = sessions.save(stampingSession)!!
        assertFalse(repository.isPinSet())

        assertTrue(createPin(repository, PinManager(), "654321", sessions::wipeAll))

        assertNull(sessions.load(code))
    }

    @Test
    fun `no PIN is set when the sessions cannot be erased`() {
        corruptPinMaterial()

        assertFalse(createPin(repository, PinManager(), "654321") { false })
        assertFalse("the unreadable PIN must not be replaced", repository.isPinUsable())
    }
}
