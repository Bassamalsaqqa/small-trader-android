# Native Assistant review scope

Account owns the protocol, grants, quote, posting and original documents. Android consumes the pinned [v1 contract](../../contracts/assistant/v1/README.md). The product assignment is v2. Existing mobile snapshots remain independent.

## Controls and rollback

New assistant work defaults off. The build properties `smalltrader.assistantV2`, `smalltrader.assistantProfiles` and `smalltrader.assistantMedia` are independent. With the first off, opening a workspace only checks private storage for an existing confirmation. With it on, the server must also advertise each action to the authenticated company and device. Staff read mode cannot confirm sales. The document profile is unavailable. Keep all properties off for release. No activation, distribution or provider connection is part of this change.

A user can ask for a named customer or supplier balance or propose a partial cash sale. Selecting a prior unit price, editing a line or changing cash received replaces the entire review. A model, transcript, upload, link, reconnect or IME submit cannot approve. Only the selected current review's approval button creates a confirmation. Laravel must reauthorize and recompute under the ordinary command locks. Android checks amounts and fingerprints and never posts to the offline queue.

Before dispatch, Android stores scoped encrypted request identity, reviewed amounts, expiry and digests in private non-backup storage. No transcript, bearer, action or raw attachment is stored there. A missing reply requires an authorized original status lookup. Only proven absence can offer a deliberate identical retry while the exact approval is still in memory. After restart, absence requires a new review. Verified terminal state and receipt digest survive reopening until the operator finishes. Reauthorization is mandatory before redisplay.

On rollback, stop new work and confirmations on Account first. Leave authorized lookup, original documents, event mappings and encrypted evidence intact. An older binary without this status path cannot resolve an uncertain sale. Reconcile it through a compatible client or ordinary authorized records before removing access. Never repeat the sale to resolve an outage.

## Optional profiles

The [sale and balance clarification contract](../../contracts/assistant/clarifications/v1/README.md) has two independent switches. Both default off and require an exact server echo on discovery.

* `smalltrader.assistantBalanceChoices` requires profiles. For an ambiguous balance question, Android shows the role, names and codes without amounts. A tap repeats the same question with a new request key and the selected token. The answer must match the selected ID and label. Tokens stay in memory. Leaving the dialog, changing workspace, cancelling or reaching the server deadline discards the list. A rejected selection requires fresh discovery and a new question.
* `smalltrader.assistantReceiptLifecycle` is disabled by default. It requests later deletion or void status on confirm, cancel and status for sales drafts, sales draft edits, credit sales and unpaid purchase receipts. Android verifies the echoed option, action and original receipt before showing the historical outcome. A deleted draft cannot be reopened or posted. Missing proof keeps recovery available.
* `smalltrader.assistantSaleHandoff` requires workflows, records, drafts, posting and credit sale permissions. In **Correct request**, a change to credit or a denial of collection can offer **Switch to unpaid draft**. Only a tap requests that Account retire the cash review. During an uncertain exchange the same request can be checked again in that session. If cash won, Android validates the original receipt and document status. Otherwise it checks the new unpaid review against the original party, date, warehouse, currency, ordered lines, units, exact prices and totals. A chosen historical price needs manual price authority. Saving and posting each need separate approval.

For partial cash reviews, typed corrections can select an offered historical price for the same customer and unit, replace a quantity that matches the displayed line, or correct the amount received. Each change requests a new server review. Incomplete or ambiguous fragments cannot submit a sale or authorize collection. When no safe switch is available, the user can cancel the current review.

The default-off `smalltrader.assistantAliases` switch requires profiles. Android requests `X-Assistant-Aliases: 1` only on profile discovery. An exact `1` response, shared memory consent and current local and server customer statement rights allow a customer shortcut. An `erase` response allows only lookup for removal and confirmed deletion. Every selection repeats lookup and binds the original customer ID and code on a separate statement read. The shortcut cannot populate a payment. Save requires explicit confirmation of the customer and the name shown on the statement. Identical unresolved saves reuse the same request key while that statement and consent remain active. Close the screen to discard local context. Saved names are scoped to the actor and company on Account. Disable the Android flag to hide these controls. Keep Account deletion available for existing names.

