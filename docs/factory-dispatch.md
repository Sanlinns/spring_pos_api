# Factory Dispatch API

Dispatch confirmation alias repair: [V49 guard fix and verification](factory-dispatch-guard-fix.md). V49 changes only a conflicting SQL alias inside the guard; the API contract below is unchanged.

Dispatch ships an existing CONFIRMED Packing order. It consumes that order's existing reservation against the shared finished balance. It does not create another Production, Receiving, POS mapping, receipt, payment, or inventory system.

All routes require the existing Factory owner USER/ROLE_ADMIN authentication. AccountPrincipal supplies shop/account; request shopId is never authoritative. All successful endpoints return HTTP 200 and JSON. Unknown or foreign-tenant order/Dispatch IDs return 404. Missing/invalid sessions return 401; non-owner/staff/non-Factory access returns 403.

Full standalone request/response examples for **every endpoint** are in [factory-dispatch-examples.json](factory-dispatch-examples.json). Example IDs/timestamps illustrate a coherent sequence: create four packages, edit to six, confirm six. The cancellation example is an alternative branch against the edited DRAFT.

## States, fulfillment and concurrency

Dispatch states: DRAFT, CONFIRMED, CANCELLED. Draft creation/edit/cancellation changes neither stock nor reservations, and does not advance fulfillment. Only DRAFT can be edited, confirmed or cancelled. Confirmed Dispatches cannot be cancelled, edited or deleted. Cancelled Dispatches are terminal. A draft can be cancelled even if its parent order was subsequently cancelled.

The order stays CONFIRMED after partial/full dispatch. Frozen order documents, accepted prices and customer snapshots are never rewritten for progress. Fulfillment is a separate projection with:
- NOT_DISPATCHED: no confirmed quantity shipped;
- PARTIALLY_DISPATCHED: some but not all ordered packages shipped;
- DISPATCHED: all packages shipped.

Each source line returns `orderedQuantity`, `dispatchedQuantity`, `remainingToDispatchQuantity` and `outstandingReservedQuantity`. Only confirmed Dispatch movement quantities count as dispatched. POS sales do not count as order fulfillment. A reservation retains its original quantity and has an explicit cumulative consumed_quantity; outstanding is original minus consumed, or zero when released.

Three independent concurrency values matter:
- `version`: the Dispatch's optimistic version; increments on update/confirm/cancel.
- `orderVersion`: the source order's optimistic version (normally 1 after confirmation).
- `fulfillmentRevision`: the source's revision, initially 0; increments once for each confirmed Dispatch, not per line or draft edit.

Create/update must quote the current orderVersion and fulfillmentRevision. Confirm must quote both current source values, and the draft must have been saved against that same fulfillmentRevision. If another Dispatch confirms, refresh the source and PUT the draft with the latest revision/remaining quantities before trying confirmation again. Even disjoint lines on one order share this revision.

A Dispatch response's fulfillmentRevision is the source revision against which it was prepared. For a confirmed Dispatch, `confirmedFulfillmentRevision` is the revision produced by its confirmation (prepared revision plus one). Later confirmations can advance the source further; GET sources/{orderId} for current progress.

Lock order is the existing shop advisory lock, then order/Dispatch rows, then finished stock keys sorted by item, source version, warehouse, location, batch. Source/detail reads share-lock the parent to avoid mixing pre/post-confirmation progress. Balance changes and revision/event publication commit in the same transaction.

## Source endpoints

`GET /api/factory/dispatches/sources`

Optional query parameters:
- `orderId`, `buyerId`: server UUIDs.
- `search`: order number or accepted customer name/code/contact phone substring; case insensitive.
- `barcode`: exact product barcode, trimmed/uppercase, matched against accepted order lines.
- `from`, `to`: inclusive order delivery-date range (YYYY-MM-DD).
- `page` (default 0), `size` (default 50, 1..100).

Only confirmed orders are returned, including fully dispatched orders so history can be reopened. Standard pagination:
```json
{"content":[],"page":0,"size":50,"totalElements":0}
```

