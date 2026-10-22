# Raw material receiving — Phase 1

The `com.binhlaig.pos.factory.rawmaterial` module implements the material, raw receiving, stock, and movement routes under `/api/factory`. Authentication uses the validated `AccountPrincipal`; the current factory convention requires a USER account with the ADMIN database role and ROLE_ADMIN authority in a FACTORY shop. Staff are denied. No request field supplies tenancy.

## Schema and transaction behavior

V41 adds `factory_raw_materials`, `factory_raw_receivings`, `factory_raw_lots`, `factory_raw_balances`, `factory_raw_movements`, and `factory_raw_idempotency`. It reuses `factory_warehouses` and `factory_locations`. Composite foreign keys enforce shop ownership. Existing migrations and production factory/checkout code are unchanged.

Quantities use exact PostgreSQL NUMERIC and Java BigDecimal: positive, below 1e21, and at most three decimal places; PCS must have an integer value. Unit purchase costs are nonnegative, below 1e21, and allow six decimal places. NUMERIC columns are unconstrained in scale at the type level and use CHECK constraints so excessive precision is rejected rather than silently rounded. Supported currencies follow existing factory conventions: MMK and JPY.

Draft create/update checks active materials, warehouses, and matching locations. Confirmation checks activity again. Material units cannot change; create another material for a different unit. A variance reason is required when expected and actual quantities differ. Received dates must be between 1900-01-01 and 9999-12-31, with expiry on or after receipt.

Confirmation takes a PostgreSQL transaction advisory lock scoped to the authenticated shop and a receipt row lock, checks the submitted version, and atomically creates one lot, one balance, one positive movement, and the CONFIRMED status/audit fields. Unique receiving IDs on lots and movements prevent duplicate posting. Lot/movement history and terminal receipts are protected by database immutability triggers. Each confirmed receipt creates its own lot, even when supplier batch text repeats.

Cancel only transitions a draft to CANCELLED and increments its version; it creates no inventory. Terminal receipts cannot be updated, confirmed again with a different key, or cancelled. Stale versions return 409. Replaying the same confirmation key and payload returns its saved response. Reusing a key with another payload returns 409. Locks and idempotency work across application instances, and rollback removes all posting effects and the saved idempotency response.

## Example requests

Use the existing authenticated bearer session for each request. Create a material:

```http
POST /api/factory/raw-materials
Content-Type: application/json
```

```json
{"name":"Red Onion Bulk","unit":"KG","active":true}
```

Use the material ID returned by the server. Warehouse and location IDs come from the existing `/api/factory/receivings/warehouses` and `/api/factory/receivings/warehouses/{warehouse}/locations` APIs. The IDs below are illustrative.

```http
POST /api/factory/raw-receivings
Idempotency-Key: raw-onions-create-20261022-001
Content-Type: application/json
```

```json
{
  "materialId": 1,
  "supplier": "Aung Trading",
  "expectedQuantity": 60.000,
  "actualQuantity": 60.000,
  "purchaseCostPerUnit": 1200.123456,
  "currency": "MMK",
  "batch": "ON-20261022-001",
  "warehouseId": 1,
  "locationId": 1,
  "receivedDate": "2026-10-22",
  "expiryDate": null,
  "varianceReason": null,
  "note": "Two 30 kg bags"
}
```

Creation returns 201 with a draft receipt and Location header. Drafts do not appear in raw stock. Response field names use database snake_case, including `actual_quantity`, `purchase_cost_per_unit`, `lot_id`, and `confirmed_at`. Requests use the camelCase DTO fields shown above. Decimal values are exact JSON numbers; presentation padding such as `.000` is not guaranteed.

```http
POST /api/factory/raw-receivings/1/confirm
Idempotency-Key: raw-onions-confirm-20261022-001
Content-Type: application/json
```

```json
{"version":0}
```

After confirmation, `GET /api/factory/raw-stock?materialId=1` contains a lot with quantity 60 and `GET /api/factory/raw-stock/movements?materialId=1` contains exactly one positive movement of 60. For the variance scenario, submit `actualQuantity: 59.500` with `varianceReason: "Short weight on arrival"`.

Update drafts with PUT and the complete original request plus the current `version`. Update materials with the material fields plus `version`. Cancel drafts with `POST /api/factory/raw-receivings/{id}/cancel` and `{"version":0}`. Cancellation has no idempotency header requirement; reconcile a timeout with GET before further actions.

## History and network reconciliation

All list endpoints return Spring Page responses (`content`, `totalElements`, `totalPages`, etc.), defaulting to page 0 and size 20, with sizes 1–100. Raw receiving, stock, and movement lists accept `materialId`, `warehouseId`, `locationId`, `status`, `from`, `to`, and exact case-insensitive `batch` filters. Dates filter the receipt's received date. Stock is returned per lot; sum quantities across lots for a material total. Material lists accept `page` and `size`.

After an uncertain create response, retry the identical create payload and key to recover the receipt ID. After an uncertain confirm response, retry the identical confirm payload/key, or GET `/api/factory/raw-receivings/{id}`. GET returns authoritative current status, version, and lot ID. A saved idempotency response is a snapshot of that operation; GET provides subsequent changes. Do not create a replacement receipt merely because a confirmation response timed out.

## Validation and scope

Raw integration tests run real Flyway migrations in unique disposable PostgreSQL schemas. They cover the 60 kg acceptance case, no draft stock, 59.500 kg variance, multiple lots, cancellation, atomic rollback, same/different-key concurrent confirmation, stale versions, payload mismatches, unit precision, dates, inactive materials/places, cross-shop materials/locations/history, and authorization. Controller tests check validation, missing headers, and routing. Migration upgrade tests preserve existing finished inventory snapshots and verify the original V38 checksum.

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:55432/costing_test'
$env:COSTING_TEST_PASSWORD='<disposable database password>'
.\mvnw.cmd -q -DskipTests compile
.\mvnw.cmd -q '-Dtest=RawMaterialPostgresTest,RawMaterialControllerTest,ReceivingMigrationPostgresTest,CostingPostgresTest,CostingCalculatorTest,CostingServiceTest,FactoryStockServiceTest,FactoryStockControllerTest,ProductBarcodeServiceTest,ProductBarcodeControllerTest,PosReceiptAvailabilityTest' test
```

Verification on PostgreSQL 16.14: compilation passed; all 60 tests in the command above passed across the final targeted runs (10 raw PostgreSQL tests, 3 raw controller tests, and 47 migration/costing/stock/barcode/receipt regression tests). The controller-only rerun after correcting its paginated mock fixture also exited successfully. `git diff --check` passed.

The existing ReceivingPostgresTest has two failures against the active V40 service: it expects an `active receipt` error and multiple receipts for one costing item, while that service rejects another active receipt for that item. Its other 15 cases passed. All five FactoryCheckoutPostgresTest cases fail during fixture setup because they insert costing items into already-finalized sheets. These same seven failures were reproduced with V41 excluded from the runtime migrations. They remain unchanged; checkout and finished-receiving production behavior has not been altered. The complete repository test suite was not run.

Repacking, delivery, raw consumption/adjustments, and finished inventory generation are outside this phase. Writes serialize within each shop, matching the existing receiving approach; very high per-shop write throughput may require finer locking later. Idempotency records currently have no retention cleanup. No production database was accessed or changed.
