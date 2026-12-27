# S4 Defensive Audit Playbook

Repeatable checklist for a defensive audit of S4. Every check reads something that already exists: a test result, a guard, a scanner log, a setting, a diff or a line of code. Nothing in this file attacks S4. The revision history is at the end.

## 1. Purpose

S4 is an offline Android app. It splits a BIP-39 seed phrase into SLIP-39 shares, and it restores the phrase from enough of them. The split and the restore run in vendored C code behind a small JNI bridge. S4 has no network permission. It keeps secrets only in memory, with two exceptions: a check value of the PIN, and saved shares for metal stamping, which the owner must ask for and which end after seven days. The folder `airgap/` holds the script that prepares the phone.

The audit answers one question: **which protections against a lost seed, a leaked secret and a wrong app on the phone are shown to be in place at this commit, which are not, and which did nobody check?**

A person or an agent session can run this file. It needs a clone of the repository with all tags, `git`, `awk`, `sed`, `jq`, and `gh` with a login. Some settings can be read only by a repository administrator.

A Test row names a test class, such as `Slip39Test`, or one test of a class, such as `Slip39Test.tooFewShares_fails`. `tests_in <name>` (4.3) finds it and says where it runs. A path that starts with a package folder, such as `data/session/SessionStore.kt`, is under `app/src/main/java/com/s4/`.

## 2. Rules

| Rule | Requirement |
|---|---|
| No attack | No exploit, attack run, proof of concept, crafted attack input or new fuzz run. A fail needs no reproduction: the output of the check is the evidence. |
| Fixed checks | The checks are the rows of section 5. Nobody adds, drops or rewords a check during a run. A missing check goes into the report under Proposed Checks and enters this file through a pull request. |
| Read-only | No commit, push, tag, workflow run or setting change. Builds and tests run in a separate clean worktree. |
| Secrets | Never open, request, print or copy a seed phrase, a share, a passphrase, a PIN, a signing key, a keystore or a CI secret. Secrets are checked by name only. |
| Phones | No phone and no emulator. The audit installs nothing and never runs `airgap/airgap.sh`. |
| Results | Results stay outside the repository. |
| Disclosure | A fail that may be a vulnerability goes through the private report form in the Security tab of this repository. It appears in no issue, pull request, commit message, branch name or test before a release fixes it. |
| Stop | A question that only an attack, a phone, the Android Keystore of a phone or a live service could answer is `not checked`. Record it and go on. |

## 3. Results and Evidence

### 3.1 The Three Results

| Result | When |
|---|---|
| `pass` | The check ran to its end at `COMMIT`, what its row states holds, and the evidence is recorded. |
| `fail` | The check ran to its end at `COMMIT`, and what its row states does not hold. |
| `not checked` | Everything else: the check was not run, stopped with an error or a time limit, lacked a tool or a permission, could not find the place it names, has a result from another commit (4.2), got different answers from two readers, or does not apply. The report gives the reason. |

- No other word is used. `not checked` never counts as a pass, and a report always shows its number next to the passes.
- An area passes only when every check in it passes. One fail makes the area fail. Any other area is `not checked`. A critical path (6.2) follows the same rule.
- A pass shows what the row states and nothing more (section 7).

### 3.2 Evidence by Kind

| Kind | Where the answer comes from | Evidence to record | Passes when |
|---|---|---|---|
| Test | Test classes of this repository, or single tests of a class, as run by CI | The run ID, its commit, and the lines that `tests_in` and `skipped` print (4.3) | Every named class has at least one test, none of the named tests was skipped, and TST-01, TST-02 and, for an emulator class, TST-03 pass |
| Guard | A script, a scanner, a CI job or a search | The command, its exit code, and its last line or full output | It exits 0, or prints what the row states |
| Setting | The GitHub API | The API path, the field, its value and the time | The field has the value the row states |
| Diff | What changed from `BASE` to `COMMIT` | The command, the number of lines, and one verdict per line with the pull request that explains it | Every line is explained |
| Review | A closed question about a named place in the code | One `file:line` per answer | The answer is yes for every place the question covers |

Review answers come from the code, not from its comments. In the areas NAT, SPL, RND, STO, PIN and SES a second reader answers each question without seeing the first answer.

## 4. Running the Audit

### 4.1 Inputs

| Input | Required | Meaning |
|---|---|---|
| `COMMIT` | Yes | Full SHA of the commit under audit, on `origin/master`. Take the head commit of the newest successful run of `ci.yml`: `gh run list --workflow ci.yml --branch master --event push --status success --limit 1 --json headSha,databaseId`. |
| `BASE` | Yes | `COMMIT` of the last audit made with this file. On the first run, the commit of the newest release tag. |
| `RUN_DATE` | Yes | `yyyy-mm-dd`. |
| `REPORT_DIR` | Yes | A directory outside the repository. |
| `AREAS` | No | Area codes from section 5. Default: all. An area left out is reported as `not checked`. |

### 4.2 Evidence Runs

CI has already run the tests and the scanners. The checks read those runs; nobody starts one for the audit.

| Run | Where | What it shows |
|---|---|---|
| R1 | `ci.yml` | Job `Unit tests · lint · build`: the tests of the provisioning script and of the release check, the native tests under AddressSanitizer and UndefinedBehaviorSanitizer, the unit tests with the real native code, lint, the debug build and an unsigned release build. Job `Instrumented tests (emulator)`: the tests on an Android 15 emulator. Job `pr-ok`: both succeeded. |
| R2 | CodeQL, set up in the repository settings | The analysis of the C and C++ code and of the workflows. |
| R3 | `release.yml` | The newest release: the check of the tag, the signed build, the checks of the APK and the publication. |

`run_of <workflow>` prints the newest finished push run that covers `COMMIT`: its ID, commit and result. R1 has a path filter: it does not start for a commit that changes none of its paths, so its last run still counts. `analysed` prints the CodeQL analyses of `COMMIT`: language, time and error. No output means that nothing covers `COMMIT`, and every check that reads it is `not checked`. R3 belongs to the newest tag, not to `COMMIT`.

```bash
push_paths() {  # push_paths <workflow>: the path filter of its push trigger at COMMIT.
  git show "$COMMIT:.github/workflows/$1" | awk '
    /^  [a-z_]+:/ || /^[a-z]/ { push = /^  push:/; list = 0 }
    push && /^    paths:/ { list = 1; next }
    push && /^    [a-z]/ { list = 0 }
    push && list && /^ +- / { sub(/^ +- /, ""); gsub(/["\047]/, ""); print }'
}
run_of() {
  local wf="$1" p id sha result; local -a paths; paths=()
  while IFS= read -r p; do paths+=(":(glob)$p"); done < <(push_paths "$wf")
  [ "${#paths[@]}" -gt 0 ] || paths=(.)
  gh run list --workflow "$wf" --branch master --event push --status completed --limit 40 \
    --json databaseId,headSha,conclusion --jq '.[] | [.databaseId, .headSha, .conclusion] | @tsv' |
    while read -r id sha result; do
      git diff --quiet "$sha" "$COMMIT" -- "${paths[@]}" && { echo "$id $sha $result"; break; }
    done
}
analysed() {
  gh api "repos/:owner/:repo/code-scanning/analyses?ref=refs/heads/master&per_page=100" \
    --jq ".[] | select(.commit_sha == \"$COMMIT\") | [.category, .created_at, .error] | @tsv"
}
steps_of() {  # steps_of <run id>: job, step and result.
  gh run view "$1" --json jobs --jq '.jobs[] | .name as $job | .steps[] | [$job, .name, .conclusion] | @tsv'
}
```

- A skipped or cancelled job or step did not run.
- The log that the checks read: `gh run view <id> --log > "$REPORT_DIR/R1.log"`.
- A log is deleted after some months. A check whose log is gone is `not checked`.

### 4.3 Reading Test Results

The log of R1 names a test only when it failed or was skipped. Three facts together replace the names of the tests that passed: the test task succeeded, and Gradle fails it when one test fails (TST-01, TST-03); no test was left out (TST-02) and the skipped ones are known; the class or the test of the row exists. `tests_in <name>...` shows the third fact. It prints one line for each name: its number of tests at `COMMIT`, and where they run. `skipped` prints each test that R1 skipped. A row that names such a test, or its whole class, is `not checked`.