`GET /api/factory/dispatches/sources/11111111-1111-4111-8111-111111111111`

Exact example response:
```json
{
  "orderId": "11111111-1111-4111-8111-111111111111",
  "orderNumber": "FO-000000000001",
  "orderStatus": "CONFIRMED",
  "orderVersion": 1,
  "fulfillmentRevision": 0,
  "buyerId": "33333333-3333-4333-8333-333333333333",
  "customer": {
    "id": "33333333-3333-4333-8333-333333333333",
    "type": "SHOP",
    "code": "SHOP-001",
    "name": "Downtown shop",
    "phone": "091234567",
    "address": "Yangon",
    "active": true,
    "version": 0
  },
  "deliveryDate": "2026-11-01",
  "phone": "091234567",
  "address": "Yangon",
  "note": "Morning delivery",
  "currency": "MMK",
  "total": "85000",
  "lines": [
    {
      "costingSheetId": 12,
      "costingItemId": 31,
      "sourceVersion": 2,
      "warehouseId": 4,
      "locationId": 9,
      "batch": "FG-A",
      "stockReference": "31:2:4:9:FG-A",
      "productions": [
        {
          "id": 101,
          "number": "FP-000000000101"
        }
      ],
      "productionIds": [
        101
      ],
      "productName": "Rice",
      "barcode": "FC-12-31",
      "packageSize": 500,
      "packageSizeUnit": "g",
      "saleUnit": "pack",
      "packagedPhotoUrl": null,
      "currency": "MMK",
      "unitPrice": "8500",
      "pricingVersion": 3,
      "quantity": "10",
      "lineTotal": "85000",
      "orderLineReference": "31:2:4:9:FG-A",
      "orderedQuantity": "10",
      "dispatchedQuantity": "0",
      "remainingToDispatchQuantity": "10",
      "outstandingReservedQuantity": "10"
    }
  ],
  "fulfillmentStatus": "NOT_DISPATCHED"
}
```

`orderLineReference` is a stable stock-key reference **within the referenced order**. It is the established item:sourceVersion:warehouse:location:normalizedBatch identity; tenant is supplied by authentication. Use the returned opaque string rather than parsing/rebuilding it (batch text can include punctuation). The same stock key can appear in different orders; never omit orderId. No new line UUID is inferred from browser state.

The original `quantity`/`lineTotal` on source lines describe the accepted order line. The four explicit progress fields describe dispatchability. Prices, currency, names, production references and package/image data come from frozen order snapshots. Current Costing pricing is not consulted.

## Create a preparation draft

`POST /api/factory/dispatches`
Header: `Idempotency-Key: dispatch-create-001`

```json
{
  "orderId": "11111111-1111-4111-8111-111111111111",
  "orderVersion": 1,
  "fulfillmentRevision": 0,
  "dispatchDate": "2026-11-01",
  "responsibleName": "U Hla",
  "phone": "099876543",
  "vehicle": "TRUCK-01",
  "note": "Keep dry",
  "clientDraftId": "44444444-4444-4444-8444-444444444444",
  "lines": [
    {
      "orderLineReference": "31:2:4:9:FG-A",
      "quantity": "4"
    }
  ]
}
```

The server generates the UUID and FD-prefixed unique number. A Dispatch belongs to exactly one order. That order reference, clientDraftId, original creator and snapshots are immutable. Customer/contact/address/order notes come from the accepted order; Dispatch phone/responsibleName/vehicle/note describe transport.

dispatchDate and responsibleName are required. Dates are YYYY-MM-DD, years 1900..9999. Maximum lengths: responsibleName 200, phone 50, vehicle 100, note 2000. There must be 1..100 lines; each has one valid orderLineReference and a positive whole quantity below 1e24. Duplicate stock keys, foreign order lines, quantities exceeding remaining order quantity or outstanding reservation are rejected. A partial Dispatch may omit other order lines.

