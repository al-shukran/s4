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

package com.s4.data.session

import android.content.SharedPreferences
import com.s4.data.repository.MonotonicClock
import com.s4.data.repository.ProtectedPrefsStore
import com.s4.model.StampingSession

/**
 * Persists [StampingSession]s (the metal-stamping shares) Keystore-encrypted
 * in SharedPreferences, one record per session under a short, human-written
 * code the user copies onto paper.
 *
 * Each session blob is protected by [ProtectedPrefsStore] (AES-GCM under the
 * Android Keystore, HMAC-bound to the pref key) — the same protection the PIN
 * verifier gets. A registry key tracks live codes so saved sessions can be
 * listed and wiped from Settings.
 *
 * Sessions expire after [EXPIRE_AFTER_MILLIS] (hardcoded to one week): an
 * expired session is never returned and is swept from disk on the next
 * [load]/[codes]. [save]/[load] fail closed — a session is only ever returned
 * fully decrypted, structurally valid, and unexpired, and a failed write
 * persists nothing.
 *
 * Expiry is measured on [nowProvider], by default a [MonotonicClock] floored
 * at the wall clock: it follows the wall clock forward but never back. Time the
 * device spends off is known only from the wall clock, so a wall clock that
 * reads earlier than the expiry clock (set back, while running or before a
 * reboot) erases every session, and the clock restarts from the wall clock
 * (#35). A session stamped later than the clock now reads is erased too. An
 * edited clock anchor fails closed the same way.
 *
 * Each session also has a plain erase deadline (its expiry on the same
 * clock). The session keys work only while the phone is unlocked (#28), so an
 * expiry alarm that fires on a locked phone cannot decrypt a record to check
 * its age; [eraseDue] removes every record past its deadline without the keys
 * (#40). The deadline is not secret, and changing it can only erase a record
 * early (which file access allows anyway) or leave the bytes until the next
 * unlocked sweep, where the protected expiry still applies. A wall clock set
 * back would push those deadlines out, so the latest wall time seen is kept
 * too, and [eraseDue] erases every session when the clock reads earlier (#35).
 *
 * Every instance shares one lock: a save runs off the main thread while the
 * expiry receiver sweeps on it.
 */
