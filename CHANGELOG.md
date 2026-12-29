# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.2.2] - 2026-12-29

### Changed
- New Clear Air look on every screen, light and dark: a paper-and-ink palette, the Archivo and JetBrains Mono fonts, and new headers, tab bar, buttons and dialogs. Several titles and labels are now in title case.
- Split takes the seed phrase one word at a time into a numbered grid, with word suggestions and a help line for the length, the checksum and the first unknown word. A whole phrase can still be pasted.
- Restore takes shares one at a time as numbered cards with Edit and Remove. Several shares can still be pasted at once, one per line.
- Share words and the recovered seed phrase are shown in a numbered grid. The PIN screens start at the top of the screen.
- Releases are built on Linux instead of macOS. Unsigned release builds of the same commit are byte-identical at different checkout paths and SDK locations on the same operating system (see `SECURITY.md`).

### Removed
- The phone provisioning scripts and their checks are no longer part of this repository.

### Security
- **The Recovery Guide named a Trezor in step 1, which restores a different, empty wallet from S4 shares.** S4 stores the BIP-39 entropy as the SLIP-39 master secret; a wallet that imports SLIP-39 shares uses that secret as its BIP-32 seed instead. Step 1 now names only tools that show the master secret as hex (the "Combine" section of iancoleman.io/slip39, and `shamir recover` from python-shamir-mnemonic), says to leave the SLIP-39 passphrase empty and to use a BIP-39 passphrase only in steps 4 and 5, and warns against entering the shares into a wallet. A guide copied from v0.1.0 to v0.2.1 still names a Trezor: follow its iancoleman.io/slip39 path with an empty passphrase, or rewrite the guide from this version.
- **The Recovery Guide said a wallet would show S4's fingerprint, and sent the reader to web pages and pip without saying to work offline.** No wallet shows S4's fingerprint (the first 16 hex characters of SHA-256 of the BIP-39 seed). Step 4 now gives a Python command that prints it from the seed words and passphrase, and step 5 imports them into a wallet. A new paragraph says to save the web pages or download the Python tools (pinned: shamir-mnemonic 0.3.0, mnemonic 0.21) on an online computer and to do every step on one with no network connection. The Python commands read the hex, the words and the passphrase from the keyboard, so they stay out of the shell history.
- Step 3 of the Recovery Guide named a "Raw Entropy" tab that iancoleman.io/bip39 does not have. It now names the page's controls: tick "Show entropy details", paste the hex into "Entropy", click "Hex" (the page reads a hex value made only of digits as base 10 otherwise) and keep Mnemonic Length at "Use Raw Entropy (3 words per 32 bits)".
- The PIN lockout can no longer be reset by deleting its record or putting back an earlier copy of it. A missing, edited or earlier record, or an edited clock record, now locks for 24 hours instead of 30 seconds. The first start after the update converts the existing record once and keeps its count. Limits are in `SECURITY.md`.

### Fixed
- Seed phrases and shares are split into words at any Unicode whitespace, such as a non-breaking space in pasted text.
- Restore accepts share words in any letter case, and the Recovery Guide's fingerprint command reads the seed words in any letter case. The passphrase stays case sensitive.
- `tools/release/verify-release.sh` fails when one of its checks cannot be completed. A copy without its own git checkout, such as a source archive, fails too unless `VERIFY_ALLOW_UNCHECKED_COMMIT=1` is set, and the provenance record then says the commit was not checked.
- After a reboot, a running PIN lockout no longer starts again from its full remaining time each time the app is closed and opened. The time that has passed since the app was first opened after the reboot stays counted.
- The Recovery Guide's Python commands stopped on stock macOS, which has no `python` or `pip` command, and on Ubuntu, which has no pip and refuses installs outside a virtual environment. The guide now makes a virtual environment on both computers with `python3 -m venv` (Windows names given), states that both need Python 3.9 or newer and that venv must work on the offline computer before it is disconnected, and pins click 8.1.8 and colorama 0.4.6 so that what one computer downloads installs on the other. The app's monospace text draws no ligatures, so `==` and `--` show as two characters each.

## [0.2.1] - 2026-12-20

### Security
- **Recovery Guides filled in by v0.1.0 or v0.2.0 hold the seed.** Treat any written or copied filled guide from those versions as a seed backup: destroy it, or move the funds to a new seed if a copy may have been seen. The guide filled in by this version holds no part of the seed; its conversion step stays generic.
- Native SLIP-39 code: combine buffers are bounded, restore checks are stricter, HMAC state and PBKDF2 buffers are wiped, an RNG failure stops the operation, string termination is checked, and the unused `combine_shards` is removed.
- Keystore keys are bound to an unlocked phone. A saved session is erased when the clock reads earlier than its last saved time, and expired sessions are erased on a locked phone, after an update, after a locked alarm and at the next unlock.
- A PIN reset deletes the session keys. A missing or unreadable PIN record keeps saved sessions behind the PIN, and Settings can replace an unreadable PIN record after re-checking the PIN state.
- Secrets stay out of the accessibility tree until a touch reveals them, and the secret Copy buttons respond to a touch only.
- Secret input, saved-session access, the clipboard and backups are hardened; PIN attempts are counted before verification; the PIN throttle and session storage are hardened.

