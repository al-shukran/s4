# Contributing to S4

Thanks for your interest. S4 is a personal, security-critical tool: it handles crypto seed material and is built to run on an offline phone. Please read this before opening a PR, and follow the same discipline the app itself does.

## The ground rules

- **No secrets in the repo, ever.** No real seed phrases, shares, passphrases, fingerprints, or keys. Tests must use synthetic or publicly published vectors (like the official trezor SLIP-39 vectors already vendored in `app/src/test/resources/`).
- **No network.** The app must stay fully offline. Never add a permission that touches the network, and never persist secret material to disk or saved state.
- **Respect the threat model.** Anything that stores, copies, or displays secret material must preserve the existing guards: `FLAG_SECURE`, plain `remember` (not `rememberSaveable`) for secrets, `allowBackup="false"`, and the gated clipboard confirmation dialogs.
- **Markdown rule.** In docs, newlines are structural only — one paragraph per line, one bullet per line. Never hard-wrap prose.

## Prerequisites

- JDK 21+ (the Makefile defaults to Android Studio's bundled JBR on macOS).
- Android SDK with platform 37 and NDK `29.0.14206865` (set `ANDROID_HOME` or `local.properties`).
- macOS, or Linux with `clang` and `JAVA_HOME` set to a JDK, for `make unit`: the JVM unit tests run the real native code through a host library built by `tools/host-jni/build-host.sh`.

## Setup and build

```bash
./gradlew :app:assembleDebug
```

## Running the checks

`make help` lists every target. The gate that must be green before a PR merges:

| Command | What it checks |
|---|---|
| `make unit` | 202 JVM unit tests (91 original + 111 PIN: BIP-39, SLIP-39 vectors, fingerprint, codecs, guide, word completion, PinManager/PinLockoutPolicy/PinStore/MonotonicClock/PinGate) against the real native code |
| `make lint` | Android lint, clean |
| `make build` | debug APK assembles (all three ABIs) |
| `make android-test` | 40+ instrumented tests on a device or the `s4_dev` emulator (SplitRestoreFlow + PIN setup/unlock/lockout/Settings) |
| `make screens` / `make screens-dark` | regenerates 12 light + 12 dark screenshots via `ScreenshotCaptureTest` (PIN setup/unlock/settings/pin-manage included, `adb emu screenrecord`) |

`make verify` runs all four in sequence. CI mirrors them: the `checks` job (unit + lint + build) and the `instrumented` job (emulator) must both pass.
## Release build

The release APK is signed with a keystore whose credentials live in `~/.gradle/gradle.properties` (`S4_RELEASE_STORE_FILE`, `S4_RELEASE_STORE_PASSWORD`, `S4_RELEASE_KEY_ALIAS`, `S4_RELEASE_KEY_PASSWORD`) — never in the repo. CI signs published releases from the protected `release` environment (see Versioning). A local signed build uses `make release` (or `./gradlew :app:assembleRelease`), which produces a signed, unminified APK at `app/build/outputs/apk/release/app-release.apk` and prints its SHA-256 for the `airgap/apps.json` entry. Back the keystore up offline: Android apps are permanently bound to their signing key, so losing it makes future updates impossible.

## Versioning

S4 follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html). Both values live in `gradle.properties` (`S4_VERSION_NAME`, `S4_VERSION_CODE`) and are read by `app/build.gradle.kts` — bump them there, never in the build file.

- **`S4_VERSION_NAME`** (what users see) is `MAJOR.MINOR.PATCH`. Before 1.0.0, breaking changes bump the minor (the ecosystem treats `0.x` minors as potentially breaking). After 1.0.0: breaking changes bump the major, new backward-compatible behavior the minor, bug fixes the patch.
- **`S4_VERSION_CODE`** (what Android uses to order updates) is a positive integer that starts at 1 and increases by exactly 1 on every release, whatever the `versionName` delta. Never reuse or skip it — Android refuses to install an APK whose `versionCode` is lower than the installed one, so a reused code silently blocks upgrades.

