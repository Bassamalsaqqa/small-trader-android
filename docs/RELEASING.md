# Android releases and in-place updates

Use the private release record to match `com.aistudio.smalltrader.psdukx`, the source commit and the installed signer. Distribution and signing require the owner's authorization.

## 1. Current Identity & Outbox Upgrade Rules

Check the [version pair](../README.md#current-release--verification-reality), installed version and certificate SHA-256 `97cf2b6a04223f59903a502d252986705ccca610bf01ddd737954357ecd328fc`. Debug and release signatures differ. **Upgrade in place only.** Stop unless the signer matches and the code increases. Never uninstall, downgrade, clear data or discard pending work. Corrections require a higher compatible version.

For 1.4.16 (22), complete the [upgrade and offline rollback rehearsal](integration/android-22-rehearsal.md). Record the private signed predecessor 1.4.15 (21) separately from any development build with the same version. Only the release coordinator handles signing and distribution.

## 2. Six-Step Release Procedure

1. Check the reviewed commit, version name, increasing version code, HTTPS origin and disabled pilot, loopback and debug-signing flags. Keep the staff read workspace off. Record Android, API revision and Account versions independently.
2. Run the [local gates](LOCAL_ANDROID_HANDOFF.md), release lint and [paired HTTP checks](../tools/paired/README.md). Record exact tree IDs, test counts and skips.
   For code 22, verify the b1.6 product creation contract against the intended Account revision on a disposable business. Lose a product creation reply, retry the same key and confirm one product, the selected unit and no stock change. Reject a different payload. For a missing code 20 reply, search the catalog first. Its key cannot be recovered.
3. Supply the private upload keystore through `KEYSTORE_PATH` or `MYAPP_UPLOAD_STORE_FILE`, alias `upload`, `STORE_PASSWORD` and `KEY_PASSWORD`. Keep secrets outside Git and logs. Verify the actual APK. Never distribute a benchmark or debug-signed build.
   ```bash
   ./gradlew :app:lintRelease :app:assembleRelease
   apk=app/build/outputs/apk/release/app-release.apk
   apksigner verify --verbose --print-certs "$apk"
   apkanalyzer apk summary "$apk"
   sha256sum "$apk"
   ```
4. On an approved test device, record the installed predecessor, signer, pending IDs and counts privately. Use a disposable business. Test the actual predecessor and cover signed codes 21 and 20 on separate approved installations where they differ from it. Upgrade in place with `adb install -r "$apk"`. Check Keystore, Room migrations, pending records and auth locks. Restart offline, reauthenticate and reconnect. Verify one invoice, one intended payment and one stock effect for a single stock line. Repeat a lost acknowledgement without creating a second transaction.
5. Compare Arabic and English receipts and statements with their source. Cancel the chooser and return. Expiry or revocation must block both Copy and Share without altering the clipboard or pending work. Check TalkBack, IME, large text and supported external input on hardware. Check Purchases and Supplier Detail separately with existing bills, failed pagination, retry, retained drafts and no duplicate rows.
6. Submit the record for approval before tagging the verified commit `v<version>` or distributing the APK privately. Never attach a signed APK to a public release. Keep [device acceptance](https://github.com/Bassamalsaqqa/small-trader-android/issues/26) open while evidence is missing.

## 3. Release record

Privately record version, build code, installed predecessor, exact source and API pair, APK and signer digests, test outcomes, remaining device checks, owner decision and delivery channel. Keep prior signed artifacts and recovery material.

| Private build | Source | APK SHA-256 |
|---|---|---|
| 1.4.9 (15) | `257313f74a0c6983ed6e744a52037687d5aa039c` | `210d08477a467797493d5a7a528b7d2368ab45c1d0a048d038f191f095def62f` |
| 1.4.10 (16) | `818278d0` | `097179e95029f93429469b7c1ca50dd791c6cb77ff0d75e3896e993df83b6ce5` |
| [1.4.11 (17)](https://github.com/Bassamalsaqqa/small-trader-android/releases/tag/v1.4.11) | `41da9d90` | `bfc30ee46620db6ad8272227c4ab16981b99300645aa626360d63293f02376b5` |
| 1.4.12 (18) | `34108321` | `debac6079e82d5ee4eabc4bbea30cc51536d905b0c04fc9994ddc1cd3ce367fc` |
| 1.4.13 (19) | `5d77ea02`, tree of `434937b8` | `2f8e6270e8920ba7f930f0bf52fd55a7ed7de7b78abf7435ed75d23297abbdae` |
| 1.4.14 (20) | `acb07abf`, tree of `14f5e2ff` | Private signed receipt |

## 4. Current Release Limits

Use [surface coverage](SURFACE_COVERAGE.md) for supported operations and feature holds. An isolated server restore does not establish recovery after key loss. Do not activate the offline pilot to run routine acceptance.

## 5. Online partial-payment acceptance

Use a registered customer in a disposable test company. Repeat in Arabic and English.

1. At cash checkout, enter 4.37 ILS against a 12.50 ILS sale. Full cash confirmation stays disabled. Choose the customer and review the partial payment. Check the customer name, 4.37 received and 8.13 due. Cancel and verify the basket and cash entry remain intact.
2. Confirm once. Match the receipt to one posted invoice, one cash payment and one inventory issue for the single stock line. Check that receivables increase by 8.13 and that the next sale uses refreshed credit capacity.
3. In the paired harness, drop the reply after commit. After restart, confirm the ordinary sale status check sends no POST. Assistant status uses a separate read-only POST and must never resend confirmation. Replay separately. Verify the same invoice and payment without further stock or ledger changes. Keep unresolved sales on hold.
4. Verify that walk-ins, a disconnected device, an unknown balance with a configured limit, and a remainder over that limit cannot use partial settlement. Test exact payment, change and full credit separately. Offline capture still requires full cash.
