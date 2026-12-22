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

package com.s4.guide

import com.s4.bip39.Bip39
import com.s4.model.SplitParams

/**
 * Builds the verbatim-copyable Recovery Guide (plan R3 / Phase 0.5) — the
 * hand-written artifact a beneficiary can follow with a SLIP-39 tool that shows
 * the master secret as hex and any BIP-39 tool, without the app or domain
 * knowledge.
 *
 * Rendered with the user's real T/N, seed word count, fingerprint, and (when a
 * BIP-39 passphrase was used) a slot for where it is kept. The guide is written
 * down next to the shares, so it holds no seed material: step 3 tells the
 * beneficiary to paste the hex the SLIP-39 tool returns. The text names only
 * frozen standards and long-lived tools.
 *
 * S4 stores the BIP-39 entropy as the SLIP-39 master secret, so step 1 names
 * only tools that print that master secret as hex. A wallet that imports SLIP-39
 * shares uses the master secret as its BIP-32 seed and opens a different, empty
 * wallet; RecoveryGuideTest holds the checked tool list.
 */
object RecoveryGuide {

    private const val BIP39_TOOL = "iancoleman.io/bip39"
    private const val SLIP39_TOOL = "iancoleman.io/slip39"

    /** Step 1's tools and warnings; the caller appends the passphrase note. */
    private const val STEP1_TOOLS =
        "shares into a SLIP-39 tool that shows the master secret as hex: the \"Combine\" section of " +
            "$SLIP39_TOOL, or the shamir recover command (pip install \"shamir-mnemonic[cli]\"). " +
            "Leave the SLIP-39 passphrase empty."
    private const val STEP1_NO_WALLET =
        " Do not enter the shares into a wallet or hardware wallet: one that accepts SLIP-39 shares " +
            "opens a different, empty wallet from them.\n\n"

    /** Step 3's conversion command; the beneficiary pastes the step 2 hex. */
    private const val CONVERT_COMMAND =
        "   pip install mnemonic\n" +
            "   python -c \"from mnemonic import Mnemonic; print(Mnemonic('english').to_mnemonic(bytes.fromhex('<hex>')))\"\n" +
            "   (replace <hex> with the hex from step 2)\n\n"

    /**
     * Renders the guide for a completed split.
     *
     * @param params threshold/share-count the seed was split into.
     * @param seedWordCount BIP-39 word count of the seed (12/15/18/21/24).
     * @param fingerprint the SHA-256 fingerprint shown at split/restore.
     * @param passphraseUsed whether the wallet uses a BIP-39 passphrase.
     * @param passphraseLocation where the passphrase is kept (only rendered in
     *   the passphrase variant; may be blank for the user to fill by hand).
     */
    fun render(
        params: SplitParams,
        seedWordCount: Int,
        fingerprint: String,
        passphraseUsed: Boolean,
        passphraseLocation: String = "",
    ): String = buildString {
        append("RECOVERY GUIDE — keep this with your shares.\n\n")
        append("This wallet's seed was split into ${params.shareCount} shares; any ${params.threshold} are needed. ")
        append("The shares are SLIP-39 mnemonic shares (real words, not hex).\n\n")

        if (passphraseUsed) {
            append("This wallet uses a BIP-39 passphrase. The passphrase is NOT in these shares — it is kept ")
            append("separately (see the note at the end). To control the wallet you need BOTH the seed words ")
            append("(from these shares) and the passphrase.\n\n")
        }

        append("To recover the wallet:\n\n")
        append("1. Enter ${params.threshold} $STEP1_TOOLS")
        if (passphraseUsed) append(" The BIP-39 passphrase is used only in step 4.")
        append(STEP1_NO_WALLET)
        append("2. The result is ${seedWordCount * 4 / 3} bytes of hex. That value IS the BIP-39 entropy.\n\n")
        append("3. Convert it to the $seedWordCount seed words at $BIP39_TOOL (\"Raw Entropy\" tab), or with:\n")
        append(CONVERT_COMMAND)
        if (passphraseUsed) {
            append("4. Import the $seedWordCount seed words AND the passphrase into any BIP-39 wallet. ")
        } else {
            append("4. Import the $seedWordCount seed words into any BIP-39 wallet — that is the whole wallet. ")
        }
        append("The fingerprint you should see is $fingerprint.\n\n")

        append("The BIP-39 and SLIP-39 wordlists are published and frozen in their official specs.\n")
        if (passphraseUsed) {
            append("\nThe BIP-39 passphrase is a separate secret that is not in these shares. Note here where it is ")
            append("kept: ${passphraseLocation.ifBlank { "____________________" }}. Without it, the seed words alone ")
            append("cannot control this wallet.\n")
        }
    }

    /**
     * Renders the guide with placeholder slots, for when it is opened from the
     * tabs with no active split session. The user fills in T/N and the
     * fingerprint by hand.
     */
    fun renderGeneric(): String = buildString {
        // Every seed length the app splits: 4 bytes of entropy per 3 words.
        val wordCounts = Bip39.VALID_WORD_COUNTS.sorted()
        val byteCounts = wordCounts.map { it * 4 / 3 }
        append("RECOVERY GUIDE — keep this with your shares.\n\n")
        append("This wallet's seed was split into <N> shares; any <T> are needed. ")
        append("The shares are SLIP-39 mnemonic shares (real words, not hex).\n\n")
        append("To recover the wallet:\n\n")
        append("1. Enter <T> $STEP1_TOOLS")
        append(" If the wallet has a BIP-39 passphrase, use it only in step 4, with the seed words.")
        append(STEP1_NO_WALLET)
        append("2. The result is ${orList(byteCounts)} bytes of hex. That value IS the BIP-39 entropy.\n\n")
        append("3. Convert it to the seed words (${pairList(byteCounts, wordCounts)}) at $BIP39_TOOL (\"Raw Entropy\" tab), or with:\n")
        append(CONVERT_COMMAND)
        append("4. Import the ${orList(wordCounts)} seed words into any BIP-39 wallet — that is the whole wallet. ")
        append("The fingerprint you should see is <fingerprint>.\n\n")
        append("The BIP-39 and SLIP-39 wordlists are published and frozen in their official specs.\n")
    }

    /** "16 bytes give 12 words, 20 give 15, ..." */
    private fun pairList(bytes: List<Int>, words: List<Int>): String =
        bytes.zip(words).mapIndexed { i, (b, w) -> if (i == 0) "$b bytes give $w words" else "$b give $w" }
            .joinToString(", ")

    /** "a, b, c or d" — plain text, as the guide is copied verbatim. */
    private fun orList(values: List<Int>): String =
        values.dropLast(1).joinToString(", ") + " or " + values.last()
}
