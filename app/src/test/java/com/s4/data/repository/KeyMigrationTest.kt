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

import com.s4.data.crypto.JvmPrefsCrypto
import com.s4.data.crypto.PrefsCrypto
import com.s4.testutil.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** #28: data moves from the old unbound keys to the new bound ones. */
class KeyMigrationTest {

    private lateinit var prefs: InMemorySharedPreferences
    private val legacy = JvmPrefsCrypto("legacy")
    private val current = JvmPrefsCrypto("current")

    @Before
    fun setUp() {
        ProtectedPrefsStore.consumeProcessTamperFlag()
        prefs = InMemorySharedPreferences()
    }

    @Test
    fun everyProtectedValueMovesToTheNewKeys() {
        val old = ProtectedPrefsStore(prefs, legacy)
        old.protectedPutString("pin_record", "record")
        old.protectedPutInt("pin_failed_attempts_protected", 3)
        prefs.edit().putString("plain", "kept").commit()

        assertTrue(KeyMigration.reprotect(prefs, legacy, current))

        val now = ProtectedPrefsStore(prefs, current)
        assertEquals("record", now.readProtectedValueOrNull("pin_record"))
        assertEquals(3, now.protectedGetInt("pin_failed_attempts_protected", 0))
        assertEquals("kept", prefs.getString("plain", null))
        assertNull("the old keys no longer read it", old.readProtectedValueOrNull("pin_record"))
    }

    @Test
    fun aSecondRunChangesNothing() {
        ProtectedPrefsStore(prefs, legacy).protectedPutString("k", "v")
        assertTrue(KeyMigration.reprotect(prefs, legacy, current))
        val afterFirst = prefs.all.toMap()

        assertTrue(KeyMigration.reprotect(prefs, legacy, current))

        assertEquals(afterFirst, prefs.all.toMap())
    }

    @Test
    fun anEditedValueStaysUnreadable() {
        ProtectedPrefsStore(prefs, legacy).protectedPutString("k", "v")
        prefs.edit().putString("k", "enc:AAAA:BBBB:CCCC").commit()

        assertTrue(KeyMigration.reprotect(prefs, legacy, current))

        assertNull(ProtectedPrefsStore(prefs, current).readProtectedValueOrNull("k"))
    }

    @Test
    fun anUnusableOldKeyWritesNothing() {
        ProtectedPrefsStore(prefs, legacy).protectedPutString("k", "v")
        val before = prefs.all.toMap()
        val broken = object : PrefsCrypto by legacy {
            override fun hmac(data: ByteArray): ByteArray = throw IllegalStateException("keystore failed")
        }

        assertFalse(KeyMigration.reprotect(prefs, broken, current))

        assertEquals(before, prefs.all.toMap())
    }

    /** A crypto that records whether its keys were deleted. */
    private class Deletable(private val inner: PrefsCrypto) : PrefsCrypto by inner {
        var deleted = false
        override fun deleteKeys(): Boolean {
            deleted = true
            return true
        }
    }

    @Test
    fun theOldKeysAreDeletedOnlyAfterEveryFileMoved() {
        val sessions = InMemorySharedPreferences()
        val old = Deletable(legacy)
        ProtectedPrefsStore(prefs, old).protectedPutString("k", "pin")
        ProtectedPrefsStore(sessions, old).protectedPutString("k", "session")
        val sessionKeys = JvmPrefsCrypto("sessions")
        val failing = object : PrefsCrypto by sessionKeys {
            override fun encrypt(data: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> =
                throw IllegalStateException("keystore failed")
        }

        KeyMigration.migrate(old, listOf(prefs to current, sessions to failing))
        assertFalse("the sessions are still under the old keys", old.deleted)

        KeyMigration.migrate(old, listOf(prefs to current, sessions to sessionKeys))
        assertTrue(old.deleted)
        assertEquals("pin", ProtectedPrefsStore(prefs, current).readProtectedValueOrNull("k"))
        assertEquals("session", ProtectedPrefsStore(sessions, sessionKeys).readProtectedValueOrNull("k"))
    }
}
