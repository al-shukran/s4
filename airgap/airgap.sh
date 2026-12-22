#!/usr/bin/env bash
# STRICT ENFORCEMENT: This script requires Bash.
if [ -z "$BASH_VERSION" ]; then
    echo "❌ Error: This script must be run using Bash, not sh or zsh." >&2
    echo "   Please run it as: bash $0" >&2
    exit 1
fi

JSON_FILE="apps.json"
TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT

ANY_FAILURE=0
FAILED_STEPS=()

# Records a failed step: the run goes on, but ends with exit 1 and lists it.
record_failure() {
    ANY_FAILURE=1
    FAILED_STEPS+=("$1")
}

# Steps the script cannot confirm: listed at the end for the user to do.
MANUAL_STEPS=()

# Defensive command runner
run_defensive() {
    echo "⚙️  Running: $*"
    if ! output=$("$@" </dev/null 2>&1); then
        echo "   ⚠️  Warning: Command failed or returned non-zero (continuing anyway):"
        echo "   $output"
        record_failure "$*"
    fi
}

adb_reachable() {
    [ "$(adb get-state 2>/dev/null)" = "device" ]
}

# The setting cannot be read back once USB debugging is off, so a sent command
# is listed as a manual step, not as done. It can close the connection before
# adb returns: a non-zero exit counts as sent only if the phone was reachable
# before the command and is not reachable after it.
disable_usb_debugging() {
    local step="adb shell settings put global adb_enabled 0" output sent=false
    echo "⚙️  Running: $step"
    if ! adb_reachable; then
        output="The phone was not reachable before this step."
    elif output=$($step </dev/null 2>&1); then
        sent=true
    else
        for _ in 1 2 3 4 5; do
            sleep 1
            if ! adb_reachable; then sent=true; break; fi
        done
    fi
    if [ "$sent" = true ]; then
        echo "   ➡️  Setting sent. It cannot be read back; see the manual step below."
        MANUAL_STEPS+=("Check that USB debugging is off: Settings → About phone → Build number ×7 → Developer options. Then turn Developer options off.")
        return 0
    fi
    echo "   ⚠️  Warning: USB debugging may still be on:"
    echo "   $output"
    record_failure "$step"
}

