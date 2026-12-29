# S4 user guide — step by step

This is the picture-by-picture guide to using S4. It walks the same journey as the manual in `about.md`, with a screenshot of every screen. Everything happens on the phone, fully offline — nothing is uploaded, saved, or stored anywhere. The only things that ever persist are the mandatory 6-digit PIN (as a PBKDF2 verifier, never the PIN) and — only if you opt in — a stamping session you are punching into metal (§3a), which self-expires after 7 days.

## 0. PIN — first launch, then every launch

On first launch S4 prompts you to set a 6-digit PIN (confirmed twice) before any other screen is shown.

<img src="art/screens/guide/pin-setup-light.png" alt="PIN setup — 6 digits, confirm twice" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

If a PIN is set, every subsequent launch shows the PIN entry screen before any other screen. On success the app unlocks to where you left off. On failure the app tells you the PIN is wrong; after 5 failures a cooldown is enforced (30s, then 60s, 120s… doubling to a 24h cap). The cooldown survives reboots and wall-clock rollback (monotonic clock), and the phone's own lock screen remains the outer brute-force gate (out of scope for this cooldown).

<img src="art/screens/guide/pin-unlock-light.png" alt="PIN unlock — enter 6 digits" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

**If you forget the PIN:** there is no recovery — the app is offline with no account. You must reinstall the app (the shares on paper are unaffected). This is the same gap as Airgate's `AuthPinScreen`/`PinStore` (well-tested, Keystore-backed).

Manage the PIN from **Settings** (gear icon in the header) → **Change PIN**:

<img src="art/screens/guide/settings-light.png" alt="Settings — PIN card" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

- **Change PIN** — requires current PIN (verified via `PinVerifyDialog`), then enter the new 6-digit PIN twice. The old verifier is replaced atomically (`v1:salt:iter:algo:hash`).

<img src="art/screens/guide/pin-manage-light.png" alt="Change PIN — new + confirm, gated by current PIN" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

Dark variants of every PIN screen are captured by `make screens-dark`: `pin-setup-dark.png`, `pin-unlock-dark.png`, `settings-dark.png`, `pin-manage-dark.png`.

## 1. Split your seed phrase into shares

1. Open S4 (enter PIN). The split screen appears.
2. Type your seed phrase (the 12, 18, or 24 words your wallet shows you) into the field. Word suggestions appear as you type.
3. If your wallet uses a passphrase (a "25th word"), enter it too. The app shows a fingerprint preview so you can confirm the passphrase before splitting.
4. Pick how many shares you want (2–16) and how many must be brought together to rebuild the wallet. The default is a sensible starting point: **6 shares, any 3 needed**.
5. Tap **Split into N shares**.

<img src="art/screens/screen-light.png" alt="Split screen" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

The header's gear opens Settings (PIN) at any time.

## 2. Or use raw entropy hex instead

If you created your wallet with physical dice, you may have raw entropy hex rather than words. Tap **Use entropy hex instead** and paste it — it produces the same shares.

<img src="art/screens/guide/split-entropy-light.png" alt="Split screen in entropy mode" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

## 3. The results page — your shares

S4 shows every share as its own block of English words. The fingerprint at the top is a short check code for your wallet.

- **Write each share down on paper and store it separately.** No single place should hold enough shares to rebuild the wallet.
- S4 never stores the shares itself — close the screen and they are gone, unless you opted into a stamping session (§3a).

<img src="art/screens/guide/results-light.png" alt="Results page" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

## 3a. Stamping the shares into metal (optional)

If you are punching the shares onto metal plates, the job takes hours and spans days. Instead of re-entering everything if the phone dies mid-job, save the session on the results page:

1. Tap **Save for stamping** and confirm your PIN.
2. S4 writes the shares to encrypted storage and shows a short **code** (six characters like `X7K2M9`) for your reference. Write it down on a paper.

<img src="art/screens/guide/save-pin-light.png" alt="Save for stamping — PIN prompt" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

<img src="art/screens/guide/results-saved-light.png" alt="Saved — code shown on the results page" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

3. Next session — later the same day, or a week later — tap **Resume** on the Split screen, type the code, and confirm your PIN. Your shares come back exactly where you left them.

<img src="art/screens/guide/resume-light.png" alt="Resume — enter the code from paper" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

4. Finished every plate? Open the session and tap **Done stamping**, then confirm. The saved copy is erased from the phone.

<img src="art/screens/guide/done-stamping-light.png" alt="Done stamping — confirmation" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

Saved sessions are also listed in **Settings → Saved stamping sessions**, where you can open one (to view its shares) or erase it (to wipe the copy) — handy if you lose the paper code.

<img src="art/screens/guide/settings-sessions-light.png" alt="Saved stamping sessions in Settings" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