```bash
tests_in() {  # tests_in <Class or Class.test>...
  local n c t f re
  for n in "$@"; do
    c="${n%%.*}"; t="${n#"$c"}"
    [ -n "$t" ] && re="fun ${t#.}\(" || re='^ *@Test'
    f="$(git ls-tree -r --name-only "$COMMIT" -- app/src/test app/src/androidTest | grep "/$c\.kt$")"
    [ -n "$f" ] || { echo "$n: no such class"; continue; }
    echo "$n $(git show "$COMMIT:$f" | grep -cE "$re") $(case "$f" in (app/src/androidTest/*) echo emulator ;; (*) echo JVM ;; esac)"
  done
}
skipped() { sed -nE 's/^.*[.]([A-Za-z0-9]+) > ([A-Za-z0-9_]+)\[[^]]*\].*SKIPPED.*$/\1.\2/p' "$REPORT_DIR/R1.log" | sort -u; }
```

The native tests are C and C++ programs in `app/src/test/cpp/`. The unit test task builds and runs them first, and it stops when one of them reports an error. Each prints one line at its end, and the rows of NAT and RND name that line.

### 4.4 Named Searches

Rows in section 5 name these searches. `s <name>` prints what a search finds at `COMMIT`. `grown <name>` prints only what `BASE` did not have. Both read Git objects and change nothing. The default scope is the code of the app: no test, no comment line, no import.

```bash
find_at() {  # find_at <commit> <name>
  local re; local -a in
  in=('app/src/main/*.kt')
  case "$2" in
    native)      re='external fun|System\.(load|loadLibrary)\(|JNIEXPORT'; in+=('app/src/main/cpp/*') ;;
    copy)        re='mem(cpy|move|set)\(|str(cpy|cat|ncpy|ncat)\(|v?sn?printf\(|alloca\(|(m|c|re)alloc\(|free\(|SetByteArrayRegion|GetByteArrayRegion|GetStringUTF|GetPrimitiveArrayCritical'; in=('app/src/main/cpp/*') ;;
    wipe)        re='memzero\(|WipeOnExit |\.fill\('; in+=('app/src/main/cpp/*') ;;
    index)       re='\[[a-z_]+(\[|[-+*]| )[^]]*\]'; in=('app/src/main/cpp/bc-slip39/*.c' 'app/src/main/cpp/bc-shamir/*.c' 'app/src/main/cpp/slip39_jni.cpp') ;;
    random)      re='SecureRandom|Random\.|randomUUID|Math\.random|arc4random|[^a-z_]s?rand\(|/dev/u?random'; in+=('app/src/main/cpp/*') ;;
    compare)     re='MessageDigest\.isEqual|contentEquals|memcmp\(|strcmp\('; in+=('app/src/main/cpp/*') ;;
    crypto)      re='(Cipher|Mac|SecretKeyFactory|KeyGenerator|MessageDigest)\.getInstance|KeyGenParameterSpec' ;;
    pin)         re='verifyPin\(|submitPinAttempt\(|decideAuthPinSubmit\(|decide[A-Z][A-Za-z]*\(|resolvePinGate\(|PinVerifyDialog\(' ;;
    session)     re='(sessionRepository|SessionRepository|store|sessions?)\.(save|load|open|delete|wipeAll|eraseDue|sweepExpired|codes|list)[A-Za-z]*\(' ;;
    wall)        re='currentTimeMillis\(' ;;
    files)       re='getSharedPreferences\(|prefs\.edit|openFile(Out|In)put|(^|[^a-zA-Z.])File\(|filesDir|cacheDir' ;;
    log)         re='Log\.[vdiwe]\(|println\(|printStackTrace|[^sn]printf\(|__android_log'; in+=('app/src/main/cpp/*') ;;
    windows)     re='FLAG_SECURE|SecureFlagPolicy|[^a-zA-Z](Dialog|AlertDialog|Popup|ModalBottomSheet)\(|: (ComponentActivity|Activity)\(' ;;
    saved)       re='rememberSaveable|SavedStateHandle|onSaveInstanceState|Parcelize' ;;
    tree)        re='semantics|contentDescription|[aA]ccessibilityDataSensitive|[iI]mportantFor' ;;
    receivers)   re='onReceive\(|registerReceiver\(' ;;
    pending)     re='PendingIntent\.get|FLAG_(IM)?MUTABLE' ;;
    network)     re='java\.net|javax\.net|Socket\(|WebView|DownloadManager|okhttp|io\.ktor|permission\.INTERNET|sys/socket'; in+=(app/build.gradle.kts app/src/main/AndroidManifest.xml 'app/src/main/cpp/*') ;;
    spawn)       re='Runtime\.getRuntime|ProcessBuilder|providers\.exec|commandLine\('; in+=('*.gradle.kts') ;;
    device)      re='adb (shell|install|-s)|run_defensive|curl |eval '; in=(airgap/airgap.sh) ;;
    debug-only)  re='BuildConfig\.DEBUG|FLAG_DEBUGGABLE|[iI]sDebuggable' ;;
    suppress)    re='@(file:)?Suppress(Lint)?\(|tools:ignore|lint-baseline|disable *[+=(]|#pragma|NOLINT|no_sanitize|-Wno-'; in+=('app/src/main/*.xml' 'app/src/main/cpp/*' app/build.gradle.kts tools/host-jni) ;;
    skip)        re='@(Ignore|Disabled|SdkSuppress|RequiresDevice|FlakyTest)|[aA]ssum(e|ption)[A-Z.(]|excludeTest|ignoreFailures|notClass'; in=('app/src/test/*' 'app/src/androidTest/*' '*.gradle.kts' .github/workflows tools) ;;
    workflows)   re='pull_request_target|issue_comment|workflow_run|workflow_call|permissions:|secrets[.:]|environment:|upload-artifact|gh release'; in=(.github/workflows) ;;
    event-text)  re='\$\{\{[^}]*(github\.event\.|github\.head_ref|inputs\.)'; in=(.github/workflows) ;;
    unpinned)    re='uses: +[^ .][^ @]*@[0-9a-f]{0,39}([^0-9a-f]|$)'; in=(.github/workflows) ;;
    *) echo "no search named $2" >&2; return 2 ;;
  esac
  git grep -nE "$re" "$1" -- "${in[@]}" | sed "s/^$1://" | awk '!/^[^:]*\.(kts?|xml|c|h|cpp):[0-9]+: *(\/\/|\/?\*|import |<!--)/'
}
s() { find_at "$COMMIT" "$1"; }
grown() { comm -13 <(find_at "$BASE" "$1" | sed -E 's/:[0-9]+:/:/' | sort -u) <(s "$1" | sed -E 's/:[0-9]+:/:/' | sort -u); }
```

## 5. Checks

Each row is one check. The third column states what must hold; for a Review row it is a question, and yes passes. A Test row names the classes or the tests for `tests_in`.

### 5.1 INV: The Commit and What Changed

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| INV-01 | Guard | `COMMIT` is on `master`, and the worktree is clean. | `git merge-base --is-ancestor "$COMMIT" origin/master` exits 0; `git status --porcelain` prints nothing |
| INV-02 | Guard | This file fits `COMMIT`: every path, test, search and check ID exists. | The commands of section 9 print nothing |
| INV-03 | Diff | Every change since `BASE` came through a merged pull request. | `git log --first-parent --no-merges --format='%h %s' "$BASE..$COMMIT"` prints nothing |
| INV-04 | Guard | CI and CodeQL covered `COMMIT` and succeeded. | `run_of ci.yml` prints a line that ends in `success`; `analysed` prints a line for `/language:c-cpp` and one for `/language:actions`, both without an error |
| INV-05 | Diff | Every new line that a named search finds since `BASE` is explained. | `grown <name>` for each search in 4.4 |
| INV-06 | Diff | No suppression, pinned checksum or pinned signer changed without a reason in its pull request. | `grown suppress`; `git diff --stat "$BASE" "$COMMIT" -- gradle/verification-metadata.xml app/gradle.lockfile settings-gradle.lockfile tools/release/signing-cert.sha256` |
| INV-07 | Diff | No guard, workflow step or test gate was removed or weakened since `BASE`. | `git diff "$BASE" "$COMMIT" -- .github tools Makefile gradle.properties build.gradle.kts settings.gradle.kts app/build.gradle.kts gradle/wrapper/gradle-wrapper.properties` |