Submitted prices, currency, names, package/customer snapshots, totals, production IDs and availability are not authoritative. Accepted prices and historical currency are retained without conversion. Quantities and money in responses are JSON strings; BigDecimal multiplication/addition computes exact line/Dispatch totals. Source package-size/ID/version fields retain their existing numeric representation.

Exact create response / Dispatch slip:
```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "orderId": "11111111-1111-4111-8111-111111111111",
  "dispatchNumber": "FD-000000000001",
  "status": "DRAFT",
  "version": 0,
  "orderVersion": 1,
  "fulfillmentRevision": 0,
  "clientDraftId": "44444444-4444-4444-8444-444444444444",
  "dispatchDate": "2026-11-01",
  "responsibleName": "U Hla",
  "phone": "099876543",
  "vehicle": "TRUCK-01",
  "note": "Keep dry",
  "createdBy": 7,
  "updatedBy": 7,
  "createdAt": "2026-11-01T01:00:00Z",
  "updatedAt": "2026-11-01T01:00:00Z",
  "confirmedAt": null,
  "confirmedBy": null,
  "orderSnapshot": {
    "buyerId": "33333333-3333-4333-8333-333333333333",
    "customer": {
      "id": "33333333-3333-4333-8333-333333333333",
      "type": "SHOP",
      "code": "SHOP-001",
      "name": "Downtown shop",
      "phone": "091234567",
      "address": "Yangon",
      "active": true,
      "version": 0
    },
    "deliveryDate": "2026-11-01",
    "phone": "091234567",
    "address": "Yangon",
    "note": "Morning delivery",
    "currency": "MMK",
    "total": "85000",
    "id": "11111111-1111-4111-8111-111111111111",
    "orderNumber": "FO-000000000001"
  },
  "confirmedFulfillmentRevision": null,
  "lines": [
    {
      "costingSheetId": 12,
      "costingItemId": 31,
      "sourceVersion": 2,
      "warehouseId": 4,
      "locationId": 9,
      "batch": "FG-A",
      "stockReference": "31:2:4:9:FG-A",
      "productions": [
        {
          "id": 101,
          "number": "FP-000000000101"
        }
      ],
      "productionIds": [
        101
      ],
      "productName": "Rice",
      "barcode": "FC-12-31",
      "packageSize": 500,
      "packageSizeUnit": "g",
      "saleUnit": "pack",
      "packagedPhotoUrl": null,
      "currency": "MMK",
      "unitPrice": "8500",
      "pricingVersion": 3,
      "quantity": "4",
      "lineTotal": "34000",
      "orderLineReference": "31:2:4:9:FG-A",
      "orderedQuantity": "10"
    }
  ],
  "currency": "MMK",
  "total": "34000"
}
```

The slip provides order/customer identifiers, destination contact/address, package/product/barcode information, accepted currency/prices, shipment quantities/totals, driver/phone/vehicle, dates, notes, and audit fields. orderSnapshot.total is the **original order** total; top-level total is this Dispatch's total. Warehouse/location/source-version IDs identify the shipped stock. Production references describe the accepted stock origin; stock is not allocated per individual Production within one key.

## Get, list and edit

`GET /api/factory/dispatches/{id}` returns the full slip above with current stored state/version.

`GET /api/factory/dispatches` accepts orderId, buyerId, search, barcode, from, to, status, page, size. Here from/to filter **Dispatch date**, search matches Dispatch number, order number, accepted customer name/code/contact phone, barcode matches shipped line snapshots, and status is DRAFT/CONFIRMED/CANCELLED. Results use the same pagination envelope with complete slip objects in content. Sources and Dispatch lists never require loading all customers/products.

`PUT /api/factory/dispatches/{id}` is a full replacement of editable transport fields and selected lines. Send orderId, orderVersion, fulfillmentRevision, transport fields, lines and the current Dispatch version. Omit clientDraftId or retain its original value.

Exact update request:
```json
{
  "orderId": "11111111-1111-4111-8111-111111111111",
  "orderVersion": 1,
  "fulfillmentRevision": 0,
  "dispatchDate": "2026-11-01",
  "responsibleName": "U Hla",
  "phone": "099876543",
  "vehicle": "TRUCK-01",
  "note": "Use side entrance",
  "lines": [
    {
      "orderLineReference": "31:2:4:9:FG-A",
      "quantity": "6"
    }
  ],
  "version": 0
}
```

