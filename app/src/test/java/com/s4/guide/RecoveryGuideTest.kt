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
import com.s4.crypto.Slip39
import com.s4.model.SplitParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom

class RecoveryGuideTest {

    @Test
    fun render_fillsTNShareCountAndFingerprint() {
        val text = RecoveryGuide.render(
            params = SplitParams(3, 6),
            seedWordCount = 24,
            fingerprint = "89c4a8ef",
            passphraseUsed = false,
        )

        assertTrue(text.contains("split into 6 shares; any 3 are needed"))
        assertTrue(text.contains("RECOVERY GUIDE — keep this with your shares."))
        assertTrue(text.contains("32 bytes of hex")) // 24 words = 32 bytes
        assertTrue(text.contains("the 24 seed words at iancoleman.io/bip39"))
        assertTrue(text.contains("bytes.fromhex(input('hex: '))"))
        assertTrue(text.contains("paste the hex from step 2"))
        assertTrue(text.contains("It must print 89c4a8ef, the fingerprint S4 showed."))
    }

    @Test
    fun render_passphraseVariant_mentionsSeparateSecretAndLocation() {
        val text = RecoveryGuide.render(
            params = SplitParams(2, 5),
            seedWordCount = 12,
            fingerprint = "0011aabb",
            passphraseUsed = true,
            passphraseLocation = "in the safe deposit box",
        )

        assertTrue(text.contains("uses a BIP-39 passphrase"))
        assertTrue(text.contains("The passphrase is NOT in these shares"))
        assertTrue(text.contains("Import the 12 seed words AND the passphrase"))
        assertTrue(text.contains("kept: in the safe deposit box"))
        assertTrue(text.contains("Without it, the seed words alone cannot"))
        assertTrue(text.contains("control this wallet."))
    }

    @Test
    fun render_passphraseVariant_blankLocationLeavesFillInLine() {
        val text = RecoveryGuide.render(
            params = SplitParams(3, 6),
            seedWordCount = 24,
            fingerprint = "12345678",
            passphraseUsed = true,
            passphraseLocation = "",
        )
        assertTrue(text.contains("kept: ____________________"))
    }

    @Test
    fun render_noPassphrase_omitsPassphraseParagraphs() {
        val text = RecoveryGuide.render(
            params = SplitParams(3, 6),
            seedWordCount = 24,
            fingerprint = "12345678",
            passphraseUsed = false,
        )
        assertTrue(!text.contains("BIP-39 passphrase"))
        assertTrue(text.contains("Import the 24 seed words into any BIP-39 wallet — that is the whole wallet."))
    }

    @Test
    fun renderGeneric_usesPlaceholders() {
        val text = RecoveryGuide.renderGeneric()
        assertTrue(text.contains("<N> shares; any <T> are needed"))
        assertTrue(text.contains("Enter <T> shares"))
        assertTrue(text.contains("<fingerprint>"))
        assertTrue(text.contains("iancoleman.io/slip39"))
        assertTrue(text.contains("The result is 16, 20, 24, 28 or 32 bytes of hex"))
        assertTrue(text.contains("Import the 12, 15, 18, 21 or 24 seed words into any BIP-39 wallet"))
    }

    // #3: the guide is shown and copied as plain text, so no Markdown markers.
    @Test
    fun renderGeneric_hasNoMarkdownMarkers() {
        val text = RecoveryGuide.renderGeneric()
        assertFalse("the generic guide must not contain '*': $text", text.contains('*'))
    }

    // #12: every seed length the app splits is covered.
    @Test
    fun renderGeneric_coversEveryWordCountTheAppSplits() {
        val text = RecoveryGuide.renderGeneric()
        for (words in Bip39.VALID_WORD_COUNTS) {
            val bytes = words * 4 / 3
            assertTrue("missing $bytes bytes -> $words words", text.contains("$bytes bytes give $words words") || text.contains("$bytes give $words"))
            assertTrue("missing $words in the word counts", Regex("\\b$words\\b").containsMatchIn(text))
        }
    }

