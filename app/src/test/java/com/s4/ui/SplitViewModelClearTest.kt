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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.s4.model.SplitParams
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** #27: the split result does not outlive the activity's ViewModel. */
class SplitViewModelClearTest {

    @Test
    fun clearingTheViewModelDropsTheSplitResult() {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SplitViewModel() as T
        }
        val viewModel = ViewModelProvider(store, factory)[SplitViewModel::class.java]
        viewModel.resumeSession(
            SplitSession(SplitParams(2, 3), listOf("a", "b", "c"), "00", 12, "f", false, ""),
            "ABCDEF",
        )
        assertNotNull(viewModel.session.value)

        store.clear()

        assertNull(viewModel.session.value)
        assertNull(viewModel.savedCode.value)
    }
}
