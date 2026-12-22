#!/usr/bin/env bash
# Tests for check-pins.sh with a fake gh that serves canned release JSON.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
fails=0

S4_URL=https://github.com/al-shukran/s4/releases/download/v9.9.9/s4-v9.9.9.apk
S4_SUM=sha256:$(printf 'a%.0s' {1..64})
AG_URL=https://github.com/al-shukran/airgate/releases/download/v8.8.8/airgate-v8.8.8-release.apk
AG_SUM=sha256:$(printf 'b%.0s' {1..64})

mkdir -p "$t/rel/al-shukran"
printf '{"tag_name":"v9.9.9","assets":[{"browser_download_url":"%s","digest":"%s"}]}' "$S4_URL" "$S4_SUM" > "$t/rel/al-shukran/s4"
printf '{"tag_name":"v8.8.8","assets":[{"browser_download_url":"%s","digest":"%s"}]}' "$AG_URL" "$AG_SUM" > "$t/rel/al-shukran/airgate"

# Fake gh: "gh api repos/<owner>/<repo>/releases/latest" prints the canned JSON;
# with GH_OFFLINE set it fails like gh without a network.
cat > "$t/gh" <<EOF
#!/usr/bin/env bash
[[ -n "\${GH_OFFLINE:-}" ]] && { echo "error connecting to api.github.com" >&2; exit 1; }
r="\${2#repos/}"; r="\${r%/releases/latest}"
cat "$t/rel/\$r"
EOF
chmod +x "$t/gh"

apps() { # apps <s4 name> <s4 url> <s4 sum>
    printf '[{"name":"Dhizuku v2.12","pkg":"com.rosan.dhizuku","url":"https://example.invalid/x.apk","checksum":"sha256:00"},
{"name":"%s","pkg":"com.s4","url":"%s","checksum":"%s"},
{"name":"Airgate v8.8.8","pkg":"com.airgate","url":"%s","checksum":"%s"}]' "$1" "$2" "$3" "$AG_URL" "$AG_SUM" > "$t/apps.json"
}

# expect <name> <exit code> <output pattern> [env...]
expect() {
    local name=$1 want=$2 pattern=$3; shift 3
    out=$(env -u CI GH="$t/gh" "$@" bash "$here/check-pins.sh" "$t/apps.json" 2>&1); got=$?
    if [[ $got -eq $want ]] && grep -q -- "$pattern" <<<"$out"; then
        echo "PASS $name"
    else
        echo "FAIL $name: exit $got (want $want), output:"; sed 's/^/  /' <<<"$out"; fails=1
    fi
}

apps "S4 v9.9.9" "$S4_URL" "$S4_SUM"
expect "latest pins pass" 0 "OK: com.airgate pins al-shukran/airgate v8.8.8"

apps "S4 v9.9.8" "${S4_URL//9.9.9/9.9.8}" "$S4_SUM"
expect "older release fails" 1 "not an asset of the latest al-shukran/s4 release v9.9.9"

apps "S4 v9.9.9" "${S4_URL/al-shukran/heyaibi}" "$S4_SUM"
expect "old owner URL fails" 1 "not an asset of the latest"

apps "S4 v9.9.9" "$S4_URL" "sha256:$(printf 'c%.0s' {1..64})"
expect "wrong checksum fails" 1 "differs from the al-shukran/s4 v9.9.9 asset digest"

apps "S4 v9.9.8" "$S4_URL" "$S4_SUM"
expect "stale name fails" 1 'does not end with the release tag v9.9.9'

apps "S4 v9.9.9" "$S4_URL" "$S4_SUM"
expect "offline skips locally" 0 "SKIP: cannot read the latest release" GH_OFFLINE=1
expect "offline fails in CI" 1 "cannot be skipped in CI" GH_OFFLINE=1 CI=true
expect "missing gh skips locally" 0 "SKIP: gh is not installed" GH=/nonexistent/gh
expect "missing gh fails in CI" 1 "cannot be skipped in CI" GH=/nonexistent/gh CI=true

jq 'map(select(.pkg != "com.airgate"))' "$t/apps.json" > "$t/a" && mv "$t/a" "$t/apps.json"
expect "missing entry fails" 1 "com.airgate must appear exactly once"

[[ $fails -eq 0 ]] && echo "check-pins-test: all passed"
exit "$fails"