    // Where else: about.md reproduces the generic guide verbatim; keep it in sync.
    @Test
    fun aboutMd_reproducesTheGenericGuideVerbatim() {
        val about = listOf(File("about.md"), File("../about.md")).first { it.exists() }.readText()
        val block = Regex("```\\n(RECOVERY GUIDE[\\s\\S]*?)\\n```").find(about)?.groupValues?.get(1)
        assertEquals(RecoveryGuide.renderGeneric().trimEnd(), block)
    }

    // The filled guide is written down next to the shares, so it must not hold
    // the seed: no entropy hex, no seed words, no long hex run, for every seed
    // length. Its steps still restore the seed: combine T shares, then convert
    // the returned hex to words.
    @Test
    fun render_everySeedLength_holdsNoSeedAndItsStepsRestoreIt() {
        val random = SecureRandom()
        val params = SplitParams(3, 6)
        for (words in Bip39.VALID_WORD_COUNTS.sorted()) {
            val entropy = ByteArray(words * 4 / 3).also { random.nextBytes(it) }
            val hex = entropy.joinToString("") { "%02x".format(it) }
            val mnemonic = Bip39.entropyToMnemonic(entropy)
            val shares = Slip39.split(params, entropy)
            val fingerprint = Bip39.fingerprint(Bip39.deriveSeed(mnemonic, ""))
            val text = RecoveryGuide.render(
                params = params,
                seedWordCount = mnemonic.size,
                fingerprint = fingerprint,
                passphraseUsed = false,
            )

            assertFalse("$words words: guide holds the entropy", text.lowercase().contains(hex))
            assertFalse("$words words: guide holds the seed words", text.contains(mnemonic.joinToString(" ")))
            assertFalse("$words words: guide holds a long hex value", Regex("[0-9a-fA-F]{32,}").containsMatchIn(text))

            // Steps 1-3: a SLIP-39 tool (empty passphrase) returns the hex;
            // converting it gives the seed words.
            val recovered = Slip39.combine(shares.takeLast(3))
            assertTrue("$words words: byte count", text.contains("The result is ${recovered.size} bytes of hex"))
            assertTrue("$words words: word count", text.contains("the $words seed words"))
            assertEquals(mnemonic, Bip39.entropyToMnemonic(recovered))
        }
    }

    // S4-54-01: S4 stores the BIP-39 entropy as the SLIP-39 master secret, so
    // step 1 may name only tools that print that master secret as hex. A wallet
    // that imports SLIP-39 shares uses the master secret as its BIP-32 seed and
    // opens a different, empty wallet. Each tool below was checked against its
    // source: it combines classic (non-extendable) shares of 20, 23, 27, 30 and
    // 33 words and prints the master secret as hex.
    //   iancoleman.io/slip39: iancoleman/slip39 0.0.3, "Combine" section,
    //     read-only "Master Secret" hex field (src/index.html, src/js/index.js).
    //   shamir recover: trezor/python-shamir-mnemonic 0.3.0 shamir_mnemonic/cli.py,
    //     prints "Your master secret is: <hex>"; empty passphrase without -p.
    // Step 1 is pinned word for word: a new tool or wallet name, in any case or
    // spelling, changes this text and fails here until it is checked the same
    // way and added.
    private val step1Checked =
        "shares into a SLIP-39 tool that shows the master secret as hex: the \"Combine\" section of " +
            "iancoleman.io/slip39, or the shamir recover command. " +
            "Leave the SLIP-39 passphrase empty."
    private val step1NoWallet =
        " Do not enter the shares into a wallet or hardware wallet: one that accepts SLIP-39 shares " +
            "opens a different, empty wallet from them."

    private fun step1(text: String): String = text.substringAfter("\n1. ").substringBefore("\n\n2. ")

    private fun allGuides(): List<Pair<String, String>> =
        Bip39.VALID_WORD_COUNTS.sorted().flatMap { words ->
            listOf(false, true).map { pass ->
                "$words words, passphrase=$pass" to RecoveryGuide.render(SplitParams(3, 6), words, "0011aabb", pass)
            }
        } + ("generic" to RecoveryGuide.renderGeneric())

