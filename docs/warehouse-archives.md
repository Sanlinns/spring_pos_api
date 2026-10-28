Warehouse archive/restore
=========================

Files
- FactoryWarehouseArchiveController.java: authenticated Factory owner/admin endpoints,
  exact confirmed-source validation, PostgreSQL batch normalization, transactional
  shop advisory locking, idempotent markers and sanitized database/JSON errors.
- V50__factory_warehouse_archives.sql: separate markers and complete identity uniqueness.
- FactoryWarehouseArchiveControllerTest.java: authorization, validation, contract,
  source rejection, restore retries and error sanitization.
- FactoryWarehouseArchivePostgresTest.java: opt-in isolated PostgreSQL schema,
  real migrations, BULK/FINISHED, retries, exact identity rejection, factory table
  snapshots and restoration at zero balance.

No balance/history endpoint is filtered. The frontend consumes the archive list.
No Costing deletion, Receiving FK, photo storage or historical document code changes.
Duplicate POST preserves the first marker's name, reason and archivedAt.
Name: nonblank, maximum 200 characters. Reason: nonblank, maximum 1000.
Batch: nonblank, maximum 100 characters; canonical upper(trim(batch)) in PostgreSQL.
Keys use positive IDs and sourceVersion >= 0. stockKind is BULK or FINISHED.

Installation
Apply V50 through the normal application's Flyway startup, first against a disposable
or staging database. No repair, clean, data reset or edits to earlier migrations.
Neither FactoryWarehouseArchiveController.java nor R__factory_warehouse_archives.sql
existed in this checkout. V50 tolerates an existing table with compatible columns
and adds complete identity uniqueness. If another installation has an applied
repeatable, retain its original file/checksum and inspect its table definition before
installation. Incompatible legacy columns or duplicate keys need an explicit,
reviewed additive migration; V50 will fail rather than discard existing markers.
No existing live schema or Flyway history was inspected or changed for this task.

API (Authorization: Bearer <Factory owner token>)
POST /api/factory/warehouse/archives
{"key":{"stockKind":"BULK","itemId":3,"sourceVersion":4,"warehouseId":1,"locationId":2,"batch":" fg:a "},"name":"Product name","reason":"Seasonal stock"}
Response:
{"key":{"stockKind":"BULK","itemId":3,"sourceVersion":4,"warehouseId":1,"locationId":2,"batch":"FG:A"},"name":"Product name","reason":"Seasonal stock","archivedAt":"2026-10-28T10:00:00Z"}
GET /api/factory/warehouse/archives
Returns an array of those rows, including markers whose balance is now zero.
DELETE /api/factory/warehouse/archives
{"stockKind":"BULK","itemId":3,"sourceVersion":4,"warehouseId":1,"locationId":2,"batch":"FG:A"}
Response: {"archived":false}
Invalid input: 400. Invalid session: 401. Nonowner/nonFactory: 403.
Missing/foreign confirmed stock identity: 404. Database failure: sanitized 500.

PowerShell verification (from spring_pos_api)
.\mvnw.cmd '-Dtest=FactoryWarehouseArchive*Test,FactoryStockControllerTest,FactoryStockServiceTest,FactoryStockSecurityTest' test

Integration test: create a NEW disposable PostgreSQL 16 database, never the app DB.
Use your PostgreSQL bin directory if these commands are not on PATH.
createdb -U postgres warehouse_archive_test
$env:WAREHOUSE_ARCHIVE_TEST_URL='jdbc:postgresql://localhost:5432/warehouse_archive_test'
$env:WAREHOUSE_ARCHIVE_TEST_USER='postgres'
$env:WAREHOUSE_ARCHIVE_TEST_PASSWORD='<disposable database password>'
.\mvnw.cmd '-Dtest=FactoryWarehouseArchivePostgresTest' test

The integration test refuses database names other than warehouse_archive_test.
It migrates a UUID schema and drops only that schema after testing. Docker is not
required. Do not set application datasource variables to your live database for tests.

Example HTTP verification against a DISPOSABLE running application with real stock:
$headers=@{Authorization="Bearer $env:FACTORY_TEST_TOKEN"}
$key=@{stockKind='BULK';itemId=3;sourceVersion=4;warehouseId=1;locationId=2;batch='FG:A'}
$body=@{key=$key;name='Product name';reason='Seasonal stock'} | ConvertTo-Json -Depth 3
Invoke-RestMethod 'http://localhost:8080/api/factory/warehouse/archives' -Method Post -Headers $headers -ContentType 'application/json' -Body $body
Invoke-RestMethod 'http://localhost:8080/api/factory/warehouse/archives' -Headers $headers
Invoke-RestMethod 'http://localhost:8080/api/factory/warehouse/archives' -Method Delete -Headers $headers -ContentType 'application/json' -Body ($key | ConvertTo-Json)

Limitations
The opt-in PostgreSQL test requires the dedicated URL and credentials. Its snapshots
cover factory database tables, not filesystem photo bytes. Archive operations never
call photo storage. Concurrent writes are serialized by the same transaction-scoped
shop advisory lock used by Receiving; a unique index also guards duplicate markers.
A concurrent-client stress test is not included.

Verification in this checkout: compile passed; focused tests 16 passed, 1 PostgreSQL test skipped (dedicated test URL not configured). Full suite and concurrent PostgreSQL stress tests were not run. No live database access or mutation.