The full returned slip has version 1, quantity "6", lineTotal/total "51000" and the edited note, as shown in the update fixture. Snapshots/accepted prices stay immutable. Updates do not reserve stock again. A lost PUT response is resolved with GET; do not blindly retry a stale version.

## Confirm and cancel

`POST /api/factory/dispatches/{id}/confirm`
Header: `Idempotency-Key: dispatch-confirm-001`
```json
{"version":1,"orderVersion":1,"fulfillmentRevision":0}
```

Returns the full slip in the confirm fixture: status CONFIRMED, version 2, prepared fulfillmentRevision 0, confirmedFulfillmentRevision 1, confirmedAt/confirmedBy set. All quantities are revalidated while locked.

For every line, the immutable Dispatch movement increases the existing reservation's consumed_quantity. Its database trigger performs **one atomic UPDATE** decreasing physical quantity and reserved_quantity by the shipped amount; Java does not subtract either again. This preserves reserved <= physical and available = physical - reserved. Dispatch normally leaves available unchanged because both components decrease equally. Any line failure rolls back every movement, consumption, balance update, fulfillment revision, stock event and retry result.

Existing stock SSE refresh/stock-change events/revisions are published by the finished-balance trigger. Packing product availability and POS availability continue reading the same balances. Stock history/capabilities include DISPATCH_OUT alongside STOCK_IN, PRODUCTION_IN and SALE_OUT. Balance responses include dispatched_quantity independently of sold_quantity.

`POST /api/factory/dispatches/{id}/cancel`
Header: `Idempotency-Key: dispatch-cancel-001`
```json
{"version":1}
```

Against the edited DRAFT, returns the full slip with status CANCELLED and version 2, confirmedAt/confirmedBy/confirmedFulfillmentRevision null. It has no stock effect. Cancellation of CONFIRMED Dispatch is INVALID_STATUS; returns/reversals are future explicit operations.

Whole-order Packing cancellation after **any** confirmed Dispatch returns ORDER_ALREADY_DISPATCHED. The database guard also rejects it. Wholly unshipped orders can still be cancelled; their reservations release once. The reservation release function subtracts only the unconsumed remainder, preserving original quantities/consumption history. No API for cancel-remaining or releasing a partly shipped order is introduced.

## Errors

409 examples:
```json
{"code":"OVER_DISPATCH","details":{"orderLineReference":"31:2:4:9:FG-A","remainingQuantity":"4"}}
```
```json
{"code":"RESERVATION_SHORTAGE","details":{"orderLineReference":"31:2:4:9:FG-A","outstandingReservedQuantity":"4"}}
```
```json
{"code":"STALE_VERSION","details":{"currentVersion":2}}
```
```json
{"code":"STALE_FULFILLMENT_REVISION","details":{"currentVersion":1}}
```
```json
{"code":"IDEMPOTENCY_CONFLICT","details":{"operation":"CREATE"}}
```

Other 409 codes:
- STALE_ORDER_VERSION: refresh the source order version.
- DRAFT_FULFILLMENT_STALE: PUT the draft against the current fulfillment revision before confirming.
- ORDER_NOT_CONFIRMED, FOREIGN_ORDER_LINE, INVALID_STATUS.
- IMMUTABLE_ORDER_REFERENCE, IMMUTABLE_CLIENT_DRAFT.
- STOCK_UNAVAILABLE, STOCK_SHORTAGE, INACTIVE_LOCATION, STOCK_ORIGIN_UNAVAILABLE.
- CLIENT_DRAFT_CONFLICT: details.dispatchId identifies the existing imported draft.
- RESERVATION_HISTORY_MISMATCH: original reservation/order quantities or movement/consumption history disagree; investigate database integrity instead of retrying blindly.
- DISPATCH_CONSTRAINT_CONFLICT: database constraint rejected a race/inconsistent reference; refresh and inspect.

