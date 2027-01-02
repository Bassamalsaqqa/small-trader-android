# Offline upgrade and recovery plan

## Scope

Android 1.4.15 (21) at `3b961573` and the 1.4.16 (22) candidate both use Room version 3. A normal upgrade reopens the file. It does not run a schema migration. Older file fixtures exercise the separate 1 → 2 → 3 and 2 → 3 paths. The signed package, Android Keystore, process death and hardware are outside the host checks.

## Before an authorized upgrade

1. Identify the installed package, signer, build and active company, actor and device. Keep the previous signed artifact and an approved recovery path. Never uninstall, clear storage, change signing identity or export secret keys.
2. With networking disconnected, use synthetic accounts to capture pending and uncertain sales, a pending payment and a locked scope. Record counts, local references, idempotency keys, payload digests, attempts, receipts, balances, currencies, lease and revision in private evidence. Include a three-decimal currency, a partial payment and identical labels in separate companies.
3. Update in place with matching identity. Measure time from launch to usable offline workspace, queue inspection and first authorized recovery separately. Repeat after restart. Compare the same workload on the previous build before making any performance claim.

## Required checks

- Open twice offline. Verify exact encrypted payloads, immutable identifiers, metadata, counted cash, precision, form intents, locks and attempts. No request, status promotion or new command should result from opening. A missing legacy currency precision stays unknown.
- Revoke access and change companies. Keep the original queue locked and unreadable in the wrong scope. Restore access only through the authorized account. Confirm the same uncertain operation with Laravel before any retry. Never replay an ambiguous financial outcome as a new sale.
- Confirm exactly one original receipt and one set of matching stock, ledger and payment effects after controlled synchronization. Check repeated status lookup, duplicate submission protection and changed-payload refusal independently.
- On a disposable copy exercise failed opens, interrupted upgrades and unavailable keys. Check old file version, identity, original payloads, attempts and foreign keys without invoking delivery. Preserve all database sidecars. Do not assume an APK downgrade is supported.

## Stop and recover

An incompatible populated merchant command table blocks opening. There is no verified conversion for an unknown payload. Preserve the original file, WAL, shared memory and Keystore context together. Stop delivery and investigate the schema using an authorized recovery copy. Do not rebuild from display text or mark uncertain work absent. Require independent review and a verified recovery rehearsal before any conversion. Only an empty incompatible table is recreated, inside the upgrade or open transaction. Existing backups remain untouched.

If timing, scope, precision, reconciliation or durability checks fail, withhold distribution. Use the supported build and original compatible data only under an approved rollback procedure. Never overwrite newer pending commands with an older snapshot.