### Fixed
- Extendable SLIP-39 shares and iteration exponents up to 15 are accepted.
- Saved sessions stay when the Keystore fails, and session store access is serialized.
- An erased session and the PIN gate stay closed after a new PIN is set.
- PIN verification and session resume navigation run on the main thread.

### Changed
- A `v*` tag builds, signs, verifies and publishes the release APK from CI (`.github/workflows/release.yml`), with its provenance record and `SHA256SUMS`. The job checks that the signer matches `tools/release/signing-cert.sha256` and the previous release.
- Gradle records checksums for the BOMs a fresh cache resolves.

## [0.2.0] - 2026-08-28

### Added
- PIN protection: mandatory 6-digit PIN, confirmed twice, required on first launch and via `Settings` gear → `Change PIN`. `AuthPinScreen` setup/unlock, `PinVerifyDialog` for change, `SettingsScreen`.
- Secure verifier: PBKDF2-HMAC-SHA256 120k + 16B salt, `PinManager` constant-time `MessageDigest.isEqual`, `PinStore` single-record `v1:salt:iter:algo:hash` (legacy `pin_hash`/`pin_salt` read for upgrade), refusal on empty/invalid, anti-downgrade, `ProtectedPrefsStore` `enc:iv:cipher:hmac` AAD-bound under Android Keystore `S4MasterKey`/`S4HmacKey` with `KeystoreKeyRecovery`, `MonotonicClock` (`elapsedRealtime` + anchor, survives reboot/rollback), `PinRepository` facade.
- Lockout: `PinLockoutPolicy` 5→30s doubling to 24h cap (overflow-safe), `PinStore` synchronized `lockoutLock`, `getPinLockoutRemainingMs()` monotonic, `LifecycleEventObserver` ON_STOP re-lock when PIN is set (always, since PIN is mandatory).
- Metal stamping sessions (optional, opt-in): `StampingSession` (threshold/shareCount/shares/entropyHex/seedWordCount/fingerprint/passphrase flag/createdAt), `SessionCodeGenerator` (6-char unambiguous alphabet, SecureRandom, `requestCode` base-31 for alarm dedup), `SessionCodec` (`v1:` + base64 fields, 10-field guard, bounds-checked, fail-closed), `SessionStore` (`s4_stamp_prefs`, `KEY_PREFIX`/`KEY_REGISTRY`, `PrefsCrypto`-encrypted, lazy 7-day expiry + `sweepExpired`, registry rollback on write failure, legacy plaintext-registry recovery), `SessionRepository` facade + `SessionExpiryAlarm`/`SessionExpiryReceiver`/`SessionBootReceiver` (inexact `setAndAllowWhileIdle` RTC_WAKEUP + `BOOT_COMPLETED` re-arm, 30-day `PendingIntent` dedup). UI: `SplitResultScreen` "Save for stamping" (PIN-gated `PinVerifyDialog`) + code card + expiry note + "Done stamping" confirm-erase, `SplitScreen` "Resume" dialog (code filter/normalize + PIN) + `SplitViewModel` `savedCode`/`resumeSession` mappers, `SettingsScreen` "Saved stamping sessions" list (open/erase, expiry date via `SessionRepository.EXPIRE_AFTER_MILLIS`), `MainActivity` wiring + `RECEIVE_BOOT_COMPLETED`. Encryption reuses `ProtectedPrefsStore` Keystore keys (AAD-bound `S4MasterKey`/`S4HmacKey`), gated by PIN before display, survives reboots/app kills, multiple sessions coexist.
- Screenshots: `ScreenshotCaptureTest` now parks `save-pin`/`results-saved`/`done-stamping`/`resume`/`settings-sessions` in addition to the 12 PIN parks (light+dark) via `adb emu screenrecord` (FLAG_SECURE-safe), `Makefile` `screens`/`screens-dark` now 17 parks each (clears `s4_stamp_prefs`, 30s `waitForText` + `waitForIdle`).
- Tests: 111 new JVM tests (port of Airgate) — `PinManagerTest` 26, `PinStoreTest` 44, `MonotonicClockTest` 12, `PinLockoutPolicyTest` 11, `PinGateTest` 6, `AuthPinSubmitDecisionTest` 12 (total now 202) + `PinFlowInstrumentedTest` (setup/unlock/lockout/Settings) + ~40 stamping-session tests — `SessionCodecTest` (round-trips/field-count/bounds/fail-closed), `SessionCodeGeneratorTest` (alphabet/uniqueness/requestCode), `SessionStoreTest` (persist/multi-session/protected-registry/rollback/7-day expiry/sweep/recovery/corruption) + `StampFlowInstrumentedTest` 7 (save+resume/wrong-code/two-sessions/done-wipe-cancel/Settings list/open/erase).

