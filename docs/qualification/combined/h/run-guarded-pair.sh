#!/usr/bin/env bash
set -eu
umask 077
export GIT_OPTIONAL_LOCKS=0 GIT_CONFIG_COUNT=2 GIT_CONFIG_KEY_0=core.preloadIndex GIT_CONFIG_VALUE_0=false GIT_CONFIG_KEY_1=index.threads GIT_CONFIG_VALUE_1=1
export PAIRED_BACKEND_ROOT="$(realpath ../account)"
export PAIRED_BACKEND_SHA="${1:?clean Account SHA}"
export PAIRED_ANDROID_SHA="${2:?clean Android SHA}"
export PAIRED_OWNED_SLOT=3342 PAIRED_EXECUTE=synthetic-only PAIRED_ASSISTANT=synthetic-only
export PAIRED_ASSISTANT_MANIFEST=49b107fe2a3951c4a4a1f0c55d8d3c8f3db44bd1951d7c423085ab6584f05877
export PAIRED_ASSISTANT_PROFILES=9c8ec2712748f4ad8c53d2cc4622fa32fca835b8d9c4c7cc170f0d2ee6920b0f
export PAIRED_ASSISTANT_WORKFLOWS=c34fe5ae2fe23081323f69f4c886e80bf0ed73e9043da74e47ea952ca518f2e3
export TMPDIR="$(realpath ../tmp)"
export LARAVEL_STORAGE_PATH="$TMPDIR/storage" APP_PACKAGES_CACHE="$TMPDIR/packages.php" APP_SERVICES_CACHE="$TMPDIR/services.php" LOG_CHANNEL=stderr
test "$(git -C "$PAIRED_BACKEND_ROOT" rev-parse HEAD)" = "$PAIRED_BACKEND_SHA"
test "$(git rev-parse HEAD)" = "$PAIRED_ANDROID_SHA"
test -z "$(git -C "$PAIRED_BACKEND_ROOT" status --porcelain)"
test -z "$(git status --porcelain)"
export PHASE8_ALLOW_DISPOSABLE_DB=1 PHASE8_TEST_DB_HOST=127.0.0.1 PHASE8_TEST_DB_PORT=3342 PHASE8_TEST_DB_USERNAME=test_runner
read -r PHASE8_TEST_DB_PASSWORD < "${SYNTHETIC_PASSWORD_FILE:?}"
export PHASE8_TEST_DB_PASSWORD

export PHASE8_MIGRATION_TIMEOUT=600
log=$(mktemp "$TMPDIR/run-XXXXXXXX.log")
echo "$log"
exec php "$(dirname "$0")/driver/backend.php" > "$log" 2>&1
