#!/usr/bin/env bash
# Tests for verify-release.sh with fake aapt and apksigner, run on a copy of the
# script outside git and on a copy inside a new git repository.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
t=$(mktemp -d)
t=$(cd "$t" && pwd -P)
trap 'rm -rf "$t"' EXIT
fails=0

# Only the repositories made here count, with no user or system git settings.
unset GIT_DIR GIT_WORK_TREE VERIFY_ALLOW_UNCHECKED_COMMIT
export GIT_CEILING_DIRECTORIES="$t" GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1

for d in plain repo; do
    mkdir -p "$t/$d/tools/release"
    cp "$here/verify-release.sh" "$here/signing-cert.sha256" "$t/$d/tools/release/"
done
git -C "$t/repo" init -q
git -C "$t/repo" add .
git -C "$t/repo" -c user.name=test -c user.email=test@example.invalid commit -qm test
head=$(git -C "$t/repo" rev-parse HEAD)
other=0123456789abcdef0123456789abcdef01234567
key=$(tr -d '[:space:]' < "$here/signing-cert.sha256")

echo "not a real APK" > "$t/app.apk"
apk_sum=$(shasum -a 256 "$t/app.apk" | cut -d' ' -f1)

# The fake APK names the commit in STUB_COMMIT.
mkdir "$t/build-tools"
cat > "$t/build-tools/aapt" <<'EOF'
#!/bin/sh
if [ "$2" = permissions ]; then
    echo "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'"
else
    echo 'A: android:name(0x01010003)="com.s4.source_commit" (Raw: "com.s4.source_commit")'
    echo "A: android:value(0x01010024)=\"$STUB_COMMIT\" (Raw: \"$STUB_COMMIT\")"
fi
EOF
cat > "$t/build-tools/apksigner" <<EOF
#!/bin/sh
echo "Signer #1 certificate SHA-256 digest: $key"
EOF
chmod +x "$t/build-tools/aapt" "$t/build-tools/apksigner"

run() { # run <plain|repo> <apk commit> [env...]
    local dir=$1 commit=$2; shift 2
    out=$(env STUB_COMMIT="$commit" "$@" bash "$t/$dir/tools/release/verify-release.sh" "$t/app.apk" "$t/build-tools" 2>&1)
    got=$?
}

check() { # check <name> <test command...>
    local name=$1; shift
    if "$@"; then
        echo "PASS $name"
    else
        echo "FAIL $name: exit $got, output:"; sed 's/^/  /' <<<"$out"; fails=1
    fi
}

has() { grep -qxF -- "$1" <<<"$out"; }
refused() {
    [[ $got -ne 0 ]] && has "verify-release: FAIL: source commit not checked: not a git checkout" && ! has "== provenance =="
}
allowed() {
    [[ $got -eq 0 ]] && has "source commit not checked: not a git checkout" &&
        has "source-commit: $other (not checked: not a git checkout)"
}
rejects_other_commit() {
    [[ $got -ne 0 ]] && grep -q "was built from $other" <<<"$out"
}

run plain "$other"
check "outside a git checkout the check fails" refused

run plain "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=0
check "outside a git checkout only the value 1 allows an unchecked commit" refused

run plain "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=1
check "when allowed, the provenance record says the commit was not checked" allowed

expected="== permissions ==
android.permission.RECEIVE_BOOT_COMPLETED
== signature ==
signer SHA-256: $key (S4 release key)
== source commit ==
built from commit $head
== provenance ==
apk: app.apk
apk-sha256: $apk_sum
signer-sha256: $key
source-commit: $head"
run repo "$head"
check "in a clean checkout of the APK's commit the output is complete" test "$got:$out" = "0:$expected"

run repo "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=1
check "in a checkout another commit fails, whatever the opt-in" rejects_other_commit

exit $fails