### 5.2 GOV: Repository and Release Settings

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| GOV-01 | Setting | Workflow tokens are read-only by default, and Actions cannot approve a pull request. | `gh api repos/:owner/:repo/actions/permissions/workflow`: `default_workflow_permissions` is `read`, `can_approve_pull_request_reviews` is `false` |
| GOV-02 | Setting | `master` takes no change without a pull request and a green `pr-ok`, no force push and no deletion. | `gh api repos/:owner/:repo/rules/branches/master`: the types `pull_request`, `required_status_checks` (it names `pr-ok`), `non_fast_forward` and `deletion` |
| GOV-03 | Setting | Nobody passes the rules of GOV-02 without a record. | `gh api repos/:owner/:repo/rulesets/<id>` for each ruleset of GOV-02: `enforcement` is `active`, and every entry of `bypass_actors` has a written reason |
| GOV-04 | Setting | A release tag cannot be moved or deleted. | `gh api repos/:owner/:repo/rulesets`, then the active tag ruleset by its ID: it covers `v*` with the rules `update`, `deletion` and `non_fast_forward` |
| GOV-05 | Setting | The `release` environment waits for a reviewer and takes only release tags. | `gh api repos/:owner/:repo/environments/release`: a rule of type `required_reviewers`; its `deployment-branch-policies` name only the tag pattern `v*` |
| GOV-06 | Setting | The signing key exists only in the `release` environment. | `gh secret list` names no signing key. Names only |
| GOV-07 | Setting | A published release cannot be changed. | `gh api repos/:owner/:repo/immutable-releases`: `enabled` is `true` |
| GOV-08 | Setting | Secret scanning and push protection are on. | `gh api repos/:owner/:repo`: `security_and_analysis.secret_scanning` and `secret_scanning_push_protection` are `enabled` |
| GOV-09 | Setting | A vulnerability can be reported in private, and `SECURITY.md` says how. | `gh api repos/:owner/:repo/private-vulnerability-reporting`: `enabled` is `true`; `SECURITY.md` |
| GOV-10 | Setting | Every open code scanning, secret scanning and Dependabot alert has a recorded decision. | The three alert lists. Counts and content go into the private report only |
| GOV-11 | Review | Does the code owners file in `.github/` cover every path? | The code owners file in `.github/` |

### 5.3 SCN: Guards and Scanners

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SCN-01 | Guard | Android lint finds no error. | R1 step `Lint` succeeded |
| SCN-02 | Review | Does every line of search `suppress` name one place, and does its reason still hold? | Search `suppress` |
| SCN-03 | Guard | CodeQL analysed the C and C++ code and the workflows of `COMMIT`. | `analysed`: one line for each of the two languages, without an error |
| SCN-04 | Setting | Every dismissed code scanning alert has a written reason that still holds. | `gh api --paginate 'repos/:owner/:repo/code-scanning/alerts?state=dismissed'`: `dismissed_reason` and `dismissed_comment` of each alert |
| SCN-05 | Setting | GitHub knows the libraries of the build, so that it reports a known vulnerability in one. | `gh api repos/:owner/:repo/dependency-graph/sbom --jq '[.sbom.packages[].externalRefs[]?.referenceLocator] \| map(select(startswith("pkg:maven"))) \| length'` is not zero |

### 5.4 SUP: Supply Chain and Build Inputs

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SUP-01 | Test | Every library and plugin file has a checksum, and Gradle refuses one that differs. | `BuildInputsTest.dependenciesAreVerified` |
| SUP-02 | Review | Are the only files without a checksum source and documentation archives, which no build uses? | `git grep -n '<trust ' "$COMMIT" -- gradle/verification-metadata.xml` |
| SUP-03 | Diff | Every added or changed library since `BASE` belongs to a version change that its pull request explains. | `git diff "$BASE" "$COMMIT" -- app/gradle.lockfile settings-gradle.lockfile gradle/libs.versions.toml gradle/verification-metadata.xml` |
| SUP-04 | Review | Do libraries come only from the Google repository and Maven Central, plugins also from the Gradle plugin portal, and can no module add a source? | `settings.gradle.kts` |
| SUP-05 | Test | The download of Gradle has a checksum, and the wrapper is the published one. | `BuildInputsTest.gradleDistributionIsChecksumPinned`; R1 log: `Gradle Wrapper jars are valid` |
| SUP-06 | Guard | Every action is pinned by commit. | Search `unpinned` prints nothing |
| SUP-07 | Test | No checkout keeps its token for later steps. | `BuildInputsTest.checkoutsDoNotPersistCredentials`, `BuildInputsTest.workflowActionsArePinnedToCommitShas` |
| SUP-08 | Guard | No event text runs as a script. | Search `event-text` prints nothing; `analysed` prints a line for `/language:actions` |
| SUP-09 | Review | Does no job with a write token or a secret run code of a pull request? | Search `workflows` |
| SUP-10 | Review | Do CI and the release name the same fixed version of the NDK, the build tools and the platform, and does the build ask for that NDK? | `.github/workflows/ci.yml`, `.github/workflows/release.yml`, `app/build.gradle.kts` |
| SUP-11 | Review | Does the build start only `git` and the two scripts in `tools/host-jni/`, with a list of arguments? | Search `spawn` |

### 5.5 REL: Release Builds and Publication

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| REL-01 | Review | Does a release start only from a tag on `master` that matches the version and has a changelog entry? | `.github/workflows/release.yml`: step `Check the tag against the version, the changelog and master` |
| REL-02 | Guard | CI succeeded on the commit of the newest release tag. | `gh run list --workflow ci.yml --commit "$(git rev-list -n 1 <tag>)" --json event,conclusion`: the `push` run is `success` |
| REL-03 | Review | Are the signing secrets read only by the job that names `environment: release`, and is the keystore removed before the first step that publishes? | `.github/workflows/release.yml` |
| REL-04 | Guard | The signed build takes nothing from a shared cache. | `grep -n 'cache-disabled: true' .github/workflows/release.yml` prints one line |
| REL-05 | Test | The release check refuses an APK with another permission, no valid signature, another signer, several signers, or no source commit or another one. The release runs it. | `BuildInputsTest` |
| REL-06 | Guard | The release check also refuses a checkout that is not the source of the APK. | R1 step `Release check tests` succeeded; `tools/release/verify-release-test.sh` exits 0 |
| REL-07 | Guard | The newest release has its published checksums. It and the release before it have the signer in `tools/release/signing-cert.sha256`. | The commands below this table: for the newest tag each checksum line ends in `OK`, and both digests equal the last line |
| REL-08 | Guard | The release run of the newest tag passed every step. | `gh run list --workflow release.yml --limit 1 --json databaseId,headBranch`, then `steps_of <id>`: step `Check the tag against the version, the changelog and master`, step `Build the signed release APK`, step `Remove the keystore`, step `Verify the APK and write the provenance record`, step `Check the signer against the previous release` and step `Publish the release` succeeded |
| REL-09 | Guard | The newest release was built from the commit of its tag. | `gh release view <tag> --json body --jq .body \| sed -n 's/^ *source-commit: //p'` and `git rev-list -n 1 <tag>` print the same commit |

```bash
for tag in $(gh release list --exclude-drafts --limit 2 --json tagName --jq '.[].tagName'); do
  D="$(mktemp -d)"; gh release download "$tag" --dir "$D"; echo "$tag"
  [ ! -e "$D/SHA256SUMS" ] || (cd "$D" && shasum -a 256 -c SHA256SUMS)
  "$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs "$D"/*.apk | grep 'certificate SHA-256 digest'
done
cat tools/release/signing-cert.sha256
```

