# Factory Production backend

Production uses the existing authenticated Factory owner/admin USER session (`AccountPrincipal.require`, `requireUser`, shop ownership and ADMIN role). The existing JWT/session filter and CORS policy remain enabled. No earlier Production implementation was found. Costing editor and calculator have not been changed.

## Files and persistence

- `factory/production/ProductionDtos.java`: conditional draft inputs and Jakarta validation.
- `ProductionCalculation.java`: immutable source verification, purchase-basis scaling, base-unit conversion, expected output, mass balance and variance validation.
- `ProductionService.java`: tenant scope, snapshots, numbering, draft lifecycle, idempotency, optimistic versions and atomic confirmation.
- `ProductionController.java`: the REST contract below.
- `factory/receiving/ReceivingService.java` and `ReceivingController.java`: original/consumed/remaining bulk quantities and paginated bulk movement history.
- `factory/stock/FactoryStockService.java` and `FactoryStockController.java`: explicit Production-origin mapping, existing checkout deduction, finished warehouse balances and movement history.
- `ReceivingExceptionHandler.java`: existing structured request/constraint handling also covers Production.
- `V46__factory_production.sql`: productions, consumption/output audit ledgers, idempotency, immutable history, tenant/source/location/balance foreign keys, indexes, explicit production origin for POS mappings/sales and unified finished source/ledger views.

V46 is additive to V45. Existing Receiving rows, finished balances, movements, mappings, sales history and idempotency records are preserved. No fake Receiving is created. The new nullable `production_id` and existing nullable `receiving_id` on POS mappings/sales have an exclusive-or check: exactly one origin is mandatory, with tenant-scoped foreign keys for both. Receiving-kind guards still reject Bulk as finished stock. Production-backed mappings require confirmed Production at an active warehouse/location. A mapping to another shop's product or output is rejected.

Finished balances retain the existing stock key `(shop,item,sourceVersion,warehouse,location,batch)`. Multiple production jobs using the same output key add to the same balance; movement history retains each job's identity. Legacy receiving outputs at that same key remain separately identifiable in movement history and `received_quantity`. Production output is `produced_quantity`, checkout is `sold_quantity`, and `remaining_quantity` is the current balance. A mapped output identifies its stock key; it does not reserve units exclusively for that individual job.

Confirmed productions and their waste/variance audit fields cannot be edited, deleted or cancelled. Consumption/output ledgers are immutable. Reversal and warehouse transfer features are outside this implementation.

## Source and calculations

The request's source identity is `(costingSheetId,costingItemId,sourceVersion,warehouseId,locationId,sourceBatch)`. It must resolve to confirmed same-shop Bulk inventory. The server copies the Receiving's immutable snapshot and checks it against the existing Costing calculator. A later Costing sheet version does not rewrite already received inventory; use that inventory's saved `sourceVersion`.

The source identity, location and snapshot cannot change in PUT. Create another draft to choose a different source. Several jobs may consume portions of the same Bulk batch; the Receiving is never marked "used".

All stock calculations use BigDecimal, never double/float:

```text
consumedBaseQuantity = bulkPackageCount * snapshot.bulk.quantityPerPackage
purchaseBasis = weightKg                      (WEIGHT: kg; VOLUME: L)
purchaseBasis = containers * unitsPerContainer (COUNT/BOTTLED_DRINK/PACKAGED_SNACK)
expectedOutputQuantity = floor(consumedBaseQuantity * costing.saleUnits / purchaseBasis)
outputPackageBaseQuantity = packGrams / 1000   (WEIGHT: g -> kg; VOLUME: ml -> L)
outputPackageBaseQuantity = packGrams          (counted units)
variance = actualOutputQuantity - expectedOutputQuantity
actualOutputQuantity * outputPackageBaseQuantity + actualWasteQuantity = consumedBaseQuantity
```

Expected output is rounded down once to a whole finished package. Actual output never rounds and must be a positive whole number below `1e24`. Bulk package count is a positive whole number of at most 12 digits. Base quantity and waste are exact, below `1e30`, and use at most six decimals; waste may be zero. Unsupported/mismatched units or snapshot calculations fail validation rather than guessing a conversion. Costing prices and calculated financial values remain references, not inventory conversions.

Drafts may omit/null `actualOutputQuantity` and/or `actualWasteQuantity`. Supplied values are validated; if both are supplied, mass balance must hold. A supplied actual output that differs from expected requires a nonblank variance reason. Confirm requires both actual fields. For the example: 1 * 10 kg consumed, expected 18 packages, actual 17 * 0.5 kg + 1.5 kg waste = 10 kg, variance -1. From 50 kg stock, confirmation leaves 40 kg bulk and creates 17 finished packages.

## API contract

All paths start with `/api/factory`. Send the existing authentication cookie/token through the existing BFF/session mechanism. Do not send authoritative shop IDs, actors, status, prices, conversions, snapshots or totals. Those are resolved/constructed by the server.