    @Test
    fun step1_namesOnlyToolsThatPrintTheMasterSecretAsHex() {
        for (words in Bip39.VALID_WORD_COUNTS.sorted()) {
            for (pass in listOf(false, true)) {
                val note = if (pass) " The BIP-39 passphrase is used only in steps 4 and 5." else ""
                assertEquals(
                    "$words words, passphrase=$pass",
                    "Enter 3 $step1Checked$note$step1NoWallet",
                    step1(RecoveryGuide.render(SplitParams(3, 6), words, "0011aabb", pass)),
                )
            }
        }
        assertEquals(
            "generic",
            "Enter <T> $step1Checked If the wallet has a BIP-39 passphrase, use it only in steps 4 and 5, with the seed words.$step1NoWallet",
            step1(RecoveryGuide.renderGeneric()),
        )
    }

    @Test
    fun step1_saysToLeaveTheSlip39PassphraseEmpty() {
        for ((name, text) in allGuides()) {
            assertTrue("$name: $text", step1(text).contains("Leave the SLIP-39 passphrase empty."))
        }
        for (text in listOf(RecoveryGuide.render(SplitParams(3, 6), 12, "0011aabb", true), RecoveryGuide.renderGeneric())) {
            assertTrue(text, step1(text).contains("BIP-39 passphrase") && step1(text).contains("only in steps 4 and 5"))
        }
    }

    // Why step 1 says to leave the SLIP-39 passphrase empty: a BIP-39
    // passphrase typed there returns other bytes of the same length, no error.
    @Test
    fun slip39PassphraseField_returnsOtherBytesWithNoError() {
        val entropy = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val shares = Slip39.split(SplitParams(3, 6), entropy)
        val wrong = Slip39.combine(shares.take(3), "wallet passphrase")
        assertEquals(entropy.size, wrong.size)
        assertFalse(entropy.contentEquals(wrong))
        assertTrue(entropy.contentEquals(Slip39.combine(shares.take(3))))
    }

    // Step 3's iancoleman.io/bip39 controls, read from the page source (v0.5.6,
    // 2026-12-22): the "Show entropy details" checkbox (class use-entropy), the
    // "Entropy" field, the "Hex" entropy type and the Mnemonic Length option
    // "Use Raw Entropy (3 words per 32 bits)"; the words fill "BIP39 Mnemonic".
    // The page has no "Raw Entropy" tab. Checked in headless Chrome on the saved
    // page with the network blocked: S4 entropy of every length gives S4's seed
    // words; a hex value made only of digits is auto-detected as base 10 (other
    // words) until "Hex" is clicked. Pinned word for word.
    private val step3Bip39Controls =
        "at iancoleman.io/bip39 (tick \"Show entropy details\", paste the hex into \"Entropy\", click \"Hex\" and " +
            "keep Mnemonic Length at \"Use Raw Entropy (3 words per 32 bits)\"; the words appear under \"BIP39 Mnemonic\"), or with:"

    @Test
    fun step3_namesTheBip39PageControlsWordForWord() {
        for ((name, text) in allGuides()) {
            val step3 = text.substringAfter("\n3. ").substringBefore("\n")
            val words = if (name == "generic") {
                "the seed words (16 bytes give 12 words, 20 give 15, 24 give 18, 28 give 21, 32 give 24)"
            } else {
                "the ${name.substringBefore(" words")} seed words"
            }
            assertEquals(name, "Convert it to $words $step3Bip39Controls", step3)
            assertFalse(name, text.contains("Raw Entropy\" tab"))
        }
    }