### 5.6 NAT: Native Code

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| NAT-01 | Guard | Under AddressSanitizer and UndefinedBehaviorSanitizer, the native code refuses share counts, exponents and words beyond its limits, checks every share of a set, and leaves no key on the stack. | R1 step `Unit tests (real native code via host library)` succeeded; its log has the line `native bounds tests passed` |
| NAT-02 | Guard | Under the same sanitizers, random and broken text, words and share sets cause no memory error in the parsers and in the restore. | The same step; its log has a line that starts with `slip39 fuzz tests passed` |
| NAT-03 | Test | The native code wipes its secret buffers, prints nothing, and has no second bridge. | `NativeSourceGuardsTest` |
| NAT-04 | Review | Does the target of every line of search `copy` hold the length that the line writes? One `file:line` for each. | Search `copy` |
| NAT-05 | Review | Does every index of search `index` stay inside its array for every share that a person can type? | Search `index` |
| NAT-06 | Review | Does every function of search `native` check each argument for null, length and range before it uses it, and does it stop when a JNI call failed? | Search `native`; `app/src/main/cpp/slip39_jni.cpp` |
| NAT-07 | Review | Is every buffer with a secret, a share or a passphrase wiped on each way out of its function? | Search `wipe` |
| NAT-08 | Guard | The vendored files are the pinned upstream files, except for the changes that `app/src/main/cpp/bc-slip39/PIN.txt` lists. | `upstream bc-slip39`, `upstream bc-shamir` and `upstream bc-crypto-base`, the function below this table: every file with a number other than 0 is named in `PIN.txt` |
| NAT-09 | Diff | Every change since `BASE` to the native code has a native test, and `PIN.txt` names it. | `git diff "$BASE" "$COMMIT" -- app/src/main/cpp` |

```bash
upstream() {  # upstream <folder>: for each vendored file, the number of lines that differ from its pinned commit.
  local c f; c="$(sed -n "s/^  $1  *\([0-9a-f]\{40\}\).*/\1/p" app/src/main/cpp/bc-slip39/PIN.txt)"
  git ls-tree --name-only "$COMMIT" "app/src/main/cpp/$1/" | grep -E '\.[ch]$' | while IFS= read -r f; do
    echo "$1/$(basename "$f") $(diff <(gh api -H 'Accept: application/vnd.github.raw' "repos/BlockchainCommons/$1/contents/src/$(basename "$f")?ref=$c" | awk 1) <(git show "$COMMIT:$f" | awk 1) | grep -c '^[<>]')"
  done
}
```

### 5.7 SPL: Split and Restore

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SPL-01 | Test | The official SLIP-39 vectors give the exact secret, and the invalid ones an error. | `Slip39Test.officialTrezorVectors_combineToExactSecret`, `Slip39Test.officialTrezorVectors_invalidCasesError`, `Slip39InstrumentedTest` |
| SPL-02 | Test | Any set of shares that reaches the threshold gives back the exact seed phrase, for every phrase length. | `Slip39Test`, `Slip39CombineFuzzTest`, `Slip39InstrumentedTest`, `SplitRestoreFlowTest` |
| SPL-03 | Test | Too few shares, a wrong word, two swapped words, a cut or repeated share, or a share of another set give an error with its reason, and no secret. | `Slip39Test`, `Slip39CombineFuzzTest`, `SplitRestoreFlowTest` |
| SPL-04 | Guard | A damaged share is found even when enough good ones are there. | NAT-01 passes; `git grep -n combine_checks_every_share "$COMMIT" -- app/src/test/cpp` prints the test and its call |
| SPL-05 | Test | BIP-39 words, checksum, seed and passphrase follow the official vectors, and a wrong phrase is refused. | `Bip39Test` |
| SPL-06 | Test | The fingerprint is the same at the split and at the restore, and another one for a wrong word or passphrase. | `Bip39Test`, `Slip39Test.fingerprint_stableAcrossSplitAndRestore`, `SplitRestoreFlowTest.passphraseFlow_splitWithPassphrase_restoreFingerprintMatches`, `SplitRestoreFlowTest.passphraseFlow_wrongPassphrase_showsDifferentFingerprint` |
| SPL-07 | Test | The language of the phone changes no word, no share and no seed. | `LocaleIndependenceTest` |
| SPL-08 | Test | Typed, pasted and corrected words reach the split and the restore complete and in order. | `SeedEntryTest`, `WordsTest`, `WordCompletionTest`, `RestoreSharesTest`, `RestoreSharesPropertyTest`, `Slip39WordlistTest` |
| SPL-09 | Test | An error about typed text does not repeat the text. | `ShareCodecTest.errorsDoNotRepeatTheInput`, `ShareCodecPropertyTest`, `SecretSemanticsTest.typedWordsAndErrorsDoNotRepeatTheSecret` |
| SPL-10 | Test | The screen shows every word of each share, and a tap or a lock changes no share. | `SourceGuardsTest.secretWordsAreNeverClippedToOneLine`, `ShareWordsTest`, `SplitRestoreFlowTest.resultsPage_survivesAccidentalTap_sharesUnchanged`, `StampFlowInstrumentedTest.relockOnSplitResults_unlockReturnsToTheResults` |
| SPL-11 | Review | Do the shares on the screen, in a saved session and in the guide come from the same split, together with its threshold, share count and fingerprint? | `ui/SplitViewModel.kt`, `ui/SplitResultScreen.kt`, `ui/RecoveryGuideScreen.kt` |
| SPL-12 | Diff | Every change since `BASE` to the split, the restore or the word lists has a test for a right and a wrong input. | `git diff "$BASE" "$COMMIT" -- app/src/main/java/com/s4/crypto app/src/main/java/com/s4/bip39 app/src/main/java/com/s4/model` |

### 5.8 RND: Randomness

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| RND-01 | Test | When the random source of Android fails, the split ends with an error and gives no share. | `Slip39Test.split_failsWithNoSharesWhenSecureRandomFails` |
| RND-02 | Guard | The native bridge gives no share when the random source fails and reports no error of its own. | R1 step `Unit tests (real native code via host library)` succeeded; its log has the line `native random-failure test passed` |
| RND-03 | Review | Does every line of search `random` use `SecureRandom`, without a seed of its own and without a second source? | Search `random` |
| RND-04 | Review | Does every random value of the vendored code come from the callback, and is `secure_random_fill` the only callback? | `git grep -n random_generator "$COMMIT" -- 'app/src/main/cpp/*.c'`; `app/src/main/cpp/slip39_jni.cpp` |
| RND-05 | Test | Each PIN gets its own salt, and session codes do not repeat. | `PinManagerTest`, `SessionCodeGeneratorTest` |

### 5.9 REC: Recovery Guide

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| REC-01 | Test | For every phrase length, the steps of the guide restore the seed without S4, and the guide holds no seed. | `RecoveryGuideTest.render_everySeedLength_holdsNoSeedAndItsStepsRestoreIt`, `RecoveryGuideTest.renderGeneric_coversEveryWordCountTheAppSplits` |
| REC-02 | Test | The guide states the real threshold, share count and fingerprint of the split. | `RecoveryGuideTest.render_fillsTNShareCountAndFingerprint`, `SplitRestoreFlowTest.recoveryGuide_fromResultsPage_showsRealTN_andFingerprint` |
| REC-03 | Test | The guide says when a passphrase is needed, where it is kept, and that a wrong one gives no error. | `RecoveryGuideTest.render_passphraseVariant_mentionsSeparateSecretAndLocation`, `RecoveryGuideTest.step1_saysToLeaveTheSlip39PassphraseEmpty`, `RecoveryGuideTest.slip39PassphraseField_returnsOtherBytesWithNoError`, `SplitRestoreFlowTest.recoveryGuide_withPassphrase_mentionsSeparateSecretAndLocation` |
| REC-04 | Test | The guide starts with working offline. Its commands name fixed versions and keep the secret off the command line. | `RecoveryGuideTest.everyGuide_saysToWorkOfflineBeforeTheSteps`, `RecoveryGuideTest.everyCommand_isPinnedAndKeepsSecretsOffTheCommandLine` |
| REC-05 | Test | The fingerprint of S4 is the one that the command of the guide prints. | `RecoveryGuideTest.bip39Fingerprint_equalsWhatTheStep4CommandPrints`, `RecoveryGuideTest.step4_printsS4sFingerprintWithTheNamedTool` |
| REC-06 | Test | `about.md` holds the same guide, word for word. | `RecoveryGuideTest.aboutMd_reproducesTheGenericGuideVerbatim` |
| REC-07 | Review | Do the guide and the manual name every way to lose access: too few shares, a wrong word, a lost passphrase, a forgotten PIN and an erased phone? One line for each. | `guide/RecoveryGuide.kt`, `about.md`, `user-guide.md` |

