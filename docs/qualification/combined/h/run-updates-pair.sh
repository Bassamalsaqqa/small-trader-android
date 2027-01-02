#!/usr/bin/env bash
set -euo pipefail
umask 077
root=$(dirname "$(realpath "$0")")
export PAIRED_ASSISTANT_UPDATES=fcbea43579eb31425353c8f5f1a7f897297d918f6672f1a10c6f5a1fbf9e27c8
test "$(sha256sum contracts/assistant/updates/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_UPDATES"
(cd contracts/assistant/updates/v1 && sha256sum -c --status manifest.sha256)
exec bash "$root/run-records-pair.sh" "$@"