    // S4-54-05: the guide sends the reader to web pages and pip, so it says to
    // download on an online computer and do every step on one with no network.
    // #74: stock macOS has no python or pip command, and stock Ubuntu has no
    // pip and refuses installs outside a virtual environment, so both computers
    // use a venv. Checked on 2026-12-29 by typing every command line of the
    // guide as printed, on macOS (/usr/bin/python3 3.9.6, PATH=/usr/bin:/bin,
    // zsh) and Ubuntu 26.04 (bash), with the network blocked from the install
    // on (sandbox-exec deny network*, docker --network none): shamir recover
    // and the step 3 and step 4 commands restore 12 and 24 word seeds. The
    // Windows names were not run. Both web pages load every script inline (no
    // external src), and the bip39 page itself says to save it for offline use.
    // Pinned word for word.
    private val venvChecked = "   python3 -m venv s4-venv\n   . s4-venv/bin/activate\n"
    private val offlineChecked =
        "Work offline. The computer that downloads and the computer with no network connection both need " +
            "Python 3.9 or newer (step 4 needs it even if you use the web pages). On Ubuntu or Debian, venv is a " +
            "separate package: install it on both while they are online:\n" +
            "   sudo apt update && sudo apt install python3-venv\n" +
            "Before you disconnect the offline computer, check that python3 -m venv s4-venv works on it. " +
            "On Windows, use Command Prompt, type py instead of python3 and s4-venv\\Scripts\\activate instead of " +
            ". s4-venv/bin/activate.\n" +
            "On a computer with internet, save the web pages iancoleman.io/slip39 and iancoleman.io/bip39 " +
            "(in the browser: Save As), and download the Python tools:\n" +
            venvChecked +
            "   pip download \"shamir-mnemonic[cli]==0.3.0\" mnemonic==0.21 click==8.1.8 colorama==0.4.6 -d s4-tools\n" +
            "Copy the pages and the s4-tools folder to a computer with no network connection and do every step " +
            "below there. Install the Python tools there, from the folder that holds s4-tools:\n" +
            venvChecked +
            "   pip install --no-index --find-links s4-tools " +
            "\"shamir-mnemonic[cli]==0.3.0\" mnemonic==0.21 click==8.1.8 colorama==0.4.6\n" +
            "Type the commands in the steps below in that same window.\n\n"

    @Test
    fun everyGuide_saysToWorkOfflineBeforeTheSteps() {
        for ((name, text) in allGuides()) {
            assertTrue("$name: $text", text.contains(offlineChecked + "To recover the wallet:\n\n"))
        }
    }

    // Where else: every pip line in the guide is one of the two checked, pinned
    // lines, and every Python command reads the secret from the keyboard, so
    // the hex, the words and the passphrase stay out of the shell history.
    @Test
    fun everyCommand_isPinnedAndKeepsSecretsOffTheCommandLine() {
        val checkedPip = setOf(
            "pip download \"shamir-mnemonic[cli]==0.3.0\" mnemonic==0.21 click==8.1.8 colorama==0.4.6 -d s4-tools",
            "pip install --no-index --find-links s4-tools " +
                "\"shamir-mnemonic[cli]==0.3.0\" mnemonic==0.21 click==8.1.8 colorama==0.4.6",
        )
        for ((name, text) in allGuides()) {
            val pip = Regex("pip (install|download)[^\\n]*").findAll(text).map { it.value.trimEnd() }.toList()
            assertEquals(name, checkedPip, pip.toSet())
            val python = text.lines().filter { "python" in it && " -c " in it }
            assertEquals(name, 2, python.size)
            for (line in python) {
                assertTrue("$name: $line", "input(" in line)
                assertFalse("$name: $line", Regex("<[a-z]+>").containsMatchIn(line))
            }
        }
    }

    // S4-54-02: S4's fingerprint is the first 16 hex characters of
    // SHA-256(BIP-39 seed); no wallet shows it (wallets show the 8-hex BIP-32
    // master fingerprint, another hash). Step 4 prints the same value with
    // python-mnemonic. Checked offline on 2026-12-22 for every seed length, with
    // no passphrase and with a non-ASCII passphrase holding quotes: the command
    // printed Bip39.fingerprint each time. Pinned word for word. The .lower() on
    // the words (#78) came later and was run with a stand-in for python-mnemonic
    // that has the same to_seed (NFKD, then PBKDF2-HMAC-SHA512, 2048 rounds).
    private val checkCommand =
        "   python -c \"import hashlib; from mnemonic import Mnemonic; w = ' '.join(input('words: ').lower().split()); " +
            "print(hashlib.sha256(Mnemonic.to_seed(w, input('passphrase: '))).hexdigest()[:16])\"\n"

    private fun step4(enter: String, fingerprint: String) =
        "Check the words with the Python tools (wallets do not show this check). Run:\n" + checkCommand +
            "   and enter $enter. It must print $fingerprint, the fingerprint S4 showed. " +
            "If it prints anything else, a word or the passphrase is wrong."

