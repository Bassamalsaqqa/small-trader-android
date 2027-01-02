# Paired Android <-> Laravel Financial Harness

Synthetic-only paired verification connecting the Android client (`ProductionTraderRepository`, `OutboxRepositoryImpl`, `SaleSyncCoordinatorImpl`, `RestrictedOfflineWorkspace`, `SmallTraderReadClient`) to a disposable loopback Laravel HTTP instance over real HTTP (`OkHttpTransport`).

## Current Verification Status

- Historical code-9 source `5b8cbb5` passed **12 real sale vectors**, six reconciliations and foreign-tenant isolation against Account `90bf9bd`. This does not qualify a later Android or backend revision.
- `tools/paired/backend.php` requires an explicit 40-character `PAIRED_BACKEND_SHA` and a clean tracked backend checkout. There is no implicit current-source fallback. The runner also requires an explicit `PAIRED_ANDROID_SHA` and clean tracked Android source. Pin both repositories in every result; successful runs retain `source-pins.json` alongside private test evidence.
- For each fixture the verifier checks that invoice and payment sequences advance once per committed sale. A successful pair covers only its pinned sources. Physical upgrade, retained outbox and live read-only acceptance remain separate.

## Fresh execution and failure evidence

The runner disables Gradle build-cache reuse and reruns tasks for each financial proof. It deletes the previous paired JUnit file, then requires exactly one executed scenario with no skips/failures/errors. Fixture and verifier CLI exceptions exit nonzero even after Laravel installs its console exception handler. The runner also requires parseable verifier JSON containing healthy fixture and foreign-company results and all six reconciliations; exit zero alone is insufficient. These checks deliberately cost a fresh build rather than accepting cached economic-test evidence.

## Invariants

- **Owned disposable MariaDB slot (`3342`):** Requires `PAIRED_OWNED_SLOT=3342`, `PAIRED_EXECUTE=synthetic-only`, `PHASE8_ALLOW_DISPOSABLE_DB=1`, `PHASE8_TEST_DB_HOST=127.0.0.1`, `PHASE8_TEST_DB_PORT=3342`. `boot.php` verifies `Tests\Support\EnforcesDisposableDatabaseOwnership` on every PHP request.
- **Process-local test flags:** `backend.php` passes explicit `MOBILE_*` flags and a per-run `PAIRED_HTTP_NONCE` without loading any checkout `.env`. Test flags do not change the live configuration.
- **Canonical fixtures & strict verify:** `fixture.php` creates master data via canonical Laravel actions/services; `verify.php` independently derives expected decimals and asserts stored snapshots (`mobile_event_receipts`, `sales_invoices`, `sales_invoice_lines`, `customer_payments`, `customer_payment_allocations`, `posting_batches`/`posting_lines`), remaining stock (ILS exclusive main/low `92.750000`/`1.000000`, JOD inclusive `93.625000`, ILS without tax `94.750000` after the registered partial sale), zero foreign leakage, and all 6 domain reconciliations.
- **Private handoff & cleanup:** Temp dir (`0700`, `umask 0077`) holds `handoff.json`/`credentials.json` (`0600`) and `gradle.log`. By default `backend.php` drops the disposable schema and stops `127.0.0.1:18400` on exit; set `PAIRED_CLEANUP_PRIVATE=1` (or `always`) to remove the temp dir automatically.

### Catalog creation

Use Account’s merchant capability `products.store` for `POST /api/mobile/v1/companies/{companyId}/products`. Require the following evidence for the pinned pair.

1. Lose the 201 reply. In the same company, actor and device scope, resend the original UTF-8 bytes and `Idempotency-Key` with `X-Product-Create-Recovery: v1`. Expect 200, the original snapshot and `X-Idempotent-Replay: true`. Changing the price under that key must give 409 `IDEMPOTENCY_KEY_CONFLICT`.
2. Reuse the barcode with a second key and no recovery header. Lose both the ordinary 422 validation reply and the first recovery 422. Repeat recovery unchanged. Require the replay header, an exact `Idempotency-Key` echo and JSON error `PRODUCT_CREATE_REJECTED` with the exact message `Product creation was rejected.` and six matching details — `version=v1`, `command_type=product_create`, `status=rejected`, `company_id`, `idempotency_key` and `request_sha256` (lowercase SHA-256 of the original body bytes). Reject conflicting headers or `conflict_evidence`.
3. After verified rejection, review the corrected barcode and submit a fresh POST under a third key without the recovery header. Verify three distinct scoped receipts, two completed products with matching public IDs, units and barcodes, one rejected receipt without an entity and no stock movements.

