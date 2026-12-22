package com.s4.data.crypto

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * In-memory [ThrottleKeys]; [unavailable] stands in for a Keystore that cannot
 * be used now, such as on a locked phone, where a key can still be deleted.
 */
class JvmThrottleKeys : ThrottleKeys {
    private val slots = mutableMapOf<Int, ByteArray>()
    var unavailable = false

    override fun exists(slot: Int): Boolean {
        check(!unavailable)
        return slot in slots
    }

    override fun regenerate(slot: Int) {
        // As KeystoreThrottleKeys: the old key is deleted before the new one is made.
        slots.remove(slot)
        check(!unavailable)
        slots[slot] = ByteArray(32).also { SecureRandom().nextBytes(it) }
    }

    override fun delete(slot: Int) {
        slots.remove(slot)
    }

    override fun mac(slot: Int, data: ByteArray): ByteArray? {
        check(!unavailable)
        val key = slots[slot] ?: return null
        return Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    }
}
