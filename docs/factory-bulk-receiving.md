# Factory Bulk Receiving

The existing owner/admin USER session of a FACTORY shop is required. Shop and actor IDs come from the validated principal. Costing editor and calculator are unchanged. Finished receipts, movements, balances, and old idempotency responses remain available.

## Purchase basis

`GET /api/factory/receivings/sources?barcode=FC-12-34` retains existing fields and adds:

```json
{
  "bulk": {
    "contractVersion": 1,
    "packageUnit": "မူလအထုပ်",
    "quantityPerPackage": "10",
    "baseUnit": "kg",
    "purchaseCostPerPackage": "30000",
    "originalPhotoUrl": "/api/factory/costings/12/items/34/images/ORIGINAL?v=0"
  }
}
```

IDs and version above are illustrative; responses use the actual finalized source. The photo URL is null when no original photo is stored. Ready sources do not include `bulkPreview=true`.

The calculator uses `weightKg` as TOTAL purchased kg/L, not weight per container. For WEIGHT/VOLUME with `containers`, quantity per package is `weightKg / containers`; without a recorded container count, one package means one complete original purchase basis (`weightKg`). For COUNT/BOTTLED_DRINK/PACKAGED_SNACK, quantity per package is `unitsPerContainer`. Package label is `containerName`, falling back to the original-package label; count base unit is `unitName`, falling back to `unit`. Measured base units are kg/L.

In container price mode, purchase cost per package is `purchase`; in total mode it is `purchase / containers` (or the full purchase amount when no container count is recorded). Loss, processing, finished pack size, packaging and finished output quantity never affect bulk stock conversion. Division must be exact within six decimal places; an unrepresentable purchase basis is rejected for bulk writes rather than silently rounded. Source lookup still returns the legacy finished fields with `bulkUnavailableReason` and no bulk metadata in that case, preserving finished receiving. All bulk quantity strings use plain decimal notation.

## Draft and confirm

POST `/api/factory/receivings` with `Idempotency-Key: bulk-create-20261023-01`:

```json
{
  "stockKind": "BULK",
  "costingSheetId": 12,
  "costingItemId": 34,
  "sourceVersion": 0,
  "bulkPackageCount": "5",
  "batch": "ONION-20261023-01",
  "warehouseId": 1,
  "locationId": 2,
  "receivedDate": "2026-10-23",
  "expiryDate": null,
  "note": ""
}
```

The response includes the normal identity, dates, status, version, audit and source fields, plus:

```json
{
  "stockKind": "BULK",
  "bulkPackageCount": "5",
  "bulkBaseQuantity": "50",
  "actualQuantity": 50,
  "saleUnit": "kg",
  "referenceValue": 150000,
  "difference": 0,
  "varianceReason": null,
  "expectedQuantity": 18,
  "snapshot": {
    "saleUnit": "finished package",
    "bulk": {
      "contractVersion": 1,
      "packageUnit": "မူလအထုပ်",
      "quantityPerPackage": "10",
      "baseUnit": "kg",
      "purchaseCostPerPackage": "30000",
      "originalPhotoUrl": null
    }
  }
}
```

This is an excerpt: the full snapshot also retains inputs, calculation, finished expected quantity and finished cost per unit. Top-level `costPerUnit` remains the finished calculation reference. Reopening GET `/{id}` returns the stored count and immutable snapshot. PUT `/{id}` uses the same Save body plus the current `version`; source identity, source version and stock kind cannot change. Package counts must be positive whole numbers with at most 12 digits. BULK omits `actualQuantity` and `varianceReason`; legacy FINISHED validation remains in place.

POST `/{id}/confirm` with `Idempotency-Key: bulk-confirm-20261023-01`:

```json
{"version":0,"stockKind":"BULK"}
```

Draft/cancel never change stock. Confirmation locks the shop and receipt, validates source version and location, and writes one bulk movement, base-unit balance, receipt confirmation and idempotency response in one transaction. Same key/body replays the saved response; a changed body conflicts with 409. Distinct concurrent confirmation keys cannot confirm twice. POST `/{id}/cancel` takes the same version/kind body and only accepts DRAFT.

