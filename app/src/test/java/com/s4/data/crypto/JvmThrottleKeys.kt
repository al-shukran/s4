package com.s4.data.crypto

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** In-memory [ThrottleKeys]; [unavailable] stands in for a Keystore that cannot be used now. */
class JvmThrottleKeys : ThrottleKeys {
    private val slots = mutableMapOf<Int, ByteArray>()
    var unavailable = false

    override fun exists(slot: Int): Boolean {
        check(!unavailable)
        return slot in slots
    }

    override fun regenerate(slot: Int) {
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
