# Sets JNI_INCLUDES for host builds: the running JDK's own include/jni.h when
# available, otherwise the Android NDK's sysroot copy. Sourced, not executed.

ARCH="$(uname -m)"
JNI_INCLUDES=()

# 1) Prefer the running JDK's own JNI headers — the correct headers for a
#    JVM host dylib, present on every CI runner and dev machine.
for jh in "${JAVA_HOME:-}" "$(/usr/libexec/java_home 2>/dev/null || true)"; do
    if [[ -n "$jh" && -f "$jh/include/jni.h" ]]; then
        JNI_INCLUDES=(-I"$jh/include" -I"$jh/include/darwin")
        break
    fi
done

# 2) Fall back to the Android NDK's sysroot copy of jni.h.
if [[ ${#JNI_INCLUDES[@]} -eq 0 ]]; then
    NDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}/ndk/29.0.14206865"
    for pre in "darwin-${ARCH}" darwin-x86_64; do
        if [[ -f "$NDK/toolchains/llvm/prebuilt/$pre/sysroot/usr/include/jni.h" ]]; then
            JNI_INCLUDES=(-I"$NDK/toolchains/llvm/prebuilt/$pre/sysroot/usr/include")
            break
        fi
    done
fi

if [[ ${#JNI_INCLUDES[@]} -eq 0 ]]; then
    echo "error: no JNI header found (set JAVA_HOME, or install NDK 29.0.14206865 with ANDROID_HOME set)" >&2
    exit 1
fi
