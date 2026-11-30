# Android Releases & Updates

Lean pilot release playbook for `com.aistudio.smalltrader.psdukx`. Defines procedure only — **not** approval to distribute, deploy, or activate live endpoints.

## 1. Current Identity & Outbox Upgrade Rules

- **Current source identity:** `versionName = "1.4.6"`, `versionCode = 12`, prepared to correct the code11 startup request rejection. A version bump alone does not establish a built/verified artifact; use the external release manifest for APK checksum, signer, source and qualification. `applicationId = "com.aistudio.smalltrader.psdukx"`, origin `https://account.palsync.net` remain unchanged. Preserve all prior signed artifacts. Physical upgrade/local-data/Keystore/outbox acceptance remains unverified.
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

- Owner sign-in on code11 failed while Chrome on the same phone reached the website. A compiled production-transport probe reproduced successful challenge/login followed by local rejection of bootstrap `include=currency_minor_units`, before an HTTP request. The query allowlist now accepts only that exact include on bootstrap; other endpoints and values remain rejected. A real-socket transport plus strict-parser regression reproduces the original failure and verifies the correction. Local transport contract failures use the existing bilingual setup error, rather than a misleading connection error. Physical owner sign-in still requires confirmation on the corrected APK; JVM HTTPS and parser evidence does not constitute Android device acceptance.
- The Account web release is live from `main`; a current off-host snapshot restored and migrated successfully in isolation. Historical and independent key-loss recovery remain unverified.
- Template defaults remain conservative. Deployed backend96c3544 enables authorized Mobile V1/merchant/V2 online-core globally; offline capture/company policies remain **OFF**; **mobile document discounts are NOT implemented** (future proposal only; nonzero discounts rejected in production); shift-close submission remains **blocked**; physical device/KVM acceptance remains **unverified**.
- References: [Android versioning](https://developer.android.com/studio/publish/versioning), [App signing](https://developer.android.com/studio/publish/app-signing), [apksigner](https://developer.android.com/tools/apksigner).
