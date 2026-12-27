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
import com.s4.data.crypto.ThrottleKeys
import java.security.MessageDigest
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
    private val keys: ThrottleKeys,
) {
    companion object {
        private const val KEY_PIN_RECORD = "pin_record"
        // "version:salt:iterations:algorithm:hash". v2 says that a throttle
        // record in the current form exists; v1 is the form of v0.2.0 and
        // v0.2.1, and becomes v2 with the first throttle write.
        private const val RECORD_VERSION = "v2"
        private const val EARLIER_RECORD_VERSION = "v1"
        private const val RECORD_FIELDS = 5

        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_ITERATIONS = "pin_iterations"
        private const val KEY_PIN_ALGORITHM = "pin_algorithm"
        // Failed-attempt count and lockout deadline, one protected record
        // ("t2:slot:attempts:deadline:pin:clock:tag") so an edited value fails
        // its integrity check. "pin" and "clock" are digests of the PIN record
        // and the clock value stored in the same commit ([digest]). The tag is
        // an HMAC under the [ThrottleKeys] slot, whose key is replaced on every
        // write, so an earlier record put back fails it too. Before S4-53-01
        // the record was "attempts:deadline".
        private const val KEY_PIN_THROTTLE = "pin_throttle"
        private const val THROTTLE_VERSION = "t2"
        private const val THROTTLE_FIELDS = 7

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

    /**
     * Saves the PIN record. The throttle record is written in the same commit,
     * with the count and lockout it had, so a PIN never exists without one.
     */
    fun savePin(pinHash: ByteArray, salt: ByteArray, iterations: Int, algorithm: String): Boolean {
        val record = buildRecord(pinHash, salt, iterations, algorithm) ?: return false
        synchronized(lockoutLock) {
            val throttle = readThrottle() ?: return false
            return writeThrottle(throttle, newPinRecord = record)
        }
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

    fun getPinFailedAttempts(): Int = synchronized(lockoutLock) { readThrottleOrLocked().attempts }

    fun incrementPinFailedAttempts(): Int {
        synchronized(lockoutLock) {
            val current = readThrottle() ?: return PinLockoutPolicy.MAX_LOCKOUT_ATTEMPTS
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
            val current = readThrottle() ?: return null
            val count = current.attempts + 1
            val lockoutMs = PinLockoutPolicy.lockoutMs(count)
            val deadline = if (lockoutMs > 0L) clock.now() + lockoutMs else current.lockoutUntil
            val next = PinThrottle(count, deadline)
            return if (writeThrottle(next)) next else null
        }
    }

    /**
     * Writes an explicit zero count, never removes the record: a missing record
     * while a PIN is set reads as tampered. A failed write leaves the earlier
     * count in place.
     */
    fun resetPinFailedAttempts(): Boolean {
        synchronized(lockoutLock) {
            return writeThrottle(PinThrottle(0, 0L))
        }
    }

    fun getPinLockoutUntil(): Long = synchronized(lockoutLock) { readThrottleOrLocked().lockoutUntil }

    fun setPinLockoutUntil(deadline: Long): Boolean {
        synchronized(lockoutLock) {
            val current = readThrottle() ?: return false
            return writeThrottle(current.copy(lockoutUntil = deadline))
        }
    }

    fun getPinLockoutRemainingMs(): Long {
        val deadline = getPinLockoutUntil()
        if (deadline <= 0L) return 0L
        return (deadline - clock.now()).coerceAtLeast(0L)
    }

    /** The stored state, or the longest lockout (not stored) while the Keystore cannot be used. */
    private fun readThrottleOrLocked(): PinThrottle = readThrottle() ?: PinThrottle(
        attempts = PinLockoutPolicy.MAX_LOCKOUT_ATTEMPTS,
        lockoutUntil = clock.now() + PinLockoutPolicy.MAX_LOCKOUT_MS,
    )

    /**
     * Reads the throttle state, or null when the Keystore cannot be used now.
     * A record that fails its check, an earlier record put back, a record
     * missing while a PIN is set, a PIN record or clock value other than the
     * one it was written with, or an edited clock anchor fails closed: the
     * longest lockout, written back so it holds (S4-53-01, S4-53-02).
     */
    private fun readThrottle(): PinThrottle? {
        clock.now() // surfaces an edited clock anchor before the deadline is trusted
        val read = readStoredThrottle()
        if (read == StoredThrottle.Unavailable) return null // the clock's tamper flag waits for the next read
        val clockTampered = clock.consumeTampered()
        val stored = (read as? StoredThrottle.Valid)?.throttle
        if (read is StoredThrottle.Valid && read.migrate) writeThrottle(read.throttle)
        if (stored != null && !clockTampered) {
            // The clock's progress past a deadline is not stored, so after a
            // reboot an old deadline would lock again: clear it once it is seen
            // to have passed. The count stays, so the next lockout still grows.
            if (stored.lockoutUntil > 0L && stored.lockoutUntil <= clock.now()) {
                val cleared = stored.copy(lockoutUntil = 0L)
                writeThrottle(cleared)
                return cleared
            }
            // Without this, each app start in the new boot would count from
            // the clock value of the earlier boot again (#85).
            if (stored.lockoutUntil > 0L && clock.isAnchorFromEarlierBoot()) writeThrottle(stored)
            return stored
        }
        ProtectedPrefsStore.markTampered()
        val failClosed = PinThrottle(
            attempts = maxOf(PinLockoutPolicy.MAX_LOCKOUT_ATTEMPTS, stored?.attempts ?: 0),
            lockoutUntil = clock.now() + PinLockoutPolicy.MAX_LOCKOUT_MS,
        )
        writeThrottle(failClosed)
        return failClosed
    }

    private sealed interface StoredThrottle {
        /** [migrate]: a record from before S4-53-01 (or none), to be written in the current form. */
        data class Valid(val throttle: PinThrottle, val migrate: Boolean = false) : StoredThrottle
        data object Invalid : StoredThrottle
        data object Unavailable : StoredThrottle
    }

    private fun readStoredThrottle(): StoredThrottle {
        val hasKey = try {
            keys.exists(0) || keys.exists(1)
        } catch (e: Exception) {
            return StoredThrottle.Unavailable
        }
        val value = when (val read = store.readProtected(KEY_PIN_THROTTLE)) {
            is ProtectedPrefsStore.ProtectedRead.Value -> read.value
            ProtectedPrefsStore.ProtectedRead.Unavailable -> return StoredThrottle.Unavailable
            ProtectedPrefsStore.ProtectedRead.Invalid -> return StoredThrottle.Invalid
            null -> {
                val none = PinThrottle(0, 0L)
                // Without a PIN there is nothing to guess.
                return if (isPinSet()) earlierThrottle(none, hasKey) else StoredThrottle.Valid(none)
            }
        }
        val parts = value.split(':')
        if (parts.size == 2) {
            return earlierThrottle(parseThrottle(parts[0], parts[1]) ?: return StoredThrottle.Invalid, hasKey)
        }
        if (parts.size != THROTTLE_FIELDS || parts[0] != THROTTLE_VERSION) return StoredThrottle.Invalid
        val slot = parts[1].toIntOrNull()?.takeIf { it == 0 || it == 1 } ?: return StoredThrottle.Invalid
        val throttle = parseThrottle(parts[2], parts[3]) ?: return StoredThrottle.Invalid
        val tag = runCatching { Base64.getDecoder().decode(parts[6]) }.getOrNull() ?: return StoredThrottle.Invalid
        val expected = try {
            keys.mac(slot, tagInput(value.substringBeforeLast(':')))
        } catch (e: Exception) {
            return StoredThrottle.Unavailable
        } ?: return StoredThrottle.Invalid
        if (!MessageDigest.isEqual(expected, tag)) return StoredThrottle.Invalid
        val pinMatches = when (val pin = store.readProtected(KEY_PIN_RECORD)) {
            ProtectedPrefsStore.ProtectedRead.Unavailable -> return StoredThrottle.Unavailable
            is ProtectedPrefsStore.ProtectedRead.Value -> digest(pin.value) == parts[4]
            // No PIN can be checked now; the count and lockout stand.
            ProtectedPrefsStore.ProtectedRead.Invalid, null -> true
        }
        val clockMatches = when (val anchor = store.readProtected(clock.key)) {
            ProtectedPrefsStore.ProtectedRead.Unavailable -> return StoredThrottle.Unavailable
            ProtectedPrefsStore.ProtectedRead.Invalid -> false
            is ProtectedPrefsStore.ProtectedRead.Value -> digest(anchor.value) == parts[5]
            null -> digest(null) == parts[5]
        }
        return if (pinMatches && clockMatches) StoredThrottle.Valid(throttle) else StoredThrottle.Invalid
    }

    /**
     * [throttle] as read from a record in the earlier form (or none). It is
     * accepted, to be converted, only while no throttle key exists and the PIN
     * itself is stored in an earlier form; otherwise a record in the current
     * form was written before and must be there.
     */
    private fun earlierThrottle(throttle: PinThrottle, hasKey: Boolean): StoredThrottle {
        if (hasKey) return StoredThrottle.Invalid
        val hasRecord = prefs.contains(KEY_PIN_RECORD)
        val pinKeys = if (hasRecord) listOf(KEY_PIN_RECORD) else listOf(KEY_PIN_HASH, KEY_PIN_SALT)
        val pin = pinKeys.map { store.readProtected(it) }
        if (ProtectedPrefsStore.ProtectedRead.Unavailable in pin) return StoredThrottle.Unavailable
        val earlierPin = pin.all {
            it is ProtectedPrefsStore.ProtectedRead.Value && (!hasRecord || isEarlierRecord(it.value))
        }
        return if (earlierPin) StoredThrottle.Valid(throttle, migrate = true) else StoredThrottle.Invalid
    }

    /**
     * Writes [throttle] and, in the same commit, [newPinRecord] or the stored
     * PIN record in its current version, and for a lockout the clock value it
     * is measured from. The throttle is tagged under a new key in the slot the
     * stored record does not use; the old slot's key is deleted only after the
     * commit, so a failed write leaves the stored record valid. Returns false when nothing was written, also when a stored record
     * cannot be read now (a locked phone): the throttle's slot is then unknown,
     * and replacing that slot's key would make a valid record read as tampered.
     */
    private fun writeThrottle(throttle: PinThrottle, newPinRecord: String? = null): Boolean {
        val slot = when (val read = store.readProtected(KEY_PIN_THROTTLE)) {
            ProtectedPrefsStore.ProtectedRead.Unavailable -> return false
            is ProtectedPrefsStore.ProtectedRead.Value -> if (slotOf(read.value) == 0) 1 else 0
            else -> 0
        }
        val storedPin = store.readProtected(KEY_PIN_RECORD)
        val storedAnchor = store.readProtected(clock.key)
        if (ProtectedPrefsStore.ProtectedRead.Unavailable in listOf(storedPin, storedAnchor)) return false
        val pinRecord = (storedPin as? ProtectedPrefsStore.ProtectedRead.Value)?.value
        val changedPinRecord = newPinRecord
            ?: pinRecord?.takeIf(::isEarlierRecord)?.let { RECORD_VERSION + it.removePrefix(EARLIER_RECORD_VERSION) }
        val anchor = (storedAnchor as? ProtectedPrefsStore.ProtectedRead.Value)?.value
        val changedAnchor = if (throttle.lockoutUntil > 0L) clock.takeAnchor() else null
        val body = listOf(
            THROTTLE_VERSION,
            slot.toString(),
            throttle.attempts.toString(),
            throttle.lockoutUntil.toString(),
            digest(changedPinRecord ?: pinRecord),
            digest(changedAnchor ?: anchor),
        ).joinToString(":")
        val tag = try {
            keys.regenerate(slot)
            keys.mac(slot, tagInput(body))
        } catch (e: Exception) {
            null
        } ?: return false
        val entries = listOfNotNull(
            changedPinRecord?.let { KEY_PIN_RECORD to it },
            changedAnchor?.let { clock.key to it },
            KEY_PIN_THROTTLE to "$body:${Base64.getEncoder().encodeToString(tag)}",
        )
        if (!store.protectedPutAll(entries)) return false
        runCatching { keys.delete(1 - slot) }
        if (changedAnchor != null) clock.removeEarlierAnchor()
        if (prefs.contains(LEGACY_KEY_PIN_FAILED_ATTEMPTS) || prefs.contains(LEGACY_KEY_PIN_LOCKOUT_UNTIL)) {
            store.removeProtected(LEGACY_KEY_PIN_FAILED_ATTEMPTS, LEGACY_KEY_PIN_LOCKOUT_UNTIL)
        }
        return true
    }

    /** The slot of a stored record [value] in the current form, or null. */
    private fun slotOf(value: String): Int? {
        val parts = value.split(':')
        return if (parts.size == THROTTLE_FIELDS && parts[0] == THROTTLE_VERSION) parts[1].toIntOrNull() else null
    }

    /** What the tag covers: every field of the record before it. */
    private fun tagInput(body: String): ByteArray = "$KEY_PIN_THROTTLE:$body".toByteArray(Charsets.UTF_8)

    /** The SHA-256 of a stored [value], or "-" for none. */
    private fun digest(value: String?): String {
        if (value == null) return "-"
        val hash = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(hash)
    }

    private fun parseThrottle(attempts: String, deadline: String): PinThrottle? {
        val count = attempts.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val until = deadline.toLongOrNull()?.takeIf { it >= 0L } ?: return null
        return PinThrottle(count, until)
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

    private fun isEarlierRecord(record: String): Boolean = record.startsWith("$EARLIER_RECORD_VERSION:")

    private fun parseRecord(record: String): PinData? {
        val parts = record.split(':')
        if (parts.size != RECORD_FIELDS || (parts[0] != RECORD_VERSION && parts[0] != EARLIER_RECORD_VERSION)) return null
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
