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

import android.app.KeyguardManager
import android.content.Context
import com.s4.data.repository.KeyMigration
import com.s4.data.repository.SessionRepository

/** The background erase of expired sessions, run by both receivers. */
internal object SessionScrub {

    fun run(context: Context) {
        val repository = SessionRepository(context)
        run(
            locked = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true,
            eraseDue = repository::eraseDue,
            hasSessions = repository::hasStoredSessions,
            retryLater = SessionExpiryAlarm(context)::retryLater,
            migrate = { KeyMigration.migrateLegacyKeys(context) },
            sweepAndRearm = {
                repository.sweepExpired()
                repository.rescheduleAll()
            },
        )
    }

    /**
     * Records past their erase deadline are removed first; that needs no key,
     * so it also runs on a locked phone (#40). While the phone is locked the
     * session keys cannot be used (#28), so another try is armed for what
     * remains. Otherwise data still under the keys of an earlier version is
     * moved first: an alarm or a reboot can come before the app is opened
     * after an update.
     */
    fun run(
        locked: Boolean,
        eraseDue: () -> Boolean,
        hasSessions: () -> Boolean,
        retryLater: () -> Unit,
        migrate: () -> Unit,
        sweepAndRearm: () -> Unit,
    ) {
        // A failed commit can drop the record from memory but not from disk.
        val erased = eraseDue()
        if (locked) {
            if (!erased || hasSessions()) retryLater()
            return
        }
        migrate()
        sweepAndRearm()
        if (!erased) retryLater()
    }
}