The default-off `smalltrader.assistantFollowUps` switch requires profiles and local Assistant and sales report grants. Android offers `X-Assistant-Follow-Up: 1` on profile discovery and requires the server to echo it. Only an immediately visible typed monthly sales report can supply the optional ILS, USD, JOD or EUR scope for a previous-month question after returns. The shortcut sends a complete English or Arabic question with a fresh request key and the same header to `profiles/ask`. Only a sales report can be displayed. An attempt consumes the shortcut, including on failure. Leaving the screen, changing accounts or reaching 20 minutes ends eligibility. No transcript or authority to post is carried forward.

Catalogue prices additionally require the default-off `smalltrader.assistantCataloguePrices` property and server support. Only the active staff member with assistant access and stock viewing or product management can opt in. The app advertises support at profile discovery and sends the header on a fresh typed question only after discovery grants the price metric. The server supplies the product, default sale unit, and two-decimal suggested sale price in the shop currency. Missing and zero prices remain distinct. This read creates no draft and grants no right to change prices.

Recognized payroll instructions stay local. An eligible new advance can prefill the amount and show the typed name as a hint. The operator still enters the employee code and account, reviews the resolved details and explicitly approves. Unsupported payroll wording and post-dated cheque prompts offer guidance without submitting. Ambiguous expiry questions prompt for a report and warehouse when the expiry metric is available.

The [Account profile schema](../../contracts/assistant/profiles/v1/profiles.json) is additive. It leaves the original protocol manifest unchanged. On an enabled build, the additional capability request limits the authenticated operator to server-listed actions and metrics. Workspace continuation exchanges a one-use ticket inside the authenticated transport. No ticket goes to clipboard, a link or persistent storage. The operator must review the new version before approving. Consent uses the visible server revision. Forgetting context requires a separate explicit action and cannot remove pending financial evidence.

Audio requires the media switch, both review and acceptance capabilities, and audio consent. Uncertain text requires correction or a new recording. No transcription approves a command. Invoice photos remain disabled in all app builds. Only a synthetic test session opts into image review against a loopback mock. It requires a current vision grant and consent. The review labels supplier and invoice number as document text, leaves payment unverified and has no approval or purchase action.

Reports show the authorized metric’s server timestamp and rows. Android keeps the server’s period, currency and sales basis together. A cash balance is a separate answer. Android never derives collections from invoice totals. There is no notification delivery adapter or external messaging connection.

On a profile-enabled client, consent remains withdrawable when a provider disappears or only privacy controls remain on the server. During pending settlement, the operator can request previous permissions separately. Only withdrawal is available there. This does not clear the pending event, grant access or issue another confirmation. Original-event lookup is independent of profile discovery.

## Optional ILS cash workflows

The [workflow contract](../../contracts/assistant/workflows/v1/README.md) uses a separate default-off `smalltrader.assistantWorkflows` switch. It requires the base assistant feature, an authenticated merchant workspace, two-decimal ILS and an explicit server grant per action. Customer receipts and supplier payments require dedicated forms. Cash expenses and internal transfers also accept the two short statements below. These are records in the shop’s accounts. Android initiates no external bank transfer.

For a drawer deposit or delivery expense, enter a complete request such as “Move 200.00 ILS from the cash drawer into the bank today” or “دفعت ٣٠ توصيل من الدرج”. The server must resolve a unique eligible drawer and bank or delivery category. Android requires the shop date header and checks the amount, direction, currency and description. Review the named accounts or category before approving. Editing opens the named form. A short request cannot approve a transaction.

In the dedicated forms the merchant enters exact names, an amount and optionally a single invoice number for receipt or payment. The initial cash account comes from the authorized bootstrap and can be changed. The server supplies the business date for today. Android checks the date against possible UTC offsets, displays the exact date and validates every submitted label, direction, amount and allocation. The server is responsible for shop timezone and grant revalidation. Every revision replaces the statement and rotates approval. All workflows use the same encrypted pending slot as sales. The retained digest binds the complete terms, including null allocation fields. A lost confirmation requires the original workflow status route even after rollback. Proven absence permits a deliberate identical retry with a retained command, or a fully reviewed replacement.

