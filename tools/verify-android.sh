#!/usr/bin/env bash
set -euo pipefail
python3 -B tools/test_verify.py
python3 tools/validate-mobile-contract.py
python3 -O tools/validate-mobile-contract.py
bash gradlew --no-daemon --no-configuration-cache --max-workers=2 \
  :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:minifyReleaseWithR8