# True only if the installed APK is, byte for byte, the pinned one. Several
# paths (split APKs) or a path that cannot be read count as not matching.
installed_matches_pin() { # installed_matches_pin <pkg> <sha256>
    local path copy="$TMP_DIR/installed.apk"
    path=$(adb shell pm path "$1" </dev/null 2>/dev/null) || return 1
    [[ "$path" == package:/* && "$path" != *$'\n'* ]] || return 1
    rm -f "$copy"
    adb pull "${path#package:}" "$copy" </dev/null >/dev/null 2>&1 || return 1
    [ "$(shasum -a 256 "$copy" | awk '{print $1}')" = "$2" ]
}

# Prints "on", "off" or "unknown" for the switch on the open settings screen.
# Only trust the dump if it was written just now. uiautomator can exit 0
# without writing a file, so remove the old /sdcard/ui.xml first.
read_panel_switch() {
    local xml
    if adb shell rm -f /sdcard/ui.xml >/dev/null 2>&1 \
       && adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 \
       && xml=$(adb shell cat /sdcard/ui.xml 2>/dev/null); then
        if grep -q 'id/switch_widget[^>]*checked="true"' <<<"$xml"; then echo on; return; fi
        if grep -q 'id/switch_widget[^>]*checked="false"' <<<"$xml"; then echo off; return; fi
    fi
    echo unknown
}

# ---------------------------------------------------------
# 1. PRE-FLIGHT CHECKS
# ---------------------------------------------------------
echo "📱 Checking ADB connection..."
if ! adb get-state 1>/dev/null 2>&1; then
    echo "❌ Error: No ADB device detected or unauthorized." >&2
    exit 1
fi

echo "🔍 Validating JSON file..."
if ! jq empty "$JSON_FILE" 2>/dev/null; then
    echo "❌ Error: $JSON_FILE is invalid JSON or empty." >&2
    exit 1
fi

# Every entry needs a valid package name (it is passed to the device shell),
# a GitHub HTTPS URL and a SHA-256 checksum. Checked before the phone is touched.
# \A and \z anchor the whole string: "$" also matches before a final newline,
# and a newline would shift the tab-separated fields read below. A jq error
# (an entry that is not an object) also rejects the file.
if ! INVALID_ENTRIES=$(jq -r '.[] | select(
        type != "object"
        or ((.pkg | type) != "string" or (.pkg | test("\\A[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+\\z") | not))
        or ((.url | type) != "string" or (.url | test("\\Ahttps://github\\.com/[^[:space:][:cntrl:]]+\\z") | not))
        or ((.checksum | type) != "string" or (.checksum | test("\\Asha256:[0-9a-f]{64}\\z") | not))
    ) | tojson' "$JSON_FILE" 2>&1) || [ -n "$INVALID_ENTRIES" ]; then
    echo "❌ Error: $JSON_FILE has entries with an invalid pkg, url or checksum:" >&2
    echo "$INVALID_ENTRIES" >&2
    exit 1
fi

# ---------------------------------------------------------
# 2. DOWNLOAD & CHECKSUM VERIFICATION
# ---------------------------------------------------------
echo "📦 Processing APKs..."
RESULT_PKGS=()
RESULT_STATUSES=()
PROTECTED_PACKAGES=()
DHIZUKU_PKG="com.rosan.dhizuku"
DHIZUKU_CONFIRMED=false
INDEX=0

while IFS=$'\t' read -r pkg url checksum; do
    [[ -z "$url" || "$pkg" == "null" ]] && continue

    PROTECTED_PACKAGES+=("$pkg")

    echo ""
    expected_hash="${checksum#*:}"
    echo "🔍 Checking if the pinned build of $pkg is already installed..."
    if installed_matches_pin "$pkg" "$expected_hash"; then
        echo "✅ The pinned build of $pkg is already installed. Skipping download."
        RESULT_PKGS+=("$pkg")
        RESULT_STATUSES+=("✅ already installed")
        [ "$pkg" = "$DHIZUKU_PKG" ] && DHIZUKU_CONFIRMED=true
        continue
    fi

    INDEX=$((INDEX + 1))
    filename=$(printf "apk_%03d.apk" "$INDEX")
    filepath="$TMP_DIR/$filename"

    echo "⬇️  [$INDEX] Downloading $pkg..."
    if ! curl -fL --retry 3 --retry-all-errors --retry-delay 2 -o "$filepath" "$url" </dev/null; then
        echo "   ⚠️  Download failed. Continuing with next app."
        RESULT_PKGS+=("$pkg")
        RESULT_STATUSES+=("❌ download failed")
        record_failure "download $pkg"
        continue
    fi

    actual_hash=$(shasum -a 256 "$filepath" | awk '{print $1}')

    if [ "$expected_hash" != "$actual_hash" ]; then
        echo "   ⚠️  CHECKSUM MISMATCH for $pkg!" >&2
        echo "   Expected: $expected_hash" >&2
        echo "   Actual:   $actual_hash" >&2
        RESULT_PKGS+=("$pkg")
        RESULT_STATUSES+=("❌ checksum mismatch")
        record_failure "checksum $pkg"
        continue
    fi

    echo "✅ Checksum verified."
    RESULT_PKGS+=("$pkg")
    RESULT_STATUSES+=("✅ installed")

    echo "🚀 Installing $pkg..."
    if ! INSTALL_OUTPUT=$(adb install -r -d -g -t "$filepath" </dev/null 2>&1); then
        echo "   ⚠️  Installation failed for $pkg:"
        echo "   $INSTALL_OUTPUT" | sed 's/^/   /'
        echo "   If $pkg is already on the phone, that copy was left as it is and is not confirmed"
        echo "   to be the pinned build. Android does not replace an app that is signed with"
        echo "   another key or has a newer version. In that case, save what you need from the app"
        echo "   (uninstalling deletes its data), uninstall it from the phone, then run this script again."
        RESULT_STATUSES[${#RESULT_STATUSES[@]}-1]="❌ install failed"
        record_failure "install $pkg"
        continue
    fi
    echo "   ✅ Installed $pkg."
    [ "$pkg" = "$DHIZUKU_PKG" ] && DHIZUKU_CONFIRMED=true

done < <(jq -r '.[] | "\(.pkg)\t\(.url)\t\(.checksum)"' "$JSON_FILE")

echo ""
echo "📋 INSTALL SUMMARY"
echo "   ---------------------"
for i in "${!RESULT_PKGS[@]}"; do
    echo "   ${RESULT_STATUSES[$i]} — ${RESULT_PKGS[$i]}"
done
echo "   ---------------------"

if [ ${#PROTECTED_PACKAGES[@]} -eq 0 ]; then
    echo "❌ Error: No valid packages found in $JSON_FILE." >&2
    exit 1
fi

# ---------------------------------------------------------
# 4. DHIZUKU DEVICE OWNER (IDEMPOTENT FIX)
# ---------------------------------------------------------
echo ""
echo "👑 Setting Dhizuku as Device Owner..."
if [ "$DHIZUKU_CONFIRMED" != true ]; then
    echo "   ⚠️  The pinned build of Dhizuku is not confirmed on the phone — Device Owner was not set."
    record_failure "set Dhizuku as Device Owner"
elif ! DPM_OUTPUT=$(adb shell dpm set-device-owner "$DHIZUKU_PKG/.server.DhizukuDAReceiver" 2>&1); then
    # Several different dpm errors contain the word "already", so read the
    # actual owner: the line after "Device Owner:" names its admin component.
    DEVICE_OWNER=$(adb shell dumpsys device_policy 2>/dev/null \
        | awk 'found { print $1; exit } /^ *Device Owner: *$/ { found = 1 }')
    if [ "$DEVICE_OWNER" = "admin=ComponentInfo{com.rosan.dhizuku/com.rosan.dhizuku.server.DhizukuDAReceiver}" ]; then
        echo "✅ Dhizuku is already the Device Owner. (Skipped)"
    else
        echo "❌ Failed to set Device Owner." >&2
        echo "$DPM_OUTPUT" >&2
        exit 1
    fi
else
    echo "✅ Dhizuku set as Device Owner successfully."
fi

# ---------------------------------------------------------
# 5. BULK FORCE-STOP & DISABLE PACKAGES
# ---------------------------------------------------------
echo ""
echo "🚫 Processing bulk package removal lists..."

DO_NOT_DISABLE=(
    "android"
    "com.android.systemui"
    "com.android.settings"
    "com.android.phone"
    "com.android.shell"
    "com.android.packageinstaller"
    "com.android.ext.services"
    "com.android.se"
    "com.android.providers.settings"
    "com.android.providers.telephony"
    "com.android.server.telecom"
    "com.android.providers.media"
    "com.android.providers.contacts"
    "com.android.providers.calendar"
    "com.android.providers.downloads"
    "com.android.externalstorage"
    "com.android.intentresolver"
)

BULK_RESULT_PKGS=()
BULK_RESULT_STATUSES=()
UNINSTALLED_COUNT=0
DISABLED_COUNT=0
SKIPPED_COUNT=0
ALREADY_COUNT=0
DUP_COUNT=0

# Snapshot current package state (cheap, single round-trip each). Without
# --user, pm can list the packages of every user. No phone has zero installed
# packages, so an empty list means it was not read; zero disabled is normal.
echo "   📋 Snapshotting current package state..."
PACKAGE_STATE_READ=false
if INSTALLED_LIST=$(adb shell pm list packages --user 0 2>/dev/null) \
   && grep -q '^package:' <<<"$INSTALLED_LIST" \
   && DISABLED_LIST=$(adb shell pm list packages -d --user 0 2>/dev/null); then
    PACKAGE_STATE_READ=true
    sed 's/^package://' <<<"$INSTALLED_LIST" > "$TMP_DIR/user0_installed.txt"
    sed 's/^package://' <<<"$DISABLED_LIST" > "$TMP_DIR/user0_disabled.txt"
fi

# ---------------------------------------------------------
# process_pkg_list <file> <mode>
#   mode = "uninstall" -> try `pm uninstall --user 0` first, fall back to disable
#   mode = "disable"   -> force-stop + `pm disable-user --user 0` only
# ---------------------------------------------------------
process_pkg_list() {
    local list_file="$1"
    local mode="$2"

    if [ ! -f "$list_file" ] || [ ! -r "$list_file" ]; then
        echo "   ⚠️  $list_file is not a readable file — its packages were not processed."
        record_failure "read $list_file"
        return 0
    fi

    # The second test keeps a last line that has no final newline.
    while IFS= read -r raw_pkg || [ -n "$raw_pkg" ]; do
        # Strip invisible Windows/Mac carriage returns
        raw_pkg="${raw_pkg%$'\r'}"

        # Strip "package:" prefix if you left them in the text file
        pkg="${raw_pkg#package:}"

        # Skip blank lines and comments; any other line must be a package name.
        if [[ "$raw_pkg" != *[![:space:]]* || "$raw_pkg" == "#"* ]]; then
            continue
        fi
        if [[ ! "$pkg" =~ ^[a-z0-9._]+$ ]]; then
            echo "   ⚠️  $list_file line is not a package name: $raw_pkg"
            record_failure "$list_file line is not a package name: $raw_pkg"
            continue
        fi

        # Dedupe across all lists (uninstall.txt takes precedence over packages.txt)
        if grep -qxF "$pkg" "$TMP_DIR/seen_pkgs.txt" 2>/dev/null; then
            BULK_RESULT_PKGS+=("$pkg")
            if [ "$mode" = "disable" ] && grep -qxF "$pkg" "$TMP_DIR/uninstall_handled.txt" 2>/dev/null; then
                echo "   ✅ Already handled by uninstall.txt: $pkg"
                BULK_RESULT_STATUSES+=("✅ already handled (uninstall.txt)")
            else
                echo "   🛑 DUPLICATE (skip): $pkg"
                BULK_RESULT_STATUSES+=("🛑 duplicate entry")
                DUP_COUNT=$((DUP_COUNT + 1))
            fi
            continue
        fi
        echo "$pkg" >> "$TMP_DIR/seen_pkgs.txt"

        skip=false
        for forbidden in "${DO_NOT_DISABLE[@]}" "${PROTECTED_PACKAGES[@]}"; do
            if [[ "$pkg" == "$forbidden" ]]; then
                echo "   🛑 SKIPPED (Protected/Critical): $pkg"
                skip=true
                break
            fi
        done

        if [[ "$skip" == true ]]; then
            BULK_RESULT_PKGS+=("$pkg")
            BULK_RESULT_STATUSES+=("🛑 skipped (protected/critical)")
            SKIPPED_COUNT=$((SKIPPED_COUNT + 1))
            continue
        fi

        # STATE CHECK 1: not installed for user 0 (already removed, or never present)
        if ! grep -qxF "$pkg" "$TMP_DIR/user0_installed.txt"; then
            echo "   ✅ Already removed (not installed for user 0): $pkg"
            BULK_RESULT_PKGS+=("$pkg")
            BULK_RESULT_STATUSES+=("✅ already removed")
            ALREADY_COUNT=$((ALREADY_COUNT + 1))
            continue
        fi

        # STATE CHECK 2: already disabled for user 0
        if grep -qxF "$pkg" "$TMP_DIR/user0_disabled.txt"; then
            echo "   ✅ Already disabled: $pkg"
            BULK_RESULT_PKGS+=("$pkg")
            BULK_RESULT_STATUSES+=("✅ already disabled")
            ALREADY_COUNT=$((ALREADY_COUNT + 1))
            continue
        fi

        if [ "$mode" = "uninstall" ]; then
            echo "   ⏱ [$mode] $pkg"

            # STEP 1: Attempt user-level uninstall first
            UNINSTALL_OUTPUT=$(adb shell pm uninstall --user 0 "$pkg" </dev/null 2>&1)
            UNINSTALL_EXIT=$?
            if [ $UNINSTALL_EXIT -eq 0 ] && echo "$UNINSTALL_OUTPUT" | grep -qi "success"; then
                echo "   ✅ Uninstalled (user 0): $pkg"
                BULK_RESULT_PKGS+=("$pkg")
                BULK_RESULT_STATUSES+=("✅ uninstalled (user 0)")
                UNINSTALLED_COUNT=$((UNINSTALLED_COUNT + 1))
                continue
            fi
            echo "   ⚠️  Uninstall failed — falling back to force-stop + disable: $pkg"
        else
            echo "   ⏱ [$mode] $pkg"
        fi

        # KILL IT FIRST
        adb shell am force-stop "$pkg" </dev/null 2>/dev/null

        # THEN DISABLE IT
        if DISABLE_OUTPUT=$(adb shell pm disable-user --user 0 "$pkg" </dev/null 2>&1) && echo "$DISABLE_OUTPUT" | grep -qi "new state"; then
            echo "   ✅ Disabled: $pkg"
            BULK_RESULT_PKGS+=("$pkg")
            BULK_RESULT_STATUSES+=("✅ disabled")
            DISABLED_COUNT=$((DISABLED_COUNT + 1))
        else
            echo "   ⚠️  Disable failed for $pkg:"
            echo "   $DISABLE_OUTPUT" | sed 's/^/   /'
            BULK_RESULT_PKGS+=("$pkg")
            BULK_RESULT_STATUSES+=("❌ disable failed")
            record_failure "disable $pkg"
        fi

    done < "$list_file"
}

if [ "$PACKAGE_STATE_READ" = true ]; then
    echo "   ═══════════════════════════════════════════"
    echo "   📦 uninstall.txt (attempt uninstall, else disable)"
    echo "   ═══════════════════════════════════════════"
    process_pkg_list "uninstall.txt" "uninstall"

    echo "   ═══════════════════════════════════════════"
    echo "   📦 packages.txt (force-stop + disable only)"
    echo "   ═══════════════════════════════════════════"
    process_pkg_list "packages.txt" "disable"
else
    echo "   ⚠️  Could not read the package list from the phone — no package was removed or disabled."
    record_failure "read the package list from the phone"
fi

echo ""
echo "📋 PACKAGE REMOVAL SUMMARY"
echo "   ---------------------"
for i in "${!BULK_RESULT_PKGS[@]}"; do
    echo "   ${BULK_RESULT_STATUSES[$i]} — ${BULK_RESULT_PKGS[$i]}"
done
echo "   ---------------------"
echo "   Totals — Removed this run: $UNINSTALLED_COUNT | Disabled this run: $DISABLED_COUNT | Already handled: $ALREADY_COUNT | Duplicates: $DUP_COUNT | Skipped (protected): $SKIPPED_COUNT"

# ---------------------------------------------------------
# 6. KILL RADIOS & TWEAK SETTINGS
# ---------------------------------------------------------
echo ""
echo "📡 Disabling radios and adjusting settings..."
run_defensive adb shell svc wifi disable
run_defensive adb shell svc bluetooth disable
run_defensive adb shell svc data disable
run_defensive adb shell svc nfc disable

# Trigger actual Airplane Mode
run_defensive adb shell cmd connectivity airplane-mode enable

# Disable Background Scanning
run_defensive adb shell settings put global wifi_scan_always_enabled 0
run_defensive adb shell settings put global ble_scan_always_enabled 0

# ---------------------------------------------------------
# 7. MOTOROLA PANEL SWITCH (MODEL-SPECIFIC, IDEMPOTENT)
# ---------------------------------------------------------
# Motorola's "Allow control center access on lock screen" switch
# (Settings → Home & lock screen → Control center) leaves quick settings
# reachable on the lock screen before credentials are entered. It must be
# OFF so nothing in the control center (radios, airplane mode, etc.) can
# be toggled from the lock screen. Motorola keeps this setting out of the
# public SettingsProvider namespace — it has no ADB-accessible key on
# unrooted devices — so the only way to flip it is through the UI. On some
# Motorola models (e.g. Moto G45) the switch lives in a SystemUI settings
# activity rather than the Settings app, so open that activity directly
# and tap the switch off if it is enabled. Coordinates target the G45's
# default layout; harmless no-op on other models. Other vendors may have
# similar lock-screen quick-settings keys; the same pattern (match the
# model, open the vendor settings activity, dump, toggle) can be extended
# per phone.
if ! MOTO_MODEL=$(adb shell getprop ro.product.model 2>/dev/null) || [ -z "$MOTO_MODEL" ]; then
    echo "   ⚠️  Could not read the phone model — control center lock screen access was not checked."
    record_failure "read the phone model"
elif [[ "$MOTO_MODEL" =~ [gG]45 ]]; then
    echo ""
    echo "📲 $MOTO_MODEL detected — checking control center lock screen access..."
    if adb shell am start -n com.android.systemui/com.motorola.systemui.prc.settings.PanelViewSettingActivity >/dev/null 2>&1; then
        sleep 0.8
        PANEL_STATE=$(read_panel_switch)
        if [ "$PANEL_STATE" = on ]; then
            # The tap counts only if the switch then reads as off.
            if adb shell input tap 618 1387 && sleep 0.8 && [ "$(read_panel_switch)" = off ]; then
                echo "   ✅ Control center lock screen access was ENABLED — toggled OFF."
            else
                echo "   ⚠️  Control center lock screen access was ENABLED and is not confirmed off. Turn it off on"
                echo "   the phone: Settings → Home & lock screen → Control center."
                record_failure "turn off control center lock screen access"
            fi
        elif [ "$PANEL_STATE" = off ]; then
            echo "   ⏭️  Control center lock screen access already DISABLED — no action taken."
        else
            echo "   ⚠️  Could not read the control center lock screen switch. Check that it is off on the"
            echo "   phone: Settings → Home & lock screen → Control center."
            record_failure "read the control center lock screen switch"
        fi
    else
        echo "   ⚠️  Could not open the control center settings activity — skipping."
        record_failure "open the control center settings activity"
    fi
else
    echo "   ⏭️  Not a Moto G45 — skipping control center lock screen check."
fi

# ---------------------------------------------------------
# 8. TURN OFF USB DEBUGGING (LAST STEP)
# ---------------------------------------------------------
# Developer options goes first: adb_enabled is switched off last, because
# adb cannot be reached after that.
run_defensive adb shell settings put global development_settings_enabled 0
disable_usb_debugging

echo ""
if [ ${#MANUAL_STEPS[@]} -gt 0 ]; then
    echo "👉 Still to do by hand:"
    for step in "${MANUAL_STEPS[@]}"; do
        echo "   $step"
    done
fi
if [ "$ANY_FAILURE" -eq 1 ]; then
    echo "⚠️  Completed with errors — see the install summary above. Failed steps:"
    for step in "${FAILED_STEPS[@]}"; do
        echo "   ❌ $step"
    done
    exit 1
fi
echo "🎉 No step failed. Finish with the manual step above."