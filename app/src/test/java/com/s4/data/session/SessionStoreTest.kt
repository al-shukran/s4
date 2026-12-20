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

import com.s4.data.crypto.JvmPrefsCrypto
import com.s4.data.crypto.PrefsCrypto
import com.s4.data.repository.ProtectedPrefsStore
import com.s4.model.StampingSession
import com.s4.testutil.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

class SessionStoreTest {

    private lateinit var prefs: InMemorySharedPreferences
    private lateinit var store: ProtectedPrefsStore
    private var now = 1_000L
    private lateinit var sessionStore: SessionStore

    @Before
    fun setUp() {
        // The tamper flag is process-wide; each test must start with a clean
        // latch so a latched flag from one test never leaks into another.
        ProtectedPrefsStore.consumeProcessTamperFlag()
        prefs = InMemorySharedPreferences()
        store = ProtectedPrefsStore(prefs, JvmPrefsCrypto())
        now = 1_000L
        sessionStore = SessionStore(prefs, store, expireAfterMillis = 10_000L, nowProvider = { now })
    }

    private val session = StampingSession(
        threshold = 3,
        shareCount = 6,
        shares = listOf(
            "academic acid acne adjust again agency album alert alice all along already always " +
                "amber amount analysis analyst anatomy animal annual antenna anyway appeal apple " +
                "approve april apron area",
            "adjust again agency album alert alice all along already always amber amount analysis " +
                "analyst anatomy animal annual antenna anyway appeal apple approve april apron area " +
                "army aroma",
        ),
        seedWordCount = 24,
        fingerprint = "0123456789abcdef",
        passphraseUsed = false,
        passphraseLocation = "",
        createdAt = now,
    )

    // --- save / load round-trip ---

    @Test
    fun `save returns a valid code and load round-trips`() {
        val code = sessionStore.save(session)

        assertNotNull(code)
        assertTrue(SessionCodeGenerator.isValidCode(code!!))
        assertEquals(session, sessionStore.load(code))
    }

    @Test
    fun `a saved session is readable by a fresh store instance (process restart)`() {
        val code = sessionStore.save(session)!!

        val reloaded = SessionStore(prefs, ProtectedPrefsStore(prefs, JvmPrefsCrypto()), nowProvider = { now })

        assertEquals(session, reloaded.load(code))
    }

    @Test
    fun `multiple sessions coexist independently`() {
        val codeA = sessionStore.save(session)!!
        val codeB = sessionStore.save(session.copy(fingerprint = "fefefefefefefefe"))!!

        assertNotEquals(codeA, codeB)
        assertEquals(setOf(codeA, codeB), sessionStore.codes().toSet())
        assertEquals(session, sessionStore.load(codeA))
        assertEquals(session.copy(fingerprint = "fefefefefefefefe"), sessionStore.load(codeB))
    }

    @Test
    fun `exists is true after save and false for unknown codes`() {
        val code = sessionStore.save(session)!!

        assertTrue(sessionStore.exists(code))
        assertFalse(sessionStore.exists(SessionCodeGenerator.generate()))
        assertFalse(sessionStore.exists("not a code"))
    }

    @Test
    fun `load returns null for unknown and invalid codes`() {
        assertNull(sessionStore.load("ZZZZZZ"))
        assertNull(sessionStore.load(""))
        assertNull(sessionStore.load("abc"))
    }

    // --- delete ---

    @Test
    fun `delete removes the session and its registry entry`() {
        val code = sessionStore.save(session)!!

        assertTrue(sessionStore.delete(code))
        assertFalse(sessionStore.exists(code))
        assertNull(sessionStore.load(code))
        assertTrue(sessionStore.codes().isEmpty())
    }

    @Test
    fun `delete returns false when no record existed`() {
        assertFalse(sessionStore.delete("ZZZZZZ"))
    }

    @Test
    fun `deleting one of two sessions keeps the other and the registry protected`() {
        // Regression guard for the bug where delete() rewrote the registry as
        // plaintext, hiding every session in the list.
        val codeA = sessionStore.save(session)!!
        val codeB = sessionStore.save(session.copy(fingerprint = "fefefefefefefefe"))!!

        sessionStore.delete(codeA)

        assertEquals(listOf(codeB), sessionStore.codes())
        assertEquals(session.copy(fingerprint = "fefefefefefefefe"), sessionStore.load(codeB))
        assertNull(sessionStore.load(codeA))
        val registry = prefs.getString("stamp_session_codes", null)
        assertNotNull("registry must still be written", registry)
        assertTrue("registry must be re-protected after delete, was '$registry'", registry!!.startsWith("enc:"))
    }

