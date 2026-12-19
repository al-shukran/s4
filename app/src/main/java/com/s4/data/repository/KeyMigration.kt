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

import android.content.Context
import android.content.SharedPreferences
import com.s4.data.crypto.KeystoreManager
import com.s4.data.crypto.PrefsCrypto

/**
 * Moves data from the single unbound key pair of earlier versions to the
 * per-file pairs bound to an unlocked phone (#28, GHSA-3q5x-qqr4-5g5h).
 */
internal object KeyMigration {

    /**
     * Runs at app start and from the scrub receivers, only while the phone
     * is unlocked. The old
     * keys are deleted only after both files moved; otherwise the next start
     * tries again.
     */
    fun migrateLegacyKeys(context: Context) {
        val legacy = runCatching { KeystoreManager.legacyOrNull() }.getOrNull() ?: return
        migrate(
            legacy,
            listOf(
                PinRepository.prefs(context) to KeystoreManager.forPin(),
                SessionRepository.prefs(context) to KeystoreManager.forSessions(),
            ),
        )
    }

    /** Moves every file to its own keys; deletes [legacy] only when all moved. */
    fun migrate(legacy: PrefsCrypto, files: List<Pair<SharedPreferences, PrefsCrypto>>) {
        if (files.all { (prefs, current) -> reprotect(prefs, legacy, current) }) legacy.deleteKeys()
    }

    /**
     * Re-protects every value of [prefs] that [legacy] can read under [current],
     * in one commit. A value [legacy] cannot verify (already moved, or edited)
     * is left as it is and fails closed as before. Returns false, writing
     * nothing, when [legacy] cannot be used now or the write fails.
     */
    fun reprotect(prefs: SharedPreferences, legacy: PrefsCrypto, current: PrefsCrypto): Boolean {
        val from = ProtectedPrefsStore(prefs, legacy)
        val moved = mutableListOf<Pair<String, String>>()
        for ((key, value) in prefs.all) {
            if (value !is String || !value.startsWith(ProtectedPrefsStore.ENC_PREFIX)) continue
            when (val read = from.readProtected(key)) {
                is ProtectedPrefsStore.ProtectedRead.Value -> moved += key to read.value
                ProtectedPrefsStore.ProtectedRead.Unavailable -> return false
                ProtectedPrefsStore.ProtectedRead.Invalid, null -> Unit
            }
        }
        return moved.isEmpty() || ProtectedPrefsStore(prefs, current).protectedPutAll(moved)
    }
}
