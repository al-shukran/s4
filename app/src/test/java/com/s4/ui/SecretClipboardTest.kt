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

import org.junit.Assert.assertEquals
import org.junit.Test

class SecretClipboardTest {

    @Test
    fun theDeadlineIsCheckedEverySecond() {
        assertEquals(1_000L, SecretClipboard.nextCheckDelayMs(deadline = 60_000L, now = 0L))
        assertEquals(400L, SecretClipboard.nextCheckDelayMs(deadline = 60_000L, now = 59_600L))
        assertEquals("overdue after sleep", 0L, SecretClipboard.nextCheckDelayMs(deadline = 60_000L, now = 3_600_000L))
    }
}
