# Single raw receiving: authenticated costing references

The existing `/api/factory/raw-receivings` POST and PUT now accept a costing source alongside the existing required `materialId`. Batch endpoints, existing request fields, authentication, version bodies and Idempotency-Key behavior remain intact. No client-supplied snapshot or shop ID is used.

## Request contract

Add these fields to the existing raw receiving body:

```json
{
  "materialId":7,
  "costingSheetId":12,
  "costingItemId":41,
  "costingSourceVersion":3,
  "supplier":"Aung Trading",
  "expectedQuantity":50.000,
  "actualQuantity":50.000,
  "purchaseCostPerUnit":1500.000000,
  "currency":"MMK",
  "batch":"ON-20261022-001",
  "warehouseId":1,
  "locationId":1,
  "receivedDate":"2026-10-22",
  "expiryDate":null,
  "varianceReason":null,
  "note":"Five bags received against a two-bag costing reference"
}
```

The version is the costing sheet's optimistic `version`, **not** its `calculationVersion`. `sourceVersion` and `costingVersion` are accepted JSON aliases for `costingSourceVersion`. Supply all three source fields together. POST requires the existing Idempotency-Key. PUT also requires the receipt's current `version`.

The server verifies authenticated shop ownership of the sheet, item and material, item membership in the sheet, FINALIZED status, source version, complete calculation, matching raw unit and matching currency. A reference-only client URL cannot authorize the write. Product type maps WEIGHT→KG, VOLUME→L, and count products→PCS.

The explicitly submitted `(shop, sheet, item, material)` tuple establishes the existing immutable costing/material mapping if none exists. If that costing item already maps to another material, the request returns 409. Names/barcodes are never compared. A receipt's attached source/material identity cannot be replaced or detached; create another draft for another source. PUT may refresh its source version/snapshot while still DRAFT. Omitting the three optional fields on PUT preserves and validates an existing reference. Legacy standalone receipts may continue without a reference.

Costing's two-bag quantity is a reference, not an actual receiving limit. Expected delivery quantity and accepted quantity come from the receiving request. Receiving one bag or five bags against the same finalized source is supported. A delivery variance requires the existing reason, and estimated production loss is not deducted from raw stock.

## Response and snapshot

Create, detail GET, PUT, confirm, cancel and paginated receiving history include an additive `costingReference` field, null for manual legacy receipts:

```json
{
  "costingReference":{
    "costingSheetId":12,
    "costingItemId":41,
    "costingSourceVersion":3,
    "materialId":7,
    "mappingId":9,
    "snapshot":{
      "sheetId":12,
      "itemId":41,
      "sourceVersion":3,
      "productName":"Red Onion",
      "productType":"WEIGHT",
      "packageSize":500,
      "packageSizeUnit":"g",
      "unitCost":6311.111111111111111111111111111111,
      "unitCostBasis":"finished-sale-unit",
      "sellingPrice":8500,
      "estimatedLoss":2,
      "estimatedLossUnit":"KG",
      "allocatedExpenses":{"processing":10000,"packagingCost":7200},
      "referenceUnit":"KG",
      "referenceQuantity":20
    }
  }
}
```

This abbreviated response illustrates the shape; snapshot amounts depend on the selected calculation. The actual snapshot also retains the complete costing `inputs`, `calculation`, calculation version, currency, client item identity and sheet title. Package size and unit cost are the existing finished-sale-package calculation references. They do not replace the raw receipt's actual accepted quantity or purchase cost. Available processing/packaging expenses are preserved as references; there is no separate allocated shared-group-expense field in the existing costing model to fabricate. Reference expenses are not charged into raw stock again.

All monetary snapshot values use exact decimal JSON parsing and PostgreSQL JSONB/NUMERIC storage. Previously confirmed snapshots remain unchanged when the existing costing copy → edit draft → finalize workflow creates revised references. Existing finalized costing CRUD rules were not modified.

## Persistence and confirmation

V43 adds `factory_raw_receiving_costing_references`, keyed by authenticated shop and receiving ID, and a composite material identity constraint on raw receipts. Composite foreign keys tie each reference to the actual receipt material and existing costing/material mapping. A trigger permits attaching or refreshing references only on standalone drafts, prevents identity changes/removal, and protects confirmed/cancelled snapshots. Existing raw/batch/finished rows are not backfilled, repriced or rewritten. No earlier migration was edited.

Confirmation revalidates the source version and snapshot before the existing atomic raw posting. Receipt status, balance, lot, one unique movement and saved idempotency response commit together. Replaying a confirmation key returns its original response; a new key cannot post a terminal receipt again. Original request payload serialization omits the new null optional fields, preserving comparisons against pre-V43 idempotency records. GET remains the reconciliation endpoint after an uncertain network response and holds a parent-row share lock while loading the associated reference.

