# Android Releases & Updates

Lean pilot release playbook for `com.aistudio.smalltrader.psdukx`. Defines procedure only — **not** approval to distribute, deploy, or activate live endpoints.

## 1. Current Identity & Outbox Upgrade Rules

- **Unissued source candidate.** `versionName = "1.4.10"`, `versionCode = 16`. No APK has been issued or approved for distribution. Record separate build and acceptance evidence for code 16.
- **Frozen private acceptance build.** v1.4.9 (code 15) is pinned to `257313f74a0c6983ed6e744a52037687d5aa039c`. See the [README](../README.md#current-release--verification-reality) for the signed APK checksum. Physical upgrade, local data, Keystore and outbox checks under #26 remain pending.
- **Prior evidence.** Code14 remains historical candidate evidence. The signed code13 candidate is pinned externally to `e123b0f`; later source changes, including the catalog selected-amount correction, do not inherit that APK's qualification and require a higher version code before distribution. Use the external manifest for checksum, signer, source and checks. `applicationId = "com.aistudio.smalltrader.psdukx"` and origin `https://account.palsync.net` remain unchanged. Preserve prior signed artifacts.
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

- Code11 sign-in failed while Chrome on the same phone reached the website. The bootstrap query allowlist correction shipped in code12; the owner confirmed sign-in on a Poco X6 Pro. That confirmation does not establish full workflows or upgrade/data retention. Code13 has source/manifest review, local unit/lint/signed-build evidence and paired canonical-sale evidence; physical code12→13 acceptance remains pending. Catalog selected amounts now derive from exact saved line totals and fractional quantities instead of catalog-price multiplication; this follow-up is unreleased until its own review and release qualification.
- The latest controlled Account release verified a fresh complete encrypted off-host recovery point and separate key custody. Restoration of that latest point has not been rehearsed; earlier recovery evidence does not establish it.
- Template defaults remain conservative. The last verified deployed backend `8e02621` enables authorized Mobile V1/merchant/V2 online-core globally; offline capture/company policies remain **OFF**; **mobile document discounts are NOT implemented** (future proposal only; nonzero discounts rejected in production); shift-close submission remains **blocked**; physical device/KVM acceptance remains **unverified**.
- References: [Android versioning](https://developer.android.com/studio/publish/versioning), [App signing](https://developer.android.com/studio/publish/app-signing), [apksigner](https://developer.android.com/tools/apksigner).

## 5. Code 16 online partial-payment acceptance

Use a registered customer in a disposable test company. Repeat in Arabic and English.

1. At cash checkout, enter 4.37 ILS against a 12.50 ILS sale. Full cash confirmation stays disabled. Choose the customer and review the partial payment. Check the customer name, 4.37 received and 8.13 due. Cancel and verify the basket and cash entry remain intact.
2. Confirm once. Match the receipt to one posted invoice, one cash payment and one inventory issue for the single stock line. Check that receivables increase by 8.13 and that the next sale uses refreshed credit capacity.
3. Exercise a lost reply with the paired test harness. Check the original event after restart. Replaying that event must return the existing invoice and payment without further stock or ledger changes. Keep an uncertain sale on hold until its status is verified.
4. Verify that walk-ins, a disconnected device, an unknown balance with a configured limit, and a remainder over that limit cannot use partial settlement. Test exact payment, change and full credit separately. Offline capture still requires full cash.
