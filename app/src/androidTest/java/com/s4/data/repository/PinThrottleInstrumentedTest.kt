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

package com.s4.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.s4.data.crypto.KeystoreThrottleKeys
import com.s4.data.crypto.PinManager
import com.s4.ui.pin.AuthPinSubmitDecision
import com.s4.ui.pin.submitPinAttempt
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * S4-53-01 on the real Android Keystore: deleting or putting back the throttle
 * record of the prefs file never lowers the lockout, and a correct PIN leaves
 * an open record.
 */
@RunWith(AndroidJUnit4::class)
class PinThrottleInstrumentedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val keys = KeystoreThrottleKeys()
    private val prefsName = "pin_throttle_instr"
    private lateinit var prefs: android.content.SharedPreferences
    private var elapsed = 1_000L
    private var checks = 0
    private val wrong: (String, ByteArray, ByteArray, Int, String) -> Boolean = { _, _, _, _, _ -> checks++; false }

    private fun repo() = PinRepository(prefs, null, keys) { elapsed }

    @Before
    fun setUp() {
        ProtectedPrefsStore.consumeProcessTamperFlag()
        keys.delete(0)
        keys.delete(1)
        prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val pm = PinManager(iterations = 1)
        val salt = pm.generateSalt()
        assertTrue(repo().savePin(pm.hashPin("135790", salt, 1), salt, 1, PinManager.DEFAULT_ALGORITHM))
    }

    @After
    fun tearDown() {
        context.deleteSharedPreferences(prefsName)
        keys.delete(0)
        keys.delete(1)
    }

    private fun failUntil(r: PinRepository, attempts: Int) {
        while (r.getPinFailedAttempts() < attempts) {
            val left = r.getPinLockoutRemainingMs()
            if (left > 0) elapsed += left + 1
            submitPinAttempt(r, wrong, "000000")
        }
    }

    private fun assertLockedWithoutCheck() {
        val r = repo()
        checks = 0
        assertEquals(AuthPinSubmitDecision.Locked, submitPinAttempt(r, wrong, "000001").decision)
        assertEquals(0, checks)
        assertTrue(r.getPinLockoutRemainingMs() >= PinLockoutPolicy.MAX_LOCKOUT_MS - 1_000L)
    }

    @Test
    fun aRegeneratedKeyNoLongerVerifiesEarlierTags() {
        val data = "x".toByteArray()
        keys.regenerate(0)
        val first = keys.mac(0, data)!!
        assertArrayEquals(first, keys.mac(0, data))
        keys.regenerate(0)
        assertFalse(first.contentEquals(keys.mac(0, data)!!))
        keys.delete(0)
        assertFalse(keys.exists(0))
        assertNull(keys.mac(0, data))
    }

    @Test
    fun aDeletedThrottleRecordKeepsTheLockout() {
        failUntil(repo(), 20)
        prefs.edit().remove("pin_throttle").commit()

        assertLockedWithoutCheck()
    }

    @Test
    fun anEarlierThrottleRecordPutBackKeepsTheLockout() {
        val r = repo()
        failUntil(r, 1)
        val afterOne = prefs.getString("pin_throttle", null)!!
        failUntil(r, 20)
        prefs.edit().putString("pin_throttle", afterOne).commit()

        assertLockedWithoutCheck()
    }

    @Test
    fun aCorrectPinLeavesAnOpenRecord() {
        val r = repo()
        failUntil(r, 3)
        val pm = PinManager(iterations = 1)
        val right: (String, ByteArray, ByteArray, Int, String) -> Boolean = { p, s, h, i, a -> pm.verifyPin(p, s, h, i, a) }
        assertEquals(AuthPinSubmitDecision.Unlock, submitPinAttempt(r, right, "135790").decision)

        assertTrue(prefs.contains("pin_throttle"))
        val reopened = repo()
        assertEquals(0, reopened.getPinFailedAttempts())
        assertEquals(0L, reopened.getPinLockoutRemainingMs())
        assertFalse(ProtectedPrefsStore.consumeProcessTamperFlag())
    }
}
