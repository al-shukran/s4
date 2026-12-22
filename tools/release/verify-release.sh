#!/usr/bin/env bash
#
# Checks a release APK before it is published, and lets anyone check a
# downloaded one:
#   1. it requests no permission outside ALLOWED_PERMISSIONS (no network);
#   2. its signature verifies and its only signer is the S4 release key
#      (SHA-256 in tools/release/signing-cert.sha256);
#   3. it names the commit it was built from (com.s4.source_commit), and that
#      commit is the HEAD of the clean git checkout the script is in: git must
#      watch every file and report no change. Files hidden by ignore patterns
#      are not checked. Outside a git checkout the commit cannot be compared,
#      so the script fails unless VERIFY_ALLOW_UNCHECKED_COMMIT=1.
# A check whose input cannot be read fails. Then it prints the provenance record
# to publish with the release.
#
# Usage: [VERIFY_ALLOW_UNCHECKED_COMMIT=1] verify-release.sh <apk> <build-tools-dir>
#   VERIFY_ALLOW_UNCHECKED_COMMIT=1  outside a git checkout, continue and record
#                                    in the provenance that the commit was not
#                                    checked. No effect inside a checkout.
set -euo pipefail

APK="${1:?usage: verify-release.sh <apk> <build-tools-dir>}"
BUILD_TOOLS="${2:?usage: verify-release.sh <apk> <build-tools-dir>}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
EXPECTED_CERT="$(tr -d '[:space:]' < "$ROOT/tools/release/signing-cert.sha256")"
ALLOWED_PERMISSIONS=(
    android.permission.RECEIVE_BOOT_COMPLETED
    com.s4.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
)

fail() { echo "verify-release: FAIL: $*" >&2; exit 1; }
SHA256='^[0-9a-f]{64}$'

echo "== permissions =="
dump="$("$BUILD_TOOLS/aapt" dump permissions "$APK")"
grep -q '^package: ' <<<"$dump" || fail "aapt printed no package line, so the permissions were not read"
request="^(uses|optional)-permission(-sdk-[0-9a-z]+)?: name='([^']*)'.*"
unread="$(sed -E "/^(package|permission): /d; /$request/d" <<<"$dump")"
[[ -z "$unread" ]] || fail "unrecognised aapt output: $unread"
permissions="$(sed -nE "s/$request/\3/p" <<<"$dump")"
echo "$permissions"
while IFS= read -r p; do
    [[ -z "$p" ]] && continue
    allowed=no
    for a in "${ALLOWED_PERMISSIONS[@]}"; do [[ "$p" == "$a" ]] && allowed=yes; done
    [[ "$allowed" == yes ]] || fail "unexpected permission $p"
done <<< "$permissions"

echo "== signature =="
[[ "$EXPECTED_CERT" =~ $SHA256 ]] || fail "tools/release/signing-cert.sha256 does not hold a SHA-256"
certs="$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK" 2>/dev/null)" || fail "the APK signature does not verify"
digests="$(sed -n 's/^.*Signer.* certificate SHA-256 digest: //p' <<< "$certs")"
[[ "$(wc -l <<< "$digests" | tr -d ' ')" == 1 ]] || fail "expected exactly one signer"
[[ "$digests" == "$EXPECTED_CERT" ]] || fail "signer $digests is not the S4 release key $EXPECTED_CERT"
echo "signer SHA-256: $digests (S4 release key)"

echo "== source commit =="
commit="$("$BUILD_TOOLS/aapt" dump xmltree "$APK" AndroidManifest.xml \
    | { grep -A2 '"com.s4.source_commit"' || true; } | sed -n 's/.*android:value.*="\([0-9a-f]\{40\}\)".*/\1/p' | head -1)"
[[ -n "$commit" ]] || fail "the APK names no source commit"
echo "built from commit $commit"
commit_note=""
# Only the repository whose top is ROOT counts, whatever the caller's environment.
unset $(git rev-parse --local-env-vars 2>/dev/null)
src() { git -C "$ROOT" --no-replace-objects -c core.fsmonitor=false "$@"; }
if head="$(src rev-parse HEAD 2>/dev/null)" && [[ "$(src rev-parse --show-toplevel 2>/dev/null)" -ef "$ROOT" ]]; then
    [[ "$commit" == "$head" ]] || fail "the APK was built from $commit, but this checkout is at $head"
    changes="$(src status --porcelain --untracked-files=normal)" || fail "git status failed, so the checkout was not checked"
    [[ -z "$changes" ]] || fail "this checkout has uncommitted changes"
    files="$(src ls-files -v)" || fail "git ls-files failed, so the checkout was not checked"
    unwatched="$(sed '/^H /d' <<< "$files")"
    [[ -z "$unwatched" ]] || fail "git status does not watch every file: $unwatched"
else
    unchecked="source commit not checked: not a git checkout"
    [[ "${VERIFY_ALLOW_UNCHECKED_COMMIT:-}" == 1 ]] || fail "$unchecked"
    echo "$unchecked"
    commit_note=" (not checked: not a git checkout)"
fi

apk_sha256="$(shasum -a 256 "$APK" | cut -d' ' -f1)"
[[ "$apk_sha256" =~ $SHA256 ]] || fail "shasum gave no SHA-256 for the APK"

echo "== provenance =="
echo "apk: $(basename "$APK")"
echo "apk-sha256: $apk_sha256"
echo "signer-sha256: $digests"
echo "source-commit: $commit$commit_note"