Every release:

1. Bump `S4_VERSION_CODE` (always) and `S4_VERSION_NAME` (when something user-visible changed) in `gradle.properties`, and write the `CHANGELOG.md` entry for the version (Keep a Changelog format, `Unreleased` section at the top). Merge both to `master`.
2. Tag the merged commit `v<versionName>` and push the tag. The `Release` workflow (`.github/workflows/release.yml`) waits for a reviewer to approve the `release` environment, then builds the APK, signs it with the environment secrets (`S4_KEYSTORE_BASE64`, `S4_STORE_PASSWORD`, `S4_KEY_ALIAS`, `S4_KEY_PASSWORD`), runs `tools/release/verify-release.sh`, checks that the signer matches the previous release, and publishes the GitHub Release with the APK, its provenance record, `SHA256SUMS` and the changelog entry. It refuses a tag that does not match `S4_VERSION_NAME`, lacks a changelog entry, or is not on `master`.
3. Smoke-test the published APK on the target phone.
4. Update the S4 entry in `airgap/apps.json` — the version name, the release-asset URL, and the SHA-256 checksum from `SHA256SUMS` — so provisioning installs the exact artifact. Do the same for the Airgate entry after each Airgate release. CI runs `tools/airgap/check-pins.sh`, which fails while either entry is not the latest published release.

## Build inputs

CI actions are pinned to commit SHAs, the Gradle distribution to its SHA-256, and every dependency artifact to its SHA-256 in `gradle/verification-metadata.xml` (Gradle refuses an artifact whose checksum differs or is missing). After a dependency change, refresh the locks and the checksums, on macOS and on Linux (some artifacts, such as aapt2, differ per OS), and review the diff:

```sh
./gradlew --write-locks --write-verification-metadata sha256 :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebugAndroidTest
```

## Code style

- Kotlin, following the existing conventions: Compose + Material 3, `MonoMeta`/`RobotoMono` for data and fingerprints, `s4TextFieldColors()` for fields, `SectionCard`/`ActionButton`/`ErrorBanner` for structure.
- Keep the JNI boundaries thin: `Slip39.kt` is the facade, `slip39_jni.cpp` does the native work, and typed exceptions carry native error codes.
- Name things as they are named in the domain (split, restore, share, threshold, fingerprint). No unrelated renames in the same PR.

## Testing

- Add or update unit tests for any core logic change; the suite must stay green and ideally grow. PIN changes must extend `PinManagerTest`, `PinStoreTest`, `MonotonicClockTest`, `PinLockoutPolicyTest`, `PinGateTest`, `AuthPinSubmitDecisionTest` (unit) and `PinFlowInstrumentedTest` (device) — the 111-test PIN suite ported from Airgate’s well-tested gap.
- Native changes must pass the official SLIP-39 vectors (`app/src/test/java/com/s4/crypto/Slip39Test.kt`) on both the host library and the device.
- UI changes should extend `SplitRestoreFlowTest`/`ScreenshotCaptureTest` or the instrumented crypto tests, and the error paths (too few shares, corrupted word, mismatched identifiers, wrong passphrase fingerprint, PIN wrong + lockout 5→30s→24h, tamper `PinUnreadable`) must be covered.
- Never disable or relax a test to make CI green. Run `make verify` locally; it boots `s4_dev` if no device is present.

## Submitting a PR

1. Work on a topic branch off `master` with a descriptive name.
2. Keep the change focused; one logical change per PR.
3. Run `make verify` locally (or the CI `checks` + `instrumented` jobs on your branch) and make sure everything passes.
4. Write a concise, imperative commit message that matches the repo style (e.g. `feat: ...`, `fix: ...`, `refactor: ...`).
5. Open the PR against `master` and summarize what changed and why, including how you verified it.