### Changed
- `MainActivity` gates `NavHost` behind mandatory `AuthPinScreen` (setup if no PIN, unlock if PIN `isUnlocked=false` on launch), bottom bar hidden on `SETTINGS`/`PIN_MANAGE`, `FLAG_SECURE` comment restored; now also injects `SessionRepository` (`S4App` remember) and handles `onOpenSession` resume (load→ `resumeSession` → pop + navigate).
- `S4HeaderBar` now exposes `settingsButton` gear → `Routes.SETTINGS`.
- `SplitViewModel` adds `savedCode: StateFlow<String?>` + `markSessionSaved`/`resumeSession`/`dismissResult` reset, `SplitResultScreen` adds save/code-card/done-stamping, `SplitScreen` adds Resume dialog, `SettingsScreen` adds Saved stamping sessions, `PinVerifyDialog` adds `pinVerifyInput`/`pinVerifyConfirm` testTags, `ProtectedPrefsStore.ENC_PREFIX` is now `const val public`.
- `README.md` / `user-guide.md` / `about.md` refactored for PIN (threat model, What it does, Security model, Project layout, Testing, screenshots) and again for stamping (metal stamping flow, privacy/expiry note, project layout `data/session`, test counts, inline stamping screenshots).

### Fixed
- `Makefile` `JAVA_HOME` now falls back to Android Studio's JBR (`/Applications/Android Studio.app/Contents/jbr/Contents/Home`) when the environment `JAVA_HOME` points at a missing homebrew path (e.g. stale `openjdk@26`), fixing `make build/install` on fresh shells.
- `Makefile` `wait_and_shot` no longer sends `input keyevent 111` (ESCAPE) before each screenshot — it dismissed the parked PIN dialog and flaked `make screens`; the test already hides the keyboard via `closeKeyboard()`.
- `SessionCodeGeneratorTest` flake fix: `requestCode is collision-free` now encodes 0..19999 deterministically in base-31 instead of random `generate()` (birthday-paradox ~20% collision at 20k in 31^6 space); `generated codes are effectively unique` now tolerates ≤5 dupes in 10k (~5% collision).

## [0.1.0] - 2026-08-13

### Added
- Split a 12/15/18/21/24-word BIP-39 mnemonic (or raw entropy hex) into 2–16 SLIP-39 shares with a chosen restore threshold (default 6 shares, any 3) and an optional BIP-39 passphrase.
- Restore the exact original seed from any T of N shares, with SLIP-39 word suggestions while typing, a SHA-256(seed) verification fingerprint, and clear errors for too few shares, unknown words, corrupted checksums, and mismatched wallets.
- A hand-written-copyable Recovery Guide that names only frozen standards and long-lived tools (iancoleman.io/slip39, iancoleman.io/bip39, python-mnemonic, a Trezor device), so a beneficiary can rebuild the wallet decades later with no app and no domain knowledge.
- Fingerprint verification at both split and restore time, so a wrong word or passphrase is caught before any funds are touched.
- Share lengths matched to the secret: 256-bit entropy produces 33-word shares, and smaller secrets produce 20/23/27/30-word shares.
- Full-screen results page that never auto-dismisses, with shares kept stable while it is open.
- Light and dark themes.

### Security
- Fully offline: no `INTERNET` permission, and nothing is uploaded, sent, or logged.
- Nothing persisted: secrets live in memory only (`plain remember`, not `rememberSaveable`), `android:allowBackup="false"` blocks cloud backups, and secrets never reach saved state or disk.
- `FLAG_SECURE` set on every screen, blocking screenshots, recents snapshots, and screen-mirroring capture.
- Copying the full share set or a session-backed guide requires an explicit risk-confirmation dialog, because the clipboard is readable by other apps and persists after S4 closes.
- The BIP-39 passphrase is deliberately never sharded: sharding a low-entropy passphrase would let T−1 shareholders brute-force it offline, so it stays a single secret documented in the Recovery Guide.
- Native crypto is vendored C from Blockchain Commons (bc-slip39, bc-shamir, bc-crypto-base, BSD-2-Clause-Patent) with no OpenSSL, exposed to Kotlin through thin, auditable JNI facades.
- 256-bit secrets sharded to match the SSKR round-trip: the BIP-39 checksum is recomputed on restore, never stored, and SLIP-39's checksum oracle bounds brute-force at 2⁻³² false positives.
