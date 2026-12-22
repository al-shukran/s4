#!/usr/bin/env bash
# Tests for verify-release.sh with fake aapt and apksigner, run on copies of the
# script outside git and in new git repositories.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
t=$(mktemp -d)
t=$(cd "$t" && pwd -P)
trap 'rm -rf "$t"' EXIT
fails=0

# Only the repositories made here count, with no user or system git settings.
unset $(git rev-parse --local-env-vars) VERIFY_ALLOW_UNCHECKED_COMMIT
export GIT_CEILING_DIRECTORIES="$t" GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid

copy() { # copy <dir>: the script and the pinned key, under $t/<dir>
    mkdir -p "$t/$1/tools/release"
    cp "$here/verify-release.sh" "$here/signing-cert.sha256" "$t/$1/tools/release/"
}
repo() { # repo <dir>: a copy committed in its own repository; sets head
    copy "$1"
    git -C "$t/$1" init -q
    git -C "$t/$1" add .
    git -C "$t/$1" commit -qm test
    head=$(git -C "$t/$1" rev-parse HEAD)
}

other=0123456789abcdef0123456789abcdef01234567
key=$(tr -d '[:space:]' < "$here/signing-cert.sha256")
echo "not a real APK" > "$t/app.apk"
apk_sum=$(shasum -a 256 "$t/app.apk" | cut -d' ' -f1)

# The fake tools print what build-tools 36.0.0 prints for a release APK.
# STUB_COMMIT is the APK's commit; STUB_PERMISSIONS and STUB_CERTS, when set,
# replace the permission dump and the certificate lines.
mkdir "$t/build-tools"
cat > "$t/build-tools/aapt" <<'EOF'
#!/bin/sh
if [ "$2" != permissions ]; then
    echo 'A: android:name(0x01010003)="com.s4.source_commit" (Raw: "com.s4.source_commit")'
    echo "A: android:value(0x01010024)=\"$STUB_COMMIT\" (Raw: \"$STUB_COMMIT\")"
elif [ "${STUB_PERMISSIONS+set}" ]; then
    printf '%s' "$STUB_PERMISSIONS"
else
    echo "package: com.s4"
    echo "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'"
    echo "permission: com.s4.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    echo "uses-permission: name='com.s4.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'"
fi
EOF
cat > "$t/build-tools/apksigner" <<EOF
#!/bin/sh
if [ "\${STUB_CERTS+set}" ]; then
    printf '%s\\n' "\$STUB_CERTS"
else
    echo "Signer #1 certificate DN: CN=S4, OU=S4, O=S4, C=US"
    echo "Signer #1 certificate SHA-256 digest: $key"
    echo "Signer #1 certificate SHA-1 digest: 0000000000000000000000000000000000000000"
fi
EOF
mkdir "$t/bad-shasum"
printf '#!/bin/sh\nexit 1\n' > "$t/bad-shasum/shasum"
chmod +x "$t/build-tools/aapt" "$t/build-tools/apksigner" "$t/bad-shasum/shasum"

