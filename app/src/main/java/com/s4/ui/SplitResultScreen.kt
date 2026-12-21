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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.data.repository.PinRepository
import com.s4.data.repository.SessionRepository
import com.s4.ui.components.ActionTone
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.components.FingerprintLine
import com.s4.ui.components.S4HeaderBar
import com.s4.ui.components.ShareWords
import com.s4.ui.components.TextAction
import com.s4.ui.components.identifierWordCount
import com.s4.ui.pin.PinVerifyDialog
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen result of a split. Stays on screen until the user explicitly
 * leaves (onDone, system back, or switching tabs) — no accidental dismissal,
 * and the shares are never regenerated while this page is up.
 *
 * From here a user can opt into the metal-stamping workflow: "Save for
 * stamping" persists the shares (PIN-gated) under a short code they write on
 * paper, and "Done stamping" wipes a saved session once every plate is done.
 */
@Composable
fun SplitResultScreen(
    viewModel: SplitViewModel,
    pinRepository: PinRepository,
    sessionRepository: SessionRepository,
    onOpenGuide: () -> Unit,
    onDone: () -> Unit,
) {
    val session = viewModel.session.collectAsState().value
    val savedCode = viewModel.savedCode.collectAsState().value
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    var showCopyWarning by remember { mutableStateOf(false) }
    var showSavePinDialog by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var showDoneStampingConfirm by remember { mutableStateOf(false) }
    val fingerprintPrefix = stringResource(R.string.fingerprint_prefix)

    val saveSession: (SplitSession) -> Unit = { sess ->
        scope.launch {
            isSaving = true
            saveFailed = false
            val code = withContext(Dispatchers.Default) {
                sessionRepository.save(sess.toStampingSession())
            }
            isSaving = false
            if (code != null) viewModel.markSessionSaved(code) else saveFailed = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        S4HeaderBar()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // ── Header ─────────────────────────────────────────────────────────
            ScreenHeader(
                title = stringResource(R.string.results_title),
                subtitle = session?.let {
                    stringResource(R.string.results_subtitle_format, it.params.threshold, it.shares.size)
                } ?: stringResource(R.string.results_subtitle_placeholder),
            )

        // ── Session metadata ───────────────────────────────────────────────
        session?.let { sess ->
            // Passphrase warning
            if (sess.passphraseUsed) {
                WarningBanner(stringResource(R.string.passphrase_warning))
            }

            // Fingerprint strip
            SectionCard {
                FingerprintLine(fingerprintPrefix, sess.fingerprint)
            }

            // Saved stamping session: the paper-written code + expiry policy
            savedCode?.let { code ->
                SectionCard(eyebrow = stringResource(R.string.saved_session_eyebrow), spacing = 0.dp) {
                    Text(
                        text  = stringResource(R.string.saved_code_label),
                        style = S4Type.rowTitle,
                        color = S4Theme.colors.ink2,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text  = code,
                        style = S4Type.code,
                        color = S4Theme.colors.vault,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text  = stringResource(R.string.saved_code_hint),
                        style = S4Type.small,
                        color = S4Theme.colors.ink2,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text  = stringResource(R.string.saved_expiry_note),
                        style = S4Type.small,
                        color = S4Theme.colors.ink2,
                    )
                }
            }

            // Share cards
            val identifierCount = remember(sess.shares) { identifierWordCount(sess.shares) }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                sess.shares.forEachIndexed { index, mnemonic ->
                    ShareCard(index = index + 1, mnemonic = mnemonic, identifierCount = identifierCount)
                }
            }
        }

        // ── Actions ────────────────────────────────────────────────────────
        Column {
            ErrorBanner(if (saveFailed) stringResource(R.string.save_failed) else "", Modifier.padding(bottom = 8.dp))

            if (savedCode == null) {
                TextAction(
                    label = if (isSaving) stringResource(R.string.saving) else stringResource(R.string.save_for_stamping),
                    onClick = {
                        // Always behind the PIN, even with no PIN record on disk.
                        if (session != null) showSavePinDialog = true
                    },
                    enabled  = session != null && !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("saveForStamping"),
                )
                Spacer(Modifier.height(8.dp))
            }

            if (showSavePinDialog && session != null) {
                PinVerifyDialog(
                    repository   = pinRepository,
                    title        = stringResource(R.string.save_pin_title),
                    description  = stringResource(R.string.save_pin_description),
                    confirmLabel = stringResource(R.string.save_for_stamping),
                    onDismiss    = { showSavePinDialog = false },
                    onVerified   = {
                        showSavePinDialog = false
                        saveSession(session)
                    },
                )
            }

            val copyText = session?.shares?.joinToString("\n")
            ActionButton(
                label        = if (copied) stringResource(R.string.copied) else stringResource(R.string.copy_all),
                loadingLabel = stringResource(R.string.copying),
                busy         = false,
                enabled      = copyText != null,
                onClick      = { if (copyText != null) showCopyWarning = true },
                modifier     = Modifier.fillMaxWidth(),
                touchOnly    = true,
            )

            if (showCopyWarning && copyText != null) {
                ClipboardRiskDialog(
                    title    = stringResource(R.string.copy_seed_title),
                    message  = stringResource(R.string.copy_seed_message),
                    onConfirm = {
                        showCopyWarning = false
                        SecretClipboard.copy(context, "S4 seed shares", copyText)
                        copied = true
                    },
                    onDismiss = { showCopyWarning = false },
                )
            }

            Spacer(Modifier.height(8.dp))
            TextAction(
                label    = stringResource(R.string.recovery_guide),
                onClick  = onOpenGuide,
                enabled  = session != null,
                modifier = Modifier.fillMaxWidth(),
            )

            if (savedCode != null) {
                TextAction(
                    label    = stringResource(R.string.done_stamping),
                    onClick  = { showDoneStampingConfirm = true },
                    tone     = ActionTone.Danger,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("doneStamping"),
                )
            }

            if (showDoneStampingConfirm && savedCode != null) {
                ClearAirDialog(
                    title = stringResource(R.string.done_stamping_confirm_title),
                    text  = stringResource(R.string.done_stamping_confirm_message, savedCode),
                    onDismissRequest = { showDoneStampingConfirm = false },
                    confirmLabel = stringResource(R.string.erase),
                    destructive = true,
                    onConfirm = {
                        showDoneStampingConfirm = false
                        scope.launch { sessionRepository.delete(savedCode) }
                        onDone()
                    },
                    dismissLabel = stringResource(R.string.cancel),
                    onDismiss = { showDoneStampingConfirm = false },
                )
            }

            TextAction(
                label    = stringResource(R.string.done),
                onClick  = onDone,
                tone     = ActionTone.Quiet,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ShareCard
// ─────────────────────────────────────────────────────────────────────────────

/** A single share: its number and name, then its words as a numbered grid. */
@Composable
private fun ShareCard(index: Int, mnemonic: String, identifierCount: Int) {
    // Each share is revealed to accessibility services on its own (#26).
    var revealed by remember(mnemonic) { mutableStateOf(false) }
    val label = stringResource(R.string.share_label_format, index)
    val words = remember(mnemonic) { mnemonic.split(' ') }
    SectionCard(edge = BorderStroke(1.5.dp, S4Theme.colors.edge), spacing = 4.dp) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).background(S4Theme.colors.raised, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                // The name beside it already says the number.
                Text("$index", style = S4Type.value, color = S4Theme.colors.ink, modifier = Modifier.clearAndSetSemantics {})
            }
            Text(text = label, style = S4Type.rowTitle, color = S4Theme.colors.ink)
        }
        ShareWords(
            words = words,
            identifierCount = identifierCount,
            modifier = Modifier
                .testTag("share_$index")
                .secretSemantics(
                    revealed    = revealed,
                    description = stringResource(R.string.secret_hidden_format, label),
                    onReveal    = { revealed = true },
                )
                // Revealed, the grid is read as the share's own line of words.
                .then(
                    if (revealed) Modifier.clearAndSetSemantics { text = AnnotatedString(mnemonic) }
                    else Modifier,
                ),
        )
    }
}