    // --- failure modes ---

    @Test
    fun `save returns null and persists nothing when crypto is unavailable`() {
        val noCryptoStore = SessionStore(prefs, ProtectedPrefsStore(prefs, cryptoFactory = { null }), nowProvider = { now })

        val code = noCryptoStore.save(session)

        assertNull(code)
        assertTrue(prefs.all.keys.none { it.startsWith("stamp_session_") })
        assertTrue("no registry may be written", !prefs.contains("stamp_session_codes"))
        assertTrue(noCryptoStore.codes().isEmpty())
    }

    @Test
    fun `save rolls back the session blob when the registry write fails`() {
        // Regression guard: a failed registry write must not leave an orphaned
        // (unlisted, unwipeable) encrypted blob behind.
        val failsOnSecondEncrypt = FailsOnNthEncrypt(2)
        val store2 = SessionStore(prefs, ProtectedPrefsStore(prefs, failsOnSecondEncrypt), nowProvider = { now })

        val code = store2.save(session)

        assertNull("save must report failure", code)
        assertTrue("no session blob may remain on a failed save", prefs.all.keys.none { it.startsWith("stamp_session_") })
    }

    @Test
    fun `load fails closed on a corrupted session blob and latches the tamper flag`() {
        val code = sessionStore.save(session)!!
        val stored = prefs.getString("stamp_session_$code", null)!!
        val parts = stored.removePrefix("enc:").split(":")
        val cipher = Base64.getDecoder().decode(parts[1]).apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        prefs.edit()
            .putString("stamp_session_$code", "enc:" + parts[0] + ":" + Base64.getEncoder().encodeToString(cipher) + ":" + parts[2])
            .commit()

        assertNull("a corrupted blob must fail closed", sessionStore.load(code))
        assertTrue("a corrupted blob must set the tamper flag", store.consumeTamperFlag())
    }

    // --- expiry ---

    @Test
    fun `session is available up to the expiry boundary and gone just after`() {
        // createdAt = 1000, expireAfter = 10000 → dead when now > 11000.
        val code = sessionStore.save(session.copy(createdAt = now))!!

        now = 1_000L + 9_999L
        assertEquals("must be available before the deadline", session, sessionStore.load(code))

        now = 1_000L + 10_000L
        assertEquals("must still be usable at the exact deadline", session, sessionStore.load(code))

        now = 1_000L + 10_001L
        assertNull("must be expired once the deadline has passed", sessionStore.load(code))
        assertFalse("expired session must be swept from disk", prefs.contains("stamp_session_$code"))
    }

    @Test
    fun `codes excludes expired sessions and sweeps them`() {
        sessionStore.save(session.copy(createdAt = now))!! // expires when now > 11000
        val survivor = sessionStore.save(session.copy(fingerprint = "fefefefefefefefe", createdAt = now + 5_000))!!

        now = 1_000L + 12_000L

        assertEquals(listOf(survivor), sessionStore.codes())
    }

    @Test
    fun `sweepExpired removes only the expired sessions`() {
        val expiring = sessionStore.save(session.copy(createdAt = now))!! // expires when now > 11000
        val survivor = sessionStore.save(session.copy(fingerprint = "fefefefefefefefe", createdAt = now + 5_000))!!

        now = 1_000L + 12_000L
        sessionStore.sweepExpired()

        assertFalse(prefs.contains("stamp_session_$expiring"))
        assertTrue(prefs.contains("stamp_session_$survivor"))
        assertEquals(listOf(survivor), sessionStore.codes())
    }

    @Test
    fun `a non-positive createdAt is treated as expired`() {
        val code = sessionStore.save(session.copy(createdAt = 0L))!!

        assertNull(sessionStore.load(code))
    }

    // --- legacy plaintext registry recovery ---

