# Costing to raw receiving integration

## Model findings and source identity

The existing Costing Group is a `factory_costing_sheets` row with up to 100 `factory_costing_items`. It does not reference raw materials. Costing item inputs describe WEIGHT, VOLUME, COUNT, BOTTLED_DRINK, or PACKAGED_SNACK products; bulk calculation results use grams/millilitres internally, while raw inventory uses KG/L/PCS. `weightKg` is the total bulk reference quantity, not weight per container. For example, two bags containing 10 kg each are represented with `containers=2` and `weightKg=20`.

V42 introduces an explicit immutable mapping from `(shop_id, sheet_id, item_id)` to `material_id`. A costing item has one material mapping; multiple items or sheets may map to the same material. WEIGHT maps to KG, VOLUME to L, and count-based product types to PCS. Names and barcodes are never identity keys. Newly copied costing items receive new IDs and require an explicit mapping, which may point to the same existing raw material.

Source selection and mapping require FINALIZED sheets, a current source version, and a complete stored calculation consistent with the existing calculator. No costing formula was changed. Full inputs, stored results, source IDs/version, calculation version, title, currency, reference unit and quantity are captured server-side in the receiving snapshot. Costing purchase amounts, processing expenses, production loss, packaging, selling prices and profit remain reference information.

There is no separate shared group/trip expense entity in the existing costing schema: `processing` is per item. This integration does not invent one or silently redistribute that field. Actual shared trip expense is stored once on the receiving batch and never copied into every item's purchase cost.

Finalized costing remains read-only under the existing API. Use the existing copy → edit draft → finalize workflow to revise a reusable reference. Confirmed receiving snapshots remain unchanged. Source foreign keys protect mapped costing history from deletion, consistent with the history protection already used by finished receiving; copied references remain independently editable.

## APIs

Existing costing, finished receiving, raw single-receipt routes, stock, barcode and POS routes retain their paths and request DTOs. Additive batch routes are under `/api/factory/raw-receiving-batches`:

| Method | Suffix | Purpose |
|---|---|---|
| GET | `/sources?sheetId=...&page=0&size=20` | Paginated valid finalized items, snapshots and existing mapping IDs |
| POST | `/mappings` | Explicit costing item → raw material mapping |
| GET | `?page=0&size=20` | Paginated batch headers |
| POST | (base path) | Create a batch with 1–100 selected items |
| GET | `/{id}` | Reconcile current batch, line versions, snapshots and totals |
| PUT | `/{id}/items/{receivingId}` | Edit an unconfirmed item or refresh its source version |
| POST | `/{id}/confirm` | Atomically confirm selected arrived items |
| POST | `/{id}/cancel` | Cancel selected draft items without posting stock |

POST operations require an `Idempotency-Key` containing 8–128 ASCII letters, digits, `.`, `_`, `:`, or `-`. Existing raw-receiving cancellation continues to use its original version-only contract. Authentication uses the existing validated Factory owner USER/ADMIN convention; staff, other business types and cross-shop IDs are denied.

## Example workflow

First select the finalized group through the existing costing API, then inspect `/sources?sheetId=12`. Register each explicit mapping using the IDs returned by the server:

```http
POST /api/factory/raw-receiving-batches/mappings
Idempotency-Key: map-onions-20261022
```

```json
{"sheetId":12,"itemId":41,"materialId":7,"sourceVersion":3}
```

Create a receiving batch. The IDs below are illustrative. `expectedQuantity` is the quantity expected for this delivery, not a limit copied from costing. The first item can receive five bags / 50 kg even when its costing reference is two bags / 20 kg. Actual purchase cost is the total invoice cost for accepted quantity, not a per-unit price.

```http
POST /api/factory/raw-receiving-batches
Idempotency-Key: trip-20261022-create
```

```json
{
  "sheetId":12,
  "sourceVersion":3,
  "tripReference":"TRIP-20261022-001",
  "sharedTripExpense":15000.000000,
  "note":"First delivery from Aung Trading",
  "items":[
    {
      "mappingId":9,
      "expectedQuantity":50.000,
      "actualPackageCount":5,
      "actualQuantity":50.000,
      "actualPurchaseCost":75000.000000,
      "supplier":"Aung Trading",
      "batch":"ON-20261022-001",
      "warehouseId":1,
      "locationId":1,
      "receivedDate":"2026-10-22",
      "expiryDate":null,
      "varianceReason":null,
      "note":null
    },
    {
      "mappingId":10,
      "expectedQuantity":20.000,
      "actualPackageCount":null,
      "actualQuantity":null,
      "actualPurchaseCost":null,
      "supplier":"Aung Trading",
      "batch":"EXPECTED-ORDER-LINE-2",
      "warehouseId":1,
      "locationId":1,
      "receivedDate":"2026-10-22",
      "expiryDate":null,
      "varianceReason":null,
      "note":"Awaiting arrival; update delivery details when received"
    }
  ]
}
```

