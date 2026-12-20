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
import com.s4.data.crypto.PinManager
import com.s4.data.repository.PinRepository
import com.s4.testutil.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #45: Settings > Change PIN must not dead-end on an unreadable PIN record.
 * It cannot verify the old PIN, so it replaces it as the unlock screen does:
 * saved sessions are erased first, and the counter and lockout are kept.
 */
class PinChangeModeTest {

    private val prefs = InMemorySharedPreferences()
    private val repository = PinRepository(prefs, JvmPrefsCrypto()) { 0L }
    private val pinManager = PinManager()

    private fun setReadablePin(pin: String) {
        val salt = pinManager.generateSalt()
        repository.savePin(pinManager.hashPin(pin, salt), salt, PinManager.DEFAULT_ITERATIONS, PinManager.DEFAULT_ALGORITHM)
    }

    @Test
    fun `no PIN is set`() {
        assertEquals(PinChangeMode.Set, resolvePinChangeMode(repository))
    }

    @Test
    fun `a readable PIN is changed after the current PIN is verified`() {
        setReadablePin("123456")
        assertEquals(PinChangeMode.Change, resolvePinChangeMode(repository))
    }

    @Test
    fun `an unreadable PIN record is replaced, not verified`() {
        setReadablePin("123456")
        prefs.edit().putString("pin_record", "enc:broken").apply()
        assertTrue(repository.isPinSet())
        assertFalse(repository.isPinUsable())

        assertEquals(PinChangeMode.Replace, resolvePinChangeMode(repository))
    }

    @Test
    fun `replacing an unreadable PIN erases sessions first and keeps the lockout`() {
        setReadablePin("123456")
        repeat(5) { repository.recordFailedPinAttempt() }
        val attempts = repository.getPinFailedAttempts()
        val lockoutUntil = repository.getPinLockoutUntil()
        prefs.edit().putString("pin_record", "enc:broken").apply()
        assertEquals(PinChangeMode.Replace, resolvePinChangeMode(repository))

        var erased = false
        assertTrue(createPin(repository, pinManager, "654321") { erased = true; true })

        assertTrue("saved sessions are erased before the PIN is replaced", erased)
        assertEquals(PinChangeMode.Change, resolvePinChangeMode(repository))
        assertEquals(attempts, repository.getPinFailedAttempts())
        assertEquals(lockoutUntil, repository.getPinLockoutUntil())
    }

    @Test
    fun `an unreadable PIN is not replaced when sessions cannot be erased`() {
        prefs.edit().putString("pin_record", "enc:broken").apply()
        assertEquals(PinChangeMode.Replace, resolvePinChangeMode(repository))

        assertFalse(createPin(repository, pinManager, "654321") { false })
        assertEquals(PinChangeMode.Replace, resolvePinChangeMode(repository))
    }
}
