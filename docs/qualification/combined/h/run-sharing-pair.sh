set -eu
umask 077
export PAIRED_ASSISTANT_SHARING=07d59cf78707f4dc29380ec4d7c8df6f2ca2997ac68dfb82ac0efcaf74245e19
exec bash "$(dirname "$0")/run-staff-pair.sh" "$@"
