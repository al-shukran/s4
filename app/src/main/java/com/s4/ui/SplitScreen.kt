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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.bip39.Bip39
import com.s4.crypto.ShareCodec
import com.s4.data.repository.PinRepository
import com.s4.data.repository.SessionRepository
import com.s4.data.session.SessionCodeGenerator
import com.s4.model.SplitParams
import com.s4.ui.components.ClearAirDialog
import com.s4.ui.components.ClearAirField
import com.s4.ui.components.FingerprintLine
import com.s4.ui.components.S4HeaderBar
import com.s4.ui.components.ShareWords
import com.s4.ui.components.StopSlider
import com.s4.ui.components.TextAction
import com.s4.ui.pin.PinVerifyDialog
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SecretInputMode { MNEMONIC, ENTROPY_HEX }

@Composable
fun SplitScreen(
    viewModel: SplitViewModel,
    pinRepository: PinRepository,
    sessionRepository: SessionRepository,
    onSplitComplete: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    var inputModeName by rememberSaveable { mutableStateOf(SecretInputMode.MNEMONIC.name) }
    val inputMode = SecretInputMode.valueOf(inputModeName)
    // Seed/entropy/passphrase fields use plain `remember` (not `rememberSaveable`)
    // so the secret text is never written to system-managed saved-state bundles,
    // which can land on disk and survive process death.
    var seed by remember { mutableStateOf(SeedEntry()) }
    var wordField by remember { mutableStateOf(TextFieldValue("")) }
    var entropyHex by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var passphraseVisible by rememberSaveable { mutableStateOf(false) }
    var passphraseLocation by remember { mutableStateOf("") }
    var shareCount by rememberSaveable { mutableIntStateOf(6) }
    var threshold by rememberSaveable { mutableIntStateOf(3) }

    val busy by viewModel.busy.collectAsState()
    val splitError by viewModel.error.collectAsState()
    val pendingNavigation by viewModel.pendingNavigation.collectAsState()

    val scope = rememberCoroutineScope()
    var showResumeDialog by remember { mutableStateOf(false) }
    var showResumePinDialog by remember { mutableStateOf(false) }
    var resumeCode by remember { mutableStateOf("") }
    var resumeError by remember { mutableStateOf<String?>(null) }
    var isResuming by remember { mutableStateOf(false) }
    val resumeErrNotFound = stringResource(R.string.resume_err_not_found)
    val resumeErrFormat = stringResource(R.string.resume_err_format)

    val resume: (String) -> Unit = { code ->
        scope.launch(Dispatchers.Main) {
            isResuming = true
            resumeError = null
            val loaded = withContext(Dispatchers.Default) { sessionRepository.load(code) }
            isResuming = false
            if (loaded != null) {
                viewModel.resumeSession(loaded.toSplitSession(), code)
                showResumeDialog = false
                onSplitComplete()
            } else {
                resumeError = resumeErrNotFound
            }
        }
    }

    val submitResume: () -> Unit = {
        val code = SessionCodeGenerator.normalize(resumeCode)
        if (!SessionCodeGenerator.isValidCode(code)) {
            resumeError = resumeErrFormat
        } else {
            // Always behind the PIN, even with no PIN record on disk.
            showResumePinDialog = true
        }
    }

    LaunchedEffect(pendingNavigation) {
        if (pendingNavigation) {
            viewModel.onResultsShown()
            onSplitComplete()
        }
    }

    val validationError = remember(inputMode, seed, entropyHex) {
        validateSecretInput(inputMode, seed.phrase, entropyHex)
    }
    // The seed phrase card shows its own help line; this is the entropy field's.
    val showError = validationError != null && inputMode == SecretInputMode.ENTROPY_HEX && entropyHex.isNotBlank()
    // Split takes only the words in the grid: not while a word is still in the Word field.
    val canSplit = validationError == null &&
        (inputMode == SecretInputMode.ENTROPY_HEX || (seed.editing == null && wordField.text.isBlank()))

    val fingerprint = remember(inputMode, seed, entropyHex, passphrase) {
        computeFingerprint(inputMode, seed.phrase, entropyHex, passphrase)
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
            ScreenHeader(
                title    = stringResource(R.string.split_title),
                subtitle = stringResource(R.string.split_subtitle),
            )

            SecretInputSection(
                inputMode         = inputMode,
                seed              = seed,
                wordField         = wordField,
                entropyHex        = entropyHex,
                showError         = showError,
                validationError   = validationError,
                onInputModeChange = { inputModeName = it.name },
                onSeedChange      = { entry, field -> seed = entry; wordField = field },
                onEntropyHexChange = { entropyHex = it },
            )

            PassphraseField(
                value           = passphrase,
                visible         = passphraseVisible,
                onValueChange   = { passphrase = it },
                onToggleVisible = { passphraseVisible = !passphraseVisible },
                modifier        = Modifier.fillMaxWidth(),
            )

            if (passphrase.isNotEmpty()) {
                PassphraseDetailSection(
                    fingerprint               = fingerprint,
                    passphraseLocation        = passphraseLocation,
                    onPassphraseLocationChange = { passphraseLocation = it },
                )
            }

            ShareConfigSection(
                shareCount        = shareCount,
                threshold         = threshold,
                onShareCountChange = { value ->
                    shareCount = value.roundToInt()
                    if (threshold > shareCount) threshold = shareCount
                },
                onThresholdChange = { value -> threshold = value.roundToInt() },
            )

            ErrorBanner(splitError.orEmpty())

            Column {
                ActionButton(
                    label        = stringResource(R.string.split_into, shareCount),
                    loadingLabel = stringResource(R.string.splitting),
                    busy         = busy,
                    enabled      = canSplit,
                    onClick      = {
                        if (canSplit) {
                            val words = decodeWords(inputMode, seed.phrase, entropyHex)
                            viewModel.split(
                                params             = SplitParams(threshold, shareCount),
                                words              = words,
                                passphrase         = passphrase,
                                passphraseLocation = passphraseLocation,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirmButton"),
                )
                Spacer(Modifier.height(8.dp))
                TextAction(
                    label    = stringResource(R.string.recovery_guide),
                    onClick  = onOpenGuide,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("openGuideSplit"),
                )
                TextAction(
                    label    = stringResource(R.string.resume),
                    onClick  = { showResumeDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("resumeButton"),
                )
            }

            if (showResumeDialog) {
                ClearAirDialog(
                    title = stringResource(R.string.resume_dialog_title),
                    onDismissRequest = { showResumeDialog = false },
                    confirmLabel = if (isResuming) stringResource(R.string.resuming) else stringResource(R.string.resume_submit),
                    onConfirm = submitResume,
                    confirmEnabled = !isResuming,
                    confirmTestTag = "resumeSubmit",
                    dismissLabel = stringResource(R.string.cancel),
                    onDismiss = { showResumeDialog = false },
                    content = {
                        ShieldDialogWindow()
                        ClearAirField(
                            value = resumeCode,
                            onValueChange = { input ->
                                resumeCode = input
                                    .uppercase()
                                    .filter { SessionCodeGenerator.isAllowedChar(it) }
                                    .take(SessionCodeGenerator.CODE_LENGTH)
                                resumeError = null
                            },
                            label = stringResource(R.string.resume_code_label),
                            placeholder = stringResource(R.string.resume_code_placeholder),
                            supportingText = resumeError,
                            isError = resumeError != null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("resumeCodeInput"),
                        )
                    },
                )
            }

            if (showResumePinDialog) {
                PinVerifyDialog(
                    repository   = pinRepository,
                    title        = stringResource(R.string.resume_pin_title),
                    description  = stringResource(R.string.resume_pin_description),
                    confirmLabel = stringResource(R.string.resume_submit),
                    onDismiss    = { showResumePinDialog = false },
                    onVerified   = {
                        showResumePinDialog = false
                        resume(SessionCodeGenerator.normalize(resumeCode))
                    },
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Secret input section (mnemonic / entropy hex + mode toggle)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SecretInputSection(
    inputMode: SecretInputMode,
    seed: SeedEntry,
    wordField: TextFieldValue,
    entropyHex: String,
    showError: Boolean,
    validationError: String?,
    onInputModeChange: (SecretInputMode) -> Unit,
    onSeedChange: (SeedEntry, TextFieldValue) -> Unit,
    onEntropyHexChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val entropyLabel = stringResource(R.string.entropy_label)
        when (inputMode) {
            SecretInputMode.MNEMONIC -> SeedPhraseCard(
                entry    = seed,
                field    = wordField,
                onChange = onSeedChange,
            )

            SecretInputMode.ENTROPY_HEX -> ClearAirField(
                value         = entropyHex,
                onValueChange = onEntropyHexChange,
                label         = entropyLabel,
                placeholder   = stringResource(R.string.entropy_placeholder),
                supportingText = if (showError) validationError.orEmpty() else stringResource(R.string.entropy_supporting),
                isError    = showError,
                singleLine = true,
                keyboardOptions = SecretKeyboardOptions,
                modifier   = Modifier
                    .secretInputSemantics(stringResource(R.string.secret_hidden_format, entropyLabel))
                    .fillMaxWidth()
                    .testTag("entropyInput"),
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(
                label = stringResource(
                    if (inputMode == SecretInputMode.MNEMONIC) R.string.use_entropy_hex
                    else R.string.use_seed_phrase
                ),
                onClick = {
                    onInputModeChange(
                        if (inputMode == SecretInputMode.MNEMONIC) SecretInputMode.ENTROPY_HEX
                        else SecretInputMode.MNEMONIC
                    )
                },
                style = S4Type.meta,
                modifier = Modifier.testTag("toggleInputMode"),
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Passphrase detail card
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PassphraseDetailSection(
    fingerprint: String?,
    passphraseLocation: String,
    onPassphraseLocationChange: (String) -> Unit,
) {
    val fingerprintPrefix = stringResource(R.string.fingerprint_prefix)
    SectionCard(eyebrow = stringResource(R.string.passphrase_details), spacing = 0.dp) {
        fingerprint?.let { fp ->
            FingerprintLine(fingerprintPrefix, fp)
            Spacer(Modifier.height(12.dp))
        }
        Text(
            stringResource(R.string.passphrase_fp_note),
            style = S4Type.small,
            color = S4Theme.colors.ink2,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.passphrase_not_sharded),
            style = S4Type.small,
            color = S4Theme.colors.rose,
        )
        Spacer(Modifier.height(16.dp))
        val locationLabel = stringResource(R.string.passphrase_location_label)
        ClearAirField(
            value           = passphraseLocation,
            onValueChange   = onPassphraseLocationChange,
            label           = locationLabel,
            placeholder     = stringResource(R.string.passphrase_location_placeholder),
            singleLine      = true,
            keyboardOptions = SecretKeyboardOptions,
            modifier        = Modifier
                .secretInputSemantics(stringResource(R.string.secret_hidden_format, locationLabel))
                .fillMaxWidth(),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Share configuration card (T/N sliders)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ShareConfigSection(
    shareCount: Int,
    threshold: Int,
    onShareCountChange: (Float) -> Unit,
    onThresholdChange: (Float) -> Unit,
) {
    SectionCard(eyebrow = stringResource(R.string.config_eyebrow), spacing = 0.dp) {
        SliderHeading(stringResource(R.string.total_shares), shareCount)
        StopSlider(
            value          = shareCount.toFloat(),
            onValueChange  = onShareCountChange,
            valueRange = 2f..SplitParams.MAX_SHARES.toFloat(),
            steps      = SplitParams.MAX_SHARES - 3,
            modifier   = Modifier.testTag("shareCount"),
        )
        Spacer(Modifier.height(8.dp))
        SliderHeading(stringResource(R.string.restore_threshold), threshold)
        StopSlider(
            value         = threshold.toFloat(),
            onValueChange = onThresholdChange,
            valueRange    = 1f..shareCount.toFloat(),
            steps         = (shareCount - 2).coerceAtLeast(0),
            modifier      = Modifier.testTag("threshold"),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.any_of_shares, threshold, shareCount),
            style = S4Type.small,
            color = S4Theme.colors.ink2,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// SeedPhraseCard
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The seed phrase typed one word at a time (Clear Air D6): a numbered grid of
 * the committed words, one Word N field, BIP-39 suggestions for the word in
 * the field, and a help line. The grid and the field stay out of the
 * accessibility tree (#26); Fix word N is the accessible way to load a word back.
 */
@Composable
private fun SeedPhraseCard(
    entry: SeedEntry,
    field: TextFieldValue,
    onChange: (SeedEntry, TextFieldValue) -> Unit,
) {
    val colors = S4Theme.colors
    val n = entry.words.size
    val help = remember(entry) { seedHelp(entry) }
    val focus = remember { FocusRequester() }
    val set: (Pair<SeedEntry, String>) -> Unit = { (e, text) -> onChange(e, TextFieldValue(text, TextRange(text.length))) }
    val fix: (Int) -> Unit = { index -> set(entry.fix(index, field.text)) }

    // A word loaded back is edited at once: the field takes the focus.
    LaunchedEffect(entry.editing) {
        if (entry.editing != null) runCatching { focus.requestFocus() }
    }

    SectionCard(edge = BorderStroke(1.5.dp, colors.edge), spacing = 0.dp) {
        val seedLabel = stringResource(R.string.seed_phrase_label)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 32.dp)
                .semantics(mergeDescendants = true) { heading() },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(seedLabel, style = S4Type.rowTitle, color = colors.ink, modifier = Modifier.weight(1f))
            if (n > 0) {
                Text(pluralStringResource(R.plurals.seed_word_count, n, n), style = S4Type.meta, color = colors.ink2)
            }
        }

        if (n > 0) {
            Spacer(Modifier.height(12.dp))
            ShareWords(
                words = entry.words,
                identifierCount = 0,
                unknown = entry.firstUnknown,
                editing = entry.editing,
                onWordTap = fix,
                modifier = Modifier.clearAndSetSemantics {}.testTag("seedWords"),
            )
        }

        if (entry.showsField) {
            Spacer(Modifier.height(12.dp))
            val wordLabel = stringResource(R.string.word_label, (entry.editing ?: n) + 1)
            ClearAirField(
                value = field,
                onValueChange = { value ->
                    val (next, text) = entry.onFieldText(value.text)
                    if (next == entry && text == value.text) onChange(entry, value)
                    else onChange(next, TextFieldValue(text, TextRange(text.length)))
                },
                label = wordLabel,
                singleLine = true,
                keyboardOptions = SecretKeyboardOptions.copy(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { set(entry.commit(field.text) to "") }),
                modifier = Modifier
                    .secretInputSemantics(stringResource(R.string.secret_hidden_format, wordLabel))
                    .fillMaxWidth()
                    .focusRequester(focus)
                    // Backspace in an empty field pulls the previous word back.
                    .onPreviewKeyEvent { event ->
                        val pull = event.key == Key.Backspace && event.type == KeyEventType.KeyDown && field.text.isEmpty()
                        pull && entry.pullBack()?.also(set) != null
                    }
                    .testTag("seedInput"),
            )

            val typed = field.text.trim().lowercase()
            val suggestions = remember(typed) {
                if (typed.isEmpty()) emptyList() else Bip39.words.filter { it.startsWith(typed) }.take(4)
            }
            if (suggestions.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                // The row runs on to the card's outline, which clips it: a chip cut there shows the row scrolls.
                Row(
                    modifier = Modifier
                        .bleedEnd(16.dp)
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 6.dp, bottom = 6.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    suggestions.forEach { word ->
                        SuggestionChip(word = word, onClick = { set(entry.commit(word) to "") })
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        SeedHelpLine(help)

        if (help is SeedHelp.Unknown) {
            TextAction(
                label = stringResource(R.string.fix_word, help.number),
                onClick = { fix(help.number - 1) },
                // The label lines up with the text above it, and the button's own
                // padding takes 8 dp of the card's bottom padding.
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(p.width, p.height - 8.dp.roundToPx()) { p.place(-12.dp.roundToPx(), 0) }
                    }
                    .testTag("fixWord"),
            )
        }
    }
}

/** The help line under the seed phrase: rose with the error glyph for an unknown word or a bad checksum. */
@Composable
private fun SeedHelpLine(help: SeedHelp) {
    val colors = S4Theme.colors
    val text = when (help) {
        SeedHelp.Start -> stringResource(R.string.split_help_start)
        SeedHelp.Lengths -> stringResource(R.string.split_help_lengths)
        is SeedHelp.NotLength -> pluralStringResource(R.plurals.split_help_not_length, help.count, help.count)
        is SeedHelp.LengthOk -> pluralStringResource(R.plurals.split_help_length_ok, help.count, help.count)
        SeedHelp.Checksum -> stringResource(R.string.split_help_checksum)
        is SeedHelp.Unknown -> stringResource(R.string.split_help_unknown, help.number, help.word)
        is SeedHelp.Editing -> stringResource(R.string.split_help_editing, help.number)
    }
    // The unknown word is drawn, but never put in the accessibility tree (#26).
    val spoken = if (help is SeedHelp.Unknown) stringResource(R.string.split_help_unknown_spoken, help.number) else text
    val error = help is SeedHelp.Unknown || help == SeedHelp.Checksum
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            }
            .testTag("seedHelp"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (error) {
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
            color = if (error) colors.rose else colors.ink2,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** Lets the content run [extra] past the end of its parent, which clips it. */
private fun Modifier.bleedEnd(extra: Dp): Modifier = layout { measurable, constraints ->
    val more = extra.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + more else constraints.maxWidth),
    )
    layout(minOf(placeable.width, constraints.maxWidth), placeable.height) { placeable.placeRelative(0, 0) }
}

// ─────────────────────────────────────────────────────────────────────────────
// SliderHeading
// ─────────────────────────────────────────────────────────────────────────────

/** "Total shares: **6**" with the number in the data face. */
@Composable
private fun SliderHeading(prefix: String, value: Int) {
    Text(
        text = buildAnnotatedString {
            append(prefix)
            append(": ")
            withStyle(
                SpanStyle(
                    fontFamily = S4Type.value.fontFamily,
                    fontWeight = S4Type.value.fontWeight,
                ),
            ) { append(value.toString()) }
        },
        style = S4Type.rowTitle,
        color = S4Theme.colors.ink,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Validation / decode helpers
// ─────────────────────────────────────────────────────────────────────────────

private fun validateSecretInput(mode: SecretInputMode, mnemonic: String, entropyHex: String): String? =
    try {
        when (mode) {
            SecretInputMode.MNEMONIC -> {
                val words = mnemonic.trim().split(WHITESPACE).filter { it.isNotEmpty() }
                Bip39.mnemonicToEntropy(words)
            }
            SecretInputMode.ENTROPY_HEX -> {
                val bytes = ShareCodec.fromHex(entropyHex)
                if (bytes.size !in Bip39.VALID_ENTROPY_SIZES) {
                    throw IllegalArgumentException("entropy must be 16, 20, 24, 28, or 32 bytes (32–64 hex chars)")
                }
            }
        }
        null
    } catch (e: IllegalArgumentException) {
        e.message
    }

private fun decodeWords(mode: SecretInputMode, mnemonic: String, entropyHex: String): List<String> =
    when (mode) {
        SecretInputMode.MNEMONIC ->
            Bip39.mnemonicToEntropy(mnemonic.trim().split(WHITESPACE).filter { it.isNotEmpty() }).let {
                Bip39.entropyToMnemonic(it)
            }
        SecretInputMode.ENTROPY_HEX -> Bip39.entropyToMnemonic(ShareCodec.fromHex(entropyHex))
    }

private fun computeFingerprint(
    mode: SecretInputMode,
    mnemonic: String,
    entropyHex: String,
    passphrase: String,
): String? = try {
    val words = decodeWords(mode, mnemonic, entropyHex)
    Bip39.fingerprint(Bip39.deriveSeed(words, passphrase))
} catch (e: IllegalArgumentException) {
    null
}

private val WHITESPACE = Regex("\\s+")