Packing's ORDER_ALREADY_DISPATCHED is also 409. Malformed input, missing required version/key, fractional/zero/negative quantities, duplicate lines, invalid dates/pagination/lengths return 400 INVALID_REQUEST. A missing/foreign resource returns 404 without exposing another tenant's data.

## Retry and browser-draft import

Create, confirm and DRAFT cancel require durable Idempotency-Key (8..128 ASCII letters/digits or . _ : -). Keys are scoped to tenant and operation; transition operation includes Dispatch ID. A matching typed payload returns the originally persisted response, even if the Dispatch later changes. A different payload under that key returns 409 IDEMPOTENCY_CONFLICT. Array order matters. Money/quantity input can be JSON strings; Save binds quantities to BigDecimal before durable payload comparison. Failed transactions persist no success/retry record.

An optional UUID clientDraftId provides tenant-scoped import deduplication across different create keys. Same original typed payload returns the existing Dispatch; changed payload returns CLIENT_DRAFT_CONFLICT. Later edits go through PUT, not another create. clientDraftId must never be reused for a different preparation draft/order.

Frontend import sequence:
1. Persist one clientDraftId and create key per browser preparation draft.
2. Map the browser order to an existing **server-confirmed** Packing order. Browser-local customer/order UUIDs and product lists are not trusted. If a Packing order has not been saved/confirmed on the server, complete that workflow first.
3. GET sources/{orderId}; map each selected browser line to a returned orderLineReference. Show missing lines, stale quantities and accepted order prices to the operator. Do not silently turn an unmapped line into a new product/order.
4. Send the current orderVersion, fulfillmentRevision, dates/transport fields and desired whole package quantities. Persist the exact request and key before sending. Retry the same request/key after network uncertainty.
5. Store returned server Dispatch ID/version. PUT later edits. Before confirmation refresh source progress; if another shipment advanced it, review and save against the new revision.
6. Confirm with a durable new key and current versions. On success refresh sources and stock; render/print the stored server slip. Never mark a browser draft shipped merely because it was saved.

No payment collection, delivery confirmation, consignment, shop transfer, returns, reversal or cancellation of shipped remainder is implemented.

## Migration and verification on Windows / local PostgreSQL 16

New migration: V48__factory_dispatch.sql. V1..V47 and their checksums remain unchanged. V48 adds Dispatch records/lines/movements/idempotency, a separate fulfillment revision table, and consumed_quantity (default zero) on existing reservations. It replaces reservation/order guard functions safely and extends the finished ledger with CREATE OR REPLACE VIEW; it does not drop tables/views/data. Existing released reservations remain released. Existing confirmed orders get fulfillment revision 0. No existing physical balance or frozen order document is rewritten.

The Hibernate startup fix remains: JPA_DDL_AUTO defaults to none; Flyway validation stays enabled. Do not use update/create/create-drop against existing data, or Flyway clean/repair. Review normal pending Flyway migrations before intentionally starting against an important database. No live database was started/migrated by this implementation.

Compile and database-independent regressions:
```powershell
Set-Location 'C:\Users\Owner\Desktop\pos_project\backend_spring_boot\spring_pos_api'
.\mvnw.cmd -DskipTests compile
.\mvnw.cmd '-Dtest=!PosApplicationTests' test
```

Integration tests require an **existing disposable local** database named costing_test, using the postgres test role. Use a dedicated PowerShell session; do not point COSTING_TEST_URL at an important database. Test fixtures create/drop random schemas only inside that test database. Supply its test password without committing it:
```powershell
$env:COSTING_TEST_URL = 'jdbc:postgresql://localhost:5432/costing_test'
$testPassword = Read-Host 'Disposable costing_test postgres password' -AsSecureString
$env:COSTING_TEST_PASSWORD = [System.Net.NetworkCredential]::new('', $testPassword).Password
.\mvnw.cmd '-Dtest=ProductionPostgresTest,DispatchMigrationPostgresTest,FactoryCheckoutSpringPostgresTest,ReceivingPostgresTest,ReceivingMigrationPostgresTest,FactoryCheckoutMigrationPostgresTest,DispatchControllerTest' test
Remove-Item Env:COSTING_TEST_PASSWORD
Remove-Item Env:COSTING_TEST_URL
```