| Method/path | Request | Response |
| --- | --- | --- |
| POST `/productions` | Save body; `Idempotency-Key` required | 201, Location header and full saved DRAFT |
| PUT `/productions/{id}` | Save body plus current `version` | 200, incremented version; DRAFT only |
| GET `/productions/{id}` | None | 200, full saved production/snapshot |
| GET `/productions` | `page=0&size=20`; optional `status`, `from`, `to`, `barcode`, `outputBatch` | Spring Page of productions |
| POST `/productions/{id}/confirm` | `{"version":0}`; `Idempotency-Key` required | 200, full confirmed production, version incremented |
| POST `/productions/{id}/cancel` | `{"version":0}` | 200, cancelled DRAFT, version incremented |
| GET `/receivings/bulk-stock-balances` | None | Existing bulk rows plus exact string totals below |
| GET `/receivings/bulk-stock-movements` | `page=0&size=50` | Spring Page: `BULK_IN` and `PRODUCTION_CONSUMPTION` |
| GET `/stock/balances` | Existing warehouse/location/batch/search/page filters | Finished rows including `received_quantity`, `produced_quantity`, `sold_quantity`, `remaining_quantity` |
| GET `/stock/history` | Existing filters; type supports `PRODUCTION_IN` as well as `STOCK_IN`/`SALE_OUT` | Finished movement history with explicit origin |
| POST `/stock/mappings/{productId}` | Mapping body below | Existing warehouse mapping response |
| GET `/stock/events` | Existing authenticated SSE | Existing refresh/stock-change events |

Dates are ISO `YYYY-MM-DD`. Page size is 1..100. Production history defaults to 20; stock/bulk history defaults to 50. History dates filter `productionDate` inclusively; barcode/outputBatch filters are case-insensitive substring matches. Source batch is normalized by trim/uppercase. Output batch is stored with display text and a normalized stock key.

Save example (IDs/version must come from actual confirmed Bulk inventory):

```json
{
  "costingSheetId": 12,
  "costingItemId": 34,
  "sourceVersion": 3,
  "warehouseId": 1,
  "locationId": 2,
  "sourceBatch": "ON-20261023-01",
  "bulkPackageCount": "1",
  "actualOutputQuantity": "17",
  "actualWasteQuantity": "1.5",
  "varianceReason": "Sorting loss",
  "outputBatch": "FG-20261023-01",
  "productionDate": "2026-10-23",
  "responsibleName": "U Hlaing",
  "note": ""
}
```

The production response returns common IDs, `productionNumber`, `sourceReceivingId`, immutable `snapshot`, saved inputs, `consumedBaseQuantity`, `expectedOutputQuantity`, `outputPackageBaseQuantity`, `actualOutputQuantity`, `actualWasteQuantity`, `variance`, `baseUnit`, finished `saleUnit`, currency, status/version, actors and timestamps. Production quantity/variance fields are **plain decimal strings**, with null for missing actual fields. This avoids JavaScript precision loss and is the explicit difference from legacy numeric Receiving quantity fields. Full, unabridged request and confirmed response examples are in `production-request.example.json` and `production-response.example.json`.

Bulk balances retain existing snake_case row fields, adding exact string `received_quantity`, `production_consumed_quantity`, and `remaining_quantity`. The original receipt quantity never shrinks; consumption is not counted as a sale. Movement responses include `receiving_id` or `production_id`, type, signed quantity delta, location/batch and time. Bulk history also supplies `exact_quantity_delta` text. Finished rows expose `origin=RECEIVING|PRODUCTION` and the corresponding origin ID.

Production POS mapping example:

```json
{"productionId":123,"stockUnitsPerSale":"1","posUnit":"pack","inventoryScope":"WAREHOUSE"}
```

Legacy `{"receivingId":456,...}` mapping bodies still work. Do not send both origins. Checkout continues using its existing `requestId` retry flow, product/cart validation, receipt transaction and Factory stock deduction. Production output does not touch unrelated product quantity inventory. Selling 3 of the example's 17 packages leaves 14 finished and 40 kg bulk.

## Idempotency, errors and events

POST create and confirm keys accept 8..128 ASCII letters, digits, `.`, `_`, `:`, `-`. Generate one key per intended action, persist it with that action and reuse the **same body and key** after a network timeout. Changed payload under the same operation/key returns 409. A different confirm key cannot reconfirm a confirmed job. Create and confirm have separate operation namespaces; keys are tenant scoped. PUT uses optimistic version only. Reload after a stale-version conflict; do not silently resubmit changed data under an old key.

| HTTP/error code | Meaning/frontend handling |
| --- | --- |
| 400 `BAD_REQUEST` / `VALIDATION_ERROR` | Invalid count/output/waste/date, unsupported conversion, inconsistent mass balance, missing variance reason, malformed body/header. Correct fields. |
| 401 `UNAUTHORIZED` | Missing/invalid validated account session. Reauthenticate. |
| 403 `FORBIDDEN` | Non-owner/non-admin/non-Factory account. |
| 404 `NOT_FOUND` | Production/source/location unavailable within the current shop. Foreign tenant existence is not disclosed. |
| 409 `CONFLICT` | Insufficient current bulk stock, stale version, non-DRAFT action, changed source, idempotency conflict, stock unit/currency or database identity conflict. Reload authoritative state. |

