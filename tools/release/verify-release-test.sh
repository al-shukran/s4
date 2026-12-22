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

copy() { # copy <dir>: the script, the pinned key and a data file, under $t/<dir>
    mkdir -p "$t/$1/tools/release"
    cp "$here/verify-release.sh" "$here/signing-cert.sha256" "$t/$1/tools/release/"
    echo original > "$t/$1/data"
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
# replace the permission dump and the certificate lines; STUB_REPEAT adds that
# many copies of one permission line.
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
    i=0
    while [ "$i" -lt "${STUB_REPEAT:-0}" ]; do
        echo "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'"
        i=$((i + 1))
    done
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
# Tools that fail, put first in PATH by a test.
mkdir "$t/bad-shasum" "$t/empty-shasum" "$t/bad-git"
printf '#!/bin/sh\nexit 1\n' > "$t/bad-shasum/shasum"
printf '#!/bin/sh\nexit 0\n' > "$t/empty-shasum/shasum"
printf '#!/bin/sh\nexit 127\n' > "$t/bad-git/git"
chmod +x "$t/build-tools/aapt" "$t/build-tools/apksigner" "$t/bad-shasum/shasum" "$t/empty-shasum/shasum" "$t/bad-git/git"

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
        echo "FAIL $name: exit $got, output ends:"; tail -n 6 <<<"$out" | sed 's/^/  /'; fails=1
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
clean_head=$head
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
changed() { # changed <dir>: the data file of that checkout now differs from HEAD
    echo more >> "$t/$1/data"
}
same_size_and_time() { # same_size_and_time <dir>: change one byte, keep size and time
    touch -t 202001010000 "$t/$1/data"
    git -C "$t/$1" update-index --refresh -q
    printf X | dd of="$t/$1/data" bs=1 count=1 conv=notrunc 2>/dev/null
    touch -t 202001010000 "$t/$1/data"
}
dirty="this checkout has uncommitted changes"

for setting in core.trustctime=false core.checkStat=minimal; do
    repo "$setting"
    git -C "$t/$setting" config "${setting%=*}" "${setting#*=}"
    same_size_and_time "$setting"
    run "$setting" "$head"
    check "a change that keeps size and time fails with $setting" refused "$dirty"
done

for flag in assume-unchanged skip-worktree; do
    repo "$flag"
    git -C "$t/$flag" update-index "--$flag" data
    changed "$flag"
    run "$flag" "$head"
    check "a changed file marked $flag fails" refused "$dirty"
done

repo ignore-stat
git -C "$t/ignore-stat" config core.ignoreStat true
git -C "$t/ignore-stat" update-index --really-refresh -q
changed ignore-stat
run ignore-stat "$head"
check "a changed file fails with core.ignoreStat" refused "$dirty"

repo sparse
git -C "$t/sparse" sparse-checkout set tools
echo changed > "$t/sparse/data"
run sparse "$head"
check "a changed file outside a sparse checkout fails" refused "$dirty"

repo monitored
printf '#!/bin/sh\nprintf "token\\0"\n' > "$t/fsmonitor"
chmod +x "$t/fsmonitor"
git -C "$t/monitored" config core.fsmonitor "$t/fsmonitor"
git -C "$t/monitored" status >/dev/null
git -C "$t/monitored" status >/dev/null
changed monitored
run monitored "$head"
check "a change that a file system monitor does not report fails" refused "$dirty"

repo untracked
git -C "$t/untracked" config status.showUntrackedFiles no
echo new > "$t/untracked/new-file"
run untracked "$head"
check "an untracked file fails when git is set to hide it" refused "$dirty"

repo replaced
changed replaced
git -C "$t/replaced" add .
git -C "$t/replaced" replace "$head" "$(git -C "$t/replaced" commit-tree -m other "$(git -C "$t/replaced" write-tree)")"
run replaced "$head"
check "a replace ref does not hide a change" refused "$dirty"

repo module
repo super
git -C "$t/super" -c protocol.file.allow=always submodule add -q "$t/module" module 2>/dev/null
git -C "$t/super" commit -qm module
git -C "$t/super" config diff.ignoreSubmodules all
changed super/module
run super "$(git -C "$t/super" rev-parse HEAD)"
check "a changed submodule fails when git is set to ignore it" refused "$dirty"

repo locked
mkdir "$t/locked/folder"
echo new > "$t/locked/folder/file"
chmod 000 "$t/locked/folder"
run locked "$head"
chmod 700 "$t/locked/folder"
check "a folder git cannot open fails" refused "could not open directory"

repo bad-config
git -C "$t/bad-config" config diff.renameLimit not-a-number
run bad-config "$head"
check "a failing git status fails" refused "git could not compare the checkout"

repo no-tree
tree=$(git -C "$t/no-tree" rev-parse 'HEAD^{tree}')
rm -f "$t/no-tree/.git/objects/${tree:0:2}/${tree:2}"
run no-tree "$head"
check "a failing git read-tree fails" refused "git could not compare the checkout"

# The repository must be the one whose top the script is in.
repo parent
echo "ignored/" > "$t/parent/.gitignore"
git -C "$t/parent" add .gitignore
git -C "$t/parent" commit -qm ignore
copy parent/ignored
run parent/ignored "$(git -C "$t/parent" rev-parse HEAD)"
check "a copy below the top of another checkout is not compared with it" refused "$no_checkout"

run plain "$clean_head" GIT_DIR="$t/clean/.git"
check "GIT_DIR does not turn a plain copy into a checkout" refused "$no_checkout"

# A checkout that cannot be checked fails, whatever the opt-in.
unusable="source commit not checked: git cannot check this checkout"

repo elsewhere
repo moved
git -C "$t/moved" config core.worktree "$t/elsewhere"
run moved "$head" VERIFY_ALLOW_UNCHECKED_COMMIT=1
check "a repository whose work tree is elsewhere fails, whatever the opt-in" refused "$unusable"

repo bad-head
echo not-a-ref > "$t/bad-head/.git/HEAD"
run bad-head "$head" VERIFY_ALLOW_UNCHECKED_COMMIT=1
check "a checkout git cannot read fails, whatever the opt-in" refused "$unusable"

run plain "$other" VERIFY_ALLOW_UNCHECKED_COMMIT=1 PATH="$t/bad-git:$PATH"
check "without a git that runs the check fails, whatever the opt-in" refused "$unusable"

# A step that cannot run fails. bash reads BASH_ENV first: from the echo of the
# permissions on, no file can be written, so the loop cannot get its long input.
cat > "$t/no-loop-input" <<'EOF'
trap '' XFSZ
trap 'if [[ $BASH_COMMAND == "echo \"\$permissions\"" ]]; then ulimit -f 0; fi' DEBUG
EOF
run clean "$clean_head" BASH_ENV="$t/no-loop-input" STUB_REPEAT=2000
check "a permission loop that cannot run fails" refused "the permissions were not checked"

run clean "$clean_head" PATH="$t/bad-shasum:$PATH"
check "a failing shasum fails" refused "shasum failed"
run clean "$clean_head" PATH="$t/empty-shasum:$PATH"
check "a shasum that prints no hash fails" refused "shasum gave no SHA-256"

exit $fails
