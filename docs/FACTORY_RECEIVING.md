# Finished-goods Receiving API

Receiving moves finalized Factory Costing output into a separate finished-goods warehouse ledger. It does not create retail products, raw-material stock, revenue, production-loss allocations, or journals. All endpoints require the existing authenticated USER owner/admin of a FACTORY shop. JWT and session behavior is unchanged. Shop/actor IDs are resolved on the server.

## Files and persistence

- `factory/receiving/ReceivingController.java`: receiving, source lookup, warehouse/location management, balance and movement REST endpoints.
- `ReceivingDtos.java`: request contracts and Jakarta validation.
- `ReceivingService.java`: source snapshots, eligibility, optimistic versions, PostgreSQL idempotency, transactional confirmation and shop isolation. Uses the existing JPA Costing repository; explicit JDBC ledger statements participate in the same Spring JPA transaction and datasource.
- `ReceivingExceptionHandler.java`: structured request/constraint errors, including protected Costing deletion conflicts.
- `config/SecurityConfig.java`: adds `Idempotency-Key` to allowed CORS headers.
- `V38__factory_finished_receiving.sql`: additive tables, sequence, composite ownership/source/location foreign keys, active-batch and movement uniqueness, search indexes, numeric/check constraints and immutable history guards. Existing V1?V37 migrations are unchanged.
- `ReceivingPostgresTest.java`: real PostgreSQL service/API, constraint, rollback and concurrency tests. `CostingPostgresTest.java` expects migration 39; its existing deletion regressions are retained.

## Retry, version and repeated-source policy

POST create and POST confirm require `Idempotency-Key`: 8?128 characters from letters, digits, `.`, `_`, `:`, `-`; UUIDs are suitable. Persist a UUID per user action before sending. Reuse the same key AND request body after a timeout, double click or transport error, including across page refreshes. Do not generate a fresh key on each HTTP attempt. Keys are isolated by authenticated shop and operation (CREATE or CONFIRM), retained indefinitely, and return the original successful response on an identical retry, even if the record later changed. A different body or confirm ID/version with that key returns HTTP 409. Failed transactions do not consume keys.

A new batch does not bypass a reused create key: it returns 409. With a new key, a genuinely different batch is an explicit additional receipt. There is no invented production-run identity or unlimited entitlement: the source quantity is a reference expectation for each record, not an automatically replenished allowance. Lookup exposes previous confirmed quantities/receipts so the UI can warn before an additional receipt. An operator must deliberately initiate that additional action. Independently generated keys cannot identify the same human action across distinct browsers.

One active (DRAFT or CONFIRMED) receipt is allowed for a shop/source item/normalized batch, across all locations and source versions. Normalization strips outer whitespace and uppercases; internal whitespace remains significant. Cancelling a draft releases its batch identity, but retains historical references. Confirmed receipts cannot be edited, cancelled or deleted. There is no stock reversal endpoint.

PUT, confirm and cancel require the current receiving `version`. PUT also echoes the immutable `costingSheetId`, `costingItemId`, and `sourceVersion`. A version mismatch returns 409. Confirmation rechecks the CURRENT finalized sheet version and active warehouse/location. A changed source version requires cancelling the draft and creating a fresh draft/key from a refreshed source. No snapshot is silently refreshed. Removing an unreferenced sibling Costing item can increment the source sheet version.

All receiving writes acquire a PostgreSQL transaction advisory lock per shop. Draft updates also use a version predicate; row locks, atomic balance upserts, database idempotency and UNIQUE(receiving_id) protect stock across app instances. Confirmation atomically inserts a positive stock-in movement, increases the keyed balance and sets confirmed audit fields. Failure at any point rolls back stock, status and idempotency together. This deliberately favors correctness over maximum parallel write throughput within one shop.

Costing sheet/item deletion is rejected with 409 whenever any receiving history references it, including cancelled drafts. PostgreSQL foreign keys protect all deletion paths, including individual-item deletion and concurrent requests. Existing unreferenced deletion/photo cleanup remains intact. Photos use the existing authorized Costing PACKAGED endpoint; no files are copied.

