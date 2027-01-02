#!/usr/bin/env bash
set -euo pipefail
umask 077
root=$(dirname "$(realpath "$0")")
export PAIRED_ASSISTANT_DRAFTS=d9b4c173698267625f5667c196155ca12031814a2c536a1aeef25f3256ffe900
test "$(sha256sum contracts/assistant/drafts/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_DRAFTS"
(cd contracts/assistant/drafts/v1 && sha256sum -c --status manifest.sha256)
export PAIRED_ASSISTANT_CATALOG=73c089a8a403f0c75605aa73916525c730ea280ba2db7ba5854f9adad1d5dc91
test "$(sha256sum contracts/assistant/catalog/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_CATALOG"
(cd contracts/assistant/catalog/v1 && sha256sum -c --status manifest.sha256)
exec bash "$root/run-updates-pair.sh" "$@"
