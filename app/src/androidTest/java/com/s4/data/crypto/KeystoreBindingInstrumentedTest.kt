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

package com.s4.data.crypto

import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.s4.data.repository.KeyMigration
import com.s4.data.repository.PinRepository
import com.s4.data.repository.ProtectedPrefsStore
import com.s4.data.repository.SessionRepository
import com.s4.model.StampingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/** #28 and GHSA-3q5x-qqr4-5g5h on the real Android Keystore. */
@RunWith(AndroidJUnit4::class)
class KeystoreBindingInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val aliases = listOf("S4PinKey", "S4PinHmacKey", "S4SessionKey", "S4SessionHmacKey", "S4MasterKey", "S4HmacKey")

    private val session = StampingSession(
        threshold = 2,
        shareCount = 3,
        shares = listOf("a", "b", "c"),
        entropyHex = "00112233445566778899aabbccddeeff",
        seedWordCount = 12,
        fingerprint = "f",
        passphraseUsed = false,
        passphraseLocation = "",
        createdAt = 1L,
    )

    @Before
    fun clean() {
        aliases.forEach { keyStore.deleteEntry(it) }
        PinRepository.prefs(context).edit().clear().commit()
        SessionRepository.prefs(context).edit().clear().commit()
    }

    private fun keyInfo(alias: String, algorithm: String): KeyInfo {
        val key = (keyStore.getEntry(alias, null) as KeyStore.SecretKeyEntry).secretKey as SecretKey
        return SecretKeyFactory.getInstance(algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo
    }

    /** Checks the specs the keys are generated from, which every Android 9+ reports. */
    @Test
    fun newKeySpecsNeedAnUnlockedPhone() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        for (crypto in listOf(KeystoreManager.forPin(), KeystoreManager.forSessions())) {
            assertTrue(crypto.masterKeySpec("spec").isUnlockedDeviceRequired)
            assertTrue(crypto.hmacKeySpec("spec").isUnlockedDeviceRequired)
        }
    }

    @Test
    fun newKeysWorkOnlyOnAnUnlockedPhone() {
        val reader = runCatching { KeyInfo::class.java.getMethod("isUnlockedDeviceRequired") }.getOrNull()
        assumeTrue("KeyInfo cannot report the binding on this Android version", reader != null)
        val crypto = KeystoreManager.forSessions()
        crypto.hmac(crypto.encrypt(byteArrayOf(1), byteArrayOf()).first) // creates both keys

        for ((alias, algorithm) in listOf("S4SessionKey" to KeyProperties.KEY_ALGORITHM_AES, "S4SessionHmacKey" to KeyProperties.KEY_ALGORITHM_HMAC_SHA256)) {
            assertEquals("$alias must need an unlocked phone", true, reader!!.invoke(keyInfo(alias, algorithm)))
        }
    }

    @Test
    fun dataUnderTheOldKeysMovesToTheNewOnes_andTheOldKeysAreDeleted() {
        val legacy = KeystoreManager("S4MasterKey", "S4HmacKey", unlockedDeviceRequired = false)
        ProtectedPrefsStore(PinRepository.prefs(context), legacy).protectedPutString("pin_record", "record")
        ProtectedPrefsStore(SessionRepository.prefs(context), legacy).protectedPutString("stamp_session_codes", "ABCDEF")

        KeyMigration.migrateLegacyKeys(context)

        assertEquals("record", ProtectedPrefsStore(PinRepository.prefs(context), KeystoreManager.forPin()).readProtectedValueOrNull("pin_record"))
        assertEquals("ABCDEF", ProtectedPrefsStore(SessionRepository.prefs(context), KeystoreManager.forSessions()).readProtectedValueOrNull("stamp_session_codes"))
        assertNull("the old keys are deleted", KeystoreManager.legacyOrNull())
    }

    @Test
    fun aSessionPutBackAfterAPinResetCannotBeRead() {
        val repository = SessionRepository(context)
        val code = repository.save(session)
        assertNotNull(code)
        val copied = SessionRepository.prefs(context).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }

        assertTrue(repository.resetForNewPin())
        val editor = SessionRepository.prefs(context).edit()
        copied.forEach { (k, v) -> editor.putString(k, v) }
        editor.commit()

        assertNull(SessionRepository(context).load(code!!))
        assertNull(repository.load(code))
    }
}
