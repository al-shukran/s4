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
 * The guide tells the reader to download the tools on an online computer and
 * to do every step on an offline one; the Python commands read the hex, the
 * words and the passphrase from the keyboard, so no secret lands in a shell
 * history. Step 4 checks the words and passphrase against S4's fingerprint
 * with a command that prints the same value: no wallet shows it.
 *
 * S4 stores the BIP-39 entropy as the SLIP-39 master secret, so step 1 names
 * only tools that print that master secret as hex. A wallet that imports SLIP-39
 * shares uses the master secret as its BIP-32 seed and opens a different, empty
 * wallet; RecoveryGuideTest holds the checked tool list.
 */
object RecoveryGuide {

    private const val BIP39_TOOL = "iancoleman.io/bip39"
    private const val SLIP39_TOOL = "iancoleman.io/slip39"

    /**
     * The pinned Python packages: shamir recover (step 1) and mnemonic (steps 3
     * and 4). click and colorama are pinned so that what one computer downloads
     * installs on another: click 8.2 and later need Python 3.10 (macOS
     * /usr/bin/python3 is 3.9), and click asks for colorama on Windows only, so
     * a download on macOS or Linux would leave it out.
     */
    private const val PY_PACKAGES = "\"shamir-mnemonic[cli]==0.3.0\" mnemonic==0.21 click==8.1.8 colorama==0.4.6"

    /**
     * A virtual environment has python and pip on every system, and installs
     * where the system Python refuses to (PEP 668).
     */
    private const val VENV =
        "   python3 -m venv s4-venv\n" +
            "   . s4-venv/bin/activate\n"

    /** Download online, then work on a computer with no network connection. */
    private const val OFFLINE =
        "Work offline. The computer that downloads and the computer with no network connection both need " +
            "Python 3.9 or newer (step 4 needs it even if you use the web pages). On Ubuntu or Debian, venv is a " +
            "separate package: install it on both while they are online:\n" +
            "   sudo apt update && sudo apt install python3-venv\n" +
            "Before you disconnect the offline computer, check that python3 -m venv s4-venv works on it. " +
            "On Windows, use Command Prompt, type py instead of python3 and s4-venv\\Scripts\\activate instead of " +
            ". s4-venv/bin/activate.\n" +
            "On a computer with internet, save the web pages $SLIP39_TOOL and $BIP39_TOOL (in the browser: Save As), " +
            "and download the Python tools:\n" +
            VENV +
            "   pip download $PY_PACKAGES -d s4-tools\n" +
            "Copy the pages and the s4-tools folder to a computer with no network connection and do every step " +
            "below there. Install the Python tools there, from the folder that holds s4-tools:\n" +
            VENV +
            "   pip install --no-index --find-links s4-tools $PY_PACKAGES\n" +
            "Type the commands in the steps below in that same window.\n\n"

    /** Step 1's tools and warnings; the caller appends the passphrase note. */
    private const val STEP1_TOOLS =
        "shares into a SLIP-39 tool that shows the master secret as hex: the \"Combine\" section of " +
            "$SLIP39_TOOL, or the shamir recover command. " +
            "Leave the SLIP-39 passphrase empty."
    private const val STEP1_NO_WALLET =
        " Do not enter the shares into a wallet or hardware wallet: one that accepts SLIP-39 shares " +
            "opens a different, empty wallet from them.\n\n"

    /**
     * Step 3's controls on iancoleman.io/bip39 (v0.5.6, page source read 2026-12-22):
     * the entropy input sits behind the "Show entropy details" checkbox, and the
     * Mnemonic Length default "Use Raw Entropy (3 words per 32 bits)" turns the
     * hex into words unchanged (a word count there hashes it first). "Hex" must be
     * clicked: the page's auto-detect reads a hex value made only of digits 0-9
     * as base 10 and shows other words.
     */
    private const val BIP39_STEPS =
        "tick \"Show entropy details\", paste the hex into \"Entropy\", click \"Hex\" and keep Mnemonic Length " +
            "at \"Use Raw Entropy (3 words per 32 bits)\"; the words appear under \"BIP39 Mnemonic\""

    /** Step 3's conversion command; the beneficiary pastes the step 2 hex. */
    private const val CONVERT_COMMAND =
        "   python -c \"from mnemonic import Mnemonic; print(Mnemonic('english').to_mnemonic(bytes.fromhex(input('hex: '))))\"\n" +
            "   and paste the hex from step 2.\n\n"

    /**
     * Step 4's check: prints S4's fingerprint, the first 16 hex characters of
     * SHA-256 of the BIP-39 seed ([Bip39.fingerprint]). Wallets do not show it.
     * Like S4, it puts the words, never the passphrase, in lower case first.
     */
    private const val CHECK_COMMAND =
        "   python -c \"import hashlib; from mnemonic import Mnemonic; w = ' '.join(input('words: ').lower().split()); " +
            "print(hashlib.sha256(Mnemonic.to_seed(w, input('passphrase: '))).hexdigest()[:16])\"\n"

    private fun checkStep(enter: String, fingerprint: String): String =
        "4. Check the words with the Python tools (wallets do not show this check). Run:\n" +
            CHECK_COMMAND +
            "   and enter $enter. It must print $fingerprint, the fingerprint S4 showed. " +
            "If it prints anything else, a word or the passphrase is wrong.\n\n"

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

        append(OFFLINE)
        append("To recover the wallet:\n\n")
        append("1. Enter ${params.threshold} $STEP1_TOOLS")
        if (passphraseUsed) append(" The BIP-39 passphrase is used only in steps 4 and 5.")
        append(STEP1_NO_WALLET)
        append("2. The result is ${seedWordCount * 4 / 3} bytes of hex. That value IS the BIP-39 entropy.\n\n")
        append("3. Convert it to the $seedWordCount seed words at $BIP39_TOOL ($BIP39_STEPS), or with:\n")
        append(CONVERT_COMMAND)
        if (passphraseUsed) {
            append(checkStep("the $seedWordCount seed words, then the passphrase", fingerprint))
            append("5. Import the $seedWordCount seed words AND the passphrase into any BIP-39 wallet.\n\n")
        } else {
            append(checkStep("the $seedWordCount seed words, then an empty passphrase", fingerprint))
            append("5. Import the $seedWordCount seed words into any BIP-39 wallet — that is the whole wallet.\n\n")
        }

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
        append(OFFLINE)
        append("To recover the wallet:\n\n")
        append("1. Enter <T> $STEP1_TOOLS")
        append(" If the wallet has a BIP-39 passphrase, use it only in steps 4 and 5, with the seed words.")
        append(STEP1_NO_WALLET)
        append("2. The result is ${orList(byteCounts)} bytes of hex. That value IS the BIP-39 entropy.\n\n")
        append("3. Convert it to the seed words (${pairList(byteCounts, wordCounts)}) at $BIP39_TOOL ($BIP39_STEPS), or with:\n")
        append(CONVERT_COMMAND)
        append(checkStep("the seed words, then the BIP-39 passphrase (empty if the wallet has none)", "<fingerprint>"))
        append("5. Import the ${orList(wordCounts)} seed words into any BIP-39 wallet, with the passphrase if it has one.\n\n")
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
