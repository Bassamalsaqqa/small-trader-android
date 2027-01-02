#!/usr/bin/env bash
set -euo pipefail
umask 077
root=$(dirname "$(realpath "$0")")
export PAIRED_ASSISTANT_RECORDS=e15f1ae38ced251d53420642149c23e34f63f5f21693b43297f8017bddab4da3
test "$(sha256sum contracts/assistant/records/v1/manifest.sha256 | cut -d' ' -f1)" = "$PAIRED_ASSISTANT_RECORDS"
(cd contracts/assistant/records/v1 && sha256sum -c --status manifest.sha256)
exec bash "$root/run-guarded-pair.sh" "${1:?clean Account SHA}" "${2:?clean Android SHA}"
