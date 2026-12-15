# Rice unit implementation report

1. Starting branch/commit: main at 969b9eae0640c316f30425a446e8de0377f6a66a, with a clean working tree in spring_pos_api. No fetch, push, deployment or production database access. The attached .env was not read or used.
2. Latest migration found: V72__product_category_and_master.sql. V73 was available.
3. Created V73__support_pyi_fractional_inventory_quantity.sql. Prior migrations are untouched.
4. Every created file is listed below.
5. Every modified existing file is listed below. Existing tests were not relaxed; purchase fixture setup applies V73 and both purchase/catalog test classes gain rice cases.
6. Migration: 15 quantity columns widen by one precision and one scale digit, preserving integer capacity. products.product_quantity_amount: 12,2 to 13,3; five product ledger totals and three stock_movements quantities: 19,2 to 20,3; receipt qty: 12,2 to 13,3 and sale_quantity: 14,2 to 15,3; purchase_items purchase/stock quantities plus purchase_return_items/purchase_cost_initializations stock quantities: 12,2 to 13,3. Existing checks, IDs, indexes, money and master relationships remain. Added default-false product CUP activation, a pyi-unit CHECK, and three nullable receipt snapshots. No mini-shop transfer/correction tables exist separately; adjustments use stock_movements. Factory and restaurant quantity conventions remain unchanged.
7. Shared QuantityPolicy uses normalized unit classification, BigDecimal, three-decimal storage and UNNECESSARY normalization. Pyi permits three decimals, other units retain two, piece/kyattha sales retain integers. Quantity magnitude remains <=9999999999.99. Money keeps two decimals, average acquisition cost and conversion factors eight, effective retail prices twelve. The CSV audit classifies 344 matching main-source/migration lines, including additional .scale() searches. Historical definitions are corrected through V73 only.
8. Pyi base sales work without activation. CUP is an owner-controlled per-product opt-in, initially disabled, with exactly eight cans per pyi. Positive integer can count x 0.125 must equal qty exactly. No purchase-conversion reuse, density assumption, implicit activation or fractional can counts. Disabling does not change inventory or historical snapshots.
9. Checkout remains POST /api/pos/receipts with string productId, qty and optional saleUnit/saleQuantity. STOCK/KYATTHA remain and CUP is additive. POST still returns {id,receiptNo,status,grandTotal,createdAt}. GET /api/pos/receipts/{receiptNo} provides detail. qty is the stock snapshot; stockUnit, saleUnitLabel and conversionFactorSnapshot are added nullable fields. Persisted saleUnit remains lowercase. See the API document and TypeScript contract for all fields and complete examples.
10. Stock: integration tests verify 25.000 to 24.875 after one can, 24.000 after eight, then 24.125 after voiding one even with CUP disabled. Repeated void does not restore twice. Receipt reversal validates stored stock-unit precision, so legacy unsupported three-decimal reversals remain rejected. Existing ledger equations, atomic transactions, advisory/row locks, request-ID retries and combined-demand checks remain. Concurrent same-ID CUP requests produce one receipt/deduction. Existing broader overselling/concurrency tests pass.
11. Product Master: Category/Master modules and V72 remain intact. PostgreSQL coverage creates a pyi master/product with exact 25.125 opening stock and checks inherited unit, master ID and image behavior. Existing category, master image, locking, legacy creation and shop-isolation tests pass. Master definitions do not implicitly activate conversions.
12. Purchases: unchanged DTOs and UNIT_COST/TOTAL_PRICE modes. Tests confirm 10.125 pyi / 50625, exact receipt, average cost 5000.00000000, exact 0.125 returns and full fractional reversal of an unreturned purchase. TOTAL_PRICE is preserved instead of reconstructed from unit cost. Full reversal still requires a confirmed purchase without earlier returns; ordinary return requests complete partial returns. Existing supplier payments/refunds, versions, request IDs and valuation tests pass.
13. Security: configuration reuses CatalogAccess.owner(auth,true): owner authentication, POS plan, PRODUCTS permission, shop advisory lock and shop-scoped product write lock. Unit tests cover denied owners, another-shop lookup, feature invocation and unsupported configurations. Existing JWT/security routing, POS_REGISTER checks, stock locks and custom-price permissions remain. Fractional pyi never grants override permission.
14. Final successful .\mvnw.cmd clean test: **807 tests, 0 failures, 0 errors, 265 skipped (542 executed successfully)**, duration 1:03. STOCK_TEST_URL, PURCHASE_TEST_URL and CATALOG_TEST_URL pointed to isolated localhost:55473 databases. Suites needing other environment variables are skipped, not counted as passes.
15. Migration/database tests use disposable PostgreSQL 16.14. RiceQuantityMigrationTest passes using actual V72/V73 SQL and representative pre-V73 product, ledger, receipt, purchase, return and cost-audit rows in a rollback-isolated schema. It checks retained rows/values/money, exact new fractional storage, master links and all 15 precision/scale definitions. This is an isolated representative fixture, not a production-dump rehearsal. CatalogPostgresTest: 13 passes; PurchasePostgresTest: 27 passes; stock integration/migration suites also pass.
16. .\mvnw.cmd -DskipTests package: **BUILD SUCCESS**, duration 3.478 seconds. git diff --check passes; optional Git LF/CRLF notices do not indicate whitespace errors. Logs remain in target/verification and JUnit reports in target/surefire-reports.
17. Limitations: a separate COSTING_TEST_URL-enabled clean run had **805 tests, 0 assertion failures, 162 errors, 74 skipped**. Legacy factory fixtures fail in migration/bootstrap, including unchanged V56__refresh_request_idempotency.sql referencing absent login_sessions. These suites are not claimed as passing. The successful run leaves COSTING_TEST_URL unset; factory unit tests still run. No factory fixture or old migration was edited to hide errors. Only the explicit eight-can retail convention and integer cans are configurable. Frontend code was not modified/independently inspected, and handoff TypeScript was reviewed against Java DTOs without a frontend compilation.
18. Frontend: the API document maps every requested frontend path. Use BigInt quantity scale 1000 and money scale 100, supplied CUP metadata, existing kyattha conversion, exact qty forwarding, nullable historical receipt fallback and stable retry IDs. Do not round 0.125 to 0.13.
19. Local migration: back up a local database copy, stop its writers, confirm its explicit JDBC URL, then start the application with its existing Flyway configuration to apply V73 after V72. Never change applied migrations or reset stock. Do not run tests against production. Guarded databases used here are stock_test, purchase_test, catalog_test and, for the separate failing factory comparison, costing_test. The disposable container pos-rice-test-20261215 is stopped after verification and retained for inspection.
20. Suggested commit: feat(pos): support exact fractional pyi inventory and opt-in cup sales