Unarrived selections have all three actual fields absent/null. They create no stock and cannot be confirmed until real actuals are entered. An item's package count, accepted quantity and purchase cost must be supplied together. Package count is a positive integer, including for KG/L stock. Accepted quantity follows the material unit's precision. A receiving shortage (for example, expected 50 kg, accepted 49.5 kg) requires a variance reason. Estimated costing production loss is never subtracted from either accepted quantity or raw stock.

Use the batch and receiving IDs/versions returned by GET. Confirm only the first arrived item:

```http
POST /api/factory/raw-receiving-batches/22/confirm
Idempotency-Key: trip-20261022-confirm-first
```

```json
{"batchVersion":0,"items":[{"receivingId":101,"version":0}]}
```

An arriving pending item is updated through `PUT /22/items/102`:

```json
{
  "batchVersion":1,
  "version":0,
  "sourceVersion":3,
  "item":{
    "mappingId":10,
    "expectedQuantity":20.000,
    "actualPackageCount":2,
    "actualQuantity":19.500,
    "actualPurchaseCost":29000.000000,
    "supplier":"Aung Trading",
    "batch":"SUPPLIER-ACTUAL-BATCH-2",
    "warehouseId":1,
    "locationId":1,
    "receivedDate":"2026-10-23",
    "expiryDate":null,
    "varianceReason":"Short weight on delivery",
    "note":null
  }
}
```

Then GET the batch and confirm the item with its new version. PUT is optimistic rather than idempotency-key based; GET reconciles a lost response.

## Transactions, history and costs

Selected confirmations share one Spring transaction and the existing PostgreSQL shop advisory lock. Each line is locked, checked for membership and version, revalidated against the current finalized source, and posted through the existing raw ledger. One failed selection rolls back all selections, movements, balances, receipt changes and idempotency responses. Unique receiving IDs on raw lots/movements still enforce one posting per item. No finished balance, movement, mapping or checkout record is written.

Every linked item update/confirmation/cancellation increments its parent batch version through a database trigger. This also applies when the original raw confirm/cancel routes are used. The original PUT route rejects sourced receipts and directs clients to the batch item route so package count, exact invoice total and source version cannot become inconsistent. Confirmed/cancelled receipts, mappings, snapshots and batch financial identity are immutable. All existing standalone raw rows retain their quantity constraints and behavior.

Responses use the established raw module's snake_case fields. Batch GET includes `items`, `confirmed_items`, `confirmed_purchase_cost`, `recognized_trip_expense` and `confirmed_actual_cost`. The recognized expense is zero before any confirmation and equals the single header expense once any item is confirmed. The actual cost is the sum of confirmed invoice totals plus that expense once. Pending/cancelled invoice amounts are excluded. Repeated partial confirmations never add another copy of the expense. `tripReference` is trimmed, uppercased and unique per shop; use the same batch for subsequent arrivals on that trip.

Invoice totals retain six decimal places exactly. The existing raw `purchase_cost_per_unit` is derived to six decimals with HALF_EVEN rounding for sourced items; the exact `actual_purchase_cost` is authoritative, and receipt `purchase_value` uses that total. For example, total 10 over quantity 3 retains total 10 although its display unit cost is 3.333333. Costing processing/shared reference amounts and estimated packed costs are not added to actual receipt costs. No actual profit or production-cost recalculation is performed here.

After a timeout, retry the identical POST payload/key or GET the receipt/batch. Idempotency responses are operation snapshots; GET is authoritative for subsequent partial arrivals and current versions. Never create a replacement batch solely because a confirmation response was lost.

## Migration and changed files

V42 adds mapping/batch tables and source, snapshot, package-count and exact-total fields to raw receipts. Unarrived batch drafts may have null actuals, while a check constraint keeps legacy rows non-null and confirmed batch rows complete. Composite tenant foreign keys enforce source/material/batch ownership. Database triggers guard mapping/batch identity and update batch versions. Applied migrations V1–V41 are unchanged.

