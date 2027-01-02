set -eu
umask 077
export PAIRED_ASSISTANT_ALIASES=0b7da4e91314fae8d0888bf7384bc61c8fcd8846e2dfa23cb374554f3f95e48f
exec bash "$(dirname "$0")/run-follow-pair.sh" "$@"