    @Test
    fun `a legacy plaintext registry is parsed and re-protected`() {
        // Standing in for the delete() bug that once wrote the registry raw:
        // the index must still be readable and restored to protected form.
        val code = sessionStore.save(session)!!
        prefs.edit().putString("stamp_session_codes", code).commit()

        val reloaded = SessionStore(prefs, ProtectedPrefsStore(prefs, JvmPrefsCrypto()), nowProvider = { now })

        assertEquals(listOf(code), reloaded.codes())
        val registry = prefs.getString("stamp_session_codes", null)
        assertTrue("recovery must re-protect the registry, was '$registry'", registry!!.startsWith("enc:"))
    }

    @Test
    fun `a plaintext registry with garbage is not trusted`() {
        prefs.edit().putString("stamp_session_codes", "not-a-code").commit()

        assertTrue(sessionStore.codes().isEmpty())
    }

    // --- #7: an unreadable registry is never replaced ---

    @Test
    fun `save refuses to overwrite an unreadable registry`() {
        val codeA = sessionStore.save(session)!!
        sessionStore.save(session.copy(fingerprint = "fefefefefefefefe"))!!
        prefs.edit().putString("stamp_session_codes", "enc:broken").commit()

        assertNull("save must fail rather than replace the registry", sessionStore.save(session.copy(fingerprint = "abababababababab")))
        assertEquals("enc:broken", prefs.getString("stamp_session_codes", null))
        assertEquals(2, sessionStore.storedCodes().size)
        assertTrue(prefs.contains("stamp_session_$codeA"))
    }

    @Test
    fun `sweepExpired wipes an expired session the registry no longer lists`() {
        val code = sessionStore.save(session.copy(createdAt = now))!!
        prefs.edit().putString("stamp_session_codes", "enc:broken").commit()

        now = 1_000L + 10_001L
        sessionStore.sweepExpired()

        assertFalse("an unlisted expired session must still be wiped", prefs.contains("stamp_session_$code"))
    }

    @Test
    fun `delete with an unreadable registry removes the session and leaves the registry`() {
        val code = sessionStore.save(session)!!
        prefs.edit().putString("stamp_session_codes", "enc:broken").commit()

        assertTrue(sessionStore.delete(code))
        assertFalse(prefs.contains("stamp_session_$code"))
        assertEquals("enc:broken", prefs.getString("stamp_session_codes", null))
    }

    @Test
    fun `wipeAll erases listed and unlisted sessions even with an unreadable registry`() {
        sessionStore.save(session)!!
        sessionStore.save(session.copy(fingerprint = "fefefefefefefefe"))!!
        prefs.edit().putString("stamp_session_codes", "enc:broken").commit()

        assertTrue(sessionStore.wipeAll())
        assertTrue(prefs.all.keys.none { it.startsWith("stamp_session_") })
    }

    // --- #8: writes are synchronous and their failures roll back ---

