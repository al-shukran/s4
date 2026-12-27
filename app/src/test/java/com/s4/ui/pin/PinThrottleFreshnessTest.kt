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

import com.s4.data.crypto.JvmPrefsCrypto
import com.s4.data.crypto.JvmThrottleKeys
import com.s4.data.crypto.PinManager
import com.s4.data.crypto.PrefsCrypto
import com.s4.data.repository.PinLockoutPolicy
import com.s4.data.repository.PinRepository
import com.s4.data.repository.ProtectedPrefsStore
import com.s4.testutil.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * S4-53-01 and S4-53-02: with write access to the prefs file only (no use of
 * the app's Keystore keys), deleting, replaying or editing the stored throttle
 * state never lowers the lockout, and fail closed means the longest lockout.
 */
class PinThrottleFreshnessTest {

    private val prefs = InMemorySharedPreferences()
    private var phoneLocked = false

    /** The PIN key, unusable while [phoneLocked], as on a locked phone (#28). */
    private val crypto = object : PrefsCrypto {
        private val inner = JvmPrefsCrypto()
        private fun unlocked() = inner.also { check(!phoneLocked) }
        override fun encrypt(data: ByteArray, aad: ByteArray) = unlocked().encrypt(data, aad)
        override fun decrypt(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray) = unlocked().decrypt(ciphertext, iv, aad)
        override fun hmac(data: ByteArray) = unlocked().hmac(data)
    }

    private fun lockPhone(locked: Boolean) {
        phoneLocked = locked
        keys.unavailable = locked
    }
    private var elapsed = 1_000L
    private var checks = 0
    private val wrong: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> checks++; false }

    private var keys = JvmThrottleKeys()

    private fun repo() = PinRepository(prefs, crypto, keys) { elapsed }

    @Before
    fun setUp() {
        ProtectedPrefsStore.consumeProcessTamperFlag()
        val pm = PinManager(iterations = 1)
        val salt = pm.generateSalt()
        assertTrue(repo().savePin(pm.hashPin("135790", salt, 1), salt, 1, PinManager.DEFAULT_ALGORITHM))
    }

    /** Submits wrong PINs, waiting out every lockout, until [attempts] failures are stored. */
    private fun failUntil(r: PinRepository, attempts: Int) {
        while (r.getPinFailedAttempts() < attempts) {
            val left = r.getPinLockoutRemainingMs()
            if (left > 0) elapsed += left + 1
            submitPinAttempt(r, wrong, "000000")
        }
    }

    private fun assertLongestLockout(r: PinRepository) {
        assertTrue(
            "lockout must be the longest one, was ${r.getPinLockoutRemainingMs()} ms",
            r.getPinLockoutRemainingMs() >= PinLockoutPolicy.MAX_LOCKOUT_MS - 1_000L,
        )
    }

    @Test
    fun `a deleted throttle record keeps the lockout and no PIN is checked`() {
        failUntil(repo(), 20)
        prefs.edit().remove("pin_throttle").commit()

        val restarted = repo()
        checks = 0
        val result = submitPinAttempt(restarted, wrong, "000001")

        assertEquals(AuthPinSubmitDecision.Locked, result.decision)
        assertEquals("no PIN may be checked", 0, checks)
        assertLongestLockout(restarted)
    }

    @Test
    fun `an older throttle record put back keeps the lockout`() {
        val r = repo()
        failUntil(r, 1)
        val afterOne = prefs.getString("pin_throttle", null)!!
        failUntil(r, 20)
        prefs.edit().putString("pin_throttle", afterOne).commit()

        val restarted = repo()
        checks = 0
        val result = submitPinAttempt(restarted, wrong, "000001")

        assertEquals(AuthPinSubmitDecision.Locked, result.decision)
        assertEquals(0, checks)
        assertTrue(restarted.getPinFailedAttempts() >= 17)
        assertLongestLockout(restarted)
    }

    @Test
    fun `the record of a cleared counter put back after new failures keeps the lockout`() {
        val r = repo()
        val pm = PinManager(iterations = 1)
        val right: (String, ByteArray, ByteArray, Int, String) -> Boolean = { p, s, h, i, a -> pm.verifyPin(p, s, h, i, a) }
        assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(r, right, "135790").decision)
        val cleared = prefs.getString("pin_throttle", null)
        failUntil(r, 20)
        if (cleared == null) prefs.edit().remove("pin_throttle").commit() else prefs.edit().putString("pin_throttle", cleared).commit()

        val restarted = repo()
        assertEquals(AuthPinSubmitDecision.Locked, submitPinAttempt(restarted, wrong, "000001").decision)
        assertLongestLockout(restarted)
    }

    @Test
    fun `an edited throttle record fails closed at the longest lockout`() {
        failUntil(repo(), 20)
        prefs.edit().putString("pin_throttle", "enc:AAAA:BBBB:CCCC").commit()

        assertLongestLockout(repo())
    }

    @Test
    fun `an edited clock anchor fails closed at the longest lockout`() {
        failUntil(repo(), 20)
        prefs.edit().putString("monotonic_clock", "enc:AAAA:BBBB:CCCC").commit()

        assertLongestLockout(repo())
    }

    @Test
    fun `an older clock anchor put back never shortens the lockout`() {
        val r = repo()
        failUntil(r, PinLockoutPolicy.MAX_ATTEMPTS)
        val anchor = prefs.getString("monotonic_clock", null)!!
        failUntil(r, 20)
        val before = r.getPinLockoutRemainingMs()
        prefs.edit().putString("monotonic_clock", anchor).commit()

        assertTrue(repo().getPinLockoutRemainingMs() >= before)
    }

    @Test
    fun `deleting the throttle record after each lockout gives no more PIN checks than waiting`() {
        fun checksInOneDay(attack: Boolean): Int {
            checks = 0
            val end = elapsed + 24L * 3_600_000L
            var r = repo()
            while (elapsed < end && checks < 10_000) {
                val left = r.getPinLockoutRemainingMs()
                if (left > 0) {
                    if (attack) {
                        prefs.edit().remove("pin_throttle").commit()
                        r = repo()
                    }
                    elapsed += if (attack) 690 else left
                    continue
                }
                submitPinAttempt(r, wrong, "000000")
                elapsed += 690
            }
            return checks
        }
        val honest = checksInOneDay(attack = false)
        val attack = checksInOneDay(attack = true)

        assertTrue("attack gave $attack checks, waiting gave $honest", attack <= honest)
    }

    // --- the honest owner is never locked out ---

    private val right: (String, ByteArray, ByteArray, Int, String) -> Boolean = { p, s, h, i, a ->
        PinManager(iterations = 1).verifyPin(p, s, h, i, a)
    }

    private fun assertOpen(r: PinRepository) {
        assertEquals(0, r.getPinFailedAttempts())
        assertEquals(0L, r.getPinLockoutRemainingMs())
        assertFalse("nothing may read as tampered", ProtectedPrefsStore.consumeProcessTamperFlag())
    }

    @Test
    fun `setup and a correct PIN write an explicit cleared record`() {
        assertTrue("setup writes the record", prefs.contains("pin_throttle"))
        assertOpen(repo())

        val r = repo()
        failUntil(r, 3)
        assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(r, right, "135790").decision)

        assertTrue("a correct PIN writes the record", prefs.contains("pin_throttle"))
        assertOpen(repo())
        assertEquals(AuthPinSubmitDecision.IncorrectPin, submitPinAttempt(repo(), wrong, "000000").decision)
    }

    private fun pinRecord() = ProtectedPrefsStore(prefs, crypto).readProtectedValueOrNull("pin_record")!!

    /** An install of v0.2.1 or earlier: a v1 PIN record, [throttle] in the old form or none, no throttle key. */
    private fun oldInstall(throttle: String?): PinRepository {
        prefs.edit().remove("pin_throttle").commit()
        ProtectedPrefsStore(prefs, crypto).protectedPutString("pin_record", "v1:" + pinRecord().substringAfter(':'))
        if (throttle != null) ProtectedPrefsStore(prefs, crypto).protectedPutString("pin_throttle", throttle)
        keys = JvmThrottleKeys()
        return repo()
    }

    @Test
    fun `an install from before the fix with no throttle record is not locked and is migrated`() {
        val r = oldInstall(null)

        assertOpen(r)
        assertTrue("the record is written in the current form", keys.exists(0) || keys.exists(1))
        assertOpen(repo())
        assertEquals(AuthPinSubmitDecision.IncorrectPin, submitPinAttempt(repo(), wrong, "000000").decision)
    }

    @Test
    fun `an install from before the fix keeps its count and lockout`() {
        assertEquals(3, oldInstall("3:0").getPinFailedAttempts())
        assertFalse(ProtectedPrefsStore.consumeProcessTamperFlag())

        val deadline = repo().getMonotonicNow() + 600_000L
        val locked = oldInstall("9:$deadline")
        assertEquals(9, locked.getPinFailedAttempts())
        assertEquals(600_000L, locked.getPinLockoutRemainingMs())
        assertFalse(ProtectedPrefsStore.consumeProcessTamperFlag())
    }

    @Test
    fun `the record from before the fix put back after the migration fails closed`() {
        oldInstall(null)
        failUntil(repo(), 20)
        ProtectedPrefsStore(prefs, crypto).protectedPutString("pin_throttle", "0:0")

        assertLongestLockout(repo())
    }

    // --- the PIN record says whether a current throttle record must exist ---

    @Test
    fun `a v2 PIN record without a throttle record or key locks for the longest time`() {
        failUntil(repo(), 8)
        prefs.edit().remove("pin_throttle").commit()
        keys = JvmThrottleKeys()

        assertLongestLockout(repo())
        assertTrue(ProtectedPrefsStore.consumeProcessTamperFlag())
    }

    @Test
    fun `a v2 PIN record with a two-field throttle record and no key locks for the longest time`() {
        oldInstall("3:0").getPinFailedAttempts()
        ProtectedPrefsStore(prefs, crypto).protectedPutString("pin_throttle", "3:0")
        keys = JvmThrottleKeys()

        assertLongestLockout(repo())
    }

    @Test
    fun `an old install is converted once and its PIN still verifies`() {
        assertEquals(3, oldInstall("3:0").getPinFailedAttempts())
        assertTrue("the PIN record is v2", pinRecord().startsWith("v2:"))
        assertEquals(3, repo().getPinFailedAttempts())
        assertFalse(ProtectedPrefsStore.consumeProcessTamperFlag())
        assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(repo(), right, "135790").decision)

        prefs.edit().remove("pin_throttle").commit()
        keys = JvmThrottleKeys()
        assertLongestLockout(repo())
    }

    @Test
    fun `an old install whose PIN record cannot be read now is locked and nothing is written`() {
        oldInstall(null)
        val before = prefs.all.toMap()
        phoneLocked = true

        assertLongestLockout(repo())
        assertEquals(before, prefs.all.toMap())
        assertFalse(keys.exists(0) || keys.exists(1))

        phoneLocked = false
        assertOpen(repo())
    }

    @Test
    fun `an unreadable PIN is not an old install`() {
        oldInstall(null)
        prefs.edit().putString("pin_record", "enc:AAAA:BBBB:CCCC").commit()
        assertLongestLockout(repo())

        prefs.edit().remove("pin_record").remove("pin_throttle").putString("pin_hash", "x").putString("pin_salt", "x").commit()
        keys = JvmThrottleKeys()
        assertLongestLockout(repo())
    }

    // --- the throttle record belongs to one PIN record and one clock value ---

    @Test
    fun `a PIN record other than the one the throttle was written with locks for the longest time`() {
        failUntil(repo(), 8)
        val first = prefs.getString("pin_record", null)
        prefs.edit().remove("pin_record").remove("pin_throttle").commit()
        keys = JvmThrottleKeys()
        assertTrue(createPin(repo(), PinManager(), "246802") { true })
        prefs.edit().putString("pin_record", first).commit()

        checks = 0
        assertEquals(AuthPinSubmitDecision.Locked, submitPinAttempt(repo(), wrong, "000001").decision)
        assertEquals(0, checks)
        assertLongestLockout(repo())
    }

    /** One wrong PIN while the stored clock value is [during]; the value from before is stored again after it. */
    private fun assertClockValueBound(during: (first: String) -> String?) {
        val r = repo()
        failUntil(r, PinLockoutPolicy.MAX_ATTEMPTS)
        val first = prefs.getString("monotonic_clock", null)!!
        failUntil(r, 19)
        val latest = prefs.getString("monotonic_clock", null)
        elapsed = 500L // reboot
        val rebooted = repo()
        elapsed += rebooted.getPinLockoutRemainingMs() + 1
        assertEquals(0L, rebooted.getPinLockoutRemainingMs())

        prefs.edit().putString("monotonic_clock", during(first)).commit()
        submitPinAttempt(repo(), wrong, "000001")
        prefs.edit().putString("monotonic_clock", latest).commit()

        checks = 0
        assertEquals(AuthPinSubmitDecision.Locked, submitPinAttempt(repo(), wrong, "000002").decision)
        assertEquals(0, checks)
        assertLongestLockout(repo())
    }

    @Test
    fun `a lockout set without a stored clock value does not end when one is stored`() = assertClockValueBound { null }

    @Test
    fun `a lockout set at an earlier clock value does not end when a later one is stored`() = assertClockValueBound { it }

    @Test
    fun `a missing clock value locks for the longest time`() {
        failUntil(repo(), PinLockoutPolicy.MAX_ATTEMPTS)
        prefs.edit().remove("monotonic_clock").commit()

        assertLongestLockout(repo())
    }

    @Test
    fun `a lockout and the clock value it is measured from are written in one commit`() {
        val r = repo()
        failUntil(r, PinLockoutPolicy.MAX_ATTEMPTS - 1)
        val before = prefs.commits

        submitPinAttempt(r, wrong, "000000")

        assertTrue(r.getPinLockoutRemainingMs() > 0L)
        assertEquals(1, prefs.commits - before)
    }

    // --- #85: time that passed since a reboot stays counted ---

    @Test
    fun `a lockout keeps counting down across app restarts after a reboot`() {
        failUntil(repo(), PinLockoutPolicy.MAX_ATTEMPTS)
        val full = repo().getPinLockoutRemainingMs()

        elapsed = 500L // reboot
        assertEquals("a reboot does not shorten the lockout", full, repo().getPinLockoutRemainingMs())
        elapsed += 10_000L
        assertEquals(full - 10_000L, repo().getPinLockoutRemainingMs())
        elapsed += 5_000L
        assertEquals(full - 15_000L, repo().getPinLockoutRemainingMs())

        elapsed = 100L // another reboot never counts more than the time that passed
        val left = repo().getPinLockoutRemainingMs()
        assertTrue("was $left ms", left in full - 15_000L..full)
        elapsed += left - 1L
        assertEquals(1L, repo().getPinLockoutRemainingMs())
        assertEquals(PinLockoutPolicy.MAX_ATTEMPTS, repo().getPinFailedAttempts())
        assertFalse(ProtectedPrefsStore.consumeProcessTamperFlag())
    }

    @Test
    fun `the clock value is stored once after a reboot, in one commit with the throttle record`() {
        failUntil(repo(), PinLockoutPolicy.MAX_ATTEMPTS)
        val clockValue = prefs.getString("monotonic_clock", null)
        val throttle = prefs.getString("pin_throttle", null)
        val before = prefs.commits

        elapsed = 500L // reboot
        repeat(3) {
            repo().getPinLockoutRemainingMs()
            elapsed += 1_000L
        }

        assertEquals(1, prefs.commits - before)
        assertFalse(clockValue == prefs.getString("monotonic_clock", null))
        assertFalse(throttle == prefs.getString("pin_throttle", null))
    }

    @Test
    fun `a failed write of the clock value after a reboot does not shorten the lockout`() {
        failUntil(repo(), PinLockoutPolicy.MAX_ATTEMPTS)
        val full = repo().getPinLockoutRemainingMs()
        prefs.failingCommits = setOf(prefs.commits + 1)

        elapsed = 500L // reboot
        assertEquals(full, repo().getPinLockoutRemainingMs())
        assertEquals(full, repo().getPinLockoutRemainingMs())
        assertEquals(PinLockoutPolicy.MAX_ATTEMPTS, repo().getPinFailedAttempts())
    }

    @Test
    fun `an unusable Keystore locks for now without writing or reading as tampered`() {
        val r = repo()
        failUntil(r, 2)
        val stored = prefs.getString("pin_throttle", null)
        keys.unavailable = true

        assertLongestLockout(repo())
        assertEquals(AuthPinSubmitDecision.Locked, submitPinAttempt(repo(), wrong, "000000").decision)
        assertEquals("nothing is written", stored, prefs.getString("pin_throttle", null))
        assertFalse(ProtectedPrefsStore.consumeProcessTamperFlag())

        keys.unavailable = false
        assertEquals(2, repo().getPinFailedAttempts())
        assertEquals(0L, repo().getPinLockoutRemainingMs())
    }

    @Test
    fun `a failed write after a correct PIN leaves a valid record`() {
        val r = repo()
        failUntil(r, 2)
        prefs.failingCommits = setOf(prefs.commits + 1)

        assertFalse(r.resetPinFailedAttempts())
        ProtectedPrefsStore.consumeProcessTamperFlag() // a failed commit latches it
        assertTrue(prefs.contains("pin_throttle"))
        assertTrue(repo().getPinFailedAttempts() <= 2)
        assertFalse("the record left behind reads as valid", ProtectedPrefsStore.consumeProcessTamperFlag())
    }

    @Test
    fun `a phone that locks while a correct PIN is checked leaves a valid record`() {
        val lockingRight: (String, ByteArray, ByteArray, Int, String) -> Boolean = { p, s, h, i, a ->
            lockPhone(true) // the PIN check takes about 0.7 s on a phone
            right(p, s, h, i, a)
        }
        // Each stored failure moves the record to the other key slot: cover both.
        repeat(2) {
            submitPinAttempt(repo(), wrong, "000000")
            assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(repo(), lockingRight, "135790").decision)
            lockPhone(false)

            val reopened = repo()
            assertEquals(0L, reopened.getPinLockoutRemainingMs())
            assertTrue(reopened.getPinFailedAttempts() <= PinLockoutPolicy.MAX_ATTEMPTS)
            assertFalse("nothing may read as tampered", ProtectedPrefsStore.consumeProcessTamperFlag())
            assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(reopened, right, "135790").decision)
        }
    }

    @Test
    fun `no PIN set with a throttle key and no record is not locked`() {
        // A first setup whose commit did not reach the disk leaves only the key.
        prefs.edit().remove("pin_record").remove("pin_throttle").commit()

        assertOpen(repo())
    }
}
