# Security Policy

S4 handles crypto seed material and is built to be air-gapped. Report vulnerabilities privately — never in a public issue.

## Reporting a vulnerability

Do **not** open a public issue for a security problem, and never include real seed phrases, shares, passphrases, fingerprints, or keys anywhere public. Report privately via the repository's **Security tab → "Report a vulnerability"** button (GitHub's private vulnerability reporting) and include:

- Affected component (`app/`, the vendored native crypto, or the `airgap/` scripts) and version.
- Android version and device model.
- A minimal reproduction, with any test data clearly marked as synthetic.
- Impact, and a suggested fix if you have one.

This is a personal, single-maintainer project: expect an acknowledgment within 5 working days, and a fix plus advisory for confirmed issues.

## Scope

- `app/` — the Android app (Kotlin/Compose) and its JNI facades, including `data/crypto/PinManager` + `KeystoreManager`/`PrefsCrypto`, `data/repository/PinStore`/`ProtectedPrefsStore`/`PinLockoutPolicy`/`MonotonicClock`, and `ui/pin/` (`AuthPinScreen`, `PinGate`, `PinVerifyDialog`, `PinManagementScreen`, `MainActivity` PIN gate with `LifecycleEventObserver` ON_STOP re-lock).
- `app/src/main/cpp/` — vendored bc-shamir, bc-slip39, and bc-crypto-base.
- `airgap/` — the phone provisioning script and its app list.
- `tools/` — the host-JNI test harness.

Out of scope are third-party dependencies and the operating system; report those to their owners. Biometric unlock and PIN recovery are intentionally out of scope (offline, no account).

## Design limits of the PIN lockout

The lockout count and deadline are stored in the app's private files, protected by Android Keystore keys. Every write moves the record to a new Keystore key, so a record that is deleted, edited, or replaced by an earlier copy is detected, and the app then locks for the longest lockout (24 hours). The record also holds digests of the PIN record and of the stored clock value it was written with; when either does not match what is stored, the longest lockout applies too. Setup and a correct PIN write a cleared record; they never remove it. The first start after updating from v0.2.1 or earlier converts the existing record once and keeps its count.

This holds against someone who can read and write the app's files (for example with root) without using the app's Keystore keys. It does not hold against someone who can run code as the app on an unlocked phone, or who can edit or restore the Android Keystore database. Such a person can use the app's PIN key directly and test PINs outside the app, so the app's lockout is not the barrier there; the phone's lock screen is. Android gives apps no rollback-protected counter, so this limit remains.

## Design limit of the saved-session expiry

The seven-day expiry of a saved stamping session depends on a clock value in the app's private files, so it does not hold against someone who can change those files and the phone clock; opening a session still needs the app PIN and the session code.

## Verifying a release APK

Every S4 release APK is signed by one key. Its certificate SHA-256 is:

```
342f72f092a52771243b250010bc0076b91249ef5c13761fa043d4eb4ac91f7b
```

The same value is in `tools/release/signing-cert.sha256`. Android build-tools show it with `apksigner verify --print-certs <apk>`. Releases after v0.2.0 also name the commit they were built from (manifest meta-data `com.s4.source_commit`). `tools/release/verify-release.sh <apk> <build-tools-dir>`, run from a clean checkout of that commit, checks the permissions and the signing key, and checks that the commit is that checkout's (a copy without its own checkout, such as a source archive, fails with `source commit not checked: not a git checkout` unless `VERIFY_ALLOW_UNCHECKED_COMMIT=1` is set, and the provenance record then says the commit was not checked; a checkout that git cannot check always fails), then prints the provenance record (APK SHA-256, signer, commit) that is published with each release. `make verify-release` builds and checks a release this way.

Unsigned release builds of the same commit are byte-identical when built at different checkout paths and SDK locations on the same operating system (checked on macOS and on Linux with NDK 29.0.14206865). Releases up to v0.2.1 were built on macOS and later ones are built on Linux; a macOS build has the same code and differs only in the compiler and linker names (`.comment`) and the build ID that the NDK writes into the native libraries. Release signing adds a signature block, and the signed APK is not compared.

## Reporting a non-security bug

Use the issue templates in `.github/ISSUE_TEMPLATE/`, and keep in mind the app's ground rules from `CONTRIBUTING.md`: no real secret material, no network, no persistence.
