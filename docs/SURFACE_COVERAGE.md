# Small Trader Android — Surface Coverage Matrix

Truthful classification of Android surfaces distinguishing **Live Backend-Wired** (gated behind default-OFF flags), **Debug-Demo Only** (`OfflineDemoTraderRepository`), **Interactive Simulation / Shallow Preview**, and **Blocked / Future Proposal**.

## 1. Shell, Auth & Offline Gate Surfaces

| Surface | Classification | Notes & Authority |
|---|---|---|
| `StaffSignInScreen`, `StaffMfaScreen`, `StaffCompanySelectScreen` | **Live-Wired (Flag-Gated)** | Uses `/api/mobile/v1/auth/*` + `SecureStaffSessionStore` (`noBackupFilesDir`). Defaults OFF via `AppLaunchTargetResolver`. |
| `StaffWorkspaceScreen` & `StaffOutboxRecoveryScreen` | **Live-Wired (Flag-Gated)** | Read-only catalog/customer workspace (`SmallTraderReadClient`) + scoped outbox health gate (`OutboxHealthInspector`). |
| `RestrictedOfflineScreen` | **Live-Wired (Pilot Flag OFF)** | Active only with `OFFLINE_OWNER_PILOT=true` + acquired V2 server lease (`BOOT_COUNT` bound). Labels pending sales provisional. |
| `Demo Role Switcher` (`UserProfileScreen`) | **Debug-Demo Only** | Isolated to debug demo sessions; unavailable in production/staging launch targets. |

## 2. Core Merchant Commerce Surfaces (`AuthenticatedTraderApp` / `screens/`)

| Surface | Production (`ProductionTraderRepository`) | Debug Demo (`OfflineDemoTraderRepository`) | Notes |
|---|---|---|---|
| **Home (`HomeScreen`)** | **Live-Wired** (`GET .../home`) | Working In-Memory Demo | Role-gated pulse, resume basket, authorized server shortage count. |
| **Catalog & Search (`NewSaleScreen`, `ProductsCatalogScreen`)** | **Live-Wired** (`GET/POST/PUT .../products`, `/inventory/adjustments`) | Working In-Memory Demo | Arabic-normalized search (`ProductSearch`); stock transfer is shallow preview (`transfers/preview`). |
| **Sale Review & Discounts (`InvoiceReviewScreen`)** | **Live-Wired (Discounts Blocked)** | Working In-Memory Demo | Nonzero discounts hidden/rejected in production; restored nonzero-discount drafts show `RestoredUnsupportedDiscountCard`. **Mobile document discount is a FUTURE PROPOSAL (not implemented).** |
| **Cash / Credit Checkout (`CashPaymentScreen`, `ReceiptScreen`)** | **Live-Wired** (V2 `/sales/online-cash`, V1 `/sales/invoices*`) | Working In-Memory Demo | Online checkout includes partial cash for registered customers. The remainder stays due, and interrupted confirmations reuse the original event. V1 invoice paths remain available; offline capture held OFF. Local receipts keep the provisional warning and local reference in preview, Copy and Share. Confirmed sales use the server invoice number verified for the same delivery. If unavailable, the receipt says so. A local counter never substitutes for a live invoice number. Receipts freeze authoritative transaction currency (no mutable tenant currency or `₪` fallback), render exact `BigDecimal` values at human 2dp across screen/print/share/copy, keep missing legacy currency truthfully unavailable, and never infer tender/change when `hasLocalTenderDetails = false` (showing settled `Paid` in transaction currency with Tender/Change marked `Unavailable`). |
| **Customers & Debt Ledger (`CustomersScreen`, `PeopleHubScreen`)** | **Live-Wired** (V1 `/customers*`, `/settlement-targets`, `/payments`) | Working In-Memory Demo | Separates AR receivables vs advances; explicit allocation targets; review a loaded statement for this customer, then copy or open the Android share sheet. Demo statements are labeled and copy-only. Live receipt and statement exports require the reviewed screen, the same authorized workspace and a session that has yet to expire. A blocked action leaves pending records intact. |
| **Suppliers, Purchases & GRN** | **Live, scoped** | Separate demo flow | Itemized bills, supplier settlement, paged history and partial receipts with original-request recovery. Text-only bills are disabled in production. Use the web for returns and reconcile ambiguous legacy attempts before proceeding. |
| **Expenses (`BusinessExtraScreens`)** | **Live-Wired** (V1 `/expenses*`) | Working In-Memory Demo | Role-gated (`money.expense.manage` / `canRecordExpenses`). |
| **Cash count (`ShiftCloseDialog`)** | **Live observation** | Interactive simulation | Records a count without closing the shift or posting a variance. See [contract limits](SHIFT_COUNT_CONTRACT_BLOCKER.md). |
| **Barcode Scanner & 58/80mm Printer** | **Manual barcode entry, share and copy** | Interactive Simulation | Live sessions verify full barcodes and offer a receipt preview. Camera scanning and Bluetooth printing are unavailable. The printer simulator is demo-only. |
| **Sales/Purchase Returns & Multi-Currency Treasury** | **Shallow Preview / Partial** | Shallow Preview | Return preview/store routes exist on V1 backend; full Android merchant workflows & physical device checks remain deferred. |
