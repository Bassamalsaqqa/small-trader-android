# Native Assistant review scope

Account owns the protocol, grants, quote, posting and original documents. Android consumes the pinned [v1 contract](../../contracts/assistant/v1/README.md). The product assignment is v2. Existing mobile snapshots remain independent.

## Controls and rollback

New assistant work defaults off. The build properties `smalltrader.assistantV2`, `smalltrader.assistantProfiles` and `smalltrader.assistantMedia` are independent. With the first off, opening a workspace only checks private storage for an existing confirmation. With it on, the server must also advertise each action to the authenticated company and device. Staff read mode cannot confirm sales. The document profile is unavailable. Keep all properties off for release. No activation, distribution or provider connection is part of this change.

A user can ask for a named customer or supplier balance or propose a partial cash sale. Selecting a prior unit price, editing a line or changing cash received replaces the entire review. A model, transcript, upload, link, reconnect or IME submit cannot approve. Only the selected current review's approval button creates a confirmation. Laravel must reauthorize and recompute under the ordinary command locks. Android checks amounts and fingerprints and never posts to the offline queue.

Before dispatch, Android stores scoped encrypted request identity, reviewed amounts, expiry and digests in private non-backup storage. No transcript, bearer, action or raw attachment is stored there. A missing reply requires an authorized original status lookup. Only proven absence can offer a deliberate identical retry while the exact approval is still in memory. After restart, absence requires a new review. Verified terminal state and receipt digest survive reopening until the operator finishes. Reauthorization is mandatory before redisplay.

On rollback, stop new work and confirmations on Account first. Leave authorized lookup, original documents, event mappings and encrypted evidence intact. An older binary without this status path cannot resolve an uncertain sale. Reconcile it through a compatible client or ordinary authorized records before removing access. Never repeat the sale to resolve an outage.

## Optional profiles

The [Account profile schema](../../contracts/assistant/profiles/v1/profiles.json) is additive. It leaves the original protocol manifest unchanged. On an enabled build, the additional capability request limits the authenticated operator to server-listed actions and metrics. Workspace continuation exchanges a one-use ticket inside the authenticated transport. No ticket goes to clipboard, a link or persistent storage. The operator must review the new version before approving. Consent uses the visible server revision. Forgetting context requires a separate explicit action and cannot remove pending financial evidence.

Audio requires the media switch, both review and acceptance capabilities, and audio consent. Uncertain text requires correction or a new recording. No transcription approves a command. The invoice evidence renderer has no mutation path and remains disabled. Report results show the authorized metric’s server timestamp and rows. There is no notification delivery adapter or external messaging connection.

## Verification and gaps

Run `python3 -B tools/validate-assistant-contract.py --peer PATH_TO_ACCOUNT_CONTRACT_V1`, `python3 -OB tools/validate-assistant-profiles.py` and `python3 -B tools/assistant-schema.py --check`. The hosted verification includes the generated Kotlin constraint check, unit tests, lint and release shrinking. The separate [paired scenario](../../tools/paired/README.md#optional-assistant-v1-scenario) requires both pinned repositories and an owned disposable slot. A skipped pairing test is no evidence of settlement.

The native graphics suite `AssistantVisualTest` exercises 12 states in both languages at 320, 393, 640 landscape, 840 and 1440 dp with font scales from 1 to 2. Set `TRADER_VISUAL_OUTPUT_DIR` to a private output directory to exercise both themes per language and capture PNGs. `AssistantComposeTest` separately exercises edits, prompt replacement, transcript correction and resumption. These tests do not replace screen-reader, IME or device verification.

A PHP-only preflight on Android `49bc522` with Account `8c44ad21` migrated the disposable schema, seeded the three products and prior invoice and dropped the schema. This verified setup only. The original sale, payment, lost-response recovery and reconciliations still require a paired run.

| Native coverage | Current boundary |
| --- | --- |
| Balance, choice, review, edits, cancel, confirmation, status and receipt | Protocol v1 only. Customer and supplier entry uses a named question with returned ID verification. No native server-issued context handle yet. |
| Media | Audio review and correction require profile qualification. Image capture and single-page evidence stay off pending document workflow qualification. |
| Other workflow families | Read-only reports have 24 metric keys. No admitted execution cards for stock operations, quotations, returns, standalone receipts, purchases, physical receiving, supplier payments, banking, transfers, cheques, expenses, payroll, settings, export, sharing or alerts. Ordinary workflows retain existing access. |
| Lifecycle and handoff | Native resume, consent, forget and alerts preferences require paired proof. External messaging binding, outbound channel initiation and notification delivery remain open. |
| Evidence | Device process death, upgrade with pending outbox, physical keystore, TalkBack, scaled screen matrix, user trials, timing and full paired reconciliation require separate proof. |