A late original without opt-in or changed bytes reaching the rejected receipt must conflict (409). Older clients omit the recovery header and receive ordinary validation. A plain 422 from an older server or any mismatched proof leaves a lost reply unresolved. Keep the saved command and key.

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

### Optional Assistant v1 scenario

For the same guarded command above, add `PAIRED_ASSISTANT=synthetic-only` and
`PAIRED_ASSISTANT_MANIFEST=49b107fe2a3951c4a4a1f0c55d8d3c8f3db44bd1951d7c423085ab6584f05877`.
Use a clean compatible Account assistant commit containing the protocol, routes, operation migrations and synthetic fixtures.
The existing financial proof must pass first. The extra scenario seeds its own company, logs in over loopback,
reviews three lines, selects the prior price, loses a successful reply, signs in again on the same device,
checks foreign-company denial and recovers the exact original sale and payment. The PHP verifier checks the
persisted sale, allocation, stock leg count, mobile mapping and six reconciliations. The test router simulates
TLS termination only inside the owned loopback harness. This does not qualify production transport, physical
keystore behavior or a process kill. Keep the private handoff and logs out of source and public artifacts.

To test the optional profile path instead of the plain-text entry, also set
`PAIRED_ASSISTANT_PROFILES=9c8ec2712748f4ad8c53d2cc4622fa32fca835b8d9c4c7cc170f0d2ee6920b0f`.
This requires identical Account profile files, its testing-only `pairedAudio` helper and a local
FFmpeg with AAC encoding. The fixture creates a short synthetic tone in the private run directory.
Before audio review, the Android test checks that legacy discovery omits the catalogue price.
The opted-in reader then requests ST-301 and verifies the product, default sale unit and 25.00 ILS
price. The test router compares protected rows before and after this read.
The Android test explicitly enables memory and audio, rejects an unchanged uncertain transcript,
corrects it to the fixture’s Arabic sale, revises the price, resumes through a one-use native ticket
and confirms only the replacement review. After losing the reply it withdraws audio permission
before looking up the original event. It retains the same reconciliation checks.
The verifier requires revision three and no outstanding ticket. This does not test a device microphone.

To include the four cash workflows, add
`PAIRED_ASSISTANT_WORKFLOWS=c34fe5ae2fe23081323f69f4c886e80bf0ed73e9043da74e47ea952ca518f2e3`.
The clean Account pin must include matching workflow files, routes and the testing-only
`AssistantPlatformFixture::cashWorkflows` helper. This option works with either sale entry path.
The test revises each amount from 10.00, then confirms a 50.00 customer receipt allocated to
INV-1032, a 25.00 supplier payment on account, a 30.25 electricity expense and a 20.00 internal
transfer. It discards the first customer receipt revision response and requires an identical
review on replay. It drops each confirmation response, checks foreign-company denial and recovers
the original receipt after disabling workflow discovery. The verifier checks the documents,
accounts, allocations, operation identities, delivery intents and reconciliations.

For five reviewed record saves, also set
`PAIRED_ASSISTANT_RECORDS=e15f1ae38ced251d53420642149c23e34f63f5f21693b43297f8017bddab4da3`.
This requires the cash workflow pin above and a clean Account checkout with the matching records
contract. The synthetic test edits a customer, supplier, product, quotation draft and sale draft
before approval. It loses the first revision response and all five save responses, signs in again,
checks foreign-company denial and recovers the same results with records disabled for status.
The verifier checks native event identities, persisted values, delivery intents and unchanged
financial and stock tables on every records request. The verifier checks the request order, HTTP status, records gate, row count changes, saved master fields, draft headers, and exact line amounts. Keep the private handoff and raw evidence local.

