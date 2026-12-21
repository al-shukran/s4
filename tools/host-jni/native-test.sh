#!/usr/bin/env bash
#
# Builds and runs the native bounds tests (app/src/test/cpp) against the
# vendored SLIP-39 sources with AddressSanitizer and UndefinedBehaviorSanitizer.
# Any sanitizer report or failed check exits non-zero. strict_string_checks makes
# ASan check that every string passed to strcmp and friends is terminated, even
# when the comparison stops early.
#
# Usage: native-test.sh <output-dir> [test-name]

set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "native tests run on macOS hosts only; skipping." >&2
    exit 0
fi

mkdir -p "$1"
OUT_DIR="$(cd "$1" && pwd)"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CPP="$REPO_ROOT/app/src/main/cpp"

SAN=(-fsanitize=address,undefined -fno-sanitize-recover=all -fno-omit-frame-pointer)

clang -O1 -g -std=c99 "${SAN[@]}" \
    -I"$CPP" -I"$CPP/bc-slip39" -I"$CPP/bc-crypto-base" \
    "$REPO_ROOT/app/src/test/cpp/slip39_bounds_test.c" \
    "$CPP"/bc-slip39/{encoding,encrypt,mnemonics,rs1024,util}.c \
    "$CPP"/bc-shamir/{shamir,hazmat,interpolate}.c \
    "$CPP"/bc-crypto-base/{sha2,hmac,memzero,pbkdf2}.c \
    -lpthread -o "$OUT_DIR/slip39_bounds_test"

ASAN_OPTIONS=detect_stack_use_after_return=0:strict_string_checks=1 "$OUT_DIR/slip39_bounds_test" "${@:2}"

# Adversarial and fuzz tests of the untrusted-input parsers (full run only).
if [[ $# -eq 1 ]]; then
    clang -O1 -g -std=c99 "${SAN[@]}" \
        -I"$CPP" -I"$CPP/bc-slip39" -I"$CPP/bc-crypto-base" \
        "$REPO_ROOT/app/src/test/cpp/slip39_fuzz_test.c" \
        "$CPP"/bc-slip39/{encoding,encrypt,mnemonics,rs1024,util}.c \
        "$CPP"/bc-shamir/{shamir,hazmat,interpolate}.c \
        "$CPP"/bc-crypto-base/{sha2,hmac,memzero,pbkdf2}.c \
        -lpthread -o "$OUT_DIR/slip39_fuzz_test"
    ASAN_OPTIONS=detect_stack_use_after_return=0:strict_string_checks=1 "$OUT_DIR/slip39_fuzz_test"
fi

# The JNI layer against a faked JNIEnv (skipped when one test is named).
if [[ $# -gt 1 ]]; then exit 0; fi

source "$REPO_ROOT/tools/host-jni/jni-includes.sh"
OBJ_DIR="$OUT_DIR/rng-obj"
mkdir -p "$OBJ_DIR"
for c in "$CPP"/bc-slip39/{encoding,encrypt,mnemonics,rs1024,util}.c \
         "$CPP"/bc-shamir/{shamir,hazmat,interpolate}.c \
         "$CPP"/bc-crypto-base/{sha2,hmac,memzero,pbkdf2}.c; do
    clang -O1 -g -std=c99 "${SAN[@]}" -I"$CPP" -I"$CPP/bc-slip39" -I"$CPP/bc-crypto-base" \
        -c "$c" -o "$OBJ_DIR/$(basename "$c" .c).o"
done
clang++ -O1 -g -std=c++17 "${SAN[@]}" "${JNI_INCLUDES[@]}" \
    -I"$CPP" -I"$CPP/bc-slip39" -I"$CPP/bc-crypto-base" \
    "$REPO_ROOT/app/src/test/cpp/slip39_rng_failure_test.cpp" "$CPP/slip39_jni.cpp" \
    "$OBJ_DIR"/*.o -o "$OUT_DIR/slip39_rng_failure_test"
"$OUT_DIR/slip39_rng_failure_test"
