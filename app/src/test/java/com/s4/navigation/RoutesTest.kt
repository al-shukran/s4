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

package com.s4.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #13: the bottom bar marks the tab the user is on, never Restore by default. */
class RoutesTest {

    @Test
    fun splitFlowSelectsSplit() {
        assertEquals(Routes.SPLIT, Routes.selectedTab(Routes.SPLIT))
        assertEquals(Routes.SPLIT, Routes.selectedTab(Routes.SPLIT_RESULT))
    }

    @Test
    fun restoreSelectsRestore() {
        assertEquals(Routes.RESTORE, Routes.selectedTab(Routes.RESTORE))
    }

    @Test
    fun recoveryGuideSelectsNeitherTab() {
        assertNull(Routes.selectedTab(Routes.GUIDE))
    }

    @Test
    fun everyOtherRouteSelectsNeitherTab() {
        for (route in listOf(Routes.SETTINGS, Routes.PIN_MANAGE, null)) {
            assertNull(route, Routes.selectedTab(route))
        }
    }
}
