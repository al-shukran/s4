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

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Two HMAC key slots held outside the app's files. The PIN throttle record is
 * tagged under one slot; each write moves it to a new key in the other slot
 * and deletes the old key, so an earlier copy of the record no longer verifies.
 */
interface ThrottleKeys {
    /** Whether [slot] holds a key. Throws when the store cannot be asked now. */
    fun exists(slot: Int): Boolean

    /** Replaces the key in [slot] with a new one. Throws on failure. */
    fun regenerate(slot: Int)

    /** Deletes the key in [slot], if there is one. */
    fun delete(slot: Int)

    /**
     * The HMAC of [data] under the key in [slot], or null when that key is gone
     * or can never be used again. Throws when it cannot be used now.
     */
    fun mac(slot: Int, data: ByteArray): ByteArray?
}

/**
 * [ThrottleKeys] in the Android Keystore, bound to an unlocked phone like the
 * other keys (#28). A Keystore restore by root is outside what they protect.
 */
class KeystoreThrottleKeys : ThrottleKeys {
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    override fun exists(slot: Int): Boolean = keyStore.containsAlias(alias(slot))

    override fun regenerate(slot: Int) {
        keyStore.deleteEntry(alias(slot))
        val spec = KeyGenParameterSpec.Builder(alias(slot), KeyProperties.PURPOSE_SIGN)
            .setKeySize(256)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setUnlockedDeviceRequired(true) }
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    override fun delete(slot: Int) = keyStore.deleteEntry(alias(slot))

    override fun mac(slot: Int, data: ByteArray): ByteArray? {
        val key: SecretKey = try {
            (keyStore.getEntry(alias(slot), null) as? KeyStore.SecretKeyEntry)?.secretKey
        } catch (e: UnrecoverableKeyException) {
            null
        } ?: return null
        return Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(data)
    }

    private fun alias(slot: Int) = "S4PinThrottleKey$slot"

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
