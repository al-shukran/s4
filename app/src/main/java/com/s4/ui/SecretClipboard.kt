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

package com.s4.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock

/**
 * Copies seed material (shares, a guide with the entropy) to the clipboard
 * (#29): the clip is marked sensitive, so Android 13+ hides its preview, and it
 * is cleared [CLEAR_AFTER_MS] after the copy while the app process lives.
 */
object SecretClipboard {
    const val CLEAR_AFTER_MS = 60_000L

    /** ClipDescription.EXTRA_IS_SENSITIVE (API 33); older versions ignore it. */
    internal const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    private const val CHECK_EVERY_MS = 1_000L

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val clearToken = Any()

    fun copy(context: Context, label: String, text: String) {
        val clipboard = context.applicationContext.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, text).apply {
            description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        }
        clipboard.setPrimaryClip(clip)
        handler.removeCallbacksAndMessages(clearToken)
        clearAt(clipboard, label, SystemClock.elapsedRealtime() + CLEAR_AFTER_MS)
    }

    /**
     * Handler delays stop while the phone sleeps, so the deadline is on
     * elapsedRealtime and checked every second: an overdue clip is cleared
     * within a second of the phone waking.
     */
    private fun clearAt(clipboard: ClipboardManager, label: String, deadline: Long) {
        handler.postAtTime(
            {
                if (SystemClock.elapsedRealtime() >= deadline) clear(clipboard, label) else clearAt(clipboard, label, deadline)
            },
            clearToken,
            SystemClock.uptimeMillis() + nextCheckDelayMs(deadline, SystemClock.elapsedRealtime()),
        )
    }

    internal fun nextCheckDelayMs(deadline: Long, now: Long): Long = (deadline - now).coerceIn(0L, CHECK_EVERY_MS)

    /**
     * Clears the clipboard unless it now holds something else. In the
     * background Android 10+ hides the clip, and then it is cleared anyway.
     */
    internal fun clear(clipboard: ClipboardManager, label: String) {
        val current = clipboard.primaryClipDescription
        if (current != null && current.label != label) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            clipboard.clearPrimaryClip()
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
}