## Created files

- docs/pos-rice-unit-api.md
- docs/pos-rice-unit-contract.ts
- docs/pos-rice-unit-precision-audit.csv
- docs/pos-rice-unit-verification.md
- src/main/java/com/binhlaig/pos/modules/product/PyiConversionController.java
- src/main/java/com/binhlaig/pos/modules/product/PyiSaleConversion.java
- src/main/java/com/binhlaig/pos/modules/product/QuantityPolicy.java
- src/main/resources/db/migration/V73__support_pyi_fractional_inventory_quantity.sql
- src/test/java/com/binhlaig/pos/modules/product/PyiConversionTest.java
- src/test/java/com/binhlaig/pos/modules/product/RiceQuantityMigrationTest.java
- src/test/java/com/binhlaig/pos/modules/product/RiceStockTest.java
- src/test/java/com/binhlaig/pos/receipt/service/RiceReceiptTest.java

## Modified existing files

- src/main/java/com/binhlaig/pos/modules/product/Product.java
- src/main/java/com/binhlaig/pos/modules/product/ProductService.java
- src/main/java/com/binhlaig/pos/modules/product/StockMovement.java
- src/main/java/com/binhlaig/pos/modules/product/StockService.java
- src/main/java/com/binhlaig/pos/modules/product/dto/ProductResponse.java
- src/main/java/com/binhlaig/pos/modules/purchase/PurchaseCalculation.java
- src/main/java/com/binhlaig/pos/modules/purchase/PurchaseService.java
- src/main/java/com/binhlaig/pos/receipt/dto/ReceiptItemResponse.java
- src/main/java/com/binhlaig/pos/receipt/entity/PosReceiptItem.java
- src/main/java/com/binhlaig/pos/receipt/service/PosReceiptService.java
- src/main/java/com/binhlaig/pos/receipt/service/ReceiptQuantity.java
- src/test/java/com/binhlaig/pos/modules/productmaster/CatalogPostgresTest.java
- src/test/java/com/binhlaig/pos/modules/purchase/PurchasePostgresTest.java

## Local evidence

- target/verification/rice-test.log: final successful clean test output.
- target/verification/rice-package.log: successful package output.
- target/verification/rice-factory-test.log: separate factory-enabled fixture errors.
- target/surefire-reports: final per-suite reports.

Logs, build artifacts and disposable database contents are local verification artifacts. Source changes remain uncommitted for review.