### 5.10 STO: Stored Values, Keys and Clock

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| STO-01 | Test | The PIN record, the lockout, the clock and the saved sessions are stored encrypted. A changed or damaged one is found and not used. | `PinStoreTest`, `SessionStoreTest`, `MonotonicClockTest`, `KeyMigrationTest`, `PinStoreInstrumentedTest` |
| STO-02 | Test | Without a working Keystore nothing is stored in plain text, and nothing that is stored is lost. | `PinStoreTest`, `SessionStoreTest`, `PinThrottleFreshnessTest`, `KeyMigrationTest` |
| STO-03 | Test | S4 asks the Keystore to bind each new key to an unlocked phone. | `SourceGuardsTest.everyGeneratedKeyIsBoundToAnUnlockedPhone`, `KeystoreBindingInstrumentedTest.newKeySpecsNeedAnUnlockedPhone` |
| STO-04 | Test | The Keystore reports that binding for a key that it made. | `KeystoreBindingInstrumentedTest.newKeysWorkOnlyOnAnUnlockedPhone` |
| STO-05 | Test | Saved sessions have their own keys. | `SourceGuardsTest.sessionsUseTheirOwnKeyPair` |
| STO-06 | Test | Values under the keys of an older version move to the new keys, and the old keys are deleted only after that. | `KeyMigrationTest`, `KeystoreBindingInstrumentedTest.dataUnderTheOldKeysMovesToTheNewOnes_andTheOldKeysAreDeleted` |
| STO-07 | Test | The clock of the lockout and of the saved sessions never goes back, goes on after a restart, and shows a changed record. | `MonotonicClockTest` |
| STO-08 | Review | Does every line of search `crypto` use a library call with AES-GCM, HMAC-SHA-256, SHA-256 or PBKDF2, with keys that stay in the Android Keystore? | Search `crypto`; `data/crypto/KeystoreManager.kt`, `data/crypto/ThrottleKeys.kt`, `data/crypto/PinManager.kt` |
| STO-09 | Review | Does every line of search `files` open one of the two stores of S4, write a value that `data/repository/ProtectedPrefsStore.kt` encrypted, or write only a time that belongs to a saved session? | Search `files` |
| STO-10 | Review | Does every line of search `wall` only date a session or decide its end, and never a lockout? | Search `wall` |
| STO-11 | Diff | Every stored value added since `BASE` is encrypted and has a test for a changed and for a missing record. | `git diff "$BASE" "$COMMIT" -- app/src/main/java/com/s4/data` |

### 5.11 PIN: PIN and Lockout

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| PIN-01 | Test | The PIN is kept only as a PBKDF2 hash with its own random salt. | `PinManagerTest`, `PinStoreTest`, `PinManagerInstrumentedTest`, `PinStoreInstrumentedTest` |
| PIN-02 | Test | A try is counted before it is checked, and no PIN is checked while the count cannot be stored or a lockout runs. | `AuthPinSubmitDecisionTest`, `PinStoreTest` |
| PIN-03 | Test | The lockout grows with each wrong try up to 24 hours, survives a restart, and cannot overflow. | `PinLockoutPolicyTest`, `PinStoreTest`, `PinThrottleFreshnessTest` |
| PIN-04 | Test | A deleted, changed or older lockout record gives the longest lockout, not a new start. | `PinThrottleFreshnessTest`, `PinThrottleInstrumentedTest`, `PinStoreTest` |
| PIN-05 | Test | A PIN record that is damaged or cannot be read opens nothing and counts no try. | `PinGateTest`, `AuthPinSubmitDecisionTest`, `PinStoreTest` |
| PIN-06 | Test | A new PIN over a missing or damaged one first erases the saved sessions, and the lockout stays. | `PinChangeModeTest`, `AuthPinSubmitDecisionTest`, `StampFlowInstrumentedTest` |
| PIN-07 | Test | The app locks when it leaves the screen, and a PIN that is set while the app is in the background opens nothing. | `StampFlowInstrumentedTest.relockOnSplitResults_unlockReturnsToTheResults`, `StampFlowInstrumentedTest.aPinSetFinishingAfterBackgroundingDoesNotUnlock`, `PinFlowInstrumentedTest` |
| PIN-08 | Review | Does every line of search `pin` that checks a typed PIN go through `submitPinAttempt`, which counts the try first? A check of a new hash before it is saved is no such line. | Search `pin`; `ui/pin/PinGate.kt` |
| PIN-09 | Test | Hashes and check values are compared in constant time. | `SourceGuardsTest.secretComparisonsUseMessageDigestIsEqual` |
| PIN-10 | Review | Does no other line of search `compare` decide about a PIN, a check value or a secret? | Search `compare` |
| PIN-11 | Test | Every PIN field uses the same filter, and its content stays out of the accessibility tree. | `SourceGuardsTest.pinFieldsShareOneInputFilter`, `SecretSemanticsTest.passphraseLocationAndPinStayOutOfTheTree` |
| PIN-12 | Review | Is every PIN field masked, with the keyboard type for number passwords? | `git grep -nE 'PasswordVisualTransformation\(\|KeyboardType.NumberPassword\|ClearAirField\(' "$COMMIT" -- app/src/main/java/com/s4/ui/pin` |
| PIN-13 | Diff | Every change since `BASE` to the PIN, its record or the lockout has a test for the right PIN, a wrong one and a damaged record. | `git diff "$BASE" "$COMMIT" -- app/src/main/java/com/s4/ui/pin app/src/main/java/com/s4/data/crypto/PinManager.kt app/src/main/java/com/s4/data/repository/PinStore.kt app/src/main/java/com/s4/data/repository/PinLockoutPolicy.kt` |

### 5.12 SES: Saved Sessions

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SES-01 | Test | Shares are stored only when the owner asks for it with the PIN, and shown again only after the PIN. | `StampFlowInstrumentedTest`, `SavedSessionOpenTest` |
| SES-02 | Test | A session older than seven days cannot be read and is erased, also after the clock was set back or changed. | `SessionStoreTest` |
| SES-03 | Test | A session that is due is erased while the app is closed or the phone is locked. A failed erase is tried again. | `SessionScrubTest`, `SessionStoreTest`, `SourceGuardsTest.theBootReceiverAlsoRunsOnClockChanges`, `SourceGuardsTest.appWiringResetsSessionKeysAndSweepsAtUnlock` |
| SES-04 | Test | A save is whole or leaves nothing. | `SessionStoreTest` |
| SES-05 | Test | A stored session holds no entropy of the seed. A damaged one gives no shares. | `SessionCodecTest` |
| SES-06 | Test | After a reset of the PIN, a copy of an older session cannot be read. | `SessionStoreTest`, `KeystoreBindingInstrumentedTest.aSessionPutBackAfterAPinResetCannotBeRead` |
| SES-07 | Test | "Done stamping" and "Erase" remove the session from the phone. | `StampFlowInstrumentedTest.doneStamping_wipesSessionFromDisk`, `StampFlowInstrumentedTest.settings_erase_removesSession` |
| SES-08 | Review | Does a stored session hold only the shares, their counts, the fingerprint, the time and the place where the passphrase is kept, and never the passphrase? | `model/StampingSession.kt`, `data/session/SessionCodec.kt` |
| SES-09 | Review | Does every line of search `session` that loads or saves shares run only after a right PIN? One `file:line` for each. | Search `session`; `ui/SettingsScreen.kt`, `ui/SplitScreen.kt`, `ui/SplitResultScreen.kt` |

### 5.13 AND: Android Platform

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| AND-01 | Test | No stored value goes into a backup or to a new phone. | `BackupRulesTest` |
| AND-02 | Guard | Backups are off, and the rules of AND-01 are in use. | `git grep -nE 'allowBackup="false"\|@xml/data_extraction_rules\|@xml/backup_rules' "$COMMIT" -- app/src/main/AndroidManifest.xml` prints three lines |
| AND-03 | Guard | The app has no code and no permission for a connection. | Search `network` prints nothing |
| AND-04 | Test | The app asks only for the permissions that the release check allows. | `BuildInputsTest.manifestsRequestOnlyThePermissionsTheReleaseCheckAllows` |
| AND-05 | Review | Are `MainActivity` and `SessionBootReceiver` the only exported parts, and does neither act on data that another app sends? | `app/src/main/AndroidManifest.xml`; `MainActivity.kt`, `data/session/SessionBootReceiver.kt` |
| AND-06 | Review | Can every receiver of search `receivers` only erase sessions that are due and set the next alarm? | Search `receivers`; `data/session/SessionScrub.kt` |
| AND-07 | Review | Is every `PendingIntent` of search `pending` immutable, for a named part of this app? | Search `pending` |
| AND-08 | Guard | The app writes no log. | Search `log` prints nothing |
| AND-09 | Test | The app ships its native library for the 32-bit ARM phones that it can be installed on, too. | `BuildMatrixTest` |
| AND-10 | Diff | Every change since `BASE` to the manifest or the backup rules was meant. | `git diff "$BASE" "$COMMIT" -- app/src/main/AndroidManifest.xml app/src/main/res/xml` |

