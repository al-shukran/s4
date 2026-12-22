#!/usr/bin/env bash
#
# Builds a host (macOS or Linux) library of slip39_jni from the vendored sources so that
# JVM unit tests (`testDebugUnitTest`) can exercise the real native SLIP-39
# code path. The library is compiled against a host JNI header set — the running
# JDK's own `include/jni.h` when available, otherwise (macOS) the Android NDK's
# sysroot copy — and links no Android runtime.
#
# Usage: build-host.sh <output-dir>
#   Produces <output-dir>/libslip39_jni.dylib (.so on Linux) for the current host arch.

set -euo pipefail

OUT_DIR="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CPP="$REPO_ROOT/app/src/main/cpp"
SRC="$CPP/bc-slip39"
BS="$CPP/bc-shamir"
BC="$CPP/bc-crypto-base"

source "$REPO_ROOT/tools/host-jni/jni-includes.sh"
LIB="$OUT_DIR/libslip39_jni.$LIB_EXT"

mkdir -p "$OUT_DIR/obj"

OBJ=()
for c in "$SRC"/encoding.c "$SRC"/encrypt.c "$SRC"/mnemonics.c "$SRC"/rs1024.c "$SRC"/util.c \
         "$BS"/shamir.c "$BS"/hazmat.c "$BS"/interpolate.c \
         "$BC"/sha2.c "$BC"/hmac.c "$BC"/memzero.c "$BC"/pbkdf2.c; do
    name="$(basename "$c" .c)"
    clang -O2 -std=c99 -fPIC \
        "${JNI_INCLUDES[@]}" -I"$CPP" -I"$SRC" -I"$BC" \
        -c "$c" -o "$OUT_DIR/obj/$name.o"
    OBJ+=("$OUT_DIR/obj/$name.o")
done

clang++ -O2 -std=c++17 -fPIC \
    "${JNI_INCLUDES[@]}" -I"$CPP" -I"$SRC" -I"$BC" \
    -c "$CPP/slip39_jni.cpp" -o "$OUT_DIR/obj/slip39_jni.o"

clang++ -shared -o "$LIB" \
    "${OBJ[@]}" "$OUT_DIR/obj/slip39_jni.o"

echo "built $LIB ($ARCH)"
