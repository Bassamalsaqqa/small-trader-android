set -eu
umask 077
export PAIRED_ASSISTANT_FOLLOW_UP=1
exec bash "$(dirname "$0")/run-returns-pair.sh" "$@"
