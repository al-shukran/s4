#!/usr/bin/env bash
# Runs airgap/airgap.sh against a fake adb, curl and device, and checks the
# exit code and the device state it leaves. No phone or network needed.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../.." && pwd)
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
fails=0

mkdir -p "$t/bin"
# Fake adb: "adb shell <args>" joins the args and runs them through sh -c,
# like a real device shell, with the simulated commands from device.sh.
cat > "$t/bin/adb" <<'EOF'
#!/usr/bin/env bash
echo "adb $*" >> "$DEV/adb.log"
case "$1" in
  get-state) echo device ;;
  install) pkg=$(sed -n 's/^PKG=//p' "${@: -1}"); echo "$pkg" >> "$DEV/installed"; echo Success ;;
  shell) shift; exec sh -c ". '$FAKE/device.sh'; $*" ;;
esac
EOF
# Fake curl: the URL's last path part names a file in $FAKE/apks.
cat > "$t/bin/curl" <<'EOF'
#!/usr/bin/env bash
while [[ $# -gt 1 ]]; do [[ "$1" == -o ]] && out=$2; shift; done
cp "$W/apks/${1##*/}" "$out"
EOF
cat > "$t/device.sh" <<'EOF'
set_kv() { grep -v "^$1=" "$DEV/settings" > "$DEV/s.tmp"; echo "$1=$2" >> "$DEV/s.tmp"; mv "$DEV/s.tmp" "$DEV/settings"; }
pm() {
  case "$1" in
    path) grep -qxF "$2" "$DEV/installed" && echo "package:/data/app/$2/base.apk" ;;
    list) if [ "$3" = -d ]; then sed 's/^/package:/' "$DEV/disabled"; else sed 's/^/package:/' "$DEV/installed"; fi ;;
    uninstall) echo "Failure [not installed for 0]"; return 1 ;;
    disable-user) [ "${FAIL_DISABLE:-}" = "$4" ] && { echo "Error: denied"; return 1; }
                  echo "$4" >> "$DEV/disabled"; echo "Package $4 new state: disabled-user" ;;
  esac
}
am() { return 0; }
dpm() { echo "Success: Device owner set to package ComponentInfo{$2}"; }
svc() {
  [ "${FAIL_SVC:-}" = "$1" ] && { echo "svc: $1 unavailable"; return 1; }
  case "$1" in wifi) set_kv wifi_on 0;; bluetooth) set_kv bluetooth_on 0;; data) set_kv mobile_data 0;; nfc) set_kv nfc_on 0;; esac
}
cmd() { set_kv airplane_mode_on 1; }
settings() {
  [ "$1" = put ] && [ "${FAIL_SETTING:-}" = "$3" ] && { echo "java.lang.SecurityException: denied"; return 1; }
  [ "$1" = put ] && set_kv "$3" "$4"
}
getprop() { echo "Pixel 8"; }
EOF
chmod +x "$t/bin/adb" "$t/bin/curl"

# run <name> [env...]: fresh device and work dir, then airgap.sh from there.
run() {
    local name=$1; shift
    w="$t/run-$name"; dev="$w/dev"
    mkdir -p "$w/apks" "$dev"
    cp "$repo/airgap/airgap.sh" "$w/"
    printf 'com.bloat.one\n' > "$w/packages.txt"
    : > "$w/uninstall.txt"
    printf 'com.bloat.one\n' > "$dev/installed"
    : > "$dev/disabled"
    printf 'wifi_on=1\nadb_enabled=1\ndevelopment_settings_enabled=1\n' > "$dev/settings"
    local json="[" sep="" i=0 f
    for pkg in "${PKGS[@]}"; do
        i=$((i + 1)); f="app$i.apk"
        printf 'PKG=%s\n' "$pkg" > "$w/apks/$f"
        sum=$(shasum -a 256 "$w/apks/$f" | awk '{print $1}')
        json+="$sep$(jq -nc --arg p "$pkg" --arg u "https://github.com/x/y/releases/download/v1/$f" --arg c "sha256:$sum" '{name:"t",pkg:$p,url:$u,checksum:$c}')"
        sep=","
    done
    # MUTATE: optional jq filter applied to the generated apps.json.
    jq "${MUTATE:-.}" <<<"$json]" > "$w/apps.json"
    out=$(cd "$w" && env PATH="$t/bin:$PATH" FAKE="$t" W="$w" DEV="$dev" "$@" bash ./airgap.sh 2>&1); code=$?
}

check() { # check <name> <condition text> <test command...>
    local name=$1 what=$2; shift 2
    if "$@"; then echo "PASS $name: $what"; else echo "FAIL $name: $what (exit $code)"; tail -15 <<<"$out" | sed 's/^/  /'; fails=1; fi
}

PKGS=(com.rosan.dhizuku com.s4)
run baseline
check baseline "exit 0" test "$code" -eq 0
check baseline "adb off" grep -qx adb_enabled=0 "$dev/settings"
check baseline "both apps installed" grep -qx com.s4 "$dev/installed"

run radio-fail FAIL_SVC=wifi
check radio-fail "exit 1" test "$code" -eq 1
check radio-fail "no success line" bash -c '! grep -q "All tasks completed successfully" <<<"$1"' _ "$out"
check radio-fail "failed step named" grep -q "❌ adb shell svc wifi disable" <<<"$out"

run adb-fail FAIL_SETTING=adb_enabled
check adb-fail "exit 1" test "$code" -eq 1

run disable-fail FAIL_DISABLE=com.bloat.one
check disable-fail "exit 1" test "$code" -eq 1

PKGS=(com.rosan.dhizuku 'com.s4;settings put global injected 1')
run pkg-injection
check pkg-injection "exit 1" test "$code" -eq 1
check pkg-injection "nothing injected" bash -c '! grep -q injected "$1"' _ "$dev/settings"
check pkg-injection "no device change" bash -c '! grep -qE "adb (install|shell)" "$1"' _ "$dev/adb.log"

# "$" in a jq regex also matches before a final newline. A pkg ending in a
# newline would shift the tab-separated fields, so the URL reaches the device
# shell as the package name.
PKGS=(com.rosan.dhizuku com.s4)
MUTATE='.[1].pkg += "\n" | .[1].url = "https://github.com/a;settings${IFS}put${IFS}global${IFS}injected${IFS}1"'
run newline-pkg
check newline-pkg "exit 1" test "$code" -eq 1
check newline-pkg "nothing injected" bash -c '! grep -q injected "$1"' _ "$dev/settings"
check newline-pkg "no device change" bash -c '! grep -qE "adb (install|shell)" "$1"' _ "$dev/adb.log"

# A non-object entry stops jq; the entries after it were neither checked nor
# installed, and the run used to end "successfully" without them.
MUTATE='.[:1] + ["x"] + .[1:]'
run non-object-entry
check non-object-entry "exit 1" test "$code" -eq 1
check non-object-entry "no device change" bash -c '! grep -qE "adb (install|shell)" "$1"' _ "$dev/adb.log"
MUTATE=.

[[ $fails -eq 0 ]] && echo "airgap-test: all passed"
exit "$fails"
