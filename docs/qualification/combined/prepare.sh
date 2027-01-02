#!/usr/bin/env bash
# Offline reconstruction only. Does not check out a branch or open a database.
set -euo pipefail
umask 077
here=$(dirname "$(realpath "$0")")
cd "$(git -C "$here" rev-parse --show-toplevel)"
out=$(realpath -m "${1:?new absolute output directory}")
mkdir -m 700 "$out"
base=3607dc9391e5c0c478ac1ed55cf0521d9a84f5e5
visual=1951cb1e6a9088700fac3bce4063943250a152c5
caption=90c50afa95000adbc159a41480d380f05ce64c29
tree=$(git merge-tree --write-tree "$base" "$visual")
git diff --no-color --no-ext-diff --abbrev=7 "$base" "$caption" > "$out/caption.patch"
(cd "$out" && echo '15b5a2fc01b891e82b00e0d2351eabdad8f7f23871ae86dcf572e77dbd1576d4  caption.patch' | sha256sum -c -)
export GIT_INDEX_FILE="$out/disposable.index"
git read-tree "$tree"
git apply --cached "$out/caption.patch"
test "$(git write-tree)" = d7954d936cc2ef8cec0566889eb653f5607f7e58
unset GIT_INDEX_FILE
cp -R "$here/h" "$out/h"
git archive "$base:tools/paired" | tar -x -C "$out/h/driver"
mkdir "$out/tmp"
cd "$out/h"
patch --batch --fuzz=0 -p1 < "$here/driver.patch"
sha256sum -c --status harness.sha256
for file in *.sh; do bash -n "$file"; done
for file in driver/*.php; do php -l "$file" >/dev/null; done
echo 'Android tree and portable harness verified'