### 5.14 SCR: Screens, Keyboard and Clipboard

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SCR-01 | Review | Does the only activity of search `windows` set `FLAG_SECURE` before it shows anything, and does no line of that search turn it off for a dialog? | Search `windows`; `MainActivity.kt` |
| SCR-02 | Test | The main window and every dialog are closed to autofill and, on Android 14 and later, to accessibility services that are not made for people who need them. | `SourceGuardsTest.everySeparateWindowIsShielded`, `ClearAirDialogWindowTest`, `StampFlowInstrumentedTest.window_excludesAutofill_andHidesContentFromNonToolAccessibilityServices` |
| SCR-03 | Test | A seed phrase, a share, a passphrase or a PIN is not in the accessibility tree before a touch reveals it, and no accessibility click reveals or copies it. | `SecretSemanticsTest` |
| SCR-04 | Test | The keyboard is told not to learn or suggest secret words. | `SourceGuardsTest.secretTextFieldsUseSecretKeyboardOptions`, `StampFlowInstrumentedTest.secretFields_askTheKeyboardNotToLearnOrSuggest` |
| SCR-05 | Test | A copied secret is marked as sensitive and leaves the clipboard after one minute. Only one place in the code writes to the clipboard. | `SecretClipboardTest`, `SourceGuardsTest.onlySecretClipboardWritesTheClipboard`, `SourceGuardsTest.clipboardDeadlineCountsSleep`, `StampFlowInstrumentedTest.copiedSecrets_areMarkedSensitive_andCleared` |
| SCR-06 | Review | Does the copy of the whole set of shares ask for a confirmation that names the risk? | `ui/SplitResultScreen.kt`, `app/src/main/res/values/strings.xml` |
| SCR-07 | Test | The split leaves the app state when the owner leaves its screens. | `SplitViewModelClearTest`, `StampFlowInstrumentedTest.backFromSplitResults_dropsTheSplit`, `StampFlowInstrumentedTest.doneOnSplitResults_dropsTheSplit`, `StampFlowInstrumentedTest.backFromRecoveryGuide_dropsTheSplit` |
| SCR-08 | Review | Does every line of search `saved` keep only a choice or a number, never a typed secret? | Search `saved` |
| SCR-09 | Review | Does every line of search `tree` give a fixed text and no secret? | Search `tree` |

### 5.15 PRO: Phone Provisioning

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| PRO-01 | Guard | The script refuses a wrong entry before it touches the phone, installs only the listed files, makes only the listed Dhizuku the Device Owner, and ends with an error when a step failed. | R1 step `Airgap provisioning tests and release pins` succeeded; `tools/airgap/airgap-test.sh` exits 0 with the last line `airgap-test: all passed` |
| PRO-02 | Guard | The pin check still finds a wrong address, checksum or version. | The same step; `tools/airgap/check-pins-test.sh` exits 0 with the last line `check-pins-test: all passed` |
| PRO-03 | Guard | S4 and Airgate are listed with the address and the checksum of their newest release. | `CI=true tools/airgap/check-pins.sh` exits 0 |
| PRO-04 | Guard | Every app in the list has an HTTPS address on GitHub and a SHA-256 checksum. | `jq 'all(.[]; (.url \| startswith("https://github.com/")) and (.checksum \| test("^sha256:[0-9a-f]{64}$")))' airgap/apps.json` prints `true` |
| PRO-05 | Review | Does the script compare the checksum of a downloaded file before it installs it, and leave out a file that differs? | `airgap/airgap.sh`, part "DOWNLOAD & CHECKSUM VERIFICATION" |
| PRO-06 | Review | Is every value in a line of search `device` fixed in the script, or checked against a pattern before it reaches the shell of the phone? | Search `device` |
| PRO-07 | Review | Do the documents name what the script does and what stays to be done by hand? | `airgap/README.md`, `README.md`; `airgap/airgap.sh` |
| PRO-08 | Diff | Every app, checksum and package name changed since `BASE` was meant, and its pull request names the source. | `git diff "$BASE" "$COMMIT" -- airgap` |

### 5.16 TST: Health of the Evidence

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| TST-01 | Guard | The native tests and the unit tests ran for `COMMIT` and passed. | R1 step `Unit tests (real native code via host library)` succeeded; `grep -oE '> Task :app:(hostNativeTest\|testDebugUnitTest)( .*)?$' "$REPORT_DIR/R1.log" \| sort -u` prints two lines that end in the task name |
| TST-02 | Guard | No test is switched off. | Search `skip` prints only conditions on the Android version, in `app/src/androidTest` |
| TST-03 | Guard | Every emulator test ran, and none failed. | R1 step `Instrumented tests` succeeded; in its log the number in `Starting <n> tests` equals `git grep -hE '^ *@Test' "$COMMIT" -- 'app/src/androidTest/*.kt' \| wc -l`, the last count says `(0 failed)`, and `skipped` prints as many tests as that count says |
| TST-04 | Guard | The tests run the code that ships: no build type has code or a switch of its own. | Search `debug-only` prints nothing; `git ls-files app/src/debug app/src/release` prints nothing; `isMinifyEnabled` is `false` in `app/build.gradle.kts` |
| TST-05 | Guard | The unit tests load the same C files that the app ships. | `diff <(c_files app/src/main/cpp/CMakeLists.txt) <(c_files tools/host-jni/build-host.sh)`, with the function below this table, prints nothing |
| TST-06 | Diff | Every test file deleted since `BASE` was replaced, or its subject is gone. | `git diff --diff-filter=D --name-only "$BASE" "$COMMIT" -- app/src/test app/src/androidTest 'tools/*-test.sh'` |
| TST-07 | Review | Does every entry under a `Security` heading of the changelog have a test at `COMMIT`? One test for each entry since `BASE`. | `CHANGELOG.md` |

```bash
c_files() {  # c_files <file>: the C files that a build file names.
  git show "$COMMIT:$1" | grep -oE '[a-z0-9_-]+\.c([^a-z]|$)' | grep -oE '^[a-z0-9_-]+\.c' | sort -u
}
```

### 5.17 DOC: Claims

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| DOC-01 | Review | Does every security claim in the public documents have a passing check here? One row for each claim. A claim with no check is a fail. | `README.md`, `SECURITY.md`, `about.md`, `user-guide.md`, `airgap/README.md` |
| DOC-02 | Test | The documents send the reader to no tool or wallet that restores a seed in another way than the guide. | `RecoveryGuideTest.userDocs_doNotSendTheReaderToAnySlip39ToolOrAWallet` |
| DOC-03 | Guard | `SECURITY.md` names the signer that the release check uses. | `git grep -c "$(tr -d '[:space:]' < tools/release/signing-cert.sha256)" "$COMMIT" -- SECURITY.md` prints one line that ends in `:1` |
| DOC-04 | Review | Do the release steps in `CONTRIBUTING.md` match the workflow? | `CONTRIBUTING.md`, `.github/workflows/release.yml` |

## 6. Coverage

### 6.1 Areas

In each area the checks look at four things. `not checked` stands where no check exists, with the reason.