Errors use the existing structured `error`, `message`, timestamp/path format. Validation messages describe the invalid rule; this implementation does not add a new error-envelope system.

Lock order follows the existing checkout/Receiving convention: per-shop transaction advisory lock first, then Production/location/source rows, Bulk balance `FOR UPDATE`, then Finished balance. All mutations, consumption/output ledgers, saved confirmation, waste/variance audit and idempotency response share one Spring/JPA datasource transaction. Insufficient stock or a failure at any point rolls back everything. Draft/cancel do not mutate balances or stock revisions.

Both balance writes reuse the existing database `factory_balance_event` trigger. Revisions/events are transactional and visible to the existing SSE observer only after commit. A production normally increments the shared revision twice (bulk and finished); subscribers refetch authoritative balances. Rollback publishes no committed success revision.

## Windows PowerShell verification

Run from `spring_pos_api`. The explicit disposable PostgreSQL database name must be `costing_test`. The isolated test container from development can be started with:

```powershell
docker start factory-bulk-receiving-tests
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:5545/costing_test'
$env:COSTING_TEST_PASSWORD='bulk-test-only'
.\mvnw.cmd '-Dtest=ProductionCalculationTest,ProductionPostgresTest,FactoryCheckoutSpringPostgresTest,ReceivingPostgresTest,ReceivingMigrationPostgresTest,FactoryCheckoutMigrationPostgresTest' test
```

For a newly provisioned disposable container:

```powershell
docker run --detach --name factory-production-tests --publish 127.0.0.1:5545:5432 --env POSTGRES_PASSWORD=bulk-test-only --env POSTGRES_DB=costing_test postgres:16
```

Full suite, explicitly keeping the app smoke test off the application database:

```powershell
$env:SPRING_DATASOURCE_URL='jdbc:postgresql://localhost:5545/costing_test?currentSchema=production_app_smoke'
$env:SPRING_DATASOURCE_USERNAME='postgres'
$env:SPRING_DATASOURCE_PASSWORD=$env:COSTING_TEST_PASSWORD
$env:SPRING_FLYWAY_SCHEMAS='production_app_smoke'
$env:SPRING_FLYWAY_DEFAULT_SCHEMA='production_app_smoke'
$env:JWT_SECRET='factory-production-tests-only-key-2026-at-least-32-bytes'
.\mvnw.cmd test
```

Test fixtures create random schemas and remove only their own fixture schemas. No Flyway repair/clean, application DB reset, stock history deletion or historical migration editing is used. Normal deployment starts the application with its existing production configuration and lets Flyway apply V46 after V45. Do not use test passwords/JWT secrets in deployment. In a new terminal with the normal local configuration, the existing startup command is `.\mvnw.cmd spring-boot:run`.

Frontend source was not changed or browser-tested for this task. Wire the existing Production page to these APIs, retain saved server drafts/snapshots and versions, and replace browser-only Confirm with POST confirm. Use Bulk balances for source selection, Production response strings for calculations/display, explicit `productionId` when mapping output to POS, and existing stock SSE to refetch both ledgers.

## Observed test results

On isolated PostgreSQL 16, the first focused run passed 48 tests; the next focused run passed 39 tests including Production calculation and actual POS checkout/retry. The final full Maven run included all latest changes: **313 tests, 265 passed, 47 skipped, 0 assertion failures, 1 context error**. `ProductionPostgresTest` passed all 12 tests. `ProductionCalculationTest` passed all 5 tests. `FactoryCheckoutSpringPostgresTest` passed all 13 tests, including actual POS receipt creation, Production-origin deduction and retry.

The sole full-suite error is the existing `PosApplicationTests.contextLoads`: its fresh application-schema bootstrap fails in unchanged `V26__stock_tracking.sql` because `pos_receipts` does not exist. This was reproduced in an isolated `production_app_smoke` schema, not the application database. V46 fresh Factory-schema and legacy migration-upgrade tests pass. No repair/reset or historical migration edit was used to hide the V26 issue. Other environment-gated tests account for the 47 skips; they are not reported as passes. Logs are `target/production-focused-tests.log` and `target/production-full-tests.log`.

The tests verify draft create/get/update/cancel without stock/revision changes; 50 -> 40 kg with +17 output, 1.5 waste and -1 variance; all count product bases and decimal volume; missing reason/mass-balance/output validation; same-key replay/body conflict; concurrent same-key and distinct-key confirmation; competing jobs without negative bulk; complete rollback after balance writes; immutable confirmed history; owner/tenant/source/location isolation; commit-only revision visibility through a second database connection; legacy Receiving/POS/restaurant checkout compatibility; and Production output sold through the actual POS service leaving 14 finished and 40 kg bulk. Browser/BFF end-to-end integration was not tested.
