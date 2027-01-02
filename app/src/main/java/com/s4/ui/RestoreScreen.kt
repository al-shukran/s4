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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.bip39.Bip39
import com.s4.crypto.Slip39Exception
import com.s4.ui.components.ActionTone
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.components.ClearAirField
import com.s4.ui.components.FingerprintLine
import com.s4.ui.components.S4HeaderBar
import com.s4.ui.components.ShareWords
import com.s4.ui.components.TextAction
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A successfully restored wallet: seed words + verification fingerprint. */
data class RestoreResult(
    val words: List<String>,
    val fingerprint: String,
    val passphraseUsed: Boolean,
)

@Composable
fun RestoreScreen(
    onOpenGuide: () -> Unit,
    onOpenSettings: () -> Unit = {},
    initialShares: String = "",
    initialPassphrase: String = "",
) {
    // Share/passphrase fields use plain `remember` (not `rememberSaveable`) so
    // the secret text never lands in system-managed saved-state bundles.
    var shares by remember { mutableStateOf(RestoreShares().typed(initialShares)) }
    LaunchedEffect(initialShares) {
        shares = RestoreShares().typed(initialShares)
    }
    var passphrase by remember { mutableStateOf(initialPassphrase) }
    var passphraseVisible by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<RestoreResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val fingerprintPrefix = stringResource(R.string.fingerprint_prefix)
    val fingerprintWithPassphrasePrefix = stringResource(R.string.fingerprint_with_passphrase_prefix)
    val errNotEnoughShares = stringResource(R.string.restore_err_not_enough)
    val errMismatchedSet = stringResource(R.string.restore_err_mismatch)
    val errBadChecksum = stringResource(R.string.restore_err_checksum)
    val errTooFewWords = stringResource(R.string.restore_err_too_few_words)
    val errFallback = stringResource(R.string.restore_err_fallback)
    val errInvalidInput = stringResource(R.string.restore_err_invalid_input)

    fun update(next: RestoreShares) {
        shares = next
        error = null
        result = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        S4HeaderBar(onSettingsClick = onOpenSettings)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // ── Header ─────────────────────────────────────────────────────────
            ScreenHeader(
                title    = stringResource(R.string.restore_title),
                subtitle = stringResource(R.string.restore_subtitle),
            )

            // ── Shares: folded rows, then the share being typed ───────────────
            ShareCards(
                shares   = shares,
                onChange = { update(it) },
                onRemove = { removing = it },
            )

            // ── Passphrase ─────────────────────────────────────────────────────
            PassphraseField(
                value           = passphrase,
                visible         = passphraseVisible,
                onValueChange   = { passphrase = it; error = null; result = null },
                onToggleVisible = { passphraseVisible = !passphraseVisible },
                modifier        = Modifier.fillMaxWidth(),
            )

            // ── Error ──────────────────────────────────────────────────────────
            ErrorBanner(error.orEmpty())

            // ── Result card ────────────────────────────────────────────────────
            result?.let { res ->
                var wordsRevealed by remember(res) { mutableStateOf(false) }
                val recoveredLabel = stringResource(R.string.recovered_eyebrow)
                SectionCard(eyebrow = recoveredLabel, spacing = 0.dp) {
                    // The numbered grid picks its column count so an 8-letter word always fits unbroken.
                    ShareWords(
                        words = res.words,
                        identifierCount = 0,
                        modifier = Modifier
                            .testTag("recoveredWords")
                            .secretSemantics(
                                revealed    = wordsRevealed,
                                description = stringResource(R.string.secret_hidden_format, recoveredLabel),
                                onReveal    = { wordsRevealed = true },
                            )
                            .then(
                                if (!wordsRevealed) Modifier
                                else Modifier.semantics(mergeDescendants = true) {
                                    this[SemanticsProperties.Text] = listOf(AnnotatedString(res.words.joinToString(" ")))
                                },
                            ),
                    )
                    Spacer(Modifier.height(12.dp))
                    FingerprintLine(
                        if (res.passphraseUsed) fingerprintWithPassphrasePrefix else fingerprintPrefix,
                        res.fingerprint,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(
                            if (res.passphraseUsed) R.string.fingerprint_verify_passphrase
                            else R.string.fingerprint_verify
                        ),
                        style = S4Type.small,
                        color = S4Theme.colors.ink2,
                    )
                }
            }

            // ── CTA ────────────────────────────────────────────────────────────
            Column {
                ActionButton(
                    label        = stringResource(R.string.restore_wallet),
                    loadingLabel = stringResource(R.string.restoring),
                    busy         = busy,
                    enabled      = shares.canRestore,
                    onClick      = {
                        busy   = true
                        error  = null
                        result = null
                        scope.launch {
                            try {
                                val entropy = withContext(Dispatchers.Default) { combineShares(shares.text) }
                                val words    = Bip39.entropyToMnemonic(entropy)
                                val fp       = withContext(Dispatchers.Default) {
                                    Bip39.fingerprint(Bip39.deriveSeed(words, passphrase))
                                }
                                result = RestoreResult(words = words, fingerprint = fp, passphraseUsed = passphrase.isNotEmpty())
                            } catch (e: Slip39Exception) {
                                error = when (e.code) {
                                    ERROR_NOT_ENOUGH_SHARES -> errNotEnoughShares
                                    ERROR_MISMATCHED_SET -> errMismatchedSet
                                    ERROR_BAD_CHECKSUM -> errBadChecksum
                                    ERROR_NOT_ENOUGH_WORDS -> errTooFewWords
                                    else -> e.message ?: errFallback
                                }
                            } catch (e: IllegalArgumentException) {
                                error = e.message ?: errInvalidInput
                            } catch (e: Exception) {
                                error = e.message ?: errFallback
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("restoreButton"),
                )
                Spacer(Modifier.height(8.dp))
                TextAction(
                    label    = stringResource(R.string.recovery_guide),
                    onClick  = onOpenGuide,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("openGuideRestore"),
                )
            }
        }
    }

    removing?.let { index ->
        ClearAirDialog(
            title = stringResource(R.string.restore_remove_title, index + 1),
            text = stringResource(R.string.restore_remove_text),
            onDismissRequest = { removing = null },
            confirmLabel = stringResource(R.string.restore_remove_confirm),
            onConfirm = {
                update(shares.remove(index))
                removing = null
            },
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { removing = null },
            destructive = true,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shares
// ─────────────────────────────────────────────────────────────────────────────

/** Folded shares as rows, then the share being typed as the active card. */
@Composable
private fun ShareCards(
    shares: RestoreShares,
    onChange: (RestoreShares) -> Unit,
    onRemove: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        shares.folded.forEachIndexed { i, words ->
            FoldedShare(
                number   = i + 1,
                words    = words,
                unknown  = shares.firstUnknownInFolded(i),
                onFix    = { word -> onChange(shares.fixFolded(i, word)) },
                onEdit   = { onChange(shares.edit(i)) },
                onRemove = { onRemove(i) },
            )
        }
        ActiveShare(
            shares   = shares,
            number   = shares.folded.size + 1,
            onChange = onChange,
        )
    }
}

/** A share that is done: its number, word count, first words, any unknown-word help, and actions. */
@Composable
private fun FoldedShare(
    number: Int,
    words: List<String>,
    unknown: Int?,
    onFix: (Int) -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    var revealed by remember(words) { mutableStateOf(false) }
    val title = stringResource(R.string.share_label_format, number)
    ShareCard(edge = BorderStroke(1.dp, S4Theme.colors.hairline)) {
        ShareHeader(number, stringResource(R.string.restore_share_words_format, number, words.size))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .secretSemantics(
                    revealed    = revealed,
                    description = stringResource(R.string.secret_hidden_format, title),
                    onReveal    = { revealed = true },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            words.take(3).forEach { WordChip(it) }
            Text("…", style = S4Type.data, color = S4Theme.colors.ink2)
        }
        val bad = unknown
        if (bad != null) {
            RestoreHelpLine(
                text    = stringResource(R.string.restore_help_unknown, bad + 1, words[bad]),
                spoken  = stringResource(R.string.restore_help_unknown_spoken, bad + 1),
                isError = true,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (bad != null) {
                TextAction(
                    label   = stringResource(R.string.fix_word, bad + 1),
                    onClick = { onFix(bad) },
                )
            }
            TextAction(label = stringResource(R.string.restore_edit), onClick = onEdit)
            TextAction(label = stringResource(R.string.restore_remove), onClick = onRemove, tone = ActionTone.Danger)
        }
    }
}

/** The share being typed: its words as a grid, the Word field, suggestions, help and Next share. */
@Composable
private fun ActiveShare(
    shares: RestoreShares,
    number: Int,
    onChange: (RestoreShares) -> Unit,
) {
    val sharesLabel = stringResource(R.string.shares_label)
    val cursor = shares.draft.length
    val editing = shares.editing
    val unknown = shares.firstUnknown
    val suggestions = remember(shares.draft) { slip39Suggestions(shares.draft) }
    val hint = stringResource(
        if (shares.folded.isEmpty()) R.string.restore_hint_first_share else R.string.restore_hint_next_share,
    )
    val focus = remember { FocusRequester() }

    // A word loaded back is edited at once: the field takes the focus.
    LaunchedEffect(editing) {
        if (editing != null) runCatching { focus.requestFocus() }
    }

    ShareCard(edge = BorderStroke(1.dp, S4Theme.colors.ink3)) {
        ShareHeader(number, stringResource(R.string.share_label_format, number))
        if (shares.active.isNotEmpty()) {
            ShareWords(
                words           = shares.active,
                identifierCount = 0,
                unknown         = unknown,
                editing         = editing,
                onWordTap       = { onChange(shares.fix(it)) },
            )
        }
        ClearAirField(
            value          = TextFieldValue(shares.draft, TextRange(cursor)),
            onValueChange  = { onChange(shares.typed(it.text)) },
            label          = stringResource(R.string.word_label, shares.wordNumber),
            singleLine     = false,
            minLines       = 1,
            keyboardOptions = SecretKeyboardOptions,
            modifier       = Modifier
                .secretInputSemantics(stringResource(R.string.secret_hidden_format, sharesLabel))
                .fillMaxWidth()
                .focusRequester(focus)
                .testTag("sharesInput"),
        )
        if (suggestions.isNotEmpty()) {
            Row(
                modifier              = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { word ->
                    val completed = completeWord(shares.draft, cursor, word)
                    SuggestionChip(
                        word    = word,
                        onClick = { onChange(shares.typed(completed.text)) },
                    )
                }
            }
        }
        when {
            editing != null -> {
                val text = stringResource(R.string.restore_help_editing, shares.wordNumber)
                RestoreHelpLine(text = text, spoken = text)
            }
            unknown != null -> {
                val bad = unknown
                val wordNumber = bad + 1
                RestoreHelpLine(
                    text    = stringResource(R.string.restore_help_unknown, wordNumber, shares.active[bad]),
                    spoken  = stringResource(R.string.restore_help_unknown_spoken, wordNumber),
                    isError = true,
                )
                TextAction(
                    label   = stringResource(R.string.fix_word, wordNumber),
                    onClick = { onChange(shares.fix(bad)) },
                    // The label lines up with the text above it, and the button's own
                    // padding takes 8 dp of the card's bottom padding.
                    modifier = Modifier.layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(p.width, p.height - 8.dp.roundToPx()) { p.place(-12.dp.roundToPx(), 0) }
                    },
                )
            }
            else -> RestoreHelpLine(text = hint, spoken = hint)
        }
        if (shares.active.isNotEmpty() || shares.draft.isNotEmpty()) {
            TextAction(
                label   = stringResource(R.string.restore_next_share),
                onClick = { onChange(shares.next()) },
            )
        }
    }
}

/** The help line under a share: hint, editing line, or unknown-word line (drawn, never spoken). */
@Composable
private fun RestoreHelpLine(text: String, spoken: String, isError: Boolean = false) {
    val colors = S4Theme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isError) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = colors.rose,
                modifier = Modifier.padding(top = 1.dp).size(16.dp),
            )
        }
        Text(
            text,
            style = S4Type.small,
            color = if (isError) colors.rose else colors.ink2,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun ShareCard(edge: BorderStroke, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape    = MaterialTheme.shapes.large,
        color    = S4Theme.colors.island,
        border   = edge,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun ShareHeader(number: Int, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(36.dp).background(S4Theme.colors.raised, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", style = S4Type.rowTitle, color = S4Theme.colors.ink)
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = S4Type.rowTitle, color = S4Theme.colors.ink)
    }
}

@Composable
private fun WordChip(word: String) {
    Surface(shape = MaterialTheme.shapes.small, color = S4Theme.colors.raised) {
        Text(
            text  = word,
            style = S4Type.word,
            color = S4Theme.colors.ink,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Helpers
// ─────────────────────────────────────────────────────────────────────────────

private const val ERROR_NOT_ENOUGH_SHARES = -12
private const val ERROR_MISMATCHED_SET   = -9
private const val ERROR_BAD_CHECKSUM     = -2
// -1 is ERROR_NOT_ENOUGH_MNEMONIC_WORDS (unknown words never reach this mapping:
// the JNI pre-validates wordlist membership and throws IllegalArgumentException).
private const val ERROR_NOT_ENOUGH_WORDS = -1
