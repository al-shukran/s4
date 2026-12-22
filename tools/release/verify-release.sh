#!/usr/bin/env bash
#
# Checks a release APK before it is published, and lets anyone check a
# downloaded one:
#   1. it requests no permission outside ALLOWED_PERMISSIONS (no network);
#   2. its signature verifies and its only signer is the S4 release key
#      (SHA-256 in tools/release/signing-cert.sha256);
#   3. it names the commit it was built from (com.s4.source_commit), and that
#      commit is the HEAD of the clean git checkout the script runs from.
#      Outside a git checkout the commit cannot be compared, so the script fails
#      unless VERIFY_ALLOW_UNCHECKED_COMMIT=1.
# Then it prints the provenance record to publish with the release.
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

echo "== permissions =="
permissions="$("$BUILD_TOOLS/aapt" dump permissions "$APK" \
    | sed -nE "s/^(uses|optional)-permission(-sdk-[0-9a-z]+)?: name='([^']*)'.*/\3/p")"
echo "$permissions"
while IFS= read -r p; do
    [[ -z "$p" ]] && continue
    allowed=no
    for a in "${ALLOWED_PERMISSIONS[@]}"; do [[ "$p" == "$a" ]] && allowed=yes; done
    [[ "$allowed" == yes ]] || fail "unexpected permission $p"
done <<< "$permissions"

echo "== signature =="
certs="$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK" 2>/dev/null)" || fail "the APK signature does not verify"
digests="$(sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' <<< "$certs")"
[[ "$(wc -l <<< "$digests" | tr -d ' ')" == 1 ]] || fail "expected exactly one signer"
[[ "$digests" == "$EXPECTED_CERT" ]] || fail "signer $digests is not the S4 release key $EXPECTED_CERT"
echo "signer SHA-256: $digests (S4 release key)"

echo "== source commit =="
commit="$("$BUILD_TOOLS/aapt" dump xmltree "$APK" AndroidManifest.xml \
    | { grep -A2 '"com.s4.source_commit"' || true; } | sed -n 's/.*android:value.*="\([0-9a-f]\{40\}\)".*/\1/p' | head -1)"
[[ -n "$commit" ]] || fail "the APK names no source commit"
echo "built from commit $commit"
commit_note=""
if git -C "$ROOT" rev-parse HEAD >/dev/null 2>&1; then
    head="$(git -C "$ROOT" rev-parse HEAD)"
    [[ "$commit" == "$head" ]] || fail "the APK was built from $commit, but this checkout is at $head"
    [[ -z "$(git -C "$ROOT" status --porcelain)" ]] || fail "this checkout has uncommitted changes"
else
    unchecked="source commit not checked: not a git checkout"
    [[ "${VERIFY_ALLOW_UNCHECKED_COMMIT:-}" == 1 ]] || fail "$unchecked"
    echo "$unchecked"
    commit_note=" (not checked: not a git checkout)"
fi

echo "== provenance =="
echo "apk: $(basename "$APK")"
echo "apk-sha256: $(shasum -a 256 "$APK" | cut -d' ' -f1)"
echo "signer-sha256: $digests"
echo "source-commit: $commit$commit_note"