    @Test
    fun `a failed erase deadline commit makes save fail and leaves nothing`() {
        prefs.failingCommits = setOf(prefs.commits + 1)

        assertNull(sessionStore.save(session))
        assertTrue(sessionStore.storedCodes().isEmpty())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a failed session commit makes save fail and leaves no blob`() {
        prefs.failingCommits = setOf(prefs.commits + 2)

        assertNull(sessionStore.save(session))
        assertTrue(sessionStore.storedCodes().isEmpty())
        assertTrue(prefs.all.keys.none { it.startsWith(ERASE_AT) })
    }

    @Test
    fun `a failed registry commit rolls the session back`() {
        prefs.failingCommits = setOf(prefs.commits + 3)

        assertNull(sessionStore.save(session))
        assertTrue("the rollback must remove the blob", sessionStore.storedCodes().isEmpty())
        assertTrue(prefs.all.keys.none { it.startsWith(ERASE_AT) })
        assertTrue(sessionStore.codes().isEmpty())
    }

    // --- #40: an expired session is erased while the phone is locked ---

    /** The same prefs as seen on a locked phone: the session keys cannot be used. */
    private fun lockedStore() = SessionStore(prefs, ProtectedPrefsStore(prefs, LockedKeystore()), 10_000L, nowProvider = { now })

    @Test
    fun `a session past its deadline is erased without the keys`() {
        val code = sessionStore.save(session)!!
        val locked = lockedStore()

        locked.eraseDue(wallNow = session.createdAt + 10_000L - 1)
        assertTrue("not yet due: kept", locked.exists(code))

        locked.eraseDue(wallNow = session.createdAt + 10_000L)
        assertFalse("due: the encrypted bytes are gone", locked.exists(code))
        assertTrue(prefs.all.keys.none { it.startsWith(ERASE_AT) })
    }

    @Test
    fun `eraseDue keeps sessions that are not due`() {
        val early = sessionStore.save(session)!!
        now = 6_000L
        val late = sessionStore.save(session.copy(createdAt = now))!!

        lockedStore().eraseDue(wallNow = 11_000L)

        assertFalse(sessionStore.exists(early))
        assertEquals(session.copy(createdAt = 6_000L), sessionStore.load(late))
        assertEquals(listOf(late), sessionStore.codes())
    }

    @Test
    fun `the next unlocked sweep drops erased codes from the registry`() {
        val code = sessionStore.save(session)!!
        lockedStore().eraseDue(wallNow = Long.MAX_VALUE)
        assertTrue("the registry could not be rewritten while locked", prefs.contains("stamp_session_codes"))

        sessionStore.sweepExpired()
        val pruned = store.readProtectedValueOrNull("stamp_session_codes").orEmpty()
        assertFalse("the erased code must leave the registry", code in pruned)
        val fresh = sessionStore.save(session)!!

        assertNotEquals(code, fresh)
        assertEquals(listOf(fresh), sessionStore.codes())
    }

    @Test
    fun `a session saved without a deadline gets one at the next unlocked sweep`() {
        // Sessions saved by S4 0.2.0 have no erase deadline.
        val code = sessionStore.save(session)!!
        prefs.edit().remove(ERASE_AT + code).commit()
        lockedStore().eraseDue(wallNow = Long.MAX_VALUE)
        assertTrue("no deadline: nothing is erased", sessionStore.exists(code))

        sessionStore.sweepExpired()
        assertEquals(session, sessionStore.load(code))
        lockedStore().eraseDue(wallNow = session.createdAt + 10_000L)

        assertFalse(sessionStore.exists(code))
    }

    @Test
    fun `a sweep running during a save keeps the new deadline and registry entry`() {
        var sweep: Thread? = null
        val first = prefs.commits + 1
        prefs.onCommit = { index ->
            if (index == first) {
                // The sweep must wait for the save; without a shared lock it runs here.
                sweep = Thread { sessionStore.sweepExpired() }.also {
                    it.start()
                    it.join(1_000)
                }
            }
        }

        val code = sessionStore.save(session)!!
        sweep!!.join()

        assertTrue("the deadline was dropped", prefs.contains(ERASE_AT + code))
        assertEquals(listOf(code), sessionStore.codes())
    }

    @Test
    fun `the erase deadline is on disk before the record`() {
        val seen = mutableListOf<Set<String>>()
        prefs.onCommit = { seen += prefs.all.keys.toSet() }

        val code = sessionStore.save(session)!!

        assertTrue(ERASE_AT + code in seen.first())
        assertFalse("stamp_session_$code" in seen.first())
    }

    @Test
    fun `a wall clock set back while locked erases every session`() {
        val code = sessionStore.save(session)!!
        val locked = lockedStore()
        locked.eraseDue(wallNow = session.createdAt + 8_000L)

        val tolerance = SessionStore.CLOCK_ROLLBACK_TOLERANCE_MS
        locked.eraseDue(wallNow = session.createdAt + 8_000L - tolerance)
        assertTrue("a small correction is kept", locked.exists(code))

        locked.eraseDue(wallNow = session.createdAt + 8_000L - tolerance - 1)
        assertFalse(locked.exists(code))
        assertTrue(prefs.all.keys.none { it.startsWith(ERASE_AT) })
    }

    @Test
    fun `a wall clock set back past the save erases while locked`() {
        val code = sessionStore.save(session)!!

        lockedStore().eraseDue(wallNow = session.createdAt - SessionStore.CLOCK_ROLLBACK_TOLERANCE_MS - 1)

        assertFalse(sessionStore.exists(code))
    }

    @Test
    fun `delete and wipeAll remove the erase deadlines`() {
        val code = sessionStore.save(session)!!
        sessionStore.save(session)!!
        assertTrue(sessionStore.delete(code))
        assertFalse(prefs.contains(ERASE_AT + code))

        assertTrue(sessionStore.wipeAll())
        assertTrue(prefs.all.keys.none { it.startsWith(ERASE_AT) })
    }

    @Test
    fun `protectedPutString reports a failed commit`() {
        prefs.failingCommits = setOf(prefs.commits + 1)

        assertFalse(store.protectedPutString("k", "v"))
    }

    // --- #9: expiry cannot be extended by setting the wall clock back ---

    @Test
    fun `setting the wall clock back does not extend a session`() {
        val wall = 1_000_000L // the wall clock is set back to this after 8 days
        var elapsed = 0L
        val clocked = SessionStore(
            prefs,
            store,
            expireAfterMillis = 7 * DAY,
            nowProvider = SessionStore.expiryClock(store, { wall }, { elapsed }),
        )
        val code = clocked.save(session.copy(createdAt = clocked.now()))!!

        elapsed = 8 * DAY
        assertNull("8 days have passed: the session must be expired", clocked.load(code))
        assertFalse(prefs.contains("stamp_session_$code"))
    }

    @Test
    fun `a forward time seen once is kept after the wall clock is set back and the device reboots`() {
        var wall = 1_000_000L
        var elapsed = 0L
        val before = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        val code = before.save(session.copy(createdAt = before.now()))!!
        wall += 8 * DAY
        before.now() // the app observes the later time (any read does)

        wall = 1_000_000L
        elapsed = 0L
        val rebooted = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        assertNull(rebooted.load(code))
    }

    @Test
    fun `an edited expiry clock fails closed and wipes every session`() {
        var elapsed = 0L
        val clocked = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { 1_000_000L }, { elapsed }))
        val code = clocked.save(session.copy(createdAt = clocked.now()))!!
        prefs.edit().putString("stamp_clock", "enc:AAAA:BBBB:CCCC").commit()

        assertNull(clocked.load(code))
        assertTrue(clocked.storedCodes().isEmpty())
        assertTrue(store.consumeTamperFlag())

        // The clock is re-anchored, so new sessions live again.
        val fresh = clocked.save(session.copy(createdAt = clocked.now()))!!
        assertNotNull(clocked.load(fresh))
    }

    @Test
    fun `a Keystore failure while reading the expiry clock does not wipe sessions`() {
        val wall = 1_000_000L
        val elapsed = 0L
        val clocked = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        val first = clocked.save(session.copy(createdAt = clocked.now()))!!
        val second = clocked.save(session.copy(createdAt = clocked.now()))!!

        // A new process whose Keystore fails only for the clock anchor.
        val flaky = ProtectedPrefsStore(prefs, ThrowsForKey("stamp_clock"))
        val restarted = SessionStore(prefs, flaky, 7 * DAY, SessionStore.expiryClock(flaky, { wall }, { elapsed }))

        assertNotNull(restarted.load(first))
        assertEquals(setOf(first, second), restarted.storedCodes().toSet())
    }

    // --- #35: a wall clock set back erases the sessions ---

    @Test
    fun `a wall clock set behind the saved time erases the session`() {
        var wall = 1_000_000_000L
        var elapsed = 0L
        val clocked = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        val code = clocked.save(session.copy(createdAt = clocked.now()))!!

        wall -= DAY // set back to a date before the save
        elapsed += 1_000L

        assertNull(clocked.load(code))
        assertTrue(clocked.storedCodes().isEmpty())
    }

    @Test
    fun `a reboot with the wall clock behind the last saved time erases every session`() {
        var wall = 1_000_000_000L
        var elapsed = 50_000L
        val before = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        val first = before.save(session.copy(createdAt = before.now()))!!
        wall += 3 * DAY
        elapsed += 3 * DAY
        val second = before.save(session.copy(createdAt = before.now()))!!

        wall -= 2 * DAY // set back while running, then the phone restarts
        elapsed = 1_000L
        val rebooted = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))

        assertNull(rebooted.load(first))
        assertNull(rebooted.load(second))
        assertTrue(rebooted.storedCodes().isEmpty())
    }

    @Test
    fun `a wall clock a little behind keeps the session`() {
        var wall = 1_000_000_000L
        var elapsed = 0L
        val clocked = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        val code = clocked.save(session.copy(createdAt = clocked.now()))!!

        wall -= 60_000L // a small time correction
        elapsed += 1_000L

        assertNotNull(clocked.load(code))
    }

    @Test
    fun `after a clock set back, new sessions live`() {
        var wall = 1_000_000_000L
        var elapsed = 0L
        val clocked = SessionStore(prefs, store, 7 * DAY, SessionStore.expiryClock(store, { wall }, { elapsed }))
        clocked.save(session.copy(createdAt = clocked.now()))!!
        wall -= DAY
        elapsed += 1_000L

        val fresh = clocked.save(session.copy(createdAt = clocked.now()))!!
        elapsed += 60_000L
        wall += 60_000L

        assertNotNull(clocked.load(fresh))
        assertEquals(listOf(fresh), clocked.storedCodes())
    }

    @Test
    fun `a session stamped later than the clock reads is erased`() {
        val code = sessionStore.save(session.copy(createdAt = now + SessionStore.CLOCK_ROLLBACK_TOLERANCE_MS + 1))!!

        assertNull(sessionStore.load(code))
        assertTrue(sessionStore.storedCodes().isEmpty())
    }

    // --- GHSA-3q5x-qqr4-5g5h: a PIN reset deletes the session keys ---

    @Test
    fun `a session copied off before a PIN reset cannot be read when put back`() {
        val crypto = RotatingCrypto()
        val keyed = ProtectedPrefsStore(prefs, crypto)
        val sessions = SessionStore(prefs, keyed, expireAfterMillis = 10_000L, nowProvider = { now })
        val code = sessions.save(session)!!
        val copied = prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }

        assertTrue(sessions.resetKeys())
        assertEquals(1, crypto.deletions)
        assertTrue(prefs.all.isEmpty())

        val editor = prefs.edit()
        copied.forEach { (k, v) -> editor.putString(k, v) }
        editor.commit()
        assertNull("a put-back blob must not open under the new keys", sessions.load(code))
    }

    @Test
    fun `a PIN reset fails when the session keys cannot be deleted`() {
        val code = sessionStore.save(session)!!

        assertFalse(sessionStore.resetKeys()) // JvmPrefsCrypto cannot delete its keys
        assertNull(sessionStore.load(code))
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
        const val ERASE_AT = "stamp_erase_at_"
    }

    /** A [PrefsCrypto] whose [deleteKeys] replaces its keys, as the Keystore regenerates deleted ones. */
    private class RotatingCrypto : PrefsCrypto {
        var deletions = 0
        private var delegate = JvmPrefsCrypto("generation-0")
        override fun encrypt(data: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> = delegate.encrypt(data, aad)
        override fun decrypt(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray): ByteArray =
            delegate.decrypt(ciphertext, iv, aad)
        override fun hmac(data: ByteArray): ByteArray = delegate.hmac(data)
        override fun deleteKeys(): Boolean {
            deletions++
            delegate = JvmPrefsCrypto("generation-$deletions")
            return true
        }
    }

    /** A [PrefsCrypto] whose HMAC throws for values stored under [key], as a failing Keystore does. */
    private class ThrowsForKey(private val key: String) : PrefsCrypto {
        private val delegate = JvmPrefsCrypto()
        override fun encrypt(data: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> = delegate.encrypt(data, aad)
        override fun decrypt(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray): ByteArray =
            delegate.decrypt(ciphertext, iv, aad)
        override fun hmac(data: ByteArray): ByteArray {
            if (String(data, Charsets.ISO_8859_1).startsWith(key)) throw IllegalStateException("keystore failed")
            return delegate.hmac(data)
        }
    }

    /** A [PrefsCrypto] whose keys cannot be used, as on a locked phone (#28). */
    private class LockedKeystore : PrefsCrypto {
        override fun encrypt(data: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> = throw IllegalStateException("locked")
        override fun decrypt(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray): ByteArray = throw IllegalStateException("locked")
        override fun hmac(data: ByteArray): ByteArray = throw IllegalStateException("locked")
    }

    /** A [PrefsCrypto] that throws on the nth encrypt call (1-based). */
    private class FailsOnNthEncrypt(private val failAt: Int) : PrefsCrypto {
        private val delegate = JvmPrefsCrypto()
        private var encrypts = 0
        override fun encrypt(data: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> {
            encrypts++
            if (encrypts == failAt) throw IllegalStateException("encrypt failed")
            return delegate.encrypt(data, aad)
        }
        override fun decrypt(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray): ByteArray =
            delegate.decrypt(ciphertext, iv, aad)
        override fun hmac(data: ByteArray): ByteArray = delegate.hmac(data)
    }
}