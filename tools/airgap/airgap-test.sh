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
  get-state) if grep -qx adb_enabled=0 "$DEV/settings"; then
               # LINGER: the phone still answers this many times.
               n=$(cat "$DEV/linger"); [ "$n" -gt 0 ] || { echo "error: device offline" >&2; exit 1; }
               echo $((n - 1)) > "$DEV/linger"
             fi
             echo device ;;
  install) pkg=$(sed -n 's/^PKG=//p' "${@: -1}")
           [ "${FAIL_INSTALL:-}" = "$pkg" ] && { echo "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]"; exit 1; }
           grep -qxF "$pkg" "$DEV/installed" || echo "$pkg" >> "$DEV/installed"
           mkdir -p "$DEV/apk/$pkg"; rm -f "$DEV/apk/$pkg"/*; cp "${@: -1}" "$DEV/apk/$pkg/base.apk"; echo Success ;;
  pull) [ -z "${FAIL_PULL:-}" ] && cp "$DEV/apk/${2#/data/app/}" "$3" ;;
  shell) shift; exec sh -c ". '$FAKE/device.sh'; $*" ;;
esac
EOF
# Fake curl: the URL's last path part names a file in $FAKE/apks.
cat > "$t/bin/curl" <<'EOF'
#!/usr/bin/env bash
while [[ $# -gt 1 ]]; do [[ "$1" == -o ]] && out=$2; shift; done
cp "$W/apks/${1##*/}" "$out"
EOF
printf '#!/bin/sh\n' > "$t/bin/sleep"
cat > "$t/device.sh" <<'EOF'
set_kv() { grep -v "^$1=" "$DEV/settings" > "$DEV/s.tmp"; echo "$1=$2" >> "$DEV/s.tmp"; mv "$DEV/s.tmp" "$DEV/settings"; }
pm() {
  case "$1" in
    path) grep -qxF "$2" "$DEV/installed" && for f in "$DEV/apk/$2"/*; do echo "package:/data/app/$2/${f##*/}"; done ;;
    list) state=installed; [ "$3" = -d ] && state=disabled
          [ "${FAIL_LIST:-}" = "$state" ] && { echo "cmd: Can't find service: package" >&2; return 20; }
          [ "${EMPTY_LIST:-}" = "$state" ] && return 0
          sed 's/^/package:/' "$DEV/$state"
          # Without --user, the packages disabled for another user are listed too.
          case "$*" in *--user*) ;; *) [ $state = disabled ] && sed 's/^/package:/' "$DEV/disabled_other_user" ;; esac
          return 0 ;;
    uninstall) echo "Failure [not installed for 0]"; return 1 ;;
    disable-user) [ "${FAIL_DISABLE:-}" = "$4" ] && { echo "Error: denied"; return 1; }
                  echo "$4" >> "$DEV/disabled"; echo "Package $4 new state: disabled-user" ;;
  esac
}
am() { return 0; }
dpm() {
  [ -n "${DPM_ERROR:-}" ] && { echo "java.lang.IllegalStateException: $DPM_ERROR"; return 255; }
  echo "Success: Device owner set to package $2"
}
dumpsys() {
  echo "Current Device Policy Manager state:"
  [ -n "${OWNER:-}" ] && printf '  Device Owner: \n    admin=ComponentInfo{%s}\n    package=%s\n' "$OWNER" "${OWNER%%/*}"
  printf '  Enabled Device Admins (User 0, provisioningState: 3):\n    com.rosan.dhizuku/.server.DhizukuDAReceiver:\n'
}
# UI: the dump that uiautomator writes, UI_AFTER: the one after a tap;
# empty = it writes none and exits 0.
uiautomator() { [ -e "$DEV/taps" ] && UI=${UI_AFTER:-}; [ -n "${UI:-}" ] && printf '%s\n' "$UI" > "$DEV/ui.xml"; return 0; }
rm() { command rm -f "$DEV/ui.xml"; }
cat() { command cat "$DEV/ui.xml"; }
input() { echo "$*" >> "$DEV/taps"; }
svc() {
  [ "${FAIL_SVC:-}" = "$1" ] && { echo "svc: $1 unavailable"; return 1; }
  case "$1" in wifi) set_kv wifi_on 0;; bluetooth) set_kv bluetooth_on 0;; data) set_kv mobile_data 0;; nfc) set_kv nfc_on 0;; esac
}
cmd() { set_kv airplane_mode_on 1; }
settings() {
  [ "$1" = put ] && [ "${FAIL_SETTING:-}" = "$3" ] && { echo "java.lang.SecurityException: denied"; return 1; }
  [ "$1" = put ] && set_kv "$3" "$4"
  # CLOSE_ADB: the setting is written, but the connection closes first.
  [ -z "${CLOSE_ADB:-}" ] || [ "$3" != adb_enabled ]
}
getprop() { [ -z "${FAIL_MODEL:-}" ] && echo "${MODEL:-Pixel 8}"; }
EOF
chmod +x "$t/bin/"*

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
    : > "$dev/disabled_other_user"
    echo "${LINGER:-0}" > "$dev/linger"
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
    # PREPARE: optional commands that change the device or work dir first.
    eval "${PREPARE:-}"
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
check radio-fail "no success line" bash -c '! grep -q "No step failed" <<<"$1"' _ "$out"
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

says() { grep -qF -- "$1" <<<"$out"; }
says_not() { ! says "$1"; }
installs() { [[ $(grep -c "^adb install" "$dev/adb.log") -eq $1 ]]; }
# preinstall <pkg> <source file>: the package is on the phone with these bytes.
preinstall() { echo "$1" >> "$dev/installed"; mkdir -p "$dev/apk/$1"; cp "$2" "$dev/apk/$1/base.apk"; }

# "Already installed" means the installed APK has the pinned checksum.
PREPARE='preinstall com.s4 "$w/apks/app2.apk"'
run pinned-installed
check pinned-installed "exit 0" test "$code" -eq 0
check pinned-installed "reported as installed" says "✅ already installed — com.s4"
check pinned-installed "only the other app is installed" installs 1

PREPARE='printf "PKG=com.s4\nother build\n" > "$w/other.apk"; preinstall com.s4 "$w/other.apk"'
run other-build
check other-build "exit 0" test "$code" -eq 0
check other-build "pinned build is now on the phone" cmp -s "$w/apks/app2.apk" "$dev/apk/com.s4/base.apk"
check other-build "reported as installed now" says "✅ installed — com.s4"

run other-build-refused FAIL_INSTALL=com.s4
check other-build-refused "exit 1" test "$code" -eq 1
check other-build-refused "failed step named" says "❌ install com.s4"
check other-build-refused "says what to do" says "uninstall it from the phone, then run this script again"
check other-build-refused "nothing uninstalled" bash -c '! grep -q "uninstall" "$1"' _ "$dev/adb.log"

PREPARE='preinstall com.s4 "$w/apks/app2.apk"; echo x > "$dev/apk/com.s4/split_config.apk"'
run split-installed
check split-installed "exit 0" test "$code" -eq 0
check split-installed "both apps are installed in this run" installs 2
check split-installed "pinned build is now on the phone" cmp -s "$w/apks/app2.apk" "$dev/apk/com.s4/base.apk"

PREPARE='preinstall com.s4 "$w/apks/app2.apk"'
run unreadable-apk FAIL_PULL=1
check unreadable-apk "exit 0" test "$code" -eq 0
check unreadable-apk "both apps are installed in this run" installs 2
check unreadable-apk "pinned build is now on the phone" cmp -s "$w/apks/app2.apk" "$dev/apk/com.s4/base.apk"

