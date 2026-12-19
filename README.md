# التاجر الصغير · Small Trader (Android)

Arabic-first (RTL) / English (LTR) Kotlin + Jetpack Compose (Material 3) POS, merchant ledger, inventory, and encrypted offline-outbox client integrated with **`Bassamalsaqqa/account`** (`/api/mobile/v1` and `/api/mobile/v2`), plus an isolated debug-only demo mode.

## Current Release & Verification Reality

- **Previous private build.** v1.4.9 (code 15) is frozen at `257313f74a0c6983ed6e744a52037687d5aa039c`. Its signed APK SHA-256 is `210d08477a467797493d5a7a528b7d2368ab45c1d0a048d038f191f095def62f`. The application ID remains `com.aistudio.smalltrader.psdukx`. Keep signing and recovery material outside Git.
- **Previous private build.** The signed v1.4.10 (code 16) APK corresponds to the source tree of `818278d0` and retains the code 15 signer. APK SHA-256 `097179e95029f93429469b7c1ca50dd791c6cb77ff0d75e3896e993df83b6ce5`.
- **Previous private build.** [1.4.11 (17)](https://github.com/Bassamalsaqqa/small-trader-android/releases/tag/v1.4.11) at `41da9d90` loads purchase history on entry from Purchases and Supplier Detail. The public prerelease contains source only. The private APK SHA-256 is `bfc30ee46620db6ad8272227c4ab16981b99300645aa626360d63293f02376b5`. It retains the code 16 signer. Physical acceptance under [#26](https://github.com/Bassamalsaqqa/small-trader-android/issues/26) remains open. Later changes require a new build and version code.
- **Previous private builds.** 1.4.12 (18) at `34108321` recorded cash counts as observations. Its APK SHA-256 is `debac6079e82d5ee4eabc4bbea30cc51536d905b0c04fc9994ddc1cd3ce367fc`. 1.4.13 (19) at `5d77ea02`, identical in source to merged `434937b8`, added reviewed statements. Its APK SHA-256 is `2f8e6270e8920ba7f930f0bf52fd55a7ed7de7b78abf7435ed75d23297abbdae`. Both retained the signer recorded in the [release procedure](docs/RELEASING.md).
- **Private acceptance target 1.4.14 (20).** Copy and Share recheck session expiry and the reviewed workspace before sending a receipt or statement. Receipt previews and exports share one document snapshot. Pending receipts are labelled, and confirmed receipts use the official invoice number. For the signed APK identity use the private build receipt. Keep [device acceptance](https://github.com/Bassamalsaqqa/small-trader-android/issues/26) open until an approved phone passes the in-place upgrade with pending records retained.
- **Live backend.** The 19 December 2026 b1.4 release record for Account `f458c3e1` confirms Mobile V1, merchant API and V2, including online sale submission and recovery for authorized merchants across all companies. Offline sales and subscription enforcement remained disabled. Check the effective configuration before relying on these capabilities. Disposable tests can enable additional capabilities only in their isolated process.
- **Critical Signing & Outbox Safety:** The release signing certificate is **incompatible** with debug builds (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). **Preserve pending offline outbox records; NEVER uninstall an installation that has pending outbox data.**
- **Default-OFF Flags (`gradle.properties` / `app/build.gradle.kts`):** `smalltrader.staffReadWorkspace=false`, `smalltrader.staffAllowHttpLoopback=false`, `smalltrader.offlineOwnerPilot=false`, `smalltrader.allowInsecureDebugSigningForRelease=false` (backend mobile & offline APIs also default **OFF**).
- **Verification.** Run the [real HTTP pair](tools/paired/README.md) with both source SHAs pinned. The ordinary unit suite skips it. Earlier sign-in evidence cannot qualify an in-place upgrade to code 20. Verify retained data, Keystore, pending outbox, process death and EN/AR input on the owner device before release.
  - Contract validator (`tools/validate-mobile-contract.py`): validates schemas, OpenAPI 3.1, fixtures, JCS vectors, and `manifest.sha256` parity in normal and `-O` modes.
- **Blocked / Unverified / Proposals:**
  - **Device acceptance.** Emulator and JVM results do not establish physical Keystore retention, restart recovery, TalkBack, IME, CameraX or Bluetooth printing on the owner’s device.
  - **Deployment & Restore:** The Account web release is live from `main`. A current off-host snapshot restored and migrated successfully in isolation, with protected-record decryption and all six reconciliations. Historical and independent key-loss recovery remain unverified.
  - **Document Discounts & Shift Close:** Mobile document discounts are a **FUTURE PROPOSAL (NOT IMPLEMENTED)** — production checkout rejects nonzero discounts. Authorized users can record a cash count. The shift remains open and no variance entry is posted ([Shift Count Blocker](docs/SHIFT_COUNT_CONTRACT_BLOCKER.md)).

## Toolchain & Commands

Configured in `app/build.gradle.kts` & `gradle/libs.versions.toml`: Gradle `9.3.1`, AGP `9.1.1`, Kotlin `2.2.10`, Compose BOM `2024.09.00`, Room `2.7.0`, OkHttp `4.10.0`, `compileSdk 36.1`, `minSdk 24`, `targetSdk 36`, Java 11 target (tested on JDK 21).

```bash
# Build debug APK & run standard JVM/Robolectric tests + lint
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug

# Contract & schema validation (Python 3.10+)
python3 tools/validate-mobile-contract.py && python3 -O tools/validate-mobile-contract.py

# Opt-in outbox scale benchmark (1,000 encrypted records; skipped in normal runs)
OUTBOX_BENCHMARK_ENABLED=true ./gradlew :app:testDebugUnitTest \
  --tests "com.example.data.mobile.outbox.OutboxScaleBenchmarkHarnessTest"
```

See [Release Playbook](docs/RELEASING.md) for signed release builds and [Paired Harness](tools/paired/README.md) for live loopback Laravel integration.

## Source Architecture (`app/src/main/java/com/example/`)

- **`MainActivity.kt` & `ui/navigation/`:** `AppLaunchTargetResolver` gates `FULL_SHELL` (`AuthenticatedTraderApp`), `STAFF_WORKSPACE` (`StaffWorkspaceApp`), `UNCONFIGURED`, or debug-only `DEMO_TRADER` (never silent demo fallback in release).
- **`data/mobile/`:** Contract primitives & JCS (`contract/`, `contract/v2/`), `client/` (`MobileMerchantApiClient`), `merchantread/`, `readclient/` (`SmallTraderReadClient`, isolated `OkHttpTransport`), `session/` (`SecureStaffSessionStore` in `noBackupFilesDir`, `StaffSessionCoordinator`), `outbox/` (Room v3 `OutboxDatabase` with non-destructive v1->v2->v3 migrations, `STO/1` AES-256-GCM encryption, `AUTH_BLOCKED` scope locks), `offline/` (`OfflineLeaseStore`, `RestrictedOfflineWorkspace`, `BOOT_COUNT`), `sync/` (`SaleSyncCoordinator`, `HttpSaleSyncGateway`), `integration/` (`OutboxAuthDenialBridge`).
- **`data/` & `viewmodel/`:** `TraderRepository`, `ProductionTraderRepository`, debug-only `OfflineDemoTraderRepository`, `SampleCatalog`, `ProductSearch`, `TraderViewModel`, `TraderUiState`.
- **`ui/`:** `AuthenticatedTraderApp`, `RestrictedOfflineScreen`, `OfflinePilotControls`, `staff/`, `screens/` (Home, NewSale, InvoiceReview, CashPayment, Receipt, Customers, Suppliers, Purchases, ProductsCatalog, PeopleHub, BusinessExtraScreens), `components/`, `shell/`, `theme/` (`IBM Plex Sans Arabic`, Western digits via `WesternFormatters`).

## Documentation Index (Current vs Historical)

### Current & Authoritative

| Document | Scope |
|---|---|
| [AGENTS.md](AGENTS.md) | Posting authority, decimal/JCS/idempotency/Keystore invariants |
| [Release Playbook](docs/RELEASING.md) | Release signing, upgrades & outbox safety |
| [Paired Financial Harness](tools/paired/README.md) | Real-HTTP Android <-> Laravel `tools/paired/` verification |
| [Local Android Handoff](docs/LOCAL_ANDROID_HANDOFF.md) | Developer setup, build flags, and integration status |
| [Surface Coverage Matrix](docs/SURFACE_COVERAGE.md) | Live-wired vs debug-demo vs simulated vs blocked surfaces |
| [Product Picker & Search](docs/workflows/product-picker.md) | Arabic normalization, tiered ranking, and bounded search rules |
| [Frozen Mobile Contract ADR-0001](docs/integration/mobile-v1/ADR-0001-mobile-v1-contract.md) | SHA-256 pinned contract baseline (also see [Revision 3](docs/integration/mobile-v1-revision-3-decisions.md)) |
| [Font Licenses](docs/fontlicense/README.md) | IBM Plex Sans Arabic SIL OFL 1.1 provenance & hashes |

### Historical Milestones, Proposals & Evidence

- **Blockers & Proposals (Historical / Not Live):** [Shift Count Blocker & Discount Gate](docs/SHIFT_COUNT_CONTRACT_BLOCKER.md), [Financial Tax Protocol Proposal](docs/integration/financial-tax-protocol-proposal.md).
- **Historical Integration & Milestone Reports:** [Integration Candidate](docs/integration/android-integration-candidate.md), [Paired Read Pilot](docs/integration/paired-read-pilot.md), [Offline Persistence Handoff](docs/OFFLINE_PERSISTENCE_CORRECTION_HANDOFF.md), [Offline Review Correction](docs/integration/offline-review-correction-075d5bc.md), [Remember Session Handoff](docs/REMEMBER_SESSION_HANDOFF.md), [Revision 2](docs/integration/mobile-v1-revision-2-decisions.md), [Revision 3](docs/integration/mobile-v1-revision-3-decisions.md), and module foundation notes (`docs/integration/android-*.md`).
- **Historical Prototype / UX Archives:** [Candidate v3](docs/CANDIDATE_V3_HANDOFF.md), [Stitch Native](docs/STITCH_NATIVE_HANDOFF.md), `docs/PHASE1_*.md`, `docs/PR3_*.md`, `docs/*_IMPLEMENTATION.md`, [Brand Provenance](docs/PARENT_BRAND_PROVENANCE.md), `docs/android-merchant-ux-reset/`, and evidence directories (`docs/integration/*-evidence/`, `docs/candidate-v3/`, `docs/phase1-evidence/`).

### Historical build reports

The [release scoreboard](https://github.com/Bassamalsaqqa/account/issues/112#issuecomment-7373955277) tracks current status. Earlier handoffs document their own revisions. For raw Gradle logs, JUnit XML and lint reports cited there, run from the repository root with the original history available. This restores only archived reports into a new temporary directory and verifies their hashes.

```sh
root=$PWD
dest=$(mktemp -d)
cut -c67- docs/historical-reports.sha256 | xargs -d '\n' git archive 711be4a5d09681ae69a9ac5f327055e5968d760d -- | tar -x -C "$dest"
(cd "$dest" && sha256sum -c "$root/docs/historical-reports.sha256")
```
