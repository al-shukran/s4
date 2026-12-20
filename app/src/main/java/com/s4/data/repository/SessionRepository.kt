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
import com.s4.data.crypto.KeystoreManager
import com.s4.data.crypto.PrefsCrypto
import com.s4.data.session.SessionExpiryAlarm
import com.s4.data.session.SessionStore
import com.s4.model.StampingSession

/**
 * Facade over the persisted metal-stamping sessions. Sessions are kept in their
 * own SharedPreferences file, encrypted under their own Android Keystore
 * keys, addressed by a short paper-written code, and
 * expire after [EXPIRE_AFTER_MILLIS].
 *
 * Expiry is two-layered: the store's lazy expiry makes an expired session
 * unreadable (and sweeps it) the moment the app touches it — the actual
 * guarantee — while [SessionExpiryAlarm] + [SessionBootReceiver] scrub the
 * encrypted bytes from disk near the deadline even if the app is never opened.
 */
class SessionRepository(
    private val prefs: SharedPreferences,
    private val expiryAlarm: SessionExpiryAlarm? = null,
    crypto: PrefsCrypto? = null,
) {
    constructor(context: Context) : this(prefs(context), SessionExpiryAlarm(context))

    companion object {
        private const val PREFS_NAME = "s4_stamp_prefs"

        internal fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        /** One week — a saved session is never stored on disk for longer. */
        const val EXPIRE_AFTER_MILLIS = SessionStore.EXPIRE_AFTER_MILLIS
    }

    // Sessions have their own keys, deleted on a PIN reset (see resetForNewPin).
    private val store = SessionStore(
        prefs,
        ProtectedPrefsStore(prefs, crypto, cryptoFactory = { runCatching { KeystoreManager.forSessions() }.getOrNull() }),
    )

    /**
     * Saves [session] under a fresh code and returns it, or null on failure.
     * Its `createdAt` is set from the store's expiry clock (which never runs
     * backward), and the background scrub alarm is armed for its expiry.
     */
    fun save(session: StampingSession): String? {
        val stamped = session.copy(createdAt = store.now())
        val code = store.save(stamped)
        if (code != null) {
            expiryAlarm?.schedule(code, stamped.createdAt + EXPIRE_AFTER_MILLIS)
        }
        return code
    }

    /** Loads the session for [code], or null when unknown/expired/unreadable. */
    fun load(code: String): StampingSession? = store.load(code)

    /** True when a record exists under [code] (readable or not). */
    fun exists(code: String): Boolean = store.exists(code)

    /**
     * Deletes the session under [code] and disarms its expiry alarm. Returns
     * false when no record existed.
     */
    fun delete(code: String): Boolean {
        expiryAlarm?.cancel(code)
        return store.delete(code)
    }

    /** All known live, unexpired session codes (expired ones are swept). */
    fun codes(): List<String> = store.codes()

    /**
     * Run before a PIN is set without the old PIN being verified: erases every
     * session and the expiry clock, then deletes the session keys, so a
     * session blob copied off and put back later can never be read
     * (GHSA-3q5x-qqr4-5g5h). The PIN lockout state is not touched. Returns
     * true only when no session remains and the keys are gone.
     */
    fun resetForNewPin(): Boolean {
        expiryAlarm?.let { alarm -> store.storedCodes().forEach(alarm::cancel) }
        return store.resetKeys()
    }

    /** True when a session record is on disk; needs no key. */
    fun hasStoredSessions(): Boolean = store.storedCodes().isNotEmpty()

    /** Physically deletes every session past its expiry. */
    fun sweepExpired() = store.sweepExpired()

    /**
     * Deletes every session past its plain erase deadline on the wall clock.
     * Needs no key, so it runs on a locked phone (#40).
     */
    fun eraseDue(): Boolean = store.eraseDue(System.currentTimeMillis())

    /**
     * Re-arms the expiry alarm for every live session (used after a reboot,
     * when the OS has cleared all alarms).
     */
    fun rescheduleAll() {
        val alarm = expiryAlarm ?: return
        for (code in store.storedCodes()) {
            val session = store.load(code) ?: continue
            alarm.schedule(code, session.createdAt + EXPIRE_AFTER_MILLIS)
        }
    }
}
