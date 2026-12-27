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

import android.os.SystemClock

/**
 * A clock that never runs backward: a persisted anchor plus the
 * `elapsedRealtime` time since it was taken, so a reboot or a wall-clock
 * rollback cannot move it back.
 *
 * The anchor is stored through [ProtectedPrefsStore] (HMAC-bound to [key]), so
 * an edited anchor is detected: [consumeTampered] reports it once and the
 * reading falls back to the start of the timeline until [persistNow] writes a
 * fresh anchor. An anchor that cannot be read because the Keystore is not
 * usable is not reported as edited; it is skipped and read again next time.
 * [floorProvider] lets a caller keep the clock at or above
 * another source; the session store uses the wall clock, so the clock follows
 * the wall clock forward but never back.
 */
internal class MonotonicClock(
    private val store: ProtectedPrefsStore,
    val key: String = KEY_PIN_CLOCK,
    private val floorProvider: () -> Long = { 0L },
    private val elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() },
) {
    companion object {
        const val KEY_PIN_CLOCK = "monotonic_clock"

        // Before the anchor was protected it was stored as two plain longs.
        // They are not trusted (a plain value could be raised to end a
        // lockout early) and are deleted on the next write.
        private const val LEGACY_KEY_ANCHOR = "monotonic_clock_anchor"
        private const val LEGACY_KEY_ANCHOR_ELAPSED = "monotonic_clock_anchor_elapsed"
    }

    private var anchor = 0L
    private var anchorElapsed = 0L

    // Cache of the last decrypted anchor, keyed by its stored blob, so the
    // once-a-second countdown does not run the Keystore on every tick.
    private var cachedBlob: String? = null
    private var cachedAnchor: Pair<Long, Long>? = null

    @Volatile
    private var tampered = false

    /** True once after an anchor failed its integrity check. */
    fun consumeTampered(): Boolean {
        val was = tampered
        tampered = false
        return was
    }

    @Synchronized
    fun now(): Long {
        val elapsed = elapsedRealtimeProvider()
        val (a, e) = effectiveBase(elapsed)
        anchor = a
        anchorElapsed = e
        return maxOf(floorProvider(), a + (elapsed - e))
    }

    /**
     * True when the stored anchor was taken at a later `elapsedRealtime` than
     * now, so in an earlier boot. Until it is stored again, a new instance
     * cannot tell how much of this boot has passed since.
     */
    @Synchronized
    fun isAnchorFromEarlierBoot(): Boolean {
        val stored = persistedAnchor() ?: return false
        return elapsedRealtimeProvider() < stored.second
    }

    /** Persists the current reading; returns false when the write failed. */
    @Synchronized
    fun persistNow(): Boolean {
        if (!store.protectedPutString(key, takeAnchor())) return false
        removeEarlierAnchor()
        return true
    }

    /**
     * Takes the current reading as the anchor and returns the value to store
     * under [key], for a caller that commits it together with other values and
     * then calls [removeEarlierAnchor].
     */
    @Synchronized
    fun takeAnchor(): String {
        val elapsed = elapsedRealtimeProvider()
        val (a, e) = effectiveBase(elapsed)
        val next = maxOf(floorProvider(), a + (elapsed - e))
        anchor = next
        anchorElapsed = elapsed
        return "$next:$elapsed"
    }

    /** Deletes the plain values of an earlier version, once an anchor is stored. */
    fun removeEarlierAnchor() {
        if (store.readRawPref(LEGACY_KEY_ANCHOR) != null || store.readRawPref(LEGACY_KEY_ANCHOR_ELAPSED) != null) {
            store.removeProtected(LEGACY_KEY_ANCHOR, LEGACY_KEY_ANCHOR_ELAPSED)
        }
    }

    /**
     * Moves the clock back to [floorProvider] and persists it. Only for a
     * caller that has erased everything the clock was timing.
     */
    @Synchronized
    fun restart(): Boolean {
        val elapsed = elapsedRealtimeProvider()
        anchor = floorProvider()
        anchorElapsed = elapsed
        cachedBlob = null
        cachedAnchor = null
        return store.protectedPutString(key, "$anchor:$elapsed")
    }

    private fun effectiveBase(elapsed: Long): Pair<Long, Long> {
        var effAnchor = anchor
        var effElapsed = anchorElapsed
        val persisted = persistedAnchor()
        if (persisted != null && persisted.first > effAnchor) {
            effAnchor = persisted.first
            effElapsed = persisted.second
        }
        if (elapsed < effElapsed) effElapsed = elapsed
        return effAnchor to effElapsed
    }

    private fun persistedAnchor(): Pair<Long, Long>? {
        val blob = store.readRawPref(key) ?: return null
        if (blob == cachedBlob) return cachedAnchor
        val parsed = when (val read = store.readProtected(key)) {
            is ProtectedPrefsStore.ProtectedRead.Value -> parse(read.value)
            // An unusable Keystore says nothing about the anchor: do not treat
            // it as edited (that wipes every session); read it again next time.
            ProtectedPrefsStore.ProtectedRead.Unavailable, null -> return null
            ProtectedPrefsStore.ProtectedRead.Invalid -> null
        }
        if (parsed == null) {
            tampered = true
            ProtectedPrefsStore.markTampered()
        }
        cachedBlob = blob
        cachedAnchor = parsed
        return parsed
    }

    private fun parse(value: String): Pair<Long, Long>? {
        val parts = value.split(':')
        if (parts.size != 2) return null
        val a = parts[0].toLongOrNull() ?: return null
        val e = parts[1].toLongOrNull() ?: return null
        return a to e
    }
}
