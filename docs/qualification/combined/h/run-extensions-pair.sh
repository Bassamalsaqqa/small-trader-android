#!/usr/bin/env bash
set -euo pipefail
umask 077
root=$(dirname "$(realpath "$0")")
export PAIRED_ASSISTANT_DIRECTORIES=0155098c5c687ca1bc9edb90a95576196e342a7f09dbd610b44c4660615971c4
test "$(sha256sum contracts/assistant/directories/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_DIRECTORIES"
(cd contracts/assistant/directories/v1 && sha256sum -c --status manifest.sha256)
export PAIRED_ASSISTANT_QUOTES=2181bbd3d1cdf0c37ee4c442ecd13f00ce551e29ba26c27f68c1f446136e05de
test "$(sha256sum contracts/assistant/quotes/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_QUOTES"
(cd contracts/assistant/quotes/v1 && sha256sum -c --status manifest.sha256)
export PAIRED_ASSISTANT_PURCHASES=d97916bb64be6d1ac1d6667471ae9a2eba8a846b124c4e335d1695c715a9b251
test "$(sha256sum contracts/assistant/purchases/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_PURCHASES"
(cd contracts/assistant/purchases/v1 && sha256sum -c --status manifest.sha256)
exec bash "$root/run-edits-pair.sh" "$@"