An active source item + normalized delivery batch is unique; another batch is accepted. Cancelled batches may be reused. Legacy idempotency create/confirm bodies remain compatible, including omitted FINISHED stock kind.

GET `/api/factory/receivings/bulk-stock-balances` returns only the authenticated shop's bulk rows, including exact `base_quantity` text and `stock_kind=BULK`. The existing `/stock-balances` continues to return finished balances. Only base quantity enters the bulk balance; package count is receipt information, not a second stock quantity. The existing factory SSE stock revision/event system observes bulk changes after transaction commit.

## Migration and files

V45 adds explicit stock kind (existing rows default FINISHED), bulk receipt details, bulk movements, bulk balances, composite ownership foreign keys and ledger guards. Existing generated finished reference columns remain intact. For BULK, the internal legacy whole-number actual column holds package count; expected quantity and cost per unit retain finished references. Public base quantity, difference and purchase reference value come from bulk details and snapshot. No existing V migration was edited. Normal application startup applies V45 through Flyway; no repair, clean, reset or history deletion is required.

Implementation files: `ReceivingDtos.java`, `ReceivingController.java`, `ReceivingService.java`, new `ReceivingBulkSupport.java`, `FactoryStockController.java`, and `V45__factory_bulk_receiving.sql`. `ReceivingExceptionHandler` and existing session security remain in use. Database guards also reject bulk receipts in POS mappings, finished movements and sale movements. Production consumption and checkout behavior are not expanded.

Tests: `ReceivingBulkSupportTest`, expanded `ReceivingPostgresTest`, and migration expectation updates in `ReceivingMigrationPostgresTest`, `CostingPostgresTest`, `FactoryCheckoutMigrationPostgresTest` and `RawReceivingBatchMigrationPostgresTest`.

## Run tests (PowerShell)

Use a disposable PostgreSQL database named `costing_test`; do not point these tests at application data.

```powershell
cd spring_pos_api
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:5545/costing_test'
$env:COSTING_TEST_PASSWORD='bulk-test-only'
$env:SPRING_DATASOURCE_URL=$env:COSTING_TEST_URL
$env:SPRING_DATASOURCE_USERNAME='postgres'
$env:SPRING_DATASOURCE_PASSWORD=$env:COSTING_TEST_PASSWORD
$env:JWT_SECRET='factory-bulk-tests-only-key-2026-at-least-32-bytes'
.\mvnw.cmd '-Dtest=ReceivingPostgresTest,ReceivingMigrationPostgresTest,ReceivingBulkSupportTest,CostingCalculatorTest' test
.\mvnw.cmd test
```

PostgreSQL tests create isolated random schemas and remove only their own test schemas. Other environment-gated suites need their own opt-in environment variables.

Verified on an isolated PostgreSQL 16 container: 38 focused tests passed (including both other migration upgrade suites). The full Maven run reported 294 tests, 0 failures, 1 error, 47 skipped. Its sole error was the existing `PosApplicationTests.contextLoads`: bootstrapping a fresh database fails at the unchanged `V26__stock_tracking.sql` because `pos_receipts` does not exist. The earlier run without a test JWT secret also failed at JWT initialization; the run with explicit test credentials reached the V26 bootstrap issue. No historical migration was changed to bypass this. Logs: `target/bulk-focused-tests.log` and `target/bulk-full-tests.log`.

## Frontend contract

The existing frontend files were inspected read-only:

- `web_dashboard/pos-web-dashboard/lib/receiving-bulk-api.ts`: `isBulkReady()` requires server `bulk.contractVersion=1` and no true `bulkPreview`; `decodeReceipt()` requires string package count/base quantity and numeric actualQuantity. This backend implements that contract.
- `web_dashboard/pos-web-dashboard/app/factory/receiving/page.tsx`: the unavailable-backend warning guards draft save, and existing save code sends BULK/count. Reopening must keep using the receipt's saved bulk count and snapshot (the current code does this).

No frontend edit is required for the basic draft/confirm contract. Deploy/restart this backend with V45 applied and refresh source lookup; the local-preview warning should then clear. Browser end-to-end behavior has not been tested here. Very long costing container/unit labels may require aligning the frontend decoder's 50/30-character limits with the existing Costing model's 200-character labels.