    private fun step4Of(text: String): String = text.substringAfter("\n4. ").substringBefore("\n\n5. ")

    @Test
    fun step4_printsS4sFingerprintWithTheNamedTool() {
        for (words in Bip39.VALID_WORD_COUNTS.sorted()) {
            assertEquals(
                step4("the $words seed words, then an empty passphrase", "0011aabb"),
                step4Of(RecoveryGuide.render(SplitParams(3, 6), words, "0011aabb", false)),
            )
            assertEquals(
                step4("the $words seed words, then the passphrase", "0011aabb"),
                step4Of(RecoveryGuide.render(SplitParams(3, 6), words, "0011aabb", true)),
            )
        }
        assertEquals(
            step4("the seed words, then the BIP-39 passphrase (empty if the wallet has none)", "<fingerprint>"),
            step4Of(RecoveryGuide.renderGeneric()),
        )
    }

    // #78: S4 reads the words in any letter case, so the command does too. The
    // passphrase is case sensitive and goes in as typed.
    @Test
    fun step4_putsTheWordsButNotThePassphraseInLowerCase() {
        for ((name, text) in allGuides()) {
            val command = step4Of(text).lines().single { "python -c" in it }
            assertTrue("$name: $command", "input('words: ').lower().split()" in command)
            assertTrue("$name: $command", "Mnemonic.to_seed(w, input('passphrase: '))" in command)
            assertEquals("$name: $command", 1, Regex("lower").findAll(command).count())
        }
    }

    @Test
    fun noGuide_saysAWalletShowsTheFingerprint() {
        val claim = Regex("(?i)fingerprint you should see|wallet (will )?(show|display)s?[^.]*fingerprint")
        for ((name, text) in allGuides()) assertFalse("$name: $text", claim.containsMatchIn(text))
    }

    // The step 4 command and Bip39.fingerprint must stay the same function. The
    // values below are what the step 4 command printed (python-mnemonic 0.21,
    // offline) for the BIP-39 test vector "abandon x11 about".
    @Test
    fun bip39Fingerprint_equalsWhatTheStep4CommandPrints() {
        val words = (List(11) { "abandon" } + "about")
        assertEquals(PY_FP_EMPTY, Bip39.fingerprint(Bip39.deriveSeed(words, "")))
        assertEquals(PY_FP_TREZOR, Bip39.fingerprint(Bip39.deriveSeed(words, "TREZOR")))
        for (typed in listOf(words.map { it.uppercase() }, words.map { it.replaceFirstChar(Char::uppercaseChar) })) {
            assertEquals(PY_FP_EMPTY, Bip39.fingerprint(Bip39.deriveSeed(typed, "")))
            assertEquals(PY_FP_TREZOR, Bip39.fingerprint(Bip39.deriveSeed(typed, "TREZOR")))
        }
        assertNotEquals(PY_FP_TREZOR, Bip39.fingerprint(Bip39.deriveSeed(words, "trezor")))
    }

    // Where else: user-facing text outside the guide must not send a
    // beneficiary to any SLIP-39 tool or to a Trezor either.
    @Test
    fun userDocs_doNotSendTheReaderToAnySlip39ToolOrAWallet() {
        val docs = listOf("README.md", "about.md", "user-guide.md", "app/src/main/res/values/strings.xml") +
            (File("fastlane").takeIf { it.exists() } ?: File("../fastlane")).walk().filter { it.isFile }.map { it.path }.toList()
        val bad = Regex("(?i)\\bany (surviving )?SLIP-39|\\ba Trezor|Trezor (device|wallet)")
        for (path in docs) {
            val f = listOf(File(path), File("..", path)).firstOrNull { it.exists() } ?: File(path)
            if (!f.exists()) continue
            f.readLines().forEachIndexed { i, line ->
                assertFalse("${f.path}:${i + 1}: $line", bad.containsMatchIn(line))
            }
        }
    }

    private companion object {
        const val PY_FP_EMPTY = "62a772f85e4be622"
        const val PY_FP_TREZOR = "c08dda51da02e763"
    }
}