| Area | Authorization | Input validation | Dependencies and configuration | Scanner and policy results |
|---|---|---|---|---|
| Native cryptography (NAT, RND) | `not checked`: only the app itself calls the native code, so there is nothing to authorize | NAT-01, NAT-02, NAT-04, NAT-05, NAT-06 | NAT-03, NAT-07, NAT-08, NAT-09, RND-01, RND-02, RND-03, RND-04, RND-05 | SCN-03 |
| Kotlin cryptography layer (SPL, STO) | STO-03, STO-04, STO-05 | SPL-01, SPL-03, SPL-04, SPL-05, SPL-08, SPL-09, STO-01, STO-07 | SPL-02, SPL-06, SPL-07, SPL-10, SPL-11, SPL-12, STO-02, STO-06, STO-08, STO-09, STO-10, STO-11 | SCN-01, SCN-02 |
| Recovery guide (REC) | `not checked`: the guide is public text and opens nothing | REC-03, REC-05 | REC-01, REC-02, REC-04, REC-06, REC-07 | SCN-01 |
| PIN, lockout and saved sessions (PIN, SES) | PIN-02, PIN-03, PIN-05, PIN-06, PIN-07, PIN-08, SES-01, SES-06, SES-09 | PIN-04, PIN-11, PIN-12, SES-05 | PIN-01, PIN-13, SES-02, SES-03, SES-04, SES-07, SES-08 | PIN-09, PIN-10, SCN-01 |
| Android platform: manifest, backup and logs (AND) | AND-04, AND-05, AND-06, AND-07 | AND-05, AND-06 | AND-01, AND-02, AND-03, AND-09, AND-10 | AND-08, SCN-01, SCN-02 |
| Android platform: clipboard, keyboard and screenshots (SCR) | SCR-02, SCR-03, SCR-06 | SCR-04 | SCR-01, SCR-05, SCR-07, SCR-08, SCR-09 | SCN-01 |
| Phone provisioning (PRO) | PRO-06 | PRO-01, PRO-04, PRO-05 | PRO-03, PRO-07, PRO-08 | PRO-02 |
| Supply chain and release (GOV, SCN, SUP, REL) | GOV-01, GOV-02, GOV-03, GOV-04, GOV-05, GOV-06, GOV-11, SUP-07, SUP-09, REL-01, REL-03 | SUP-08, REL-05, REL-06 | SUP-01, SUP-02, SUP-03, SUP-04, SUP-05, SUP-06, SUP-10, SUP-11, REL-04, REL-09, GOV-07 | SCN-01, SCN-02, SCN-03, SCN-04, SCN-05, GOV-08, GOV-09, GOV-10, REL-02, REL-07, REL-08 |
| Side channels | PIN-02, PIN-03 | `not checked`: the length of an input is no secret here | PIN-01, PIN-09, PIN-10 | `not checked`: no tool here measures time (LIM-03) |

The rows INV-01, INV-02, INV-03, INV-04, INV-05, INV-06, INV-07, TST-01, TST-02, TST-03, TST-04, TST-05, TST-06, TST-07, DOC-01, DOC-02, DOC-03 and DOC-04 serve every area: they show that the evidence is for this commit, that it is whole, and that the documents say what the checks show.

### 6.2 Critical Paths

A path passes only when every check in its row passes. One failed check fails the path.

| Critical path | Files | Checks | Of these, a test or a CI job |
|---|---|---|---|
| Splitting the seed: enough shares restore exactly the same seed, and fewer are refused | `app/src/main/cpp/`, `crypto/`, `bip39/` | NAT-01, NAT-02, NAT-03, NAT-04, NAT-05, NAT-06, NAT-07, NAT-08, NAT-09, SPL-01, SPL-02, SPL-03, SPL-04, SPL-05, SPL-06, SPL-07, SPL-08, SPL-09, SPL-10, SPL-11, SPL-12 | NAT-01, NAT-02, NAT-03, SPL-01, SPL-02, SPL-03, SPL-04, SPL-05, SPL-06, SPL-07, SPL-08, SPL-09, SPL-10 (R1) |
| Randomness: every share takes its random numbers from the system, and a failure stops the split | `app/src/main/cpp/`, `crypto/` | RND-01, RND-02, RND-03, RND-04, RND-05, NAT-08 | RND-01, RND-02, RND-05 (R1) |
| Storage: PIN, keys, lockout and saved shares | `data/`, `model/` | STO-01, STO-02, STO-03, STO-04, STO-05, STO-06, STO-07, STO-08, STO-09, STO-10, STO-11, PIN-01, PIN-02, PIN-03, PIN-04, PIN-05, PIN-06, PIN-07, PIN-08, PIN-09, PIN-10, PIN-11, PIN-12, PIN-13, SES-01, SES-02, SES-03, SES-04, SES-05, SES-06, SES-07, SES-08, SES-09 | STO-01, STO-02, STO-03, STO-05, STO-06, STO-07, PIN-01, PIN-02, PIN-03, PIN-04, PIN-05, PIN-06, PIN-07, PIN-09, PIN-11, SES-01, SES-02, SES-03, SES-04, SES-05, SES-06, SES-07 (R1). STO-04 has a test, but R1 skips it (LIM-05) |
| Recovery: a wrong share is refused with a reason, the guide states the real numbers, and every way to lose access is named | `guide/`, `crypto/` | REC-01, REC-02, REC-03, REC-04, REC-05, REC-06, REC-07, SPL-03, SPL-04 | REC-01, REC-02, REC-03, REC-04, REC-05, REC-06, SPL-03, SPL-04 (R1) |
| No network and no backup of secrets | `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/` | AND-01, AND-02, AND-03, AND-04, AND-05, AND-06, AND-07, AND-08, AND-09, AND-10, REL-05, REL-08 | AND-01, AND-04, AND-09, REL-05 (R1), REL-08 (R3) |
| The published APK is the signed one, and provisioning installs only pinned APKs | `.github/workflows/release.yml`, `tools/release/`, `airgap/airgap.sh`, `airgap/apps.json` | REL-01, REL-02, REL-03, REL-04, REL-05, REL-06, REL-07, REL-08, REL-09, PRO-01, PRO-02, PRO-03, PRO-04, PRO-05, PRO-06, PRO-07, PRO-08, SUP-01, SUP-05, SUP-07, GOV-04, GOV-05, GOV-06, GOV-07 | REL-05, REL-06, SUP-01, SUP-05, SUP-07, PRO-01, PRO-02, PRO-03 (R1), REL-08 (R3) |

### 6.3 Checks the Earlier Checklist Lacks

An earlier checklist, kept outside this repository, asked mainly how a secret could leave the app. These rows have no counterpart in it.

| Checks | What they add |
|---|---|
| INV-01, INV-02, INV-03, INV-04, INV-05, INV-06, INV-07 | The commit itself: every change came through a green pull request, and no guard was loosened on the way |
| GOV-01, GOV-02, GOV-03, GOV-04, GOV-05, GOV-06, GOV-07, GOV-08, GOV-09, GOV-11 | Branch and tag rules, the release environment, where the signing key is kept, secret scanning, private reports, code owners |
| SCN-01, SCN-02, SCN-03, SCN-04, SCN-05 | Lint, the analysis of the native code, the reason for every suppression and dismissed alert, known vulnerabilities of the libraries |
| SUP-02, SUP-03, SUP-04, SUP-08, SUP-10, SUP-11 | Files without a checksum, library sources and changes, event text in scripts, fixed SDK versions, programs that the build starts |
| REL-01, REL-02, REL-03, REL-04, REL-07, REL-08, REL-09 | The order of the release steps, a green CI run before the release, no shared cache, what was published, from which commit and by which signer |
| SPL-08, SPL-09, SPL-12 | Typed and corrected words, errors that do not repeat a secret, changes since the last release |
| RND-03, RND-04, RND-05 | Every source of random numbers, line by line, and the callback that the vendored code uses |
| STO-01, STO-02, STO-06, STO-08, STO-09, STO-10, STO-11 | Changed records, a phone whose Keystore fails, the move to new keys, library ciphers, every plain write, every use of the wall clock |
| PIN-01, PIN-02, PIN-05, PIN-07, PIN-08, PIN-10, PIN-11, PIN-12, PIN-13 | The count before the check, a PIN record that cannot be read, the lock in the background, every place that asks for the PIN, the input field |
| SES-03, SES-04, SES-05, SES-07, SES-08 | Expiry while the app is closed, whole saves, damaged sessions, erasing on request, what a session holds |
| AND-06, AND-07, AND-08, AND-09, AND-10 | What each receiver can do, pending intents, logs, the native library for each phone, manifest changes |
| SCR-06, SCR-08, SCR-09 | The question before all shares are copied, state that outlives a screen, texts for accessibility services |
| PRO-02, PRO-03, PRO-04, PRO-08 | The self-test of the pin check, S4 and Airgate at their newest release, a checksum for every app, changes of the list |
| TST-01, TST-02, TST-03, TST-04, TST-05, TST-06, TST-07 | The evidence itself: tests that ran, none switched off, the same native code in the tests and in the app |
| DOC-02, DOC-03, DOC-04 | Tools that the documents name, the published signer, the release steps |