## Warehouse/location setup

Base path for all examples: `/api/factory/receivings`. Send existing Authorization/session credentials. No locations are seeded.

```http
POST /api/factory/receivings/warehouses
Content-Type: application/json

{"name":"Finished goods","active":true}
```

Response 200: `{"id":1,"name":"Finished goods","active":true}`.

```http
POST /api/factory/receivings/warehouses/1/locations
Content-Type: application/json

{"name":"Shelf A","active":true}
```

Response 200: `{"id":1,"warehouseId":1,"name":"Shelf A","active":true}`.

GET `/warehouses` and GET `/warehouses/{warehouseId}/locations` return arrays of `{id,name,active}`. PUT those resource paths (append `/{locationId}` for a location) with the same `{name,active}` contract renames or deactivates them. No hard deletion API is provided. Receipts store authoritative IDs; warehouse/location names are current management labels, not historical name snapshots. Inactive entities remain listable for history/UI display but cannot be assigned or confirmed.

## Barcode/source lookup

```http
GET /api/factory/receivings/sources?barcode=FC-10-10
```

Example response for a finalized 500 g rice source:

```json
{
  "costingSheetId": 10,
  "costingItemId": 10,
  "sourceVersion": 1,
  "barcode": "FC-10-10",
  "productName": "Rice",
  "productType": "WEIGHT",
  "packageSize": 500,
  "packageSizeUnit": "g",
  "saleUnit": "finished package",
  "expectedQuantity": 18,
  "costPerUnit": 6311.111111111111111111111111111111,
  "currency": "MMK",
  "packagedPhotoUrl": null,
  "previousConfirmedQuantity": 0,
  "previousReceipts": []
}
```

When a photo exists, `packagedPhotoUrl` is `/api/factory/costings/10/items/10/images/PACKAGED`; fetch it with existing authentication. Other-shop/missing IDs and barcodes return the same 404. Ineligible sources return 409. `previousReceipts` contains `id`, `receiving_number`, `batch`, `actual_quantity`, `received_date` for confirmed receipts only.

## Create and edit

IDs below match the complete recorded response in [receiving-response.example.json](receiving-response.example.json). Numbers and timestamps vary per database. This file is captured from a passing real PostgreSQL test and includes the entire immutable Costing input/calculation snapshot.

```http
POST /api/factory/receivings
Content-Type: application/json
Idempotency-Key: 5b65f948-f0ae-4957-88dd-17a1dcb17530

{
  "costingSheetId": 10,
  "costingItemId": 10,
  "sourceVersion": 1,
  "actualQuantity": 18,
  "varianceReason": null,
  "batch": "batch-a",
  "warehouseId": 9,
  "locationId": 9,
  "receivedDate": "2026-10-21",
  "expiryDate": null,
  "note": "Test"
}
```

Response: 201 and `Location: /api/factory/receivings/{id}`, body as in the complete response example. An identical create retry also returns 201 with the same original body/Location. GET `/{id}` returns 200 with the current body. Source snapshot values, currency, expected quantity, cost, difference and reference value always come from the server. Client-supplied prices/totals/ownership fields are ignored, never used as authority.

PUT `/{id}` sends the same complete Save body plus `"version":0`; for example change `actualQuantity` to 17 and `varianceReason` to `"One package damaged"`. Response 200 has `actualQuantity:17`, `difference:-1`, `version:1`, and server-calculated `referenceValue`. Only DRAFT is editable. It does not change stock.

## Confirm and cancel

```http
POST /api/factory/receivings/9/confirm
Content-Type: application/json
Idempotency-Key: 2fe018df-11d4-4e3d-9a58-22564f18bef2

{"version":0}
```

