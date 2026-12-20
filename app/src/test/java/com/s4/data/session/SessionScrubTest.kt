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

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionScrubTest {

    private fun scrub(locked: Boolean, hasSessions: Boolean = true, erased: Boolean = true): List<String> {
        val steps = mutableListOf<String>()
        SessionScrub.run(
            locked = locked,
            eraseDue = {
                steps += "erase"
                erased
            },
            hasSessions = { hasSessions },
            retryLater = { steps += "retry" },
            migrate = { steps += "migrate" },
            sweepAndRearm = { steps += "sweep" },
        )
        return steps
    }

    @Test
    fun aLockedPhoneErasesWhatIsDueAndGetsAnotherTry() = assertEquals(listOf("erase", "retry"), scrub(locked = true))

    @Test
    fun noTryIsArmedWithoutSessions() = assertEquals(listOf("erase"), scrub(locked = true, hasSessions = false))

    @Test
    fun aFailedEraseGetsAnotherTry() {
        assertEquals(listOf("erase", "retry"), scrub(locked = true, hasSessions = false, erased = false))
        assertEquals(listOf("erase", "migrate", "sweep", "retry"), scrub(locked = false, erased = false))
    }

    @Test
    fun oldKeyDataMovesBeforeTheSweep() = assertEquals(listOf("erase", "migrate", "sweep"), scrub(locked = false))
}
