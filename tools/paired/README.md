# Paired Android <-> Laravel Financial Harness

Synthetic-only paired verification connecting the Android client (`ProductionTraderRepository`, `OutboxRepositoryImpl`, `SaleSyncCoordinatorImpl`, `RestrictedOfflineWorkspace`, `SmallTraderReadClient`) to a disposable loopback Laravel HTTP instance over real HTTP (`OkHttpTransport`).

## Current Verification Status

- Historical code-9 source `5b8cbb5` passed **12 real sale vectors**, six reconciliations and foreign-tenant isolation against Account `90bf9bd`. This does not qualify a later Android or backend revision.
- `tools/paired/backend.php` requires an explicit 40-character `PAIRED_BACKEND_SHA` and a clean tracked backend checkout. There is no implicit current-source fallback. The runner also requires an explicit `PAIRED_ANDROID_SHA` and clean tracked Android source. Pin both repositories in every result; successful runs retain `source-pins.json` alongside private test evidence.
- For each fixture the verifier checks that invoice and payment sequences advance once per committed sale. A successful pair covers only its pinned sources. Physical upgrade, retained outbox and live read-only acceptance remain separate.

## Fresh execution and failure evidence

The runner disables Gradle build-cache reuse and reruns tasks for each financial proof. It deletes the previous paired JUnit file, then requires exactly one executed scenario with no skips/failures/errors. Fixture and verifier CLI exceptions exit nonzero even after Laravel installs its console exception handler. The runner also requires parseable verifier JSON containing healthy fixture and foreign-company results and all six reconciliations; exit zero alone is insufficient. These checks deliberately cost a fresh build rather than accepting cached economic-test evidence.

## Invariants

- **Catalog creation** requires the compatible Account product receipt endpoint. After a committed response is lost, the original key and exact payload must replay the same item. A changed amount must fail. Verify one product, public unit mapping, barcode and receipt with no stock movement.

- **Owned disposable MariaDB slot (`3342`):** Requires `PAIRED_OWNED_SLOT=3342`, `PAIRED_EXECUTE=synthetic-only`, `PHASE8_ALLOW_DISPOSABLE_DB=1`, `PHASE8_TEST_DB_HOST=127.0.0.1`, `PHASE8_TEST_DB_PORT=3342`. `boot.php` verifies `Tests\Support\EnforcesDisposableDatabaseOwnership` on every PHP request.
- **Process-local test flags:** `backend.php` passes explicit `MOBILE_*` flags and a per-run `PAIRED_HTTP_NONCE` without loading any checkout `.env`. Test flags do not change the live configuration.
- **Canonical fixtures & strict verify:** `fixture.php` creates master data via canonical Laravel actions/services; `verify.php` independently derives expected decimals and asserts stored snapshots (`mobile_event_receipts`, `sales_invoices`, `sales_invoice_lines`, `customer_payments`, `customer_payment_allocations`, `posting_batches`/`posting_lines`), remaining stock (ILS exclusive main/low `92.750000`/`1.000000`, JOD inclusive `93.625000`, ILS without tax `94.750000` after the registered partial sale), zero foreign leakage, and all 6 domain reconciliations.
- **Private handoff & cleanup:** Temp dir (`0700`, `umask 0077`) holds `handoff.json`/`credentials.json` (`0600`) and `gradle.log`. By default `backend.php` drops the disposable schema and stops `127.0.0.1:18400` on exit; set `PAIRED_CLEANUP_PRIVATE=1` (or `always`) to remove the temp dir automatically.

## Guarded Run Command

Run only when slot `3342` is explicitly assigned:

```bash
PAIRED_OWNED_SLOT=3342 \
PAIRED_EXECUTE=synthetic-only \
PAIRED_BACKEND_ROOT=/path/to/account \
PAIRED_BACKEND_SHA=<40-hex-clean-backend-sha> \
PAIRED_ANDROID_SHA=<40-hex-clean-android-sha> \
PHASE8_ALLOW_DISPOSABLE_DB=1 \
PHASE8_TEST_DB_HOST=127.0.0.1 \
PHASE8_TEST_DB_PORT=3342 \
PHASE8_TEST_DB_USERNAME=<disposable-db-user> \
PHASE8_TEST_DB_PASSWORD=<disposable-db-pass> \
JAVA_HOME=/path/to/jdk-21 \
ANDROID_HOME=/path/to/android-sdk \
php tools/paired/backend.php
```

## Qualification Boundary

Injected JVM KeyStore backend, boot identity, and synthetic identity file are test seams; this harness does not establish hardware `AndroidKeyStore`, on-device `BOOT_COUNT`, physical process kill, or physical device acceptance.
