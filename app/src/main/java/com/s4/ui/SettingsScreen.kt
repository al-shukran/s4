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

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.data.repository.PinRepository
import com.s4.data.repository.SessionRepository
import com.s4.model.StampingSession
import com.s4.ui.components.ActionTone
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.components.Hairline
import com.s4.ui.components.S4HeaderBar
import com.s4.ui.components.TextAction
import com.s4.ui.pin.PinVerifyDialog
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import com.s4.ui.theme.pressScale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun SettingsScreen(
    pinRepository: PinRepository,
    sessionRepository: SessionRepository,
    onOpenSession: (String, StampingSession) -> Unit,
    onManagePin: () -> Unit,
    onBack: () -> Unit,
) {
    // The list keeps only what it shows (#27): the shares of every session are
    // decrypted to read these fields, then dropped.
    val loadSessions = {
        sessionRepository.codes().mapNotNull { code ->
            sessionRepository.load(code)?.summary(code)
        }
    }
    var sessions by remember { mutableStateOf(loadSessions()) }
    var wipeCode by remember { mutableStateOf<String?>(null) }
    var sessionNotice by remember { mutableStateOf("") }
    // A saved session holds the full share set, so opening it asks for the
    // PIN first, as Resume on the Split screen does (#15).
    var pinCheckCode by remember { mutableStateOf<String?>(null) }
    val openSession: (String) -> Unit = { code ->
        when (val opened = openSavedSession(code, sessionRepository::load, loadSessions)) {
            is SavedSessionOpen.Opened -> onOpenSession(code, opened.session)
            is SavedSessionOpen.Unavailable -> {
                sessions = opened.remaining
                sessionNotice = SESSION_UNAVAILABLE
            }
        }
    }

    Scaffold(
        topBar = { S4HeaderBar(showSettings = false, onSettingsClick = {}) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            ScreenHeader(
                title = "Settings",
                subtitle = "Manage app protection and preferences.",
            )

            SectionCard(eyebrow = "Security", spacing = 0.dp) {
                val source = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .pressScale(source)
                        .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onManagePin),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(40.dp).background(S4Theme.colors.raised, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = S4Theme.colors.ink,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(text = "Change PIN", style = S4Type.rowTitle, color = S4Theme.colors.ink)
                        Text(
                            text = "PIN protection is enabled (required)",
                            style = S4Type.small,
                            color = S4Theme.colors.ink2,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = S4Theme.colors.ink2,
                    )
                }
                Hairline(Modifier.padding(vertical = 16.dp))
                Text(
                    text = "A mandatory 6-digit PIN protects seed material when the app opens. After 5 failed attempts, a cooldown is enforced. If you forget the PIN, you must reinstall the app.",
                    style = S4Type.small,
                    color = S4Theme.colors.ink2,
                )
            }

            SectionCard(eyebrow = "Saved stamping sessions") {
                ErrorBanner(sessionNotice)
                if (sessions.isEmpty()) {
                    Text(
                        text = "No saved sessions. Save a split for metal stamping from the results screen.",
                        style = S4Type.small,
                        color = S4Theme.colors.ink2,
                    )
                } else {
                    sessions.forEach { session ->
                        SessionRow(
                            session = session,
                            // Always behind the PIN, even with no PIN record on disk.
                            onOpen = { pinCheckCode = session.code },
                            onErase = { wipeCode = session.code },
                        )
                    }
                    Hairline(Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "Tap a session to view its shares. Each session is erased automatically 7 days after saving. Erasing one here is permanent.",
                        style = S4Type.small,
                        color = S4Theme.colors.ink2,
                    )
                }
            }

            TextAction(
                label = "Back",
                onClick = onBack,
                tone = ActionTone.Quiet,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    pinCheckCode?.let { code ->
        PinVerifyDialog(
            repository = pinRepository,
            title = stringResource(R.string.resume_pin_title),
            description = stringResource(R.string.resume_pin_description),
            onDismiss = { pinCheckCode = null },
            onVerified = {
                pinCheckCode = null
                openSession(code)
            },
        )
    }

    if (wipeCode != null) {
        ClearAirDialog(
            title = "Erase this session?",
            text = "This permanently deletes the shares of session $wipeCode from this phone.",
            onDismissRequest = { wipeCode = null },
            confirmLabel = "Erase",
            destructive = true,
            confirmTestTag = "confirmEraseSession",
            onConfirm = {
                sessionRepository.delete(wipeCode!!)
                sessions = loadSessions()
                wipeCode = null
            },
            dismissLabel = "Cancel",
            onDismiss = { wipeCode = null },
        )
    }
}

internal const val SESSION_UNAVAILABLE = "This session has expired or can no longer be read, so it was removed from the list."

internal sealed class SavedSessionOpen {
    data class Opened(val session: StampingSession) : SavedSessionOpen()

    /** The session is gone (expired since the list was built, or unreadable). */
    data class Unavailable(val remaining: List<SessionSummary>) : SavedSessionOpen()
}

/** What the Settings list shows of a saved session: no shares and no entropy. */
internal data class SessionSummary(
    val code: String,
    val threshold: Int,
    val shareCount: Int,
    val createdAt: Long,
)

internal fun StampingSession.summary(code: String) = SessionSummary(code, threshold, shareCount, createdAt)

/**
 * Opens a saved session from the Settings list. The list is built once, so a
 * row can outlive its session (it expires while Settings is open); then the
 * refreshed list is returned so the stale row goes and the user is told.
 */
internal fun openSavedSession(
    code: String,
    load: (String) -> StampingSession?,
    listSessions: () -> List<SessionSummary>,
): SavedSessionOpen =
    load(code)?.let { SavedSessionOpen.Opened(it) } ?: SavedSessionOpen.Unavailable(listSessions())

/** One saved stamping session: its paper code, T/N, expiry date, and actions. */
@Composable
private fun SessionRow(
    session: SessionSummary,
    onOpen: () -> Unit,
    onErase: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onOpen),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = session.code, style = S4Type.value, color = S4Theme.colors.vault)
            Text(
                text = "any ${session.threshold} of ${session.shareCount} shares",
                style = S4Type.small,
                color = S4Theme.colors.ink2,
            )
            Text(
                text = "Expires ${expiryDate(session)}",
                style = S4Type.small,
                color = S4Theme.colors.ink2,
            )
        }
        TextAction("Open", onOpen)
        TextAction("Erase", onErase, tone = ActionTone.Danger)
    }
}

private val expiryFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

private fun expiryDate(session: SessionSummary): String =
    Instant.ofEpochMilli(session.createdAt + SessionRepository.EXPIRE_AFTER_MILLIS)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(expiryFormatter)
