# Sets LIB_EXT and JNI_INCLUDES for host builds: the running JDK's own
# include/jni.h when available, otherwise (macOS) the Android NDK's sysroot copy.
# Any host other than macOS and Linux is an error, never a skip. Sourced, not
# executed.

ARCH="$(uname -m)"
case "$(uname -s)" in
    Darwin) HOST_OS=darwin LIB_EXT=dylib ;;
    Linux) HOST_OS=linux LIB_EXT=so ;;
    *) echo "error: the native host build needs macOS or Linux, not $(uname -s)" >&2; exit 1 ;;
esac
JNI_INCLUDES=()

# 1) Prefer the running JDK's own JNI headers — the correct headers for a
#    JVM host library, present on every CI runner and dev machine.
for jh in "${JAVA_HOME:-}" "$(/usr/libexec/java_home 2>/dev/null || true)"; do
    if [[ -n "$jh" && -f "$jh/include/jni.h" ]]; then
        JNI_INCLUDES=(-I"$jh/include" -I"$jh/include/$HOST_OS")
        break
    fi
done

# 2) On macOS, fall back to the Android NDK's sysroot copy of jni.h.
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
    echo "error: no JNI header found (set JAVA_HOME to a JDK, or on macOS install NDK 29.0.14206865 with ANDROID_HOME set)" >&2
    exit 1
fi