## 7. What These Checks Cannot Prove

A pass shows that a named protection was in place at `COMMIT` and gave the stated result. It does not show that nobody can get past it: this audit attacks nothing. A report with only passes does not mean that S4 is secure, and the report says so in its first lines. Each question below stays `not checked` in every report. `SECURITY.md` lists what S4 does not claim to prevent.

| ID | What stays open | Why |
|---|---|---|
| LIM-01 | That no defect exists, and that no protection can be passed. | A test covers the cases someone wrote. Only an attack could show more |
| LIM-02 | That a guard or a named search sees every form of a pattern. | Both match text. A renamed helper or generated code can pass |
| LIM-03 | That the time of a PIN check or of a restore reveals nothing. | PIN-09 shows a constant-time comparison. Nobody measures a phone |
| LIM-04 | That no copy of a secret stays in memory. | NAT-07 covers the native buffers. Android cannot wipe a text in the memory of the app |
| LIM-05 | That a key works only while the phone is unlocked, how strong the Keystore of a phone is, and that nobody can put back an older one. | The emulator keeps its keys in software, and its Android version cannot report the binding, so that test is skipped |
| LIM-06 | How far the limits go that `SECURITY.md` states for someone who controls the unlocked phone. | Only an attack on a phone could measure it |
| LIM-07 | The behaviour on other Android versions and phones, with other keyboards, clipboards and accessibility services. | The emulator has one version and its own keyboard. SCR-04 and SCR-05 show what S4 asks for, not what another app does |
| LIM-08 | That Android leaves the stored values out of a real move to a new phone. | AND-01 reads the rules. A move needs two phones |
| LIM-09 | What the provisioning script does on a real phone. | Its tests use stand-ins for `adb`, `curl` and `gh` |
| LIM-10 | That the outside tools in the recovery guide can still be downloaded and still give the same result. | The tests follow the steps with their own code. An heir needs the real tools |
| LIM-11 | That the published APK holds only what the source says. | Its signature and its source commit are checked. Nobody compares it with a second build |
| LIM-12 | That longer fuzzing finds nothing. | NAT-02 runs a fixed number of rounds in each CI run |
| LIM-13 | That a tool searches the Kotlin code for security errors. | CodeQL is set up for the native code and the workflows. Lint and the guards read Kotlin |
| LIM-14 | That the libraries, the actions, the build tools and the listed apps are honest and free of defects. | A checksum shows that a file is the expected one, not its quality |
| LIM-15 | That no library has a vulnerability. | A scanner knows only published ones, and only for the libraries it is told about (SCN-05) |
| LIM-16 | Any setting before or after the moment it was read. | An administrator can change it at any time |
| LIM-17 | That a reader saw everything. | A Review check depends on who reads. The second reader makes a mistake less likely, not impossible |

## 8. Report

The report stays in `REPORT_DIR`, outside the repository.

```text
# S4 Defensive Audit Report

Commit: <COMMIT>          Base: <BASE>          Date: <RUN_DATE>
Playbook revision: <n>    Areas: <AREAS>
Reader: <person, or agent and model>    Second reader: <person, or agent and model>

## Result
Pass <n>, fail <n>, not checked <n>, total <rows of section 5 in AREAS>.
This audit attacked nothing. A pass does not show that a protection cannot be broken.

| Area | Pass | Fail | Not checked | Area passes |
| Critical path | Failed checks | Checks not checked | Path passes |

## Failed Checks
| ID | What was found | Evidence | What it puts at risk | Where else (search and result) | Reported as |

## Not Checked
| ID | Reason | What would answer it |

## Changes Since BASE
One line for each changed allow-list, guard, suppression, dependency and setting.

## Passed Checks
| ID | Evidence |

## Limits
Each limit of section 7 that applies, with the passed checks it applies to.

## Proposed Checks
| Question | Kind | Evidence that would answer it | Why no existing row covers it |
```

- The three counts add up to the number of rows. A missing row is `not checked`, never left out.
- A failed check that could help an attacker goes only to the private report form. Any other failed check becomes an issue.
- The report does not use the words secure, safe or proven for S4. It names the check and its result.
- A fix ships with a test that fails without it. The next audit runs the failed check again at the new commit.

## 9. Self-Check

Run this at the start of each audit (INV-02) and in every pull request that changes this file. It needs the functions of section 4 and `COMMIT`. Every line it prints is a mistake in this file.

```bash
P=docs/auditing-s4-defensive.md
ids() { grep -owE '[A-Z]{3}-[0-9]{2}' | grep -vx 'BIP-39' | sort -u; }
checks() { sed -n '/^## 5\./,/^## 6\./p' "$P"; }

# Every path exists, from the root or from the package folder of the app.
grep -oE '(^|[ `"])(\.github|airgap|app|docs|gradle|tools|bip39|crypto|data|guide|model|ui)/[A-Za-z0-9_.*/-]*' "$P" | sed -E 's/^[ `"]//; s/[.]$//' | sort -u | grep -vE '^app/src/(debug|release)$' |
  while IFS= read -r p; do [ -n "$(git ls-files -- "$p" "app/src/main/java/com/s4/$p" | head -1)" ] || echo "no such path: $p"; done

# Every test class and every single test of a Test row exists.
checks | grep -E '^\| [A-Z]{3}-[0-9]{2} \| Test ' | awk -F' [|] ' '{ print $4 }' | grep -oE '`[A-Za-z0-9_.]+`' | tr -d '`' | sort -u |
  while IFS= read -r n; do tests_in "$n" | grep -qE ' [1-9][0-9]* (JVM|emulator)$' || echo "no such test: $n"; done

# Every workflow, job and step that this file names exists.
grep -oE '`[a-z]+\.yml`' "$P" | tr -d '`' | sort -u | while IFS= read -r w; do [ -e ".github/workflows/$w" ] || echo "no such workflow: $w"; done
grep -oE '([Jj]ob|step) `[^`]+`' "$P" | sed 's/^[A-Za-z]* //' | tr -d '`' | sort -u | while IFS= read -r n; do
  re="$(printf %s "$n" | sed 's/[^A-Za-z0-9 ]/./g')"
  grep -qE "^ +(- )?name: \"?$re|^  $re:\$" .github/workflows/*.yml || echo "no such job or step: $n"
done

# Every used ID is defined once, and every check appears in section 6.
rows() { sed '/^## 6\./,/^## 7\./d' "$P" | grep -oE '^\| [A-Z]{3}-[0-9]{2} \|'; }
rows | sort | uniq -d | sed 's/^/defined twice: /'
comm -23 <(ids < "$P") <(rows | ids) | sed 's/^/not defined: /'
comm -13 <(sed -n '/^### 6\.1/,/^### 6\.2/p' "$P" | ids) <(rows | ids) | grep -v '^LIM' | sed 's/^/not in section 6.1: /'

# Every named search exists and runs.
checks | grep -oE '[Ss]earch `[a-z-]+`' | grep -oE '`[a-z-]+`' | tr -d '`' | sort -u |
  while IFS= read -r n; do find_at "${COMMIT:-HEAD}" "$n" > /dev/null || echo "no such search: $n"; done
```

## 10. Maintenance

- A pull request that renames or removes a test, script, workflow job or setting named here updates the row in the same pull request.
- A new native function, secret field, stored value, window, copy button, receiver, permission, exported component, random value, app in `airgap/apps.json` or workflow trigger needs a row, or a named search or a guard test that finds it.
- A fixed finding gets its regression test first. It gets a row here only when no row covers its class. The row names the test and describes no attack.
- An ID is never given to another check. A removed check stays in the revision history with its reason.
- This file is public. It holds no audit result, no unfixed finding, no advisory text and no input that breaks something.

### Revision History

| Revision | Date | Change |
|---|---|---|
| 1 | 2026-12-27 | First version |