## Frontend integration boundary

The inspected `app/factory/receiving/raw/page.tsx` still has a UI guard blocking costing-linked saves and currently omits the costing identifiers from `body()`. Backend support cannot remove that local guard automatically. The frontend needs to pass the selected sheet/item/version into the body and enable the action after adopting this contract. Its proxy forwards JSON bytes unchanged and needs no backend routing change.

The inspected page also uses `supplierName` and total `purchaseCost`, whereas this existing backend endpoint expects `supplier` and `purchaseCostPerUnit`. Client wiring must respect those established fields; a total invoice amount must not be sent as a per-unit price. The batch API already supports an exact total `actualPurchaseCost` for its separate workflow. Frontend files were inspected but not changed in this backend task.

## Exact changed files for this fix

- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawMaterialDtos.java` — optional costing IDs/version and compatibility constructor/serialization.
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawMaterialService.java` — save/reference responses and preserve existing CRUD/ledger flow.
- `src/main/java/com/binhlaig/pos/factory/rawmaterial/RawCostingSourceService.java` — validated standalone mapping, snapshot persistence, response decoding and confirmation checks.
- `src/main/resources/db/migration/V43__single_raw_receiving_costing_references.sql` — additive schema and reference guards.
- `src/test/java/com/binhlaig/pos/factory/costing/RawReceivingCostingReferencePostgresTest.java` — nine PostgreSQL integration tests.
- `src/test/java/com/binhlaig/pos/factory/costing/RawReceivingCostingReferenceSpringPostgresTest.java` — HTTP/controller, real Spring transactions and real costing edit workflow.
- `src/test/java/com/binhlaig/pos/factory/costing/CostingPostgresTest.java` — latest migration version assertion.
- `src/test/java/com/binhlaig/pos/factory/costing/ReceivingMigrationPostgresTest.java` — latest migration version/count assertions.
- `src/test/java/com/binhlaig/pos/factory/costing/RawReceivingBatchMigrationPostgresTest.java` — latest migration count assertion.
- `docs/raw-receiving-costing-reference.md` — this contract/report.

Earlier raw-material and batch implementation files already present in the working tree were retained. Costing/finished-receiving/POS production classes and migrations V1–V42 were not changed.

## Verification

PostgreSQL 16.14 was run in an isolated temporary Docker container. Compilation succeeded. The initial targeted regression run passed all 83 tests; a subsequent focused HTTP/Spring test also passed, totaling **84 passed targeted tests with zero failures/errors/skips**, including all ten new tests. Tests cover invalid/incomplete/mismatched references, DRAFT/invalid costing, cross-shop references/materials, explicit material/unit/currency mapping, 1/5-bag reuse, snapshots and decimal precision, stale versions, updates, cancellation, idempotency payload compatibility, concurrent confirmation, actual stock totals, and actual costing copy/edit/finalize after confirmation. Existing raw/batch stock, migration, costing, barcode and POS stock/receipt tests passed in that selection. The full repository suite was not run.

After adding the receipt GET share lock, all 31 affected raw/reference/batch PostgreSQL and Spring cases were rerun and passed. `git diff --check` passed.

The separate `-Dtest=ReceivingPostgresTest,FactoryCheckoutPostgresTest` run executed 22 tests: 15 passed, one failed and six errored. These are the same seven previously reproduced failures: two receiving tests expect multiple active receipts per costing item despite the active service rejecting them (one also checks an older error message), and all five checkout tests fail while their fixture inserts costing items into an already-finalized sheet. Those production services and test fixtures were unchanged. Across the selected suites there were 106 distinct test cases: 99 passed and those seven existing failures/errors remain.

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:55432/costing_test'
$env:COSTING_TEST_PASSWORD='<disposable database password>'
.\mvnw.cmd -q -DskipTests compile
.\mvnw.cmd -q '-Dtest=RawReceivingCostingReferencePostgresTest,RawReceivingCostingReferenceSpringPostgresTest,RawMaterialPostgresTest,RawReceivingBatchPostgresTest,RawReceivingBatchSpringPostgresTest,RawReceivingBatchMigrationPostgresTest,RawMaterialControllerTest,RawReceivingBatchControllerTest,ReceivingMigrationPostgresTest,CostingPostgresTest,CostingCalculatorTest,CostingServiceTest,FactoryStockServiceTest,FactoryStockControllerTest,ProductBarcodeServiceTest,ProductBarcodeControllerTest,PosReceiptAvailabilityTest' test
```

No production database was accessed and no deployment or push was performed.