**Important:** every saved session self-destructs **7 days after saving** — the app never shows an expired session and a background alarm scrubs the file even if you never open the app again. Plan to finish each job within a week. This copy is a temporary working aid for the punch job, not a backup: the paper shares remain the wallet's real master copy.

## 4. The Recovery Guide

Tap **Recovery Guide** to see a short, plain-language note you hand-write next to your shares. It tells whoever finds them — years later, with no app and no crypto knowledge — exactly how to rebuild the wallet.

Right after a split the guide is already filled in with your exact settings. Opened on its own, it shows a blank template you fill in by hand. The guide holds no part of your seed: its conversion step tells the reader to paste the hex the SLIP-39 tool returns from the shares, so the guide alone cannot rebuild the wallet. It tells the reader to download the tools on an online computer and do the recovery on one with no network connection, and step 4 gives a command that prints S4's fingerprint, so the reader can check the words and passphrase before using a wallet. Wallets do not show this fingerprint. Both computers need Python 3.9 or newer with venv (on Ubuntu or Debian, the `python3-venv` package), and the guide says to check that `python3 -m venv` works on the offline computer before it is disconnected.

<img src="art/screens/guide/guide-light.png" alt="Recovery Guide" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

<img src="art/screens/guide/guide-blank-light.png" alt="Blank Recovery Guide template" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

## 5. Restore a wallet

1. Switch to the **Restore** tab.
2. Paste any T shares, one per line (word suggestions appear as you type).
3. If the wallet used a passphrase, enter it too.
4. Tap **Restore wallet**.

<img src="art/screens/guide/restore-light.png" alt="Restore screen" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

## 6. A successful restore

S4 returns your exact original seed words plus the fingerprint. Check it matches the one you noted at split time — that is how you know every share and the passphrase are correct.

<img src="art/screens/guide/restore-result-light.png" alt="Restored wallet" width="320" style="border: 1px solid #aaaaaa; border-radius: 8px;" />

## 7. If something is wrong

Entering too few shares (or a wrong or corrupted word) shows a clear error instead of a wrong result. The wallet is never rebuilt from incomplete or bad shares.

<img src="art/screens/guide/restore-error-light.png" alt="Restore error" width="340" />

## 8. Security notes

- S4 never touches the network. Seed material lives only in memory. S4 drops the split results when you tap Done, leave them with Back, or the app closes; switching tabs keeps them so you can come back. Android cannot wipe text in memory, so copies can remain in the app's memory until it is reused or the app closes — except for an opted-in stamping session, which is stored Keystore-encrypted, PIN-gated, and self-expires after 7 days (lazy expiry makes it unreadable; a background alarm + boot receiver scrub the bytes). Secrets use plain `remember` (not `rememberSaveable`) and `android:allowBackup="false"`.
- **PIN:** 6 digits, PBKDF2-HMAC-SHA256 120k + Keystore-encrypted `enc:iv:cipher:hmac` (AAD-bound, `KeystoreKeyRecovery`), 5-attempt 30s→24h monotonic lockout, fail-closed `PinUnreadable`. Inspired by Airgate's well-tested gap.
- Copying shares to the clipboard requires an explicit confirmation first, because the clipboard is readable by other apps. A copy of the shares or of the recovery guide is marked sensitive (Android 13+ hides its preview), and S4 clears it 60 seconds later if the app is still running (if the phone is asleep then, as it wakes). When S4 is in the background, Android hides the clipboard from it, so S4 clears whatever is there, even another app's copy.
- A saved stamping session is erased early when the phone's clock is set back to a time before the last time S4 saw (time spent switched off cannot be counted then). S4's keys work only while the phone is unlocked (Android 9+), so a session that expires while the phone is locked cannot be opened, and is erased when S4 next runs on the unlocked phone: at your next PIN unlock, or at a background retry (about every 15 minutes) that finds the phone unlocked. Setting a new PIN without the old one erases every saved session and deletes its keys.
- Seed, share and passphrase fields tell the keyboard not to learn, suggest or autofill what you type. On Android 14+, only accessibility tools such as screen readers can read S4's screens; other accessibility services cannot. Seed, share, passphrase and PIN fields never give their text to the accessibility tree, and shares, recovered words and the recovery guide give theirs only after a tap on them. That tap has no accessibility action, so a screen reader cannot read these secrets aloud. The Copy buttons also respond only to a touch, so a service cannot press them through the accessibility tree. The limit: a service that is allowed to perform gestures on the screen can tap the secrets and the Copy buttons. Do not leave such a service enabled on the phone that runs S4.
- `FLAG_SECURE` blocks screenshots/recents. PIN screens themselves are also `FLAG_SECURE`.

Dark variants of every screen are captured by `make screens-dark` (`…-dark.png` alongside each light capture, including `save-pin`, `results-saved`, `done-stamping`, `resume`, `settings-sessions`).
