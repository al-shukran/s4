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

import android.content.SharedPreferences
import com.s4.data.crypto.PinManager
import java.util.Base64

data class PinData(
    val hash: ByteArray,
    val salt: ByteArray,
    val iterations: Int,
    val algorithm: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PinData) return false
        return hash.contentEquals(other.hash) &&
            salt.contentEquals(other.salt) &&
            iterations == other.iterations &&
            algorithm == other.algorithm
    }

    override fun hashCode(): Int {
        var result = hash.contentHashCode()
        result = 31 * result + salt.contentHashCode()
        result = 31 * result + iterations
        result = 31 * result + algorithm.hashCode()
        return result
    }
}

/** Failed-attempt count and lockout deadline (on the monotonic clock; 0 = none). */
data class PinThrottle(val attempts: Int, val lockoutUntil: Long)

internal class PinStore(
    private val prefs: SharedPreferences,
    private val store: ProtectedPrefsStore,
    private val clock: MonotonicClock,
) {
    companion object {
        private const val KEY_PIN_RECORD = "pin_record"
        private const val RECORD_VERSION = "v1"
        private const val RECORD_FIELDS = 5

        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_ITERATIONS = "pin_iterations"
        private const val KEY_PIN_ALGORITHM = "pin_algorithm"
        // Failed-attempt count and lockout deadline, one protected record
        // ("attempts:deadline") so an edited value fails its integrity check.
        private const val KEY_PIN_THROTTLE = "pin_throttle"

        // Before the throttle was protected it was stored as plain values.
        // They are not trusted and are deleted on the next write.
        private const val LEGACY_KEY_PIN_FAILED_ATTEMPTS = "pin_failed_attempts"
        private const val LEGACY_KEY_PIN_LOCKOUT_UNTIL = "pin_lockout_until"

        private val lockoutLock = Any()
    }

    fun isPinSet(): Boolean {
        if (prefs.contains(KEY_PIN_RECORD)) return true
        return prefs.contains(KEY_PIN_HASH) && prefs.contains(KEY_PIN_SALT)
    }

    fun savePin(pinHash: ByteArray, salt: ByteArray, iterations: Int, algorithm: String): Boolean {
        val record = buildRecord(pinHash, salt, iterations, algorithm) ?: return false
        return store.protectedPutAll(listOf(KEY_PIN_RECORD to record))
    }

    /** Clears any stored PIN credential (record + legacy keys). */
    fun clearPin(): Boolean {
        val removed = store.removeProtected(
            KEY_PIN_RECORD,
            KEY_PIN_HASH,
            KEY_PIN_SALT,
            KEY_PIN_ITERATIONS,
            KEY_PIN_ALGORITHM,
        )
        return resetPinFailedAttempts() && removed
    }

    fun getPinData(): PinData? {
        if (prefs.contains(KEY_PIN_RECORD)) {
            val record = store.readProtectedValueOrNull(KEY_PIN_RECORD) ?: return null
            return parseRecord(record)
        }
        val hashB64 = store.unprotectString(KEY_PIN_HASH, prefs.getString(KEY_PIN_HASH, null) ?: return null, "")
        val saltB64 = store.unprotectString(KEY_PIN_SALT, prefs.getString(KEY_PIN_SALT, null) ?: return null, "")
        if (hashB64.isEmpty() || saltB64.isEmpty()) return null
        return try {
            val hash = Base64.getDecoder().decode(hashB64)
            val salt = Base64.getDecoder().decode(saltB64)
            val iterations = prefs.getInt(KEY_PIN_ITERATIONS, PinManager.DEFAULT_ITERATIONS)
            val algorithm = prefs.getString(KEY_PIN_ALGORITHM, PinManager.DEFAULT_ALGORITHM)
                ?: PinManager.DEFAULT_ALGORITHM
            PinData(hash, salt, iterations, algorithm)
        } catch (e: Exception) {
            null
        }
    }

    fun getPinFailedAttempts(): Int = synchronized(lockoutLock) { readThrottle().attempts }

    fun incrementPinFailedAttempts(): Int {
        synchronized(lockoutLock) {
            val current = readThrottle()
            val count = current.attempts + 1
            writeThrottle(current.copy(attempts = count))
            return count
        }
    }

    /**
     * Records one wrong PIN: increments the counter and, at the policy's
     * threshold, sets the lockout deadline, both in one durable write.
     * Returns the new count and the deadline in force, or null when the write
     * failed (the attempt is then not on disk and must not be checked).
     */
    fun recordFailedPinAttempt(): PinThrottle? {
        synchronized(lockoutLock) {
            val current = readThrottle()
            val count = current.attempts + 1
            val lockoutMs = PinLockoutPolicy.lockoutMs(count)
            val deadline = if (lockoutMs > 0L) clock.now() + lockoutMs else current.lockoutUntil
            val next = PinThrottle(count, deadline)
            return if (writeThrottle(next)) next else null
        }
    }

    fun resetPinFailedAttempts(): Boolean {
        synchronized(lockoutLock) {
            return store.removeProtected(KEY_PIN_THROTTLE, LEGACY_KEY_PIN_FAILED_ATTEMPTS, LEGACY_KEY_PIN_LOCKOUT_UNTIL)
        }
    }

    fun getPinLockoutUntil(): Long = synchronized(lockoutLock) { readThrottle().lockoutUntil }

    fun setPinLockoutUntil(deadline: Long): Boolean {
        synchronized(lockoutLock) {
            return writeThrottle(readThrottle().copy(lockoutUntil = deadline))
        }
    }

    fun getPinLockoutRemainingMs(): Long {
        val deadline = getPinLockoutUntil()
        if (deadline <= 0L) return 0L
        return (deadline - clock.now()).coerceAtLeast(0L)
    }

    /**
     * Reads the throttle state. A record or clock anchor that fails its
     * integrity check fails closed: the counter is set to the lockout
     * threshold and a fresh base lockout starts, written back so it holds.
     */
    private fun readThrottle(): PinThrottle {
        clock.now() // surfaces an edited clock anchor before the deadline is trusted
        val clockTampered = clock.consumeTampered()
        val stored = if (prefs.contains(KEY_PIN_THROTTLE)) {
            store.readProtectedValueOrNull(KEY_PIN_THROTTLE)?.let(::parseThrottle)
        } else {
            PinThrottle(0, 0L)
        }
        if (stored != null && !clockTampered) {
            // The clock's progress past a deadline is not stored, so after a
            // reboot an old deadline would lock again: clear it once it is seen
            // to have passed. The count stays, so the next lockout still grows.
            if (stored.lockoutUntil > 0L && stored.lockoutUntil <= clock.now()) {
                val cleared = stored.copy(lockoutUntil = 0L)
                writeThrottle(cleared)
                return cleared
            }
            return stored
        }
        ProtectedPrefsStore.markTampered()
        val failClosed = PinThrottle(
            attempts = PinLockoutPolicy.MAX_ATTEMPTS,
            lockoutUntil = clock.now() + PinLockoutPolicy.lockoutMs(PinLockoutPolicy.MAX_ATTEMPTS),
        )
        writeThrottle(failClosed)
        return failClosed
    }

    private fun writeThrottle(throttle: PinThrottle): Boolean {
        if (throttle.lockoutUntil > 0L && !clock.persistNow()) return false
        if (!store.protectedPutString(KEY_PIN_THROTTLE, "${throttle.attempts}:${throttle.lockoutUntil}")) return false
        if (prefs.contains(LEGACY_KEY_PIN_FAILED_ATTEMPTS) || prefs.contains(LEGACY_KEY_PIN_LOCKOUT_UNTIL)) {
            store.removeProtected(LEGACY_KEY_PIN_FAILED_ATTEMPTS, LEGACY_KEY_PIN_LOCKOUT_UNTIL)
        }
        return true
    }

    private fun parseThrottle(value: String): PinThrottle? {
        val parts = value.split(':')
        if (parts.size != 2) return null
        val attempts = parts[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val deadline = parts[1].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        return PinThrottle(attempts, deadline)
    }

    private fun buildRecord(pinHash: ByteArray, salt: ByteArray, iterations: Int, algorithm: String): String? {
        if (pinHash.isEmpty() || salt.isEmpty() || iterations <= 0 || algorithm.isEmpty()) return null
        return listOf(
            RECORD_VERSION,
            Base64.getEncoder().encodeToString(salt),
            iterations.toString(),
            Base64.getEncoder().encodeToString(algorithm.toByteArray(Charsets.UTF_8)),
            Base64.getEncoder().encodeToString(pinHash),
        ).joinToString(":")
    }

    private fun parseRecord(record: String): PinData? {
        val parts = record.split(':')
        if (parts.size != RECORD_FIELDS || parts[0] != RECORD_VERSION) return null
        val salt = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return null
        val iterations = parts[2].toIntOrNull() ?: return null
        val algorithm = runCatching {
            String(Base64.getDecoder().decode(parts[3]), Charsets.UTF_8)
        }.getOrNull() ?: return null
        val hash = runCatching { Base64.getDecoder().decode(parts[4]) }.getOrNull() ?: return null
        if (salt.isEmpty() || hash.isEmpty() || algorithm.isEmpty() || iterations <= 0) return null
        return PinData(hash, salt, iterations, algorithm)
    }
}
