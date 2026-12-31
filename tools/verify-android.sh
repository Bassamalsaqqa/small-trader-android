#!/usr/bin/env bash
set -euo pipefail
python3 -B tools/test_verify.py
python3 -B tools/validate-assistant-contract.py
python3 -OB tools/validate-assistant-profiles.py
python3 -OB tools/validate-assistant-workflows.py
python3 -OB tools/validate-assistant-records.py
python3 -OB tools/validate-assistant-updates.py
python3 -OB tools/validate-assistant-catalog.py
python3 -OB tools/validate-assistant-drafts.py
python3 -OB tools/validate-assistant-directories.py
python3 -OB tools/validate-assistant-quotes.py
python3 -OB tools/validate-assistant-purchases.py
python3 -OB tools/validate-assistant-inventory.py
python3 -OB tools/validate-assistant-corrections.py
python3 -OB tools/validate-assistant-openings.py
python3 -OB tools/validate-assistant-posting.py
python3 -OB tools/validate-assistant-receiving.py
python3 -OB tools/validate-assistant-amendments.py
python3 -OB tools/validate-assistant-payroll-reversals.py
python3 -OB tools/validate-assistant-payroll.py
python3 -OB tools/validate-assistant-returns.py
python3 -OB tools/validate-assistant-staff-reports.py
python3 -OB tools/validate-assistant-staff.py
python3 -OB tools/validate-assistant-statements.py
python3 -OB tools/validate-assistant-sharing.py
python3 -OB tools/validate-assistant-aliases.py
python3 -OB tools/validate-assistant-clarifications.py
python3 -OB tools/validate-assistant-receipt-lifecycle.py
python3 -OB tools/validate-assistant-stock-openings.py
python3 -B tools/assistant-schema.py --check
python3 tools/validate-mobile-contract.py
python3 -O tools/validate-mobile-contract.py
bash gradlew --no-daemon --no-configuration-cache --max-workers=2 \
  :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:minifyReleaseWithR8
