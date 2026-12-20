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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.bip39.Bip39
import com.s4.crypto.Slip39
import com.s4.crypto.Slip39Exception
import com.s4.crypto.Slip39Wordlist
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
                    Column(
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
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        res.words.chunked(6).forEach { line ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                line.forEach { word ->
                                    Text(
                                        text  = word,
                                        style = S4Type.data,
                                        color = S4Theme.colors.ink,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f).clearAndSetSemantics {},
                                    )
                                }
                            }
                        }
                    }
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
                    onClick      = {
                        busy   = true
                        error  = null
                        result = null
                        scope.launch {
                            try {
                                val candidates = parseShares(shares.text)
                                val entropy = withContext(Dispatchers.Default) { combineFirst(candidates) }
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

/** A share that is done: its number, word count, first words, and Edit or Remove. */
@Composable
private fun FoldedShare(
    number: Int,
    words: List<String>,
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
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(label = stringResource(R.string.restore_edit), onClick = onEdit)
            TextAction(label = stringResource(R.string.restore_remove), onClick = onRemove, tone = ActionTone.Danger)
        }
    }
}

/** The share being typed: its words as a grid, the Word field, suggestions and Next share. */
@Composable
private fun ActiveShare(
    shares: RestoreShares,
    number: Int,
    onChange: (RestoreShares) -> Unit,
) {
    val sharesLabel = stringResource(R.string.shares_label)
    val cursor = shares.draft.length
    val currentWord = currentTypedWord(shares.draft, cursor)
    val suggestions = remember(currentWord) {
        if (currentWord.isEmpty()) emptyList()
        else Slip39Wordlist.words.filter { it.startsWith(currentWord) }.take(4)
    }
    val hint = stringResource(
        if (shares.folded.isEmpty()) R.string.restore_hint_first_share else R.string.restore_hint_next_share,
    )

    ShareCard(edge = BorderStroke(1.dp, S4Theme.colors.ink3)) {
        ShareHeader(number, stringResource(R.string.share_label_format, number))
        if (shares.active.isNotEmpty()) {
            ShareWords(words = shares.active, identifierCount = 0)
        }
        ClearAirField(
            value          = TextFieldValue(shares.draft, TextRange(cursor)),
            onValueChange  = { onChange(shares.typed(it.text)) },
            label          = stringResource(R.string.word_label, shares.active.size + 1),
            supportingText = hint,
            singleLine     = false,
            minLines       = 1,
            keyboardOptions = SecretKeyboardOptions,
            modifier       = Modifier
                .secretInputSemantics(stringResource(R.string.secret_hidden_format, sharesLabel))
                .fillMaxWidth()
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
        if (shares.active.isNotEmpty() || shares.draft.isNotEmpty()) {
            TextAction(
                label   = stringResource(R.string.restore_next_share),
                onClick = { onChange(shares.next()) },
            )
        }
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

/**
 * Splits the pasted text into candidate share-sets. SLIP-39 share length
 * depends on the secret size (20/23/27/30/33 words), so every legal length that
 * divides the total word count is tried; the native decoder enforces the real
 * length via the RS1024 checksum. Ambiguous totals (e.g. 60 words = 3×20 or
 * 2×30) are resolved by trying each candidate in [combineFirst].
 */
private fun parseShares(input: String): List<List<String>> {
    val words = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    require(words.isNotEmpty()) { "enter at least one share" }
    val lengths = LEGAL_SHARE_WORDS.filter { words.size % it == 0 }
    require(lengths.isNotEmpty()) {
        "SLIP-39 shares are 20, 23, 27, 30, or 33 words each — you typed ${words.size} words"
    }
    return lengths.sorted().map { words.chunked(it).map { chunk -> chunk.joinToString(" ") } }
}

/** Combines the first candidate share-set that the native decoder accepts. */
private fun combineFirst(candidates: List<List<String>>): ByteArray {
    var lastError: IllegalArgumentException? = null
    for (shares in candidates) {
        try {
            return Slip39.combine(shares)
        } catch (e: Slip39Exception) {
            if (lastError !is Slip39Exception) {
                lastError = e
            }
        } catch (e: IllegalArgumentException) {
            if (lastError == null) {
                lastError = e
            }
        }
    }
    throw lastError ?: IllegalArgumentException("invalid shares")
}

/** Legal SLIP-39 share lengths in words (7 metadata + ceil(bits*8/10)). */
private val LEGAL_SHARE_WORDS = listOf(20, 23, 27, 30, 33)
private const val ERROR_NOT_ENOUGH_SHARES = -12
private const val ERROR_MISMATCHED_SET   = -9
private const val ERROR_BAD_CHECKSUM     = -2
// -1 is ERROR_NOT_ENOUGH_MNEMONIC_WORDS (unknown words never reach this mapping:
// the JNI pre-validates wordlist membership and throws IllegalArgumentException).
private const val ERROR_NOT_ENOUGH_WORDS = -1