### Optional updates checkpoint

With all records prerequisites and the matching Account test fixture, also set
`PAIRED_ASSISTANT_UPDATES=fcbea43579eb31425353c8f5f1a7f897297d918f6672f1a10c6f5a1fbf9e27c8`.
The Android test pauses after the records receipts. The guarded PHP worker verifies the original
rows and reconciliations, then accepts only the synthetic quotation and prepares a second warehouse.
Android revises the warehouse, converts the quotation to an unnumbered sale draft, and revises
both synthetic contacts. Each approval response is lost. Recovery checks foreign denial, the original
result under rollback, and the independent current state of each original record. The final verifier
checks the links, draft lines and dates, edited parties, exact request sequence and six reconciliations.

### Optional draft and posting checkpoints

After the updates checkpoint, enable the next groups in order. For each name below, set
`PAIRED_ASSISTANT_<UPPERCASE_NAME>` to the SHA-256 of the matching
`contracts/assistant/<name>/v1/manifest.sha256` file. The runner checks the pinned values and
the contract files in both clean checkouts. Keep the same disposable loopback slot and synthetic
provider settings throughout.

1. `catalog` and `drafts` verify a price change and edits to existing quotations and sales drafts.
2. `directories`, `quotes` and `purchases` add unit and warehouse changes, quotation decisions and
   a supplier draft. This checkpoint ends after 32 explicit approvals.
3. `amendments`, `inventory`, `corrections`, `openings`, `posting` and `receiving` extend the run to
   40 approvals. Android edits and reopens the purchase before acknowledging full delivery, then
   separately approves receipt. It also posts a credit sale, transfers stock, records a stock
   increase and enters one opening balance for each side of trade.

The final verifier checks the original document identities, quantities, five journals and their
debits and credits, and the two opening items. It compares the complete sets of new movement,
inventory operation, opening item, journal and journal line IDs across the isolated database
and checks that pre-existing rows in those tables stayed unchanged. Keep the raw checkpoints private.

### Optional staff and statement checkpoint

After the 40-approval checkpoint, set all five manifest hashes together using the same naming
rule for `staff`, `payroll`, `payroll_reversals`, `statements` and `staff_reports`. The verifier
requires 48 approvals in total. It checks two staff changes, three payroll documents, their
three reversing entries, three staff report pages and two trade statement pages. Returns
and opening stock are outside this scenario.

Require the final success line after teardown and a zero process exit. Keep the pinned evidence
from any failed cleanup separate from a successful rerun.

### Optional synthetic statement sharing

Run only with the complete staff checkpoint on matching clean Android and Account revisions.
Set `PAIRED_ASSISTANT_SHARING` to the SHA-256 of the pinned sharing manifest. The owned test
database gets two password-protected statement snapshots for the same synthetic customer
with separate date ranges and recipient grants. The first scenario delays the approval
until status has closed its review. The second discards a successful response and recovers
the original receipt. Both recreate the native session from encrypted proof. The verifier
requires one simulation, zero outbox messages and unchanged protected data, including issued
links and consents. Keep raw proof and temporary credentials private. This scenario never
requests delivery through a provider.

### Optional returns and initial stock checkpoint

Add both pinned manifest hashes with `PAIRED_ASSISTANT_RETURNS` and
`PAIRED_ASSISTANT_STOCK_OPENINGS` after enabling the complete synthetic sharing scenario.
The harness checks the existing 48 approvals before it returns one sale unit, returns a box
of ten base units from the posted purchase, and opens an expiry-tracked lot for a new product.
Each confirmation loses its reply. The original actor must recover the same receipt with
new work stopped, and a foreign company must be denied. Require 51 approvals, nine verified
movements and six healthy reconciliations. Nothing in this scenario enables a live provider.

### Optional sales follow-up checkpoint