A fully allocated payment must report `0.00` unallocated. An on-account payment must report its full amount. Expenses and transfers require null. A temporary outage during optional workflow discovery leaves independently verified base actions available. An authentication failure still locks the session.

After a lost cash revision response the old review stays blocked. During the current session only the identical non-posting revision can be replayed. Closing the session loses that revision request. A pending confirmation record survives separately. After process death during replacement of a known-absent review, Android looks up the original event. A matching cancellation permits dismissal of that event only. An unknown or mismatched result keeps the pending slot locked. This path still requires paired proof of server cancellation for a superseded review.

When present, `X-Assistant-Shop-Date` must match the date of the review for today's form. Older servers without this header retain the UTC offset check. A recovered receipt keeps its original date and digest. The separate `X-Assistant-Document-Status` header can show that a posted document has since been reversed. Without that header Android shows only the original outcome. On a sale receipt this status concerns only the referenced customer payment. The invoice and the amounts shown at posting remain unchanged. Check the current customer balance separately. A reversal never enables a retry.

## Optional reviewed records

The [records contract](../../contracts/assistant/records/v1/README.md) adds a default-off `smalltrader.assistantRecords` switch. Discovery requires the base assistant and workflow switches, merchant access, a two-place ILS shop and an explicit action grant from the records endpoint. A missing endpoint leaves the older flows available. No ordinary app permission changes.

New products require a nonempty SKU. Older result lookups still accept a missing product number. Manual draft prices require the authenticated staff permission `sales.invoice.change_price` and fresh server authorization. A recovered successor from an earlier shop day or past its expiry can only be edited or cancelled.

The merchant can review a new customer, supplier or product, or prepare up to twelve lines for a quotation or sale draft. The review shows the submitted selections alongside resolved names, units, prices, tax and totals. Edits replace the whole proposal. Only a deliberate save can confirm it. Drafts cannot post, reserve stock, collect money, convert or send. Current lifecycle and original save evidence are separate.

The records recovery file uses a distinct authenticated namespace and contains only version, scope and attempt metadata. A lookup requires fresh authorization even when new work is disabled. After verified absence, cancel that exact review before preparing another. A lost revision may be recovered in memory using the original non-posting request. Never automatically retry a save. Older clients cannot read this namespace, so retain the file through rollback and resolve pending saves in a compatible client before re-entry.

## Optional reviewed updates

The [updates contract](../../contracts/assistant/updates/v1/README.md) requires the records prerequisites and the additional default-off `smalltrader.assistantUpdates` switch. Only the actions granted by `updates/capabilities` appear. Party edits compare the original and effective names, phone and language. Blank entries preserve the current value. The same party ID and code must be returned after approval.

Accepted quotation conversion preserves the source and quoted prices. Only the warehouse can change during review. Approval links a new unnumbered sales draft, with payment due 30 calendar days after the draft date. No posting, inventory reservation, payment or delivery occurs. A later invoice status is shown separately.

The encrypted records slot also serializes updates. Its version selects one route family, including after rollback. Update evidence adds a digest of the target without storing contact values, source forms or approval tokens. A missing save response permits only a lookup of the original event. A lost non-posting edit can be recovered in the current session or left without saving.

## Customer statement review

In a merchant workspace with the statements profile enabled, **Review full statement** opens the selected currency and dates in a secure read-only dialog. It requires the Assistant customer statement permissions and the ordinary `sales.statement.view` grant. The authenticated merchant read uses the resolved customer ID. Android verifies the period, selected ledger, balances and current page again. If verification fails, close the review and request a fresh statement. The dialog keeps the selected ledger in memory only.

This single-currency view cannot issue a document, create a link or send a message.

## Optional synthetic statement sharing

