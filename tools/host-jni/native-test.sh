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
