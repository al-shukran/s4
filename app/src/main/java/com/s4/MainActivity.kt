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

package com.s4

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.s4.data.repository.KeyMigration
import com.s4.data.repository.PinRepository
import com.s4.data.repository.SessionRepository
import com.s4.navigation.Routes
import com.s4.ui.NoPersonalizedLearning
import com.s4.ui.RecoveryGuideScreen
import com.s4.ui.RestoreScreen
import com.s4.ui.SettingsScreen
import com.s4.ui.SplitResultScreen
import com.s4.ui.SplitScreen
import com.s4.ui.SplitViewModel
import com.s4.ui.components.S4BottomNavigationBar
import com.s4.ui.pin.AuthPinScreen
import com.s4.ui.pin.PinManagementScreen
import com.s4.ui.shieldSecretContent
import com.s4.ui.theme.S4Motion
import com.s4.ui.theme.S4Theme
import com.s4.ui.toSplitSession

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // FLAG_SECURE: block screenshots, recents snapshots, and screen-mirroring
        // capture of seed material. This app's entire purpose is displaying
        // secret material, so the flag is set unconditionally (wallet-app practice).
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        shieldSecretContent(window.decorView)
        KeyMigration.migrateLegacyKeys(applicationContext)
        enableEdgeToEdge()
        setContent {
            S4Theme {
                NoPersonalizedLearning {
                    Box(Modifier.fillMaxSize()) {
                        S4App()
                        StatusBarProtection(Modifier.align(Alignment.TopStart))
                    }
                }
            }
        }
    }
}

@Composable
fun S4App() {
    val context = LocalContext.current
    val pinRepository = remember { PinRepository(context) }
    val sessionRepository = remember { SessionRepository(context) }

    // PIN gate state: mandatory — PIN is required. The app always starts locked;
    // AuthPinScreen shows setup (no PIN) or unlock (PIN set). No skip path.
    var isUnlocked by remember { mutableStateOf(false) }

    // Re-lock when the app goes to background (ON_STOP).
    // This covers lending the phone / shoulder-surfing when the Android lock
    // screen is already unlocked — the in-memory `isUnlocked` flag alone would
    // otherwise keep seed material exposed. Uses the monotonic clock's lockout
    // state for the gate, not just `remember`, so a backgrounded app always
    // re-enters through `AuthPinScreen`.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, isUnlocked) {
        val observer = LifecycleEventObserver { _, event ->
            // Always: a PIN record gone from disk must not keep the app open;
            // the gate then asks for a new PIN, which erases saved sessions.
            if (event == Lifecycle.Event.ON_STOP) {
                isUnlocked = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Created above the lock gate so the back stack survives a re-lock: after
    // unlocking, the user returns to the screen they were on (for example the
    // split results, which must never be regenerated mid-copy).
    val navController = rememberNavController()
    val splitViewModel: SplitViewModel = viewModel()
    // A PIN set without the old one erases saved sessions; one already open in
    // memory is dropped with them.
    val eraseSessions = {
        splitViewModel.dismissResult()
        sessionRepository.resetForNewPin()
    }

    if (!isUnlocked) {
        AuthPinScreen(
            repository = pinRepository,
            onAuthenticated = {
                // A PIN check can finish after the app was stopped; it must
                // not undo the re-lock.
                isUnlocked = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                // The session keys work only while the phone is unlocked (#28),
                // so an expiry alarm that fired while it was locked did nothing:
                // erase what expired since, and re-arm the alarms.
                sessionRepository.sweepExpired()
                sessionRepository.rescheduleAll()
            },
            eraseSessions = eraseSessions,
        )
        return
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            // Hide bottom bar on settings / pin management screens
            if (currentRoute != Routes.SETTINGS && currentRoute != Routes.PIN_MANAGE) {
                S4BottomNavigationBar(
                    selectedTab = Routes.selectedTab(currentRoute),
                    onSelect = { route -> navController.navigateTo(route) },
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.SPLIT,
            modifier = Modifier.padding(innerPadding),
            // Clear Air push and pop: a short slide with a fade.
            enterTransition = { fadeIn(push()) + slideInHorizontally(push()) { it * 8 / 100 } },
            exitTransition = { fadeOut(push()) },
            popEnterTransition = { fadeIn(pop()) },
            popExitTransition = { fadeOut(pop()) + slideOutHorizontally(pop()) { it * 8 / 100 } },
        ) {
            composable(Routes.SPLIT) {
                SplitScreen(
                    viewModel = splitViewModel,
                    pinRepository = pinRepository,
                    sessionRepository = sessionRepository,
                    onSplitComplete = { navController.navigateTo(Routes.SPLIT_RESULT) },
                    onOpenGuide = { navController.navigateTo(Routes.GUIDE) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                )
            }
            composable(Routes.RESTORE) {
                RestoreScreen(
                    onOpenGuide = { navController.navigateTo(Routes.GUIDE) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                )
            }
            composable(Routes.SPLIT_RESULT) {
                // Back leaves the results the way Done does: the split is
                // dropped, not kept in memory behind the Split screen (#27).
                BackHandler {
                    splitViewModel.dismissResult()
                    navController.popBackStack()
                }
                SplitResultScreen(
                    viewModel = splitViewModel,
                    pinRepository = pinRepository,
                    sessionRepository = sessionRepository,
                    onOpenGuide = { navController.navigateTo(Routes.GUIDE) },
                    onDone = {
                        splitViewModel.dismissResult()
                        navController.popBackStack()
                    },
                )
            }
            composable(Routes.GUIDE) {
                // Back leaves the guide the way Done does: the split is dropped (#27).
                BackHandler {
                    splitViewModel.dismissResult()
                    navController.popBackStack()
                }
                RecoveryGuideScreen(
                    viewModel = splitViewModel,
                    onDone = {
                        splitViewModel.dismissResult()
                        navController.popBackStack()
                    },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    pinRepository = pinRepository,
                    sessionRepository = sessionRepository,
                    onOpenSession = { code, session ->
                        splitViewModel.resumeSession(session.toSplitSession(), code)
                        navController.popBackStack()
                        navController.navigate(Routes.SPLIT_RESULT)
                    },
                    onManagePin = { navController.navigate(Routes.PIN_MANAGE) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.PIN_MANAGE) {
                PinManagementScreen(
                    repository = pinRepository,
                    eraseSessions = eraseSessions,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

private fun <T> push() = tween<T>(S4Motion.PUSH_MILLIS, easing = S4Motion.Easing)

private fun <T> pop() = tween<T>(S4Motion.POP_MILLIS, easing = S4Motion.Easing)

/**
 * Paints the status bar in the page colour over scrolling content, so no line
 * of a share is half hidden behind the clock. It takes no room and no touches.
 */
@Composable
private fun StatusBarProtection(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(S4Theme.colors.paper))
}

private fun NavHostController.navigateTo(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