If costing_test does not exist, deliberately create that separate test database first (adjust PostgreSQL's installation path if needed). This command does not reset an existing database:
```powershell
& 'C:\Program Files\PostgreSQL\16\bin\createdb.exe' -h localhost -p 5432 -U postgres -W costing_test
```

ProductionPostgresTest includes actual Production -> order -> partial/full Dispatch, competing confirmations, durable retry/stale versions, tenant permissions, snapshots/currency, event commit visibility, failure rollback, residual release and POS coexistence coverage. DispatchMigrationPostgresTest upgrades seeded V47 history/reservations to V48 and validates old checksums/data. Existing Receiving/Production/checkout migration counts now include V48. Controller tests cover required headers and structured conflicts; mocks do not establish PostgreSQL lock correctness.

For an intentional developer startup after reviewing migrations, retain existing datasource credentials and valid JWT secret:
```powershell
$env:JPA_DDL_AUTO = 'none'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'none'
$env:SPRING_FLYWAY_ENABLED = 'true'
$env:SPRING_FLYWAY_VALIDATE_ON_MIGRATE = 'true'
.\mvnw.cmd spring-boot:run
```

Check Flyway completion, EntityManagerFactory/Tomcat startup, then:
```powershell
Invoke-RestMethod 'http://localhost:8080/actuator/health'
```

Use an authenticated Factory-owner session to exercise sources, save a preparation draft, reopen its slip and deliberately confirm test shipments against test stock. Health alone does not establish stock correctness. No Docker is required.

## Implemented files and observed checks

- New `factory/dispatch/DispatchService.java`, `DispatchController.java`, `DispatchExceptionHandler.java`.
- New `V48__factory_dispatch.sql`; earlier migrations are unchanged.
- `factory/packing/PackingService.java`: lock parent order and reject whole-order cancellation after shipment.
- `factory/stock/FactoryStockController.java`: DISPATCH_OUT capabilities/history and confirmed dispatched totals. Existing FactoryStockService reservation protection, Packing balances and SSE use the same atomic balance updates without another deduction path.
- New `factory/dispatch/DispatchControllerTest.java` and `factory/costing/DispatchMigrationPostgresTest.java`; expanded `ProductionPostgresTest.java` with 12 Dispatch lifecycle/database tests.
- Updated latest migration expectations in `CostingPostgresTest.java`, `FactoryCheckoutMigrationPostgresTest.java`, `RawReceivingBatchMigrationPostgresTest.java`, `ReceivingMigrationPostgresTest.java`.
- New `docs/factory-dispatch.md`, `docs/factory-dispatch-examples.json`; updated `docs/factory-packing.md` cancellation/fulfillment descriptions. Prior startup configuration changes remain intact.

Observed on current HEAD 94ada6c plus working changes, Java 21:
- Compilation passed.
- Broad existing regression run excluding PosApplicationTests: 342 discovered, 176 passed, 166 opt-in database tests skipped, zero failures/errors.
- Focused Dispatch/Packing/stock/configuration run: 18 passed. Final HTTP/date-filter run: 5 passed. These overlap the broad suite; do not add the counts together.
- Whitespace checks passed; example JSON parses successfully.

No disposable local PostgreSQL URL was configured and no PostgreSQL installation/tools/service were available in this execution environment. The new migration, PostgreSQL locking/rollback tests, and live startup were **not executed** here. The 166 skips include the new 12 Dispatch lifecycle tests and migration-upgrade test, plus existing database regressions. PosApplicationTests was deliberately excluded because it starts the full application against the configured datasource. No PostgreSQL 16 startup/locking correctness is claimed from mocked tests or compilation. No live database, frontend, push or deployment was touched; Docker was not used.