internal class SessionStore(
    private val prefs: SharedPreferences,
    private val store: ProtectedPrefsStore,
    private val expireAfterMillis: Long = EXPIRE_AFTER_MILLIS,
    private val nowProvider: () -> Long = expiryClock(store),
) {
    companion object {
        /** One week — the longest a stamping session may live on disk. */
        const val EXPIRE_AFTER_MILLIS = 7L * 24 * 60 * 60 * 1000L

        private const val KEY_PREFIX = "stamp_session_"
        private const val KEY_REGISTRY = "stamp_session_codes"
        private const val KEY_ERASE_AT_PREFIX = "stamp_erase_at_"
        private const val KEY_SEEN_AT = "stamp_seen_at"
        private val LOCK = Any()
        private const val REGISTRY_SEPARATOR = ","
        private const val MAX_COLLISION_TRIES = 64
        private const val KEY_CLOCK = "stamp_clock"
        private const val CLOCK_PERSIST_INTERVAL_MS = 60_000L

        /**
         * How far the wall clock may read behind the expiry clock before the
         * clock counts as set back. The two tick together; this only absorbs
         * small time corrections.
         */
        const val CLOCK_ROLLBACK_TOLERANCE_MS = 5 * 60_000L

        /** Returned by a time source whose stored anchor failed its integrity check. */
        const val CLOCK_UNTRUSTED = Long.MAX_VALUE

        /** The default expiry time source; see the class comment. */
        fun expiryClock(
            store: ProtectedPrefsStore,
            wallClock: () -> Long = { System.currentTimeMillis() },
            elapsedRealtime: () -> Long = { android.os.SystemClock.elapsedRealtime() },
        ): () -> Long {
            val clock = MonotonicClock(store, KEY_CLOCK, wallClock, elapsedRealtime)
            var lastPersisted: Long? = null
            return {
                val now = clock.now()
                if (clock.consumeTampered()) {
                    clock.persistNow() // re-anchor so later sessions can live
                    lastPersisted = null
                    CLOCK_UNTRUSTED
                } else if (wallClock() < now - CLOCK_ROLLBACK_TOLERANCE_MS) {
                    // The wall clock was set back, so time spent off cannot be
                    // counted: every session is erased, and the clock may then
                    // follow the wall clock back.
                    clock.restart()
                    lastPersisted = null
                    CLOCK_UNTRUSTED
                } else {
                    // Keep the anchor fresh, so a reboot loses little time and
                    // a later rollback finds the forward time already recorded.
                    val due = lastPersisted?.let { now - it >= CLOCK_PERSIST_INTERVAL_MS } ?: true
                    if (due && clock.persistNow()) {
                        lastPersisted = now
                    }
                    now
                }
            }
        }
    }

    /** The current time on the expiry clock, for stamping a new session's `createdAt`. */
    fun now(): Long = currentTime().let { if (it == CLOCK_UNTRUSTED) currentTime() else it }

    /**
     * Reads the expiry clock. An untrusted clock fails closed: every stored
     * session is wiped, because none of their ages can be checked.
     */
    private fun currentTime(): Long {
        val now = nowProvider()
        if (now == CLOCK_UNTRUSTED) wipeAll()
        return now
    }

    /**
     * Erases every stored session, listed or not, and the registry, in one
     * commit. Returns true only when no session record remains.
     */
    fun wipeAll(): Boolean = synchronized(LOCK) {
        val keys = storedCodes().map(::sessionKey) + eraseAtKeys() + KEY_SEEN_AT + KEY_REGISTRY
        store.removeProtected(*keys.toTypedArray()) && storedCodes().isEmpty()
    }

    /**
     * Erases every session, the registry and the expiry clock in one commit,
     * then deletes the session keys. Returns true only when no session record
     * remains and the keys are gone.
     */
    fun resetKeys(): Boolean = synchronized(LOCK) {
        val keys = storedCodes().map(::sessionKey) + eraseAtKeys() + KEY_SEEN_AT + KEY_REGISTRY + KEY_CLOCK
        store.removeProtected(*keys.toTypedArray()) && storedCodes().isEmpty() && store.deleteKeys()
    }

    /** Saves [session] under a fresh code and returns it, or null on failure. */
    fun save(session: StampingSession): String? = synchronized(LOCK) { saveLocked(session) }

    private fun saveLocked(session: StampingSession): String? {
        // An unreadable registry is never replaced: writing [code] over it
        // would unlist (and stop sweeping) every session it tracked.
        val listed = registryCodes() ?: return null
        val hadRegistry = prefs.contains(KEY_REGISTRY)
        val code = availableCode() ?: return null
        val record = SessionCodec.encode(session)
        // The deadline is written first, so no record is ever on disk without one.
        val deadline = prefs.edit()
            .putString(eraseAtKey(code), eraseAtValue(session))
            .putString(KEY_SEEN_AT, session.createdAt.toString())
        if (!deadline.commit() || !store.protectedPutString(sessionKey(code), record)) {
            // A failed commit can still leave the value in memory; drop it.
            store.removeProtected(*unsavedKeys(code))
            return null
        }
        if (!registryPutAll(listed + code)) {
            // A failed registry write must not leave an orphaned session blob
            // on disk: roll back so "a failed save persists nothing".
            if (hadRegistry) {
                store.removeProtected(*unsavedKeys(code))
                registryPutAll(listed)
            } else {
                store.removeProtected(*unsavedKeys(code), KEY_REGISTRY)
            }
            return null
        }
        return code
    }

    /** What a failed save of [code] takes back off the disk. */
    private fun unsavedKeys(code: String): Array<String> {
        val keys = listOf(sessionKey(code), eraseAtKey(code))
        val others = storedCodes().any { it != code }
        return (if (others) keys else keys + KEY_SEEN_AT).toTypedArray()
    }

    /**
     * Loads the session for [code], or null when the code is unknown, the
     * record is malformed/unreadable (fail closed), or the session has
     * expired (in which case it is also swept from disk).
     */
    fun load(code: String): StampingSession? = synchronized(LOCK) { loadLocked(code) }

    private fun loadLocked(code: String): StampingSession? {
        if (!SessionCodeGenerator.isValidCode(code)) return null
        val record = store.readProtectedValueOrNull(sessionKey(code)) ?: return null
        val session = SessionCodec.decode(record) ?: return null
        if (isExpired(session)) {
            delete(code)
            return null
        }
        return session
    }

    /** True when a record (readable or not) exists under [code]. */
    fun exists(code: String): Boolean {
        if (!SessionCodeGenerator.isValidCode(code)) return false
        return prefs.contains(sessionKey(code))
    }

    /** Deletes the session under [code]. Returns false when no record existed. */
    fun delete(code: String): Boolean = synchronized(LOCK) { deleteLocked(code) }

    private fun deleteLocked(code: String): Boolean {
        if (!SessionCodeGenerator.isValidCode(code)) return false
        if (!prefs.contains(sessionKey(code))) return false
        val listed = registryCodes()
        if (!store.removeProtected(sessionKey(code), eraseAtKey(code))) return false
        // An unreadable registry is left as it is (never replaced); the
        // blob itself is gone, so the stale entry lists nothing.
        return listed == null || registryPutAll(listed - code)
    }

    /**
     * All live, unexpired session codes. Expired sessions are swept from disk
     * in the process; unreadable/corrupt records are not listed.
     */
    fun codes(): List<String> {
        val live = mutableListOf<String>()
        for (code in registryCodes().orEmpty()) {
            if (load(code) != null) live.add(code)
        }
        return live
    }

    /**
     * Physically deletes every session that is verifiably past its expiry.
     * A session is only removed once it decrypts and is confirmed expired, so
     * this is safe to run from background alarms and after a device-clock change.
     * It scans the stored records, not the registry, so a session the
     * registry no longer lists is still wiped on time.
     */
    fun sweepExpired(): Unit = synchronized(LOCK) {
        for (code in storedCodes()) {
            // load() deletes the record when the session is expired. A live
            // session saved before erase deadlines existed gets one here.
            val session = load(code) ?: continue
            if (eraseAt(code) == null) putEraseAt(code, session)
        }
        // Deadlines left without a record, and codes erased by [eraseDue]
        // while the registry could not be rewritten, are dropped.
        val stored = storedCodes().toSet()
        val orphans = eraseAtKeys().filter { it.removePrefix(KEY_ERASE_AT_PREFIX) !in stored }
        if (orphans.isNotEmpty()) store.removeProtected(*orphans.toTypedArray())
        val listed = registryCodes() ?: return@synchronized
        if (listed.any { it !in stored }) registryPutAll(listed.filter { it in stored })
    }

    /**
     * Removes every record whose erase deadline is at or before [wallNow],
     * without the session keys, so it works on a locked phone (#40). The
     * protected registry is left as it is; [sweepExpired] drops the erased
     * codes from it later, and until then they list nothing. A wall clock set
     * back past the last one seen erases every record. Returns false when a
     * record could not be removed from disk.
     */
    fun eraseDue(wallNow: Long): Boolean = synchronized(LOCK) {
        val stored = storedCodes()
        val seen = seenAt()
        val setBack = seen != null && wallNow < seen - CLOCK_ROLLBACK_TOLERANCE_MS
        val due = if (setBack) stored else stored.filter { code -> eraseAt(code)?.let { wallNow >= it } == true }
        if (due.isEmpty()) {
            if (stored.isNotEmpty() && (seen == null || wallNow > seen)) putSeenAt(wallNow)
            return@synchronized true
        }
        val keys = due.flatMap { listOf(sessionKey(it), eraseAtKey(it)) }
        val all = due.size == stored.size
        store.removeProtected(*(if (all) keys + KEY_SEEN_AT else keys).toTypedArray())
    }

    /** Codes of every session record on disk, listed or not. */
    fun storedCodes(): List<String> =
        prefs.all.keys
            .filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .filter { SessionCodeGenerator.isValidCode(it) }

    private fun isExpired(session: StampingSession): Boolean {
        if (session.createdAt <= 0L) return true
        val age = currentTime() - session.createdAt
        return age > expireAfterMillis || age < -CLOCK_ROLLBACK_TOLERANCE_MS
    }

    private fun availableCode(): String? {
        repeat(MAX_COLLISION_TRIES) {
            val candidate = SessionCodeGenerator.generate()
            if (!exists(candidate)) return candidate
        }
        return null
    }

    /**
     * The listed codes: empty when there is no registry yet, null when a
     * registry exists but cannot be read (callers must not overwrite it).
     */
    private fun registryCodes(): List<String>? {
        val raw = prefs.getString(KEY_REGISTRY, null) ?: return emptyList()
        if (raw.startsWith(ProtectedPrefsStore.ENC_PREFIX)) {
            // Protected (normal) registry. Fail closed on corruption: an
            // unreadable protected registry is never silently replaced.
            val decrypted = store.readProtectedValueOrNull(KEY_REGISTRY) ?: return null
            return parseCodes(decrypted)
        }
        // Legacy plaintext registry — from an install predating protection, or
        // the bug where delete() wrote the index without encryption. The index
        // is not secret (codes are written on paper anyway), so parse it and
        // re-protect it so it stays tamper-evident going forward.
        val codes = parseCodes(raw)
        if (codes.isNotEmpty() || raw.isBlank()) registryPutAll(codes)
        return codes
    }

    private fun parseCodes(raw: String): List<String> {
        val codes = raw.split(REGISTRY_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
        if (codes.any { !SessionCodeGenerator.isValidCode(it) }) return emptyList()
        return codes.distinct()
    }

    private fun registryPutAll(codes: List<String>): Boolean =
        store.protectedPutString(KEY_REGISTRY, codes.joinToString(REGISTRY_SEPARATOR))

    private fun sessionKey(code: String): String = KEY_PREFIX + code

    private fun eraseAtKey(code: String): String = KEY_ERASE_AT_PREFIX + code

    private fun eraseAtKeys(): List<String> = prefs.all.keys.filter { it.startsWith(KEY_ERASE_AT_PREFIX) }

    private fun eraseAt(code: String): Long? =
        runCatching { prefs.getString(eraseAtKey(code), null) }.getOrNull()?.toLongOrNull()

    private fun putEraseAt(code: String, session: StampingSession): Boolean =
        prefs.edit().putString(eraseAtKey(code), eraseAtValue(session)).commit()

    private fun eraseAtValue(session: StampingSession): String = (session.createdAt + expireAfterMillis).toString()

    private fun seenAt(): Long? = runCatching { prefs.getString(KEY_SEEN_AT, null) }.getOrNull()?.toLongOrNull()

    private fun putSeenAt(at: Long) {
        prefs.edit().putString(KEY_SEEN_AT, at.toString()).commit()
    }
}
