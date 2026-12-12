# Purchase implementation report

## Result

Implemented the core shop purchase module, supplier management, stock receipt, weighted average cost, payments, history, reports and POS cost snapshots. Added payment-history and outstanding-balance reporting from Phase 2. Returns, supplier credits/refunds, confirmed reversals and budgets remain unavailable for the accounting reasons below. No unfinished return endpoints are exposed.

Full endpoint, request/response, error, lifecycle, conversion, idempotency, configuration and manual testing examples: [purchase-api.md](purchase-api.md). Frontend types: [purchase-contract.ts](purchase-contract.ts). Exact additive DDL: [V70__shop_purchases.sql](../src/main/resources/db/migration/V70__shop_purchases.sql).

## Repository inspection findings

1. Maven, Spring Boot 3.5.10, Java target 21; the available runtime is Temurin Java 21.0.11. Flyway/PostgreSQL dependencies already exist. No applicable AGENTS.md was found in this backend or its project ancestors examined. Initial git status was clean.
2. Root Java package is `com.binhlaig.pos`. Products are in `modules.product`, POS in `receipt`, authenticated identity in `auth`, staff in `staff`, and shops in `admin`. Factory ledger services already combine JdbcTemplate with the existing JPA transaction manager; new purchase/supplier persistence follows that convention.
3. Reviewed versioned schema and source rather than querying the configured application database. Relevant existing tables are `products`, `stock_movements`, `stock_requests`, `pos_receipts`, `pos_receipt_items`, `shops`, `users`, `staff`, persistent session tables, restaurant order/payment tables, factory warehouse balances/movements, factory receiving/idempotency tables and factory finance ledgers. There was no existing shop purchase/supplier module. No generic Inventory entity/service/controller exists for supermarket stock; ProductController/ProductService/StockService provide that functionality.
4. Current product stock is `products.product_quantity_amount`. StockService maintains `opening_balance`, `total_stock`, `sold_quantity`, `stock_correction` and stock movement history. The invariant is `remaining = total_stock - sold_quantity + stock_correction`. Product quantities have two decimal places. Factory inventory has a separate existing warehouse path, which the purchase module refuses to bypass.
5. Selling price is `product_price`; the mapped Product had no inventory valuation field. A legacy SQL `cost` column exists in an early migration, but current product/stock services do not define a reliable valuation contract for it. The implementation does not backfill from it or infer purchase cost from selling price.
6. POS checkout already obtains a PostgreSQL shop advisory transaction lock, uses StockRequestService, locks product IDs in sorted order and deducts through StockService. The shared stock request table has shop/request uniqueness, payload fingerprints and cached successful responses. These components are reused.
7. JWT authentication creates AccountPrincipal with account type, account ID, shop ID and session ID. AccountContextService resolves the persisted user/shop relationship. The actual owner role is ADMIN; user CASHIER and all staff account types are denied owner operations. Staff display labels do not grant owner powers. Controllers also enforce ROLE_ADMIN through existing method security.
8. Receipt records already preserve sale prices, item and receipt discounts, custom pricing audit, cashier attribution, immutable historical totals, line quantities and UTC/legacy timestamps. New nullable cost snapshots are additive; old cost/profit values remain unknown.
9. ShopTime reads the shop timezone (Asia/Yangon or Asia/Tokyo). RegionCurrency derives MMK/JPY and display precision. New business dates use ShopTime and audit timestamps use UTC timestamptz.
10. GlobalExceptionHandler provides direct JSON error envelopes. Success APIs use direct DTOs/lists or Spring Page; no new success envelope was introduced. No Swagger/OpenAPI dependency was present to extend.
11. Docker uses PostgreSQL 16 and existing datasource variables. Existing Flyway ownership and `ddl-auto=none` deployment settings were retained. `.env` was not changed or printed. No production migration or application database test was executed.

## Existing components reused

| Component | Use |
| --- | --- |
| AccountContextService / AccountPrincipal | Shop, owner permission and creator identity |
| JWT filter / SecurityConfig / method security | Existing authenticated API security |
| ProductRepository.findByIdAndShopIdForUpdate | Locked existing stock rows |
| StockRequestService | Cross-instance shop locks, sorted product locks, durable request replay |
| stock_requests | Shop/operation UUID keys, canonical payload hash and original response |
| StockService / stock_movements | Stock invariants and acquisition movement history |
| FactoryStockService.mapped | Prevent bypass of factory warehouse inventory |
| ShopTime / RegionCurrency | Business dates, timezone and MMK/JPY currency |
| Existing JPA transaction manager / datasource | Atomic JDBC documents/payments with JPA stock updates |
| GlobalExceptionHandler / Spring Page | Consistent error and pagination conventions |
| POS receipt transaction/pricing | Frozen cost and gross profit after actual discounts |

## New Java files

Under `src/main/java/com/binhlaig/pos/modules/purchase/`:

- PurchaseCalculation.java — numeric/unit validation, allocations, weighted average cost.
- PurchaseController.java — purchase, payment, report, initialization/conversion and request-status APIs.
- PurchaseDtos.java — validated records and lifecycle/payment/calculation enums.
- PurchaseException.java — stable business error codes.
- PurchaseReportService.java — database aggregates and zero-filled seven-day chart.
- PurchaseService.java — transactional draft, confirm, payment, cancellation and valuation workflows.
- PurchaseStore.java — JDBC ledger reads and camelCase JSON details.

Under `src/main/java/com/binhlaig/pos/modules/supplier/`:

- SupplierController.java — secured CRUD/deactivation endpoints.
- SupplierService.java — shop-scoped supplier persistence, validation and pagination.

No duplicate inventory entity or stock tables were created. Purchase/supplier relational rows are managed through the JDBC ledger pattern rather than a second JPA inventory model.

## Existing Java files modified

| File | Change |
| --- | --- |
| common/GlobalExceptionHandler.java | Purchase error codes, malformed request JSON and sanitized unexpected purchase failures |
| config/SecurityConfig.java | JSON 401 for purchase/supplier routes |
| modules/product/Product.java | Nullable averageInventoryCost |
| modules/product/ProductService.java | Unit changes invalidate unsupported old valuation |
| modules/product/StockMovement.java | Purchase/shop/cost/actor/request audit metadata |
| modules/product/StockRequestService.java | Canonical purchase fingerprints and decimal-safe original/replayed responses; legacy POS behavior retained |
| modules/product/StockService.java | Internal purchase receipt preserving existing stock invariants; unknown-cost invalidation on unpriced inflows/void |
| receipt/entity/PosReceiptItem.java | Nullable cost-at-sale, COGS and gross profit |
| receipt/dto/ReceiptItemResponse.java | Additive cost/profit fields |
| receipt/service/PosReceiptService.java | Locked cost capture and post-discount net revenue allocation |

No pom, credentials, production datasource, deployment schema recreation, public POS pricing contract or receipt totals were changed.

## Migration and schema changes

One migration: `src/main/resources/db/migration/V70__shop_purchases.sql`.

| Table | Change |
| --- | --- |
| suppliers | Shop-scoped code/name/contact/status/audit; unique shop/code and shop/id |
| purchases | Supplier snapshot, number/invoice/date/currency, server totals, payment totals/status, lifecycle and actor/version audit |
| purchase_items | Product/unit/price snapshots, explicit calculation mode, quantity conversion and landed allocations |
| purchase_payments | Immutable positive payment entries, method/date/reference/actor/request/operation |
| purchase_number_sequences | Transactional shop/date document sequence |
| purchase_unit_conversions | Product-specific purchase-to-stock conversion, bound to stock unit |
| purchase_cost_initializations | Audited reviewed opening valuations |
| products | Nullable NUMERIC(24,8) average inventory cost and unique shop/id key |
| pos_receipt_items | Nullable unit cost NUMERIC(24,8), COGS/profit NUMERIC(38,8) |
| stock_movements | Purchase/shop/unit-cost/creator/request metadata and PURCHASE_IN support |

Added relational foreign keys, including composite shop/resource keys, positive/nonnegative checks, amount identities, payment-status consistency, conversion identity checks, movement direction/audit checks and shop/date/supplier/status indexes. Existing financial/history rows are untouched. Historical costs remain NULL. No cascade deletion of purchases, payments, suppliers or stock movements is introduced.

## Inventory, costing, POS and financial correctness

Draft creation/editing only writes document rows. Confirmation uses one transaction for durable idempotency, purchase locking, sorted product locking, validation, exact aggregate received value per product, stock receipt, average cost, movement audit, initial payment and document confirmation. StockService.receivePurchase updates the existing total/remaining fields. A purchase/product reference is unique in existing movements. Duplicate requests return their original response before revalidating mutable state.

Average costing uses exact aggregated landed value divided by combined stock at eight decimal places. Nonzero unknown stock cannot be valued as zero; an owner must initialize a reviewed cost against the exact current stock. Zero existing stock starts from received value. Existing stock-in and sale-void paths still function; unsupported incoming valuation becomes explicitly unknown. Existing selling prices never change.

POS captures cost under the same product lock used to sell. COGS uses sold stock units, including fractional weight. Gross profit uses actual final line revenue after item/custom prices and receipt-level discounts, excluding tax. Cumulative rounding ensures allocated net revenue matches the receipt discount total. Historical unknown costs stay NULL; future acquisitions do not recalculate past receipts. Gross profit excludes operating expenses and is not net profit.

Payments are independent from inventory. Confirmed purchases lock and sum actual payment records before accepting a payment; overpayments and duplicates are rejected/replayed safely. All financial audit rows remain accessible. Outstanding reports separate document value from actual dated payments. Factory finance services were inspected but are not reused for supermarket cash out because they are explicitly restricted to factory accounting sources.

## Authorization and idempotency

All new APIs require authenticated ROLE_ADMIN at controller level and a persisted owner user through AccountContextService at service level. Purchase product/receipt operations additionally restrict business type to mini shop/supermarket. Client shop/creator fields are never accepted as authority. Resource queries and new foreign keys enforce shop identity. Anonymous access receives JSON 401, other staff/roles 403, and cross-shop document/supplier lookups 404.