Response 200 uses the same complete record contract, with `status:"CONFIRMED"`, `version:1`, and nonnull `confirmedAt`/`confirmedBy`. Each successful mutation also updates `updatedAt`/`updatedBy`. Retrying this exact confirm key and body returns its original response, with one movement and one stock increase. A different confirm key on an already confirmed record returns 409.

POST `/{id}/cancel` with `{"version":0}` returns the current complete record with `status:"CANCELLED"`, incremented version, null confirmation audit fields, and no stock mutation. Repeating cancellation is a conflict; cancellation has no idempotency-key contract.

## History and stock

```http
GET /api/factory/receivings?page=0&size=20&status=CONFIRMED&from=2026-10-01&to=2026-10-31&receivingNumber=FR-&barcode=FC-10-10&batch=batch-a
```

Returns the project's Spring Page JSON (`content`, `totalElements`, `totalPages`, `number`, `size`, etc.). Content elements use the complete receiving response contract. All filters are optional; dates are inclusive received business dates, text filters are literal case-insensitive substring matches, order is received date descending then ID descending. Page is nonnegative, size 1?100.

GET `/stock-balances` returns shop-scoped rows keyed by `shop_id`, `sheet_id`, `item_id`, `source_version`, `warehouse_id`, `location_id`, normalized `batch`, plus `currency`, `sale_unit`, `quantity`. GET `/{id}/movements` returns shop-scoped positive stock-in rows (`id`, `shop_id`, `receiving_id`, `quantity`, `created_at`, `created_by`). The immutable receiving record supplies each movement's complete source/location/batch/unit/currency identity. These small first-version read APIs return arrays; only receiving history is paginated.

## Frontend field mapping and validation

The requested `receiving-page.tsx` was not present in the supplied repository/project tree; no frontend source was changed. Map the existing form to this contract:

| Frontend field | API field / source |
| --- | --- |
| Barcode scan/search | `GET /sources?barcode=FC-{sheetId}-{itemId}` |
| Product name/type/photo | lookup `productName`, `productType`, `packagedPhotoUrl`; history `snapshot.*` |
| Package size | lookup `packageSize`; snapshot `packageSize` + `packageSizeUnit` (g/ml/unit) |
| Sale unit | Costing `unitName` display label, or `finished package` fallback; snapshot preserved |
| Expected/calculated packages | `expectedQuantity` from Costing `saleUnits` |
| Unit reference cost | `costPerUnit` from finalized calculation |
| Actual packages | `actualQuantity`, positive integer, max 24 digits |
| Difference | server `difference = actualQuantity - expectedQuantity` |
| Variance reason | `varianceReason`, required/nonblank for a difference; max 500 |
| Batch | `batch`, required/nonblank, max 100 |
| Warehouse/storage selectors | `warehouseId` and `locationId`; owner-managed authoritative IDs |
| Received/expiry dates | `receivedDate` / nullable `expiryDate`, YYYY-MM-DD |
| Note | nullable `note`, max 2000 |
| Reference value/currency | server `referenceValue` / `currency` |
| Save/confirm version | receiving `version`; keep distinct from Costing `sourceVersion` |
| Earlier receipt warning | lookup `previousConfirmedQuantity`, `previousReceipts` |

Dates are explicit shop-local business dates, never inferred from browser UTC. Use the existing shop timezone (Asia/Yangon or Asia/Tokyo) when choosing a default date. Allowed year range is 1900?9999; expiry cannot precede received date. Audit instants are UTC `Z` timestamps. Warehouse/location names are required, max 200.

Costing uses DECIMAL128 division; Receiving preserves the finalized BigDecimal unit cost and multiplies it exactly, without currency rounding/reallocating production loss. A recurring decimal can yield e.g. `113599.999999999999999999999999999998` rather than the source packed total `113600`. Display currency-rounded values in the UI, but preserve decimal values when doing client display calculations (use a decimal library rather than JS Number for exact precision). Valid nonnegative costs have at most 34 significant digits, up to 64 decimal places, and are below 1e30. Zero-cost finished goods are allowed.

