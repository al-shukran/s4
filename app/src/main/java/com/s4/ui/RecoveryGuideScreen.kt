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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.guide.RecoveryGuide
import com.s4.ui.components.ActionTone
import com.s4.ui.components.S4HeaderBar
import com.s4.ui.components.TextAction
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type

/**
 * The Recovery Guide (R3) — the verbatim-copyable artifact the user hand-writes
 * alongside the shares. Rendered with the real T/N + fingerprint from the last
 * split session, or as a blank template when opened with none.
 */
@Composable
fun RecoveryGuideScreen(viewModel: SplitViewModel, onDone: () -> Unit) {
    val session by viewModel.session.collectAsState()
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    val text = remember(session) {
        session?.let {
            RecoveryGuide.render(
                params             = it.params,
                seedWordCount      = it.seedWordCount,
                fingerprint        = it.fingerprint,
                passphraseUsed     = it.passphraseUsed,
                passphraseLocation = it.passphraseLocation,
            )
        } ?: RecoveryGuide.renderGeneric()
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
                title    = stringResource(R.string.guide_title),
                subtitle = stringResource(R.string.guide_subtitle),
            )

        // ── Guide text card ────────────────────────────────────────────────
        // A session-backed guide names this wallet's T/N, fingerprint and
        // passphrase location; it stays hidden until revealed (#26).
        var guideRevealed by remember(text) { mutableStateOf(false) }
        val guideLabel = stringResource(R.string.guide_eyebrow)
        SectionCard(eyebrow = guideLabel) {
            Text(
                text     = text,
                style    = S4Type.guide,
                color    = S4Theme.colors.ink,
                modifier = Modifier
                    .testTag("guideText")
                    .secretSemantics(
                        // The generic guide is a blank template.
                        revealed    = session == null || guideRevealed,
                        description = stringResource(R.string.secret_hidden_format, guideLabel),
                        onReveal    = { guideRevealed = true },
                    ),
            )
        }

        // ── Actions ────────────────────────────────────────────────────────
        Column {
            ActionButton(
                label        = if (copied) stringResource(R.string.guide_copied) else stringResource(R.string.copy_guide),
                loadingLabel = stringResource(R.string.copying),
                busy         = false,
                onClick      = {
                    SecretClipboard.copy(context, "S4 recovery guide", text)
                    copied = true
                },
                modifier  = Modifier.fillMaxWidth(),
                touchOnly = true,
            )
            Spacer(Modifier.height(8.dp))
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
