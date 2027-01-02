set -euo pipefail
umask 077
h=$(dirname "$(realpath "$0")")
cd "$h/../android"
a=$(realpath "$h/../account")
native=${1:?disposable Android commit}
web=${2:?disposable Account commit}
upstream() {
 test "$(git -C "$1" ls-remote origin "refs/heads/$2" | cut -f1)" = "$3"
}
verify_sources() {
 test "$(git rev-parse HEAD)" = "$native"
 test "$(git -C "$a" rev-parse HEAD)" = "$web"
 test "$(git rev-parse HEAD^{tree})" = d7954d936cc2ef8cec0566889eb653f5607f7e58
 test "$(git -C "$a" rev-parse HEAD^{tree})" = d74af9b1a6d4bb779ec30654dbc41ec211cf9336
 test -z "$(git status --porcelain)"
 test -z "$(git -C "$a" status --porcelain)"
 (cd "$h" && sha256sum -c --status harness.sha256)
 test "$(git rev-parse HEAD:contracts/assistant)" = 2d3dfd679d6c91d63caa8a75a0adce1b6608f249
 test "$(git -C "$a" rev-parse HEAD:contracts/assistant)" = 2d3dfd679d6c91d63caa8a75a0adce1b6608f249
 diff -qr contracts/assistant "$a/contracts/assistant"
 (cd contracts/assistant/sale_reselect/v1 && echo '24093b88359175df6b25bbadfd6bff577adf49530d51f8d289801dbe2fd11c00  manifest.sha256' | sha256sum -c --status && sha256sum -c --status manifest.sha256)
}
check_heads() {
 A=${ANDROID_ORIGIN_CHECKOUT:?}
 W=${ACCOUNT_ORIGIN_CHECKOUT:?}
 upstream "$A" feat/assistant-v2-android 3607dc9391e5c0c478ac1ed55cf0521d9a84f5e5
 upstream "$A" feat/ink-jade-android-42 1951cb1e6a9088700fac3bce4063943250a152c5
 upstream "$W" feat/assistant-v2-profiles 2e0d716dfff71545d5afe1d3d635efc492f5d2ca
 upstream "$W" t3/web-150-implement-ink-jade-v2-in-the f535b35a69edd72a0530731c1c6d11a0a714c78e
}
verify_sources
check_heads
exec 9>/tmp/small-trader-heavy.lock
flock -x 9
verify_sources
check_heads
# Keep the supervisor and its child in the same lock lifetime. A normal
# termination signal must not let the next job start before DB teardown.
trap 'echo "Shutdown requested. Confirm database teardown before RELEASE." >&2' INT HUP TERM
echo HELD
code=1
if read -r step && [ "$step" = START ]; then
 (
    set -e
    verify_sources
    check_heads
    exec bash "$h/run-choice-pair.sh" "$web" "$native"
 ) &
 pid=$!
 while true; do
    code=0
    wait "$pid" || code=$?
    if ! kill -0 "$pid" 2>/dev/null; then break; fi
 done
fi
echo "STOP $code"
until read -r step && [ "$step" = RELEASE ]; do sleep 1 || :; done
verify_sources
exit "$code"
