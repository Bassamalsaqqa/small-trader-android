# Android Releases & Updates

Lean pilot release playbook for `com.aistudio.smalltrader.psdukx`. Defines procedure only — **not** approval to distribute, deploy, or activate live endpoints.

## 1. Current Identity & Outbox Upgrade Rules

- The [release record](../README.md#current-release--verification-reality) lists private builds through 1.4.13 (19) and the 1.4.14 (20) target. Verify the private build receipt, installed package and certificate SHA-256 `97cf2b6a04223f59903a502d252986705ccca610bf01ddd737954357ecd328fc` before an in-place upgrade. Never install over a signer mismatch or clear pending data.
- For code 20, record the version and signer actually installed, pending count and identifiers privately before the upgrade. After restarting, sign in normally, verify retained work, and confirm that a retry produces a single result. Check a receipt and a customer statement in English and Arabic against the source. Use an approved test destination. Cancel the system chooser and return to the same document. With an expired test session, neither action may replace the clipboard or launch a chooser. Preserve the queue through sign-in. Test genuine peripherals separately. The live app supports manual barcode entry and system sharing.
- Continue the outstanding purchase checks. On a device with existing bills, open Purchases and Supplier Detail separately. Check that the first load shows authorized bills, a failed page offers Retry, and reopening does not duplicate records. Then check retained drafts, pending operations, sign-in and the partial-payment steps below.
- **Signing Incompatibility & Pending Outbox Rule:** The release signing certificate is **incompatible** with debug installs (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). **Preserve pending offline outbox records; NEVER uninstall, clear app data, or downgrade an installation holding pending outbox sales.** Always bump `versionCode` for every distributed build.
- **Independent Versioning:** Android, mobile API contract revision, and Laravel backend version independently; record tested compatibility externally in release notes rather than pinning self-referential HEAD SHAs inside source docs.

## 2. Six-Step Release Procedure

1. **Prepare:** Bump `versionCode` / `versionName` in `app/build.gradle.kts` on a clean reviewed commit (do not tag yet). Confirm default-OFF pilot flags (`staffReadWorkspace=false`, `offlineOwnerPilot=false`, `staffAllowHttpLoopback=false`).
2. **Verify:** Run JVM/Robolectric suite, lint, contract validator, and paired harness (record exact counts/skips):
   ```bash
   ./gradlew :app:testDebugUnitTest :app:lintDebug
   python3 tools/validate-mobile-contract.py && python3 -O tools/validate-mobile-contract.py
   ```
   *(Device/KVM emulator checks, hardware Keystore, TalkBack, IME, CameraX, and Bluetooth ESC/POS remain unverified until run on physical hardware.)*
3. **Build & Verify Signed APK:** Never ship `benchmark` or `-Psmalltrader.allowInsecureDebugSigningForRelease=true`. Supply owner keystore via env vars (`KEYSTORE_PATH` or `MYAPP_UPLOAD_STORE_FILE`, `STORE_PASSWORD`, `KEY_PASSWORD`; alias `upload`). `validateReleaseOrigin` enforces strict HTTPS `STAFF_WORKSPACE_ORIGIN`.
   ```bash
   ./gradlew :app:assembleRelease
   apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
   sha256sum app/build/outputs/apk/release/app-release.apk
   ```
4. **Upgrade Compatibility Check:** Install in place (`adb install -r`) over the previous release-signed pilot build on a test device; verify Room outbox v1->v2->v3 (`OutboxDatabase`, nullable `currency_minor_units`) records, auth locks, and pending sales survive intact without destructive fallback.
5. **Approve & Tag:** Present the release record below to the Owner. Only after approval, tag the verified commit (`v<version>`) and share the signed APK privately (never commit APKs to Git).
6. **Install In Place:** Distribute via private channel (`adb install -r app/build/outputs/apk/release/app-release.apk`). On defect, ship a higher `versionCode`; never uninstall pending data.

## 3. Release Record Template (External Pinning)

```text
Version / versionCode: <versionName> / <versionCode>
Source & Compatibility: Android <commit>, Backend <commit/release>, API contract <revision>
Checks: <unit/paired/lint counts & skips; device acceptance status>
Artifact: <APK SHA-256> / Signer: <cert SHA-256>
Approval & Distribution: <Owner decision and private channel>
```

## 4. Current Release Limits

- The 18 December Account b1.3 rollout restored the encrypted pre-change backup in isolation and passed six reconciliations for each company after reopening. This does not establish independent recovery after key loss.
- Authorized online sales and recovery were enabled. Offline sales and subscription enforcement stayed off. Verify effective settings before testing. Use a disposable company for any financial exercise.
- A recorded cash count leaves the shift open. Exclusive close and automatic variance posting have no approved contract. Mobile document discounts remain disabled.

## 5. Online partial-payment acceptance

Use a registered customer in a disposable test company. Repeat in Arabic and English.

1. At cash checkout, enter 4.37 ILS against a 12.50 ILS sale. Full cash confirmation stays disabled. Choose the customer and review the partial payment. Check the customer name, 4.37 received and 8.13 due. Cancel and verify the basket and cash entry remain intact.
2. Confirm once. Match the receipt to one posted invoice, one cash payment and one inventory issue for the single stock line. Check that receivables increase by 8.13 and that the next sale uses refreshed credit capacity.
3. Exercise a lost reply with the paired test harness. Check the original event after restart. Replaying that event must return the existing invoice and payment without further stock or ledger changes. Keep an uncertain sale on hold until its status is verified.
4. Verify that walk-ins, a disconnected device, an unknown balance with a configured limit, and a remainder over that limit cannot use partial settlement. Test exact payment, change and full credit separately. Offline capture still requires full cash.
