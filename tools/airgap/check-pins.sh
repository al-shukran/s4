#!/usr/bin/env bash
# Fails when airgap/apps.json does not pin the latest published GitHub
# release of S4 or Airgate (URL, checksum and version in the name).
#
# It compares with the latest published release, not with the version in
# gradle.properties, so master stays green between a version bump and the
# release that publishes it. Without gh or a network it skips locally and
# fails in CI (CI is set).
#
# Usage: tools/airgap/check-pins.sh [path/to/apps.json]
set -euo pipefail

apps_json="${1:-$(cd "$(dirname "$0")/../.." && pwd)/airgap/apps.json}"
GH="${GH:-gh}"

unavailable() {
    if [[ -n "${CI:-}" ]]; then
        echo "FAIL: $1; the pin check cannot be skipped in CI" >&2
        exit 1
    fi
    echo "SKIP: $1; the pin check runs in CI"
    exit 0
}

command -v "$GH" >/dev/null 2>&1 || unavailable "gh is not installed"

status=0
while read -r pkg repo; do
    entries=$(jq -c --arg p "$pkg" '[.[] | select(.pkg == $p)]' "$apps_json")
    if [[ $(jq length <<<"$entries") -ne 1 ]]; then
        echo "FAIL: $pkg must appear exactly once in $apps_json" >&2
        status=1
        continue
    fi
    name=$(jq -r '.[0].name' <<<"$entries")
    url=$(jq -r '.[0].url' <<<"$entries")
    checksum=$(jq -r '.[0].checksum' <<<"$entries")

    release=$("$GH" api "repos/$repo/releases/latest" 2>/dev/null) \
        || unavailable "cannot read the latest release of $repo"
    tag=$(jq -r '.tag_name' <<<"$release")
    digest=$(jq -r --arg u "$url" '.assets[] | select(.browser_download_url == $u) | .digest' <<<"$release")

    if [[ -z "$digest" ]]; then
        echo "FAIL: $pkg pins $url, which is not an asset of the latest $repo release $tag" >&2
        status=1
    elif [[ "$checksum" != "$digest" ]]; then
        echo "FAIL: $pkg checksum $checksum differs from the $repo $tag asset digest $digest" >&2
        status=1
    elif [[ "$name" != *" $tag" ]]; then
        echo "FAIL: $pkg name \"$name\" does not end with the release tag $tag" >&2
        status=1
    else
        echo "OK: $pkg pins $repo $tag"
    fi
done <<'EOF'
com.s4 al-shukran/s4
com.airgate al-shukran/airgate
EOF
exit "$status"
