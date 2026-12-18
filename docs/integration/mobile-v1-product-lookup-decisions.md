# Mobile V1 Exact-ID Warehouse-Scoped Product Lookup Decisions

- **Android baseline**: `19f04eb6a68e8214dfd07c142c2a5cd86ba0c6f3`; backend design baseline `75f2f4f09714ebf29107a627192b0e4f1fc81980`
- **Scope**: Additive read-only reliability extension on `GET /api/mobile/v1/companies/{companyId}/products` for POS draft restoration. Zero financial writer, ledger posting, stock reservation, migration, or `contracts/mobile-revision3/**` changes.

## Key Decisions

1. **Opt-In Exact-ID Mode Only (Legacy Preserved)**
   - Both `ids` (1–30 distinct canonical Crockford ULIDs) and `warehouse_id` (canonical Crockford ULID) are required together; `warehouse_id` alone and `ids` alone are rejected with `422 VALIDATION_FAILED`.
   - Raw `QUERY_STRING` inspection rejects duplicate keys (e.g. `ids=...&ids=...` or `%69ds=...`), array syntax (`ids[]`/`warehouse_id[]`), raw/decoded length overflows (`26..867` raw bytes / `26..809` decoded bytes for `ids`; `26..78` raw bytes / `26` decoded bytes for `warehouse_id`), conflicting params (`limit`, `search`, `cursor`, `catalog_snapshot_version`), and unknown params in lookup mode.
   - When neither `ids` nor `warehouse_id` is targeted, legacy catalog/search/cursor requests, tolerated legacy parameters, `CatalogSnapshot::computeVersion`, all-active-non-transit warehouse stock sums, and `golden-product-catalog.json` remain byte-semantically unchanged.

2. **Authorization, Tenancy & Consistent Read**
   - Preserves `MobileAuthenticate` fresh token/device/epoch/membership/permission validation (`ProductPolicy::viewAny`).
   - Inside `CatalogSnapshot::withConsistentRead` (`REPEATABLE READ`), resolves `Warehouse` scoped to `company_id`, `active = true`, `is_transit = false` (uniform `422` on missing/foreign/inactive/in-transit to avoid existence oracles) and verifies `WarehousePolicy::view($user, $warehouse)` without adding any permission grants.
   - Executes indexed `Product::where('company_id', ...)->where('active', true)->whereIn('public_id', $ids)->orderBy('public_id', 'asc')->limit(count($ids))` and eager-loads `balances` strictly for the requested `warehouse_id`. Missing, inactive, soft-deleted, or foreign product IDs are omitted from `products[]` in `200 OK`.
   - Reuses the exact redacted product DTO projection (`BigDecimal` scale 6 `RoundingMode::UNNECESSARY`, cost columns never selected or serialized).

3. **Distinct Mutually Exclusive Envelope & `oneOf` Schema**
   - Lookup responses emit `{ company_id, generated_at, lookup_context: { mode: "exact_ids", schema_version: "1", warehouse_id, requested_ids }, products }` and deliberately omit `catalog_snapshot_version`, `next_cursor`, `has_more`, and `CatalogSnapshot::computeVersion` (no O(n) company catalog scan).
   - `docs/integration/mobile-v1/schemas/product-catalog-response.json` uses a `oneOf` envelope without `$ref`, `$defs`, or `not`: root `properties` holds shared `company_id`, `generated_at`, and `products` item validation, while the two `oneOf` branches define mutually exclusive full envelopes with `additionalProperties: false` (rejecting hybrid legacy+lookup payloads). Both `ProductController::index` and `MobileApiBoundary` validate against this same schema via `WireResponse::accepts`.

4. **Contract Evolution Boundary (No Economic Bump)**
   - Evolved **only** current V1 read artifacts under `docs/integration/mobile-v1/` and `tools/validate-mobile-contract.py`.
   - Preserved `contracts/mobile-revision3/**` frozen bytes, all canonical economic profiles, and `CONTRACT_REVISION` semantics unchanged (no global economic revision bump).
   - Updated `docs/integration/mobile-v1/manifest.sha256` (manifest SHA-256: `46496a1213ae66d8e10b48ca921ae787cd2d889bc33ed9e130d08766ab85ce97`, 51 tracked contract files).

## Current V1 Artifacts and Android Implementation

This Android change adds strict lookup parsing, transport validation and bounded repository reads. Draft restoration integration remains separate. Current V1 artifacts mirror the reviewed Account lookup schema while retaining Android V2 endpoint documentation:

- `docs/integration/mobile-v1/schemas/product-catalog-response.json` — current V1 `oneOf` read schema (`lookup_context` with `mode: "exact_ids"`, `schema_version: "1"`, `warehouse_id`, `requested_ids` 1..30 unique ULIDs).
- `docs/integration/mobile-v1/openapi.json` — `getProducts` query parameters (`ids`, `warehouse_id`) and `422` error response.
- `docs/integration/mobile-v1/fixtures/golden-product-lookup.json` — positive lookup golden fixture (preserving `golden-product-catalog.json` unchanged).
- `docs/integration/mobile-v1/manifest.sha256` — updated current V1 manifest (`46496a1213ae66d8e10b48ca921ae787cd2d889bc33ed9e130d08766ab85ce97`) for Android's current-document drift pin (`ContractConstants.MANIFEST_SHA256`), without altering frozen Revision 3 witness constants or `CONTRACT_REVISION`.
- `tools/validate-mobile-contract.py` — 322-check validator including hybrid-envelope and lookup boundary cases.