run() { # run <dir> <apk commit> [env...]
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
refused() { # refused <reason>: a failure for that reason, with no provenance record
    [[ $got -ne 0 ]] && grep -qF -- "$1" <<<"$out" && ! has "== provenance =="
}
allowed() {
    [[ $got -eq 0 ]] && has "source commit not checked: not a git checkout" &&
        has "source-commit: $other (not checked: not a git checkout)"
}
no_checkout="source commit not checked: not a git checkout"

# Outside a git checkout.
copy plain
run plain "$other"
check "outside a git checkout the check fails" refused "$no_checkout"
run plain "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=0
check "outside a git checkout only the value 1 allows an unchecked commit" refused "$no_checkout"
run plain "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=1
check "when allowed, the provenance record says the commit was not checked" allowed

# A clean checkout of the APK's commit.
repo clean
expected="== permissions ==
android.permission.RECEIVE_BOOT_COMPLETED
com.s4.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
== signature ==
signer SHA-256: $key (S4 release key)
== source commit ==
built from commit $head
== provenance ==
apk: app.apk
apk-sha256: $apk_sum
signer-sha256: $key
source-commit: $head"
run clean "$head"
check "in a clean checkout of the APK's commit the output is complete" test "$got:$out" = "0:$expected"
run clean "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=1
check "in a checkout another commit fails, whatever the opt-in" refused "was built from $other"

# Permissions.
run clean "$head" STUB_PERMISSIONS=
check "an empty permission dump fails" refused "permissions were not read"
run clean "$head" STUB_PERMISSIONS="package: com.s4
uses-permission: android.permission.INTERNET
"
check "a permission line in another format fails" refused "unrecognised aapt output"

# Signer.
run clean "$head" STUB_CERTS="Signer #1 certificate SHA-256 digest: $key
Signer (minSdkVersion=24, maxSdkVersion=32) certificate SHA-256 digest: $other$other"
check "every signer certificate line counts" refused "expected exactly one signer"
repo no-pin
: > "$t/no-pin/tools/release/signing-cert.sha256"
git -C "$t/no-pin" commit -qam "empty pin"
run no-pin "$(git -C "$t/no-pin" rev-parse HEAD)" STUB_CERTS=
check "a pinned key that is not a SHA-256 fails" refused "does not hold a SHA-256"

# The state of the checkout.
repo bad-index
cp "$t/app.apk" "$t/bad-index/.git/index"
run bad-index "$head"
check "a failing git status fails" refused "git status failed"

repo untracked
git -C "$t/untracked" config status.showUntrackedFiles no
echo new > "$t/untracked/new-file"
run untracked "$head"
check "an untracked file fails when git is set to hide it" refused "uncommitted changes"

for flag in assume-unchanged skip-worktree; do
    repo "$flag"
    git -C "$t/$flag" update-index "--$flag" tools/release/signing-cert.sha256
    echo >> "$t/$flag/tools/release/signing-cert.sha256"
    run "$flag" "$head"
    check "a changed file marked $flag fails" refused "does not watch every file"
done

repo monitored
printf '#!/bin/sh\nprintf "token\\0"\n' > "$t/fsmonitor"
chmod +x "$t/fsmonitor"
git -C "$t/monitored" config core.fsmonitor "$t/fsmonitor"
git -C "$t/monitored" status >/dev/null
git -C "$t/monitored" status >/dev/null
echo >> "$t/monitored/tools/release/signing-cert.sha256"
run monitored "$head"
check "a change that a file system monitor does not report fails" refused "uncommitted changes"

repo replaced
echo >> "$t/replaced/tools/release/signing-cert.sha256"
git -C "$t/replaced" add .
git -C "$t/replaced" replace "$head" "$(git -C "$t/replaced" commit-tree -m other "$(git -C "$t/replaced" write-tree)")"
run replaced "$head"
check "a replace ref does not hide a change" refused "uncommitted changes"

# The repository must be the one whose top the script is in.
repo parent
echo "ignored/" > "$t/parent/.gitignore"
git -C "$t/parent" add .gitignore
git -C "$t/parent" commit -qm ignore
copy parent/ignored
run parent/ignored "$(git -C "$t/parent" rev-parse HEAD)"
check "a copy below the top of another checkout is not compared with it" refused "$no_checkout"

repo elsewhere
repo moved
git -C "$t/moved" config core.worktree "$t/elsewhere"
git -C "$t/elsewhere" rev-parse HEAD >/dev/null
run moved "$head"
check "a repository whose work tree is elsewhere is not compared" refused "$no_checkout"

run plain "$head" GIT_DIR="$t/moved/.git"
check "GIT_DIR does not turn a plain copy into a checkout" refused "$no_checkout"

# The provenance record.
run clean "$(git -C "$t/clean" rev-parse HEAD)" PATH="$t/bad-shasum:$PATH"
check "a failing shasum fails" test "$got" -ne 0

exit $fails