The separate [sharing v1 profile](../../contracts/assistant/sharing/v1/README.md) requires the default-off `smalltrader.assistantSharing` switch, the Assistant, profiles and statements gates, merchant authentication, all customer statement permissions and `sales.document.share`. Account must independently advertise availability and authorize an existing password-protected, actor-issued statement with an exact synthetic recipient grant. No live delivery adapter, raw contact, URL or password is used by Android.

From a verified customer page, explicitly choose to review **all currencies** for simulated WhatsApp. The frozen copy can differ from the live statement. Review the customer, shop, masked recipient, dates, language, issue time, link expiry, opening balances, entries and totals for each currency. Approval is a separate action and expires within five minutes. Account rechecks the original grant, suppression and link status under lock. The web share manager owns revocation.

Before approval leaves the device, Android encrypts only the status fields under a separate origin, device, actor and company namespace. The original approval cannot be reconstructed from local storage as an authorized action. After interruption, **Check original approval** retrieves the matching receipt or atomically closes an unprocessed review. Missing, denied, malformed and mismatched replies never count as absence. Preserve unresolved proof through reauthentication. A successful simulation records no delivery to a customer.

## Verification and gaps

Run `python3 -B tools/validate-assistant-contract.py --peer PATH_TO_ACCOUNT_CONTRACT_V1`, `python3 -OB tools/validate-assistant-profiles.py`, `python3 -OB tools/validate-assistant-workflows.py`, `python3 -OB tools/validate-assistant-records.py`, `python3 -OB tools/validate-assistant-updates.py` and `python3 -B tools/assistant-schema.py --check`. The hosted [verification script](../../tools/verify-android.sh) runs the Assistant validators, checks generated Kotlin constraints and runs unit tests, lint and release shrinking. The separate [paired scenario](../../tools/paired/README.md#optional-assistant-v1-scenario) requires both pinned repositories and an owned disposable slot. A skipped pairing test is no evidence of settlement.

The native graphics suite `AssistantVisualTest` exercises 22 states in both languages at 320, 393, 640 landscape, 840 and 1440 dp with font scales from 1 to 2. Set `TRADER_VISUAL_OUTPUT_DIR` to a private output directory to exercise both themes per language and capture PNGs. `AssistantComposeTest` separately exercises edits, prompt replacement, transcript correction and resumption. These tests do not replace screen-reader, IME or device verification.

Android `c84f350` and Account `3e0a0f00` passed both guarded scenarios with 48 explicit approvals, 259 requests checked for protected data changes and six reconciliations. The test recovered the original receipt for the edited three-line sale with 100.00 ILS received. The catalogue lookup returned 25.00 ILS without creating a draft. The database inventory matched before and after teardown. This evidence applies only to those revisions.

Android `89e3574d` and Account `4e71de0c` passed the expanded synthetic run with 51 approvals, 284 protected requests and six healthy reconciliations. Both return receipts and an opening stock receipt survived response loss. The sale left ILS 25.00 receivable and the purchase left ILS 3.06 payable with no refunds. The opening lot added two units worth ILS 6.50. One statement simulation survived a lost reply and an earlier closed review stayed closed. No message entered the outbox.

| Native coverage | Current boundary |
| --- | --- |
| Balance, choice, review, edits, cancel, confirmation, status and receipt | Protocol v1. Customer and supplier entry uses a named question with returned ID verification. No native server-issued context handle yet. |
| Media and consent | Synthetic audio correction, native ticket resume, withdrawal and original receipt lookup passed together. Device audio capture, image processing and a complete document workflow remain unqualified. |
| Cash, records and posting | The paired run covered four cash documents, five record saves, three updates, catalogue and draft edits, directories, quotations, a purchase draft, credit sale, full receipt, stock movements and trade opening balances. |
| Staff and statements | The same run verified two staff changes, three payroll documents and their three reversals, three staff report pages and two trade statement pages. |
| Remaining proof | External banking, cheque processing, settings, export, real delivery, forget, messaging binding and notification delivery remain open. |
| Device acceptance | Physical process death, upgrade with pending outbox, hardware keystore, TalkBack, IME, scaled screen matrix, user trials and performance require separate evidence. |
