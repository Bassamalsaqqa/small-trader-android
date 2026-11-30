# التاجر الصغير · Small Trader (Android)

Arabic-first (RTL) / English (LTR) Kotlin + Jetpack Compose (Material 3) POS, merchant ledger, inventory, and encrypted offline-outbox client integrated with **`Bassamalsaqqa/account`** (`/api/mobile/v1` and `/api/mobile/v2`), plus an isolated debug-only demo mode.

## Current Release & Verification Reality

- **Release Identity:** Private manual-test candidate **`v1.4.4` (`versionCode = 10`)** is pinned to `f64db1fcc5662a6d3cbbbe7c9d01d7f20311b414`. Its signed APK SHA-256 is `10de894cc9c09f28d61de4ad72f310bb339300a2b5428cd75bf24f178b118d5c`; signer SHA-256 remains `97cf2b6a04223f59903a502d252986705ccca610bf01ddd737954357ecd328fc`. `applicationId = "com.aistudio.smalltrader.psdukx"`, origin `https://account.palsync.net`. Prior code-7/8/9 artifacts remain preserved. APKs and recovery/signing material stay private, outside GitHub. This is not stable-release or physical-device acceptance.
- **Critical Signing & Outbox Safety:** The release signing certificate is **incompatible** with debug builds (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). **Preserve pending offline outbox records; NEVER uninstall an installation that has pending outbox data.**
- **Default-OFF Flags (`gradle.properties` / `app/build.gradle.kts`):** `smalltrader.staffReadWorkspace=false`, `smalltrader.staffAllowHttpLoopback=false`, `smalltrader.offlineOwnerPilot=false`, `smalltrader.allowInsecureDebugSigningForRelease=false` (backend mobile & offline APIs also default **OFF**).
- **Automated Verification:**
  - Exact code-10 source above passed **1,046 tests / seven existing skips** (1,053 total, 92 suites), zero failures/errors; debug/release lint each passed with zero errors and 30 warnings. Auth-focused 132 and instrumented shift-close 26 passed. Standard minified R8 release build, application/version and same-certificate verification passed. Later source changes require their own qualification; these counts describe the pinned APK only.
  - Paired real-HTTP harness ([`tools/paired/README.md`](tools/paired/README.md)): the code-9 source `5b8cbb5` passed 12 sale vectors and six reconciliations against Account `90bf9bd`. Exact combined performance-backend/code-10 paired execution remains pending; the standard suite skips it without a dedicated handoff.
  - Root verified real HTTPS challenge/login, requested and legacy bootstrap, products, customers and home using compiled Android parsers against deployed Account `96c354497fc5df46d9634ac3da1f685d7804fb20`. The missing opt-in currency metadata blocker is corrected there. Authorized merchant/V2/online-sale gates are enabled globally under server permissions; offline capture/company policy, subscriptions and registration remain OFF. This read-only live check is not a financial posting or physical-device test.
  - Contract validator (`tools/validate-mobile-contract.py`): validates schemas, OpenAPI 3.1, fixtures, JCS vectors, and `manifest.sha256` parity in normal and `-O` modes.
- **Blocked / Unverified / Proposals:**
  - **Physical device & KVM emulator:** **BLOCKED / UNVERIFIED** (no physical device/emulator for hardware `AndroidKeyStore`, `BOOT_COUNT`, TalkBack, IME, CameraX, or Bluetooth ESC/POS printing).
  - **Deployment & Restore:** The Account web release is live from `main`. A current off-host snapshot restored and migrated successfully in isolation, with protected-record decryption and all six reconciliations. Historical and independent key-loss recovery remain unverified.
  - **Document Discounts & Shift Close:** Mobile document discounts are a **FUTURE PROPOSAL (NOT IMPLEMENTED)** — production checkout rejects nonzero discounts. Shift close UI remains **BLOCKED** pending backend contract guarantees ([Shift Count Blocker](docs/SHIFT_COUNT_CONTRACT_BLOCKER.md)).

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
| [Release Playbook](docs/RELEASING.md) | **Single authority** for `v1.4.2` (`versionCode 8`) signing, upgrades & outbox safety |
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
