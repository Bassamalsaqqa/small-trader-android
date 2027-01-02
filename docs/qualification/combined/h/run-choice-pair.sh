set -eu
umask 077
export PAIRED_ASSISTANT_CLARIFICATIONS=24736cb06dd9b32e9ccee86ee547d497b3e945e09289f55d83afc77af0b65232
exec bash "$(dirname "$0")/run-alias-pair.sh" "$@"
