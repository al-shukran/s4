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
import android.content.SharedPreferences
import com.s4.data.crypto.KeystoreThrottleKeys
import com.s4.data.crypto.PrefsCrypto
import com.s4.data.crypto.ThrottleKeys

/**
 * Facade over PIN credential material and lockout state.
 */
class PinRepository(
    private val prefs: SharedPreferences,
    crypto: PrefsCrypto? = null,
    throttleKeys: ThrottleKeys = KeystoreThrottleKeys(),
    elapsedRealtimeProvider: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    constructor(context: Context) : this(prefs(context))

    companion object {
        private const val PREFS_NAME = "s4_secure_prefs"

        internal fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val store = ProtectedPrefsStore(prefs, crypto)
    private val clock = MonotonicClock(store, elapsedRealtimeProvider = elapsedRealtimeProvider)
    private val pinStore = PinStore(prefs, store, clock, throttleKeys)

    fun isPinSet(): Boolean = pinStore.isPinSet()

    fun isPinUsable(): Boolean {
        if (!isPinSet()) return false
        return getPinData() != null
    }

    fun savePin(pinHash: ByteArray, salt: ByteArray, iterations: Int, algorithm: String): Boolean =
        pinStore.savePin(pinHash, salt, iterations, algorithm)

    fun clearPin(): Boolean = pinStore.clearPin()

    fun getPinData(): PinData? = pinStore.getPinData()

    fun getPinFailedAttempts(): Int = pinStore.getPinFailedAttempts()

    fun incrementPinFailedAttempts(): Int = pinStore.incrementPinFailedAttempts()

    fun recordFailedPinAttempt(): PinThrottle? = pinStore.recordFailedPinAttempt()

    fun resetPinFailedAttempts(): Boolean = pinStore.resetPinFailedAttempts()

    fun getMonotonicNow(): Long = clock.now()

    fun getPinLockoutUntil(): Long = pinStore.getPinLockoutUntil()

    fun setPinLockoutUntil(deadline: Long): Boolean = pinStore.setPinLockoutUntil(deadline)

    fun getPinLockoutRemainingMs(): Long = pinStore.getPinLockoutRemainingMs()

    fun consumeTamperFlag(): Boolean = store.consumeTamperFlag()
}