Set `PAIRED_ASSISTANT_FOLLOW_UP=1` with the complete returns checkpoint on an Account
revision that supports native follow-up negotiation. Two synthetic English and Arabic
questions must resolve to the prior calendar month in the shop timezone and preserve ILS.
The verifier expects a fresh ordinary read before each follow-up, four unchanged financial
fingerprints, no new approvals and the same final reconciliations.

### Optional customer statement shortcuts

Set `PAIRED_ASSISTANT_ALIASES` to the SHA-256 of the alias manifest with the sales
follow-up checkpoint. The synthetic user grants memory access and saves a shortcut
for a customer shown on a statement. The first lookup must leave the customer
unselected. A second lookup must resolve to the same customer before the statement
can open. The test confirms deletion for the displayed revision and checks absence
through a new lookup and a database count. The verifier checks all seven shortcut
requests, including rejection of a nickname that identifies another customer, and the three additional statement requests against protected records.

### Optional account choices and cash review retirement

Set `PAIRED_ASSISTANT_CLARIFICATIONS` to the SHA-256 of the clarifications manifest
with the complete shortcuts checkpoint. After verifying all 51 existing approvals,
the harness seeds two synthetic customers and two suppliers sharing a name. Four
English and Arabic questions must each return a choice and a separately authorized
answer. A direct query by exact code must return that same record and verified
role with the opposite directory unavailable locally. The verifier checks all
twelve reads and compares business records across
the whole phase. A new three-line cash review must end cancelled, with the sealed
review discarded. Its replacement must be an unsaved sale draft awaiting approval.
No additional delivery, invoice, payment, posting or stock movement is expected.

### Planned coordinated check for purchase receipt lifecycle 2

This scenario requires separate clearance, verified source pins and the existing disposable
Assistant harness. Set `PAIRED_ASSISTANT_PURCHASE_LIFECYCLE` to the SHA-256 of the
v2 manifest (`f412674d8f965ac00da84e816607bd15e04f47d75706abafca77723aa6a624de`)
only with all prerequisite profiles through clarifications. The helper alone does not run the scenario. Keep the existing 00023
purchase and its receiving checks intact. Run the additional checkpoint after the existing
checks, before teardown, with no concurrent mutations.

1. Verify the lifecycle v2 manifest and include the deletion helper in the pinned harness
   digest. Use the dedicated owner and company in `assistant.json`. Approve a distinct
   synthetic 00024 draft once with lifecycle 2. Capture the saved result privately,
   including the public ID, null number and original time. Before confirmation, save the
   reviewed warehouse and ordered product/unit IDs separately in private
   `purchase-delete-selection.json` for 00024, preserving `purchase-selection.json` for 00023. Expect draft status without
   a lifecycle echo. Simulate loss of the confirmation before the client receives it.
2. Write only `{"id":"<public ULID>"}` to private `purchase-delete.json`. From the guarded
   supervisor run `[PHP_BINARY, __DIR__.'/delete-purchase.php', 'delete']` with the existing
   backend root and guarded environment. Require exit zero before notifying Android.
   Before invoking PurchaseDetail, require owner permissions and run the same verifier as
   00023 against the 00024 selection. Require Paper, the active non-transit warehouse,
   ILS 3.06, ST-301 (3 × 1.02, ratio 10, base 30), ST-302 (1 × 0, ratio 1, base 1),
   default purchase units and no stock links. Verify the deletion audit afterward.
3. Reopen encrypted pending proof. Use only purchases/status with lifecycle 2. Require
   the original result unchanged, removed status and a single matching echo. Missing
   or inconsistent evidence must leave the proof unresolved. Verify the historical
   save and later deletion in both languages without edit, receiving or retry controls.
4. Immediately run the same helper with `verify`. Require exit zero, unchanged audit
   counts and economic snapshots, absent purchase and no recreation. Retain only
   sanitized outcomes. Remove private inputs and `purchase-deleted-state.json` during
   owned cleanup and confirm database inventory and shutdown before unlocking.


For an offline check, run `php tools/paired/test-purchase-draft.php /path/to/trusted/account`.
It loads Composer dependencies and substitutes in-memory rows for the database facade.
It does not exercise the deletion component or the recovery exchange.