Errors match the existing `{timestamp,error,message,path}` structure. Validation/missing key/malformed fields return 400; unauthorized 401; owner/business restrictions 403; hidden/missing resources 404; stale versions, duplicate active batches, reused keys with changed payloads, invalid source eligibility and protected historical deletion return 409. Inactive or mismatched locations return 400.

## Verification and limits

Run targeted regressions against an explicitly disposable database named `costing_test`:

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:55439/costing_test'
$env:COSTING_TEST_PASSWORD='<test database password>'
.\mvnw.cmd '-Dtest=ReceivingMigrationPostgresTest,ReceivingPostgresTest,Costing*Test,FilesystemPhotoStorageTest' test
```

Tests create isolated random schemas and clean only those schemas. PostgreSQL is required for ledger constraints/advisory locks/concurrency; mocks do not establish concurrency correctness. Full-suite context tests additionally need explicit disposable `SPRING_DATASOURCE_URL`, username/password, `JPA_DDL_AUTO=validate`, and a test-only JWT secret. Other database suites have their own opt-in environment requirements.

No deployment or stock reversal is included. Idempotency retention/cleanup, large-ledger pagination and per-shop write-throughput optimization are future work. There is deliberately no automatic cumulative receipt cap, retail product conversion, procurement workflow, or accounting posting.

Final verification: 47 targeted Receiving/Costing/photo tests passed, with zero failures, errors or skips, on PostgreSQL 16.15. The broader suite ran 215 tests: 167 passed, 47 existing opt-in tests skipped, and one context-load error. With an explicit disposable datasource and test JWT secret, that error is the pre-existing V26 migration dependency on the missing pos_receipts table. No unrelated migration was edited to mask it.


## V38 checksum restoration (2026-10-21)

V38 is untracked and is not present in any Git commit inspected (`git log --all -- <V38 path>`). HEAD is therefore not a recovery source. The original SQL is established by the earlier implementation transcript, the database's applied history, and its current constraint/index definitions:

- Applied V38: checksum **-1055534761**, cost constraint `scale(cost_per_unit)<=34`, no `factory_receiving_sheet_reference` index.
- Later local V38: checksum **-1556647589**, cost scale widened to 64 and the additional sheet/item reference index.
- Reversing exactly those two documented edits reproduces the applied checksum **-1055534761**, with no checksum-padding changes. This restored content is now in V38.

After checking every local migration filename and the database history (latest applied version 38), the next unused version is **V39**: `V39__extend_receiving_cost_precision_and_source_index.sql`. It widens the existing named CHECK constraint to scale 64 and adds the index. It does not rewrite monetary values, delete records or change audit/history rows. No production migration, history-table edits, repair, reset, or validation suppression was performed.

Verification:

- **49 targeted tests passed**, zero failures/errors/skips, on disposable PostgreSQL 16.15.
- New `ReceivingMigrationPostgresTest`: migrate to the authentic V38 with Flyway, assert its stored checksum, insert receiving/stock history, apply V39, compare all seeded receiving/movement/balance/warehouse/location rows unchanged, verify the newly permitted 40-place unit cost and exact reference value, validate, and verify a second migrate is a no-op.
- A fresh Receiving schema at the existing pre-Costing V35 baseline applies V36–V39 successfully and validates. The baseline fixture supplies only prerequisite shop/user tables; this is explicitly a Receiving-chain test, not proof of full V1 bootstrap.
- A separate genuinely empty-schema V1-to-latest attempt fails at the existing **V26** reference to missing `pos_receipts`, before V38/V39. No older migration was changed to hide that independent bootstrap problem.
- Existing application database: Flyway validation targeting its applied version **38** passed using PostgreSQL connections with `default_transaction_read_only=on`. V39 remains pending and was not executed against that database. Standalone validation without a target reports the expected pending V39; normal migration validation accepts pending migrations before applying them.

The application database only needs the usual controlled Flyway migration on next startup/deployment to apply V39; no `repair` is required. Preserve restored V38 unchanged in source control and release artifacts.