Purchase financial requests require lowercase canonical UUIDs. Existing stock_requests uses operation-qualified keys (`PUR_<OPERATION>_<UUID>`) and canonical SHA-256 fingerprints. Both request body and mutation target participate. Same payload returns the frozen original response; changed payload returns 409. Initial and additional payments have operation-scoped unique request IDs. Request-status lookup supports recovery after network timeouts. Locks and idempotency are PostgreSQL-backed and work across application instances/restarts.

## API and frontend deliverables

The complete endpoint table, all request/response contracts, required roles, error codes, pagination/filtering, examples for manual testing, lifecycle and operational requirements are in [purchase-api.md](purchase-api.md). TypeScript interfaces and discriminated item calculation modes are in [purchase-contract.ts](purchase-contract.ts). These cover supplier creation, draft creation, confirmation, stock conversions, opening cost, payments, cancellation, reports and request-status recovery.

Frontend implementation must add explicit calculationMode and version-aware edit/confirm/cancel. Keep the same UUID/body after a timeout; do not create a second financial operation. Use server totals and decimal-safe handling. Show unknown costs as unknown. Do not enable returns, confirmed reversals or budgets. The frontend repository was not modified.

## Tests added

| Test class | Cases |
| --- | --- |
| PurchaseCalculationTest | 11: average/zero/unknown stock, Myanmar/product-specific units, rounding conservation/zero-value fallback, invalid values |
| PurchaseMigrationTest | 1: real V26→V69→V70 stock schema chain, unchanged legacy totals/unknown costs, unique constraints, cross-shop FK and movement checks |
| PurchaseOwnerContextTest | 1: persisted ADMIN versus CASHIER/staff/cross-shop identity resolution |
| PurchasePostgresTest | 12: supplier lifecycle/isolation, drafts/edit/cancel, confirm/payment/replay, repeated lines/conversions, rollback/initialization, cross-shop/security, concurrent confirmation/overpayment, concurrent checkout, report filtering, total-price/landed allocations, invalid requests, frozen/unknown receipt costs |
| PurchaseSecurityTest | 10: JSON anonymous 401, forbidden roles through real method security, validation, malformed parameters, business codes and sanitized DB failures |

All 35 new tests executed. Integration tests used a disposable PostgreSQL 16.14 Docker container with separate purchase_test and stock_test databases. The purchase suite executes real stock locks, transactions and V70; the migration fixture runs V26/V69/V70 on a synthetic legacy schema. Existing stock/POS integration cases also ran.

## Build and verification results

- `mvnw.cmd clean test`: PASS, 724 discovered, 0 failures, 0 errors, 303 environment-gated skips. This run preceded the final extra migration test/constraint refinements.
- Final `mvnw.cmd clean package`: PASS, **725 discovered, 460 executed, 265 environment-gated skips**, 0 failures, 0 errors. Both PURCHASE_TEST_URL and STOCK_TEST_URL pointed exclusively to the disposable local container.
- Existing StockIntegrationTest: **30 passed**, including existing POS/stock operations. Existing stock migration and receipt-void migration PostgreSQL tests also executed. Ordinary product, staff/authentication, receipt/custom-price, unit, permission and other regression tests passed.
- `git diff --check`: PASS (only normal Windows line-ending notices).
- Executable artifact: `target/pos-0.0.1-SNAPSHOT.jar`.

The 265 skipped cases belong to other explicitly gated integration environments, including the whole-application startup test and other module-specific database suites. They were not bypassed after failures. No unrelated test failures remain in the executed suite. This is not a full production-schema startup rehearsal; deployment still requires the usual staging migration review.

## Limitations and deployment requirements

Returns and confirmed reversals require a supermarket supplier-credit/refund ledger, valuation variance policy and period reconciliation. They remain disabled rather than subtracting historical cost from current weighted-average value unsafely. Purchase budgets also remain absent; the current finance module is factory-only. Outstanding balances and payment history are complete within the implemented confirmed-purchase lifecycle.

Historical inventory/receipt costs cannot be recovered automatically. Opening costs must be reviewed. Unpriced incoming stock or receipt voids deliberately invalidate valuation. Existing two-decimal stock precision is retained, so conversions producing finer quantities are rejected. MMK/JPY display precision remains independent from the existing two-decimal financial ledger. Optional item/purchase cost snapshots are JSON numbers; clients retaining precision should use decimal/lossless parsing.

No production database was inspected or modified. No production migrations were run. Review backups and production schema/table sizes, approve V70, stop writers for the deployment window and run Flyway through the established release workflow. Startup runs configured Flyway migrations, so do not start this build against production before approval. Keep ddl-auto=none and do not use test configuration outside disposable databases. Initialize unknown opening costs from reviewed records before goods receipt, then deploy/enable the frontend against the documented contracts. No new production environment variable is required.

All changes remain in the working tree for review; no commit, push or deployment was performed.