# Dhizuku becomes Device Owner only when its pinned build is confirmed.
owner_step_runs() { grep -q "dpm set-device-owner" "$dev/adb.log"; }
owner_step_skipped() { ! owner_step_runs; }
PREPARE='preinstall com.rosan.dhizuku "$w/apks/app1.apk"'
run dhizuku-pinned
check dhizuku-pinned "exit 0" test "$code" -eq 0
check dhizuku-pinned "Device Owner is set" owner_step_runs

PREPARE='echo other build > "$w/other.apk"; preinstall com.rosan.dhizuku "$w/other.apk"'
run dhizuku-refused FAIL_INSTALL=com.rosan.dhizuku
check dhizuku-refused "exit 1" test "$code" -eq 1
check dhizuku-refused "failed step named" says "❌ set Dhizuku as Device Owner"
check dhizuku-refused "Device Owner is not set" owner_step_skipped

PREPARE='rm "$w/apks/app1.apk"'
run dhizuku-no-download
check dhizuku-no-download "exit 1" test "$code" -eq 1
check dhizuku-no-download "Device Owner is not set" owner_step_skipped
PREPARE=

# The Device Owner is read from the phone, not from the dpm error text. The
# texts are the ones of DevicePolicyManagerService in AOSP.
run owner-dhizuku DPM_ERROR="Trying to set the device owner, but device owner is already set." OWNER=com.rosan.dhizuku/com.rosan.dhizuku.server.DhizukuDAReceiver
check owner-dhizuku "exit 0" test "$code" -eq 0
check owner-dhizuku "reported as already set" says "Dhizuku is already the Device Owner"

run owner-other DPM_ERROR="Trying to set the device owner, but device owner is already set." OWNER=com.other/com.other.Admin
check owner-other "exit 1" test "$code" -eq 1
check owner-other "not reported as already set" says_not "Dhizuku is already the Device Owner"

run owner-none DPM_ERROR="Not allowed to set the device owner because there are already some accounts on the device."
check owner-none "exit 1" test "$code" -eq 1
check owner-none "not reported as already set" says_not "Dhizuku is already the Device Owner"

# Package states come from a list that was read, for user 0.
for v in FAIL_LIST=installed EMPTY_LIST=installed FAIL_LIST=disabled; do
    run "packages-$v" "$v"
    check "packages-$v" "exit 1" test "$code" -eq 1
    check "packages-$v" "failed step named" says "❌ read the package list from the phone"
    check "packages-$v" "not reported as removed" says_not "already removed"
done

PREPARE='echo com.bloat.one > "$dev/disabled_other_user"'
run disabled-other-user
check disabled-other-user "exit 0" test "$code" -eq 0
check disabled-other-user "disabled for user 0" grep -qx com.bloat.one "$dev/disabled"

PREPARE='printf "com.bloat.one\ncom.bloat.two" > "$w/packages.txt"; echo com.bloat.two >> "$dev/installed"'
run list-no-final-newline
check list-no-final-newline "exit 0" test "$code" -eq 0
check list-no-final-newline "last entry disabled" grep -qx com.bloat.two "$dev/disabled"

PREPARE='rm "$w/packages.txt"'
run list-missing
check list-missing "exit 1" test "$code" -eq 1
check list-missing "failed step named" says "❌ read packages.txt"

PREPARE='rm "$w/packages.txt"; mkdir "$w/packages.txt"'
run list-directory
check list-directory "exit 1" test "$code" -eq 1
check list-directory "failed step named" says "❌ read packages.txt"

PREPARE='printf "# comment\n\n  \npackage:com.bloat.one\r\n" > "$w/packages.txt"'
run list-comments
check list-comments "exit 0" test "$code" -eq 0
check list-comments "entry disabled" grep -qx com.bloat.one "$dev/disabled"

PREPARE='printf "com.bloat two\ncom.bloat.one\n" > "$w/packages.txt"'
run list-invalid-line
check list-invalid-line "exit 1" test "$code" -eq 1
check list-invalid-line "failed step named" says "❌ packages.txt line is not a package name: com.bloat two"
check list-invalid-line "next entry disabled" grep -qx com.bloat.one "$dev/disabled"
PREPARE=