New production files:

- `src/main/resources/db/migration/V42__costing_raw_receiving_batches.sql`
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawCostingSourceService.java`
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawReceivingBatchDtos.java`
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawReceivingBatchService.java`
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawReceivingBatchController.java`

Updated production files:

- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawMaterialService.java` — shared internal tenant/validation/ledger helpers, source confirmation guard, exact total reporting and sourced-draft update guard.
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawMaterialExceptionHandler.java` — extend existing error advice to the batch controller.

New tests:

- `src/test/java/com/binhlaig/pos/factory/costing/RawReceivingBatchPostgresTest.java`
- `src/test/java/com/binhlaig/pos/factory/costing/RawReceivingBatchSpringPostgresTest.java`
- `src/test/java/com/binhlaig/pos/factory/costing/RawReceivingBatchMigrationPostgresTest.java`
- `src/test/java/com/binhlaig/pos/factory/rawmaterial/RawReceivingBatchControllerTest.java`

Updated tests:

- `src/test/java/com/binhlaig/pos/factory/costing/RawMaterialPostgresTest.java` — construct the source guard dependency.
- `src/test/java/com/binhlaig/pos/factory/costing/CostingPostgresTest.java` — latest migration version assertion.
- `src/test/java/com/binhlaig/pos/factory/costing/ReceivingMigrationPostgresTest.java` — latest migration version/count assertions.

This document is the remaining changed file. Prior raw-inventory implementation files already present in the working tree were retained.

## Verification and limits

Real results on PostgreSQL 16.14: **74 targeted tests passed, zero failures/errors/skips**, including all 14 new integration/controller tests. Maven compilation succeeded as part of those test runs. `git diff --check` passed. Runs were split into the initial regression selection and focused runs for the additional Spring, controller, migration and source-validation cases.

The additional `-Dtest=ReceivingPostgresTest,FactoryCheckoutPostgresTest` run executed 22 tests: 15 passed, with one assertion failure and six errors. These are the same seven pre-existing failures reproduced against V40 in the prior raw-inventory work: `ReceivingPostgresTest.normalizedBatchAndExplicitDifferentBatch` expects an older error/message and multiple active receipts per item; `historyFiltersAreShopScopedAndPaginated` also attempts multiple active receipts per item; all five `FactoryCheckoutPostgresTest` cases insert costing items into an already-finalized sheet during fixture setup and are rejected by the existing database trigger. No production behavior or those tests was changed to hide these failures. In total, 96 tests were executed across the selected suites: 89 passed and those seven existing failures/errors remain.

Integration tests use a disposable PostgreSQL 16 database, real Flyway migrations, real calculator outputs and the existing costing services. The Spring integration test uses actual transaction proxies and exercises copy/edit/finalize after a confirmed receipt. Tests also cover ten-product partial arrivals, one/five-bag quantities against two-bag references, no production-loss deduction, exact invoice totals, source snapshots, source versions, unit mapping, invalid sources, cross-shop access, staff denial, retries, concurrent keys, rollback, partial cancellations, trip uniqueness, direct raw endpoint version reconciliation, and the V41→V42 upgrade with existing raw stock.

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:55432/costing_test'
$env:COSTING_TEST_PASSWORD='<disposable database password>'
.\mvnw.cmd -q '-Dtest=RawReceivingBatchPostgresTest,RawReceivingBatchSpringPostgresTest,RawReceivingBatchMigrationPostgresTest,RawReceivingBatchControllerTest,RawMaterialPostgresTest,RawMaterialControllerTest,ReceivingMigrationPostgresTest,CostingPostgresTest,CostingCalculatorTest,CostingServiceTest,FactoryStockServiceTest,FactoryStockControllerTest,ProductBarcodeServiceTest,ProductBarcodeControllerTest,PosReceiptAvailabilityTest' test
```

One batch selects one finalized costing sheet and represents one trip. Batch trip expense is immutable and is reported once at batch level rather than allocated into per-material inventory valuation. There is no existing separate shared-costing-group-expense field to map. Finalized costing edits continue through the established copy workflow. Repacking, delivery and raw stock consumption remain outside this phase. The complete repository suite is not represented by the targeted tests above.