# Moto G45 control center switch: off only if the switch was read as off.
node() { echo "<node resource-id=\"com.android.systemui:id/switch_widget\" checkable=\"true\" checked=\"$1\" />"; }
run panel-on MODEL="moto g45 5G" UI="$(node true)" UI_AFTER="$(node false)"
check panel-on "exit 0" test "$code" -eq 0
check panel-on "switch tapped" test -s "$dev/taps"
check panel-on "reported as toggled off" says "toggled OFF"

run panel-stays-on MODEL="moto g45 5G" UI="$(node true)" UI_AFTER="$(node true)"
check panel-stays-on "switch tapped" test -s "$dev/taps"
check panel-stays-on "exit 1" test "$code" -eq 1
check panel-stays-on "failed step named" says "❌ turn off control center lock screen access"
check panel-stays-on "not reported as toggled off" says_not "toggled OFF"

run panel-unread-after-tap MODEL="moto g45 5G" UI="$(node true)"
check panel-unread-after-tap "switch tapped" test -s "$dev/taps"
check panel-unread-after-tap "exit 1" test "$code" -eq 1
check panel-unread-after-tap "not reported as toggled off" says_not "toggled OFF"

run panel-off MODEL="moto g45 5G" UI="$(node false)"
check panel-off "exit 0" test "$code" -eq 0
check panel-off "reported as disabled" says "already DISABLED"
check panel-off "not tapped" test ! -e "$dev/taps"

run panel-not-found MODEL="moto g45 5G" UI="<hierarchy />"
check panel-not-found "exit 1" test "$code" -eq 1
check panel-not-found "not reported as disabled" says_not "already DISABLED"

# uiautomator exits 0 without a dump; an older dump is still on the phone.
PREPARE='node true > "$dev/ui.xml"'
run panel-no-dump MODEL="moto g45 5G"
check panel-no-dump "exit 1" test "$code" -eq 1
check panel-no-dump "not tapped" test ! -e "$dev/taps"
check panel-no-dump "not reported as disabled" says_not "already DISABLED"
PREPARE=

run model-unread FAIL_MODEL=1
check model-unread "exit 1" test "$code" -eq 1
check model-unread "not reported as another model" says_not "Not a Moto G45"

# USB debugging cannot be read back after the last command, so it is a manual
# step, never reported as off or done.
manual="Check that USB debugging is off"
run adb-sent
check adb-sent "exit 0" test "$code" -eq 0
check adb-sent "manual step listed" says "$manual"

# #75: the last command can end non-zero because it closes the connection.
run adb-closes CLOSE_ADB=1
check adb-closes "exit 0" test "$code" -eq 0
check adb-closes "manual step listed" says "$manual"
check adb-closes "not reported as off" says_not "USB debugging is off;"
check adb-closes "adb off" grep -qx adb_enabled=0 "$dev/settings"
LINGER=2
run adb-closes-late CLOSE_ADB=1
check adb-closes-late "exit 0" test "$code" -eq 0
check adb-closes-late "manual step listed" says "$manual"
# The phone answers the first check only: it is gone before the last step.
LINGER=1
PREPARE='echo adb_enabled=0 > "$dev/settings"'
run adb-gone-before
check adb-gone-before "exit 1" test "$code" -eq 1
check adb-gone-before "failed step named" says "❌ adb shell settings put global adb_enabled 0"
PREPARE=
LINGER=0
run adb-fail-reachable FAIL_SETTING=adb_enabled
check adb-fail-reachable "failed step named" says "❌ adb shell settings put global adb_enabled 0"
check adb-fail-reachable "no manual step" says_not "$manual"

# A run with failed steps lists the manual step too.
run adb-sent-with-failure FAIL_SVC=wifi
check adb-sent-with-failure "exit 1" test "$code" -eq 1
check adb-sent-with-failure "manual step listed" says "$manual"

[[ $fails -eq 0 ]] && echo "airgap-test: all passed"
exit "$fails"
