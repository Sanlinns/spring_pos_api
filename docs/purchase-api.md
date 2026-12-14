# Shop purchase API

## Scope and authentication

Phase 1 is implemented for SUPERMARKET / MINI_SHOP shops. Use the existing session-backed JWT in `Authorization: Bearer <token>`. The actual owner role is `ADMIN`; there is no `OWNER` or `MANAGER` enum in this repository. Controllers require `ROLE_ADMIN`, and services independently call `AccountContextService.requireOwner`. A staff account labelled ADMIN does not gain owner access. Shop and creator IDs always come from the authenticated account. Cross-shop resources return 404 without exposing their existence.

Purchase returns, full reversal documents and supplier refund receipts are supported after V71. A confirmed cancellation still returns 409 `PURCHASE_REVERSAL_NOT_ALLOWED`; use the explicit return/reverse endpoints instead. Purchase credits/refunds have their own shop ledger and never call the FACTORY-only finance service. Supplier payment and refund transactions are not a general cashbook or bank-balance calculation. Purchase budgets and bulk-to-pack repacking execution are not implemented.

## Endpoints

| Method | Endpoint | Result |
| --- | --- | --- |
| GET | `/api/suppliers` | Spring Page of suppliers |
| GET | `/api/suppliers/{id}` | Supplier |
| POST | `/api/suppliers` | 201 Supplier |
| PUT | `/api/suppliers/{id}` | Supplier replacement |
| DELETE | `/api/suppliers/{id}` | 204; deactivates, never deletes history |
| GET | `/api/purchases` | Spring Page of purchase headers |
| POST | `/api/purchases` | 201 draft details |
| GET | `/api/purchases/{id}` | Header, items, payments |
| PUT | `/api/purchases/{id}` | Updated draft details |
| POST | `/api/purchases/{id}/confirm` | Confirmed details |
| POST | `/api/purchases/{id}/cancel` | Cancelled draft details |
| POST | `/api/purchases/{id}/returns` | 201 updated details with immutable return document |
| POST | `/api/purchases/{id}/reverse` | Updated details with full reversal document |
| POST | `/api/purchases/{id}/refunds` | 201 updated details with supplier refund receipt |
| GET | `/api/purchases/{id}/payments` | Payment array |
| POST | `/api/purchases/{id}/payments` | 201 updated purchase details |
| GET | `/api/purchases/summary` | Dashboard |
| GET | `/api/purchases/reports/daily` | Daily document totals |
| GET | `/api/purchases/reports/monthly` | Monthly document totals |
| GET | `/api/purchases/reports/outstanding` | Supplier balances by currency |
| PUT | `/api/purchases/products/{productId}/opening-cost` | Reviewed initialization of unknown average cost |
| PUT | `/api/purchases/products/{productId}/conversions` | Product-specific unit conversion |
| GET | `/api/purchases/requests/{operation}/{requestId}` | Original committed mutation response |

JSON responses follow existing direct-object conventions, without a new success envelope. Errors use the existing global JSON envelope: `timestamp,status,code,error,message,path`. Lists return `content,totalElements,totalPages,number,size,...` for the Spring Page format; other arrays are not paginated unless stated.

Supplier list: `page=0`, `size=20` (maximum 100), optional `search`, `status=ACTIVE|INACTIVE`. Searches name and supplier code. Purchase list: same pagination, optional `search` (purchase number, invoice, supplier snapshot), `supplierId`, `status`, `paymentStatus`, `fromDate`, `toDate` (inclusive ISO dates). Dates cannot be reversed. Reports accept `fromDate` and `toDate`, defaulting to the current shop month through today; maximum span is 3660 days.

## Supplier contract

POST requires `supplierCode` and `name`; omitted or null `status` defaults to `ACTIVE` on the server. Explicit `ACTIVE` or `INACTIVE` is accepted. PUT still requires `supplierCode`, `name`, `status`; omission does not reactivate an existing supplier. Optional nullable fields: `contactName`, `phone`, `email`, `address`, `note`. Codes are trimmed and uppercased; uniqueness is shop-scoped. Names are trimmed and required. Maximum lengths: code 64, name/contact/email 255, phone 64, address 1000, note 2000. A supplied email must be valid. An inactive supplier retains all historical purchases. A new or edited draft requires an active supplier. Local-market purchases omit `supplierId` and may provide `supplierNameSnapshot`.

```json
{"supplierCode":"SUP-001","name":"Wholesale Market","contactName":"Supplier contact","phone":"09123456789","status":"ACTIVE"}
```

Supplier response adds `id,shopId,createdAt,updatedAt`, with optional fields represented as null. DELETE sets `status=INACTIVE`; there is no permanent deletion or `deletedAt`.

### Supplier creation validation fix (2026-12-14)

The frontend body `{"name":"Supplier Name","supplierCode":"qqqw1112","phone":null,"address":null}` previously failed before the service executed: POST used `SupplierService.Save`, whose `@NotNull Status status` rejected the omitted status. The old global validation handler returned only the first constraint message (`must not be null`) and discarded its field name. Phone and address were not the cause.

POST now uses this actual request DTO in `SupplierService`; PUT continues to use the existing `Save` DTO with mandatory status:

```java
public record Create(
    @NotBlank @Size(max=64) String supplierCode,
    @NotBlank @Size(max=255) String name,
    @Size(max=255) String contactName,
    @Size(max=64) String phone,
    @Email @Size(max=255) String email,
    @Size(max=1000) String address,
    @Size(max=2000) String note,
    @NotNull Status status
) {
    public Create { status=status==null ? Status.ACTIVE : status; }
}
```

The record constructor applies the creation-only default before Bean Validation. Necessary validation remains intact, and malformed enum values are still rejected. The only required client properties for POST are a nonblank `supplierCode` (maximum 64) and `name` (maximum 255). All contact fields are optional and nullable. `SupplierCreateInput` in `purchase-contract.ts` reflects this distinction from updates. There is no client `shopId` property; service insertion always uses `accounts.requireOwner(auth).getShopId()`. The repository has no Supplier JPA entity or SupplierRepository: `SupplierService` persists the supplier ledger through JDBC and uses `PurchaseStore` for response mapping.

Read-only inspection of the configured PostgreSQL table verified: supplier code/name/status/shop ID are NOT NULL; contact name/phone/email/address/note are nullable; name has a nonblank CHECK; status is constrained to ACTIVE/INACTIVE and has no database default; `(shop_id,supplier_code)` is UNIQUE. The service trims and uppercases codes, retains its shop mutation lock and duplicate check, and explicitly writes the default status, so no schema migration is needed. Existing owner/ADMIN authorization remains unchanged: this repository's owner role is `ADMIN` (`Role` contains ADMIN and CASHIER, not OWNER), with additional `requireOwner` account/shop validation. A staff ADMIN label does not become an owner. No existing application rows were written or reset.

Successful HTTP response shape is 201 with this direct object. This is an actual service response captured by the new integration test in the disposable database, **not** a new supplier created in the configured application database:

```json
{
  "id": 2,
  "shopId": 10,
  "supplierCode": "QQQW1112",
  "name": "Supplier Name",
  "contactName": null,
  "phone": null,
  "email": null,
  "address": null,
  "note": null,
  "status": "ACTIVE",
  "createdAt": "2026-12-14T09:37:52.451223Z",
  "updatedAt": "2026-12-14T09:37:52.451223Z"
}
```

Validation failures keep `timestamp,status,code,error,message,path` and now add `fieldErrors: [{"field":"status","message":"must not be null"}]` (for example, a PUT omitting status). All field violations are included; submitted values are not exposed. The existing top-level message is retained for compatibility. An invalid status enum uses the existing `INVALID_REQUEST` response rather than silently defaulting it.

Supplier fix validation: `mvnw.cmd -q test` passed against a separate disposable PostgreSQL 16 `purchase_test` database: 737 tests, 434 passed, 303 skipped, zero failures/errors. All 47 purchase/supplier tests ran (17 PostgreSQL tests and 17 controller/security tests, plus calculation/migration/owner-context tests). Added checks cover the supplied frontend payload, required-only input, omitted/null/default and explicit status, all optional contact fields, invalid email/status, field-level validation errors, required update status, creation authorization, normalized code uniqueness within a shop, reuse across shops, isolation, and supplier listing after creation. Other opt-in database suites remained skipped. `git diff --check` passed.

## Mini Shop bulk inventory audit and V71 integration

### Verified existing features and remaining scope

| Requirement | Verified behavior |
| --- | --- |
| Supplier creation | POST defaults status to ACTIVE; only name/code are client-required. The previous `must not be null` was `Save.status`, not phone/address. Field errors identify validation failures. |
| Zero opening stock | `POST /api/products` accepts multipart data and omitted or zero `product_quantity_amount`. ProductService defaults it to zero; StockService initializes zero opening/remaining stock and records the opening movement. |
| Price modes | UNIT/UNIT_COST accepts `unitCost`; TOTAL/TOTAL_PRICE accepts `totalPrice`. TOTAL preserves the exact entered two-decimal line value, not a recomputed rounded unit-cost multiplication. Responses retain canonical mode names. |
| Myanmar quantities | 100 whole kyattha = 1 viss. A stock unit of viss supports increments of 0.01 viss (one kyattha), including 10 kyattha = 0.10 viss. Fractional kyattha that would require more than two stock decimals are rejected, never rounded silently. |
| Landed cost | Original line value minus allocated discount plus allocated transport/other acquisition costs; cumulative rounded allocations conserve each exact adjustment. |
| Weighted average | Locked product stock at its known old average plus exact incoming landed value, divided by resulting quantity, eight-decimal HALF_UP cost. Unknown nonzero opening valuation blocks receipt until reviewed. |
| Stock receipt | DRAFT has no stock effect. CONFIRM atomically writes PURCHASE_IN, quantity, average cost, status, optional payment and request result. Shop advisory/request locks and ordered product locks serialize retries/concurrent POS mutations. |
| Selling price | Purchase creation, confirmation, returns and refunds never update product selling price. Existing authorized product update APIs remain responsible for explicit price changes. |
| Payments/history | UNPAID/PARTIAL/PAID, partial settlements, immutable payment history, supplier balances and currency separation. |
| Returns/reversals | Previously disabled. V71 adds limited, versioned, idempotent stock returns/full reversal documents, agreed supplier credits, refund-due tracking and immutable supplier refund receipts. |
| POS historical COGS | Receipt items freeze unitCostAtSale/COGS/gross profit. Later purchases/returns never rewrite them. Unknown historical cost remains null. |
| Dashboard | Scalar cards and `date`/`total` chart alias are present; all received lifecycle states remain in gross purchase reports after returns. Seven consecutive local dates per currency. |
| Future repacking | Existing canonical stock units, separate product IDs, average costs and immutable stock movements are suitable foundations. Cross-product repacking execution, packaging-material consumption, yield/waste and its own transformation ledger remain future work. |

### Product creation and the red-onion example

Product creation is **multipart/form-data**, not a JSON purchase DTO. Required parts are `sku`, `product_name`, `product_price`; relevant optional parts are `product_quantity_amount`, `unit`, `product_type`/`productType`, `barcode`, `category`, `product_discount`, `note`, `image`. Omit image rather than send a fake file. Existing creator/shop compatibility parameters are ignored in favor of authenticated context. PRODUCTS feature/access and plan checks still apply. Product creation currently returns HTTP 200, unlike supplier/purchase creation's 201.

```text
POST /api/products
Authorization: Bearer <existing-owner-access-token>
Content-Type: multipart/form-data; boundary=<browser-generated>

sku=ONION-RED
product_name=Red onions
product_price=19500
product_quantity_amount=0
unit=viss
product_type=OTHER
```

Do not manually set the multipart boundary in Next.js; use FormData. Create the product once and use its returned ID. The unchanged product response is:

```ts
interface ProductResponse {
  id: number; sku: string; product_name: string; product_price: Decimal;
  product_quantity_amount: Decimal; availableForSale: boolean;
  barcode: string | null; category: string | null; unit: string | null;
  product_type: 'DRINK' | 'FOOD' | 'SNACK' | 'OTHER';
  product_discount: Decimal; note: string | null; image_path: string | null;
  totalStock: Decimal; soldQuantity: Decimal; remainingStock: Decimal; stockCorrection: Decimal;
  openingBalance: Decimal; historicalSoldQuantity: Decimal;
  stockTrackingStartedAt: Instant; stockTrackingBasis: string;
}
```

Purchase example (product/supplier IDs are illustrative, not seeded records):

```json
{
  "requestId":"550e8400-e29b-41d4-a716-446655440020",
  "supplierId":1,
  "discountAmount":0,
  "transportCost":0,
  "otherCost":0,
  "items":[{"productId":23,"quantity":10,"purchaseUnit":"viss","calculationMode":"UNIT","unitCost":16500}],
  "expectedGrandTotal":165000
}
```

Alternatively use `calculationMode:"TOTAL",totalPrice:165000` and omit unitCost. Confirm with a fresh requestId, returned version and expectedGrandTotal 165000. Omit initialPayment for UNPAID; initialPayment 100000 gives PARTIAL/outstanding 65000; 165000 gives PAID. Starting from zero stock with no acquisition adjustments, confirmation yields 10 viss at average 16500 MMK/viss, while selling price remains 19500. A loose 10-kyattha sale is 0.10 viss, revenue 1950 at that price and COGS 1650. The planned packaged product priced at 2000 is a separate SKU and price, not a purchase unit conversion or automatic change to the bulk price.

### Return, reversal and supplier refund requests

`POST /api/purchases/{id}/returns` takes `ReturnGoods`:

```json
{
  "requestId":"550e8400-e29b-41d4-a716-446655440021",
  "version":1,
  "reason":"Damaged goods accepted by supplier",
  "supplierCreditAmount":16500,
  "items":[{"purchaseItemId":91,"stockQuantity":1}]
}
```

Quantities are in the receipt line's **stock unit**, not its purchase unit: for a viss product, use 0.10 for ten kyattha. `returnDate` is optional, defaults to local today, and must lie between the purchase date and today. Required reason is nonblank, maximum 500; 1–200 distinct original purchase line IDs are required. `version` must match the latest header. Quantities must be positive, valid for the stock unit, no greater than unreturned original quantities, and available in current stock. Deleted/changed-unit/factory products, unknown inventory valuation and inconsistent stock accounting are rejected.

`supplierCreditAmount` is the **explicit agreed credit**, between zero and the cumulative original landed value attributable to these returned quantities. The backend does not assume transport or other acquisition costs are refunded by the supplier. Cumulative two-decimal allocation conserves line totals: returning three equal units from a 10000 line allocates 3333.33, 3333.34, 3333.33 according to cumulative HALF_UP rounding. The actual residual ordering follows the cumulative formula; use returned document values rather than predicting it in the browser.

The return transaction locks shop/request/purchase/products, creates an immutable return header and lines, decreases available/total received stock, writes negative PURCHASE_RETURN movements with FK links to the return, updates credit/outstanding/version/status and stores the idempotent response. Outgoing inventory uses the **current moving average**, which remains unchanged; it does not restore an earlier average or recalculate historical sales. `inventoryValue` is rounded to eight decimals and `costVariance = inventoryValue - supplierCreditAmount` records the valuation/credit difference. Positive variance is a loss relative to credit, negative a gain. These values are not silently posted into the unrelated factory finance module or a nonexistent general ledger.

`POST /api/purchases/{id}/reverse` creates a full commercial reversal, not a database undo:

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440022","version":1,"reason":"Wrong delivery","expectedCreditAmount":165000}
```

It requires CONFIRMED with no prior returns, sufficient available stock for every original line, and expectedCreditAmount equal to original grandTotal. Optional returnDate has the same rules. It creates a REVERSAL return, credits the full original value and marks RETURNED; original confirmation/items/payments/sales remain. If costs are not fully recoverable, use a full-quantity normal return with the smaller explicitly agreed supplier credit. A return may leave debt for nonrefundable costs even when all goods have been returned.

`POST /api/purchases/{id}/refunds` records cash **received from the supplier**, not another outgoing payment:

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440023","paymentMethod":"CASH","amount":165000,"reason":"Supplier refunded reversed invoice"}
```

Required fields: canonical requestId, CASH/MOBILE_PAY/BANK_TRANSFER paymentMethod, positive two-decimal amount and nonblank reason (maximum 500). Optional refundDate defaults to today and cannot predate the latest return or supplier payment or be future; paymentReference maximum 160. Amount cannot exceed refundDueAmount. Partial refunds are allowed. Identical retries do not duplicate cash receipts. Return credit does not mean cash was received: record a refund only after actual supplier repayment. No automatic cross-invoice credit offset or refund payout is implemented.

All three endpoints return the complete updated `PurchaseDetails`; returns/refunds use HTTP 201 and reverse uses 200. GET `/api/purchases/{id}` includes the same immutable `returns[]` (with `items[]`) and `refunds[]`. GET `/api/purchases/{id}/payments` remains the original outgoing payment history, not a mixture of positive/negative entries. These routes use the existing ADMIN owner controller and service guards, authenticated shop, canonical request IDs and shared transaction machinery.

### Additional V71 response DTO fields

Every purchase header adds `returnedAmount` (cumulative agreed supplier credit), `refundedAmount` (cash actually received) and generated `refundDueAmount`. Original grandTotal and gross paidAmount keep their original meanings:

```text
netPurchaseValue = grandTotal - returnedAmount
netPaidAmount = paidAmount - refundedAmount
outstandingAmount = max(netPurchaseValue - netPaidAmount, 0)
refundDueAmount = max(netPaidAmount - netPurchaseValue, 0)
```

Payment status is PAID if no debt remains, UNPAID if net paid is zero and debt remains, otherwise PARTIAL. A fully returned/credited unpaid invoice is PAID with zero net payable; it does not imply a cash payment. Additional payments are limited by net outstanding, including nonrefundable costs on returned purchases. Supplier reports include entries with debt **or** refund due and add returnedAmount/refundedAmount/refundDueAmount. Balances are grouped by supplier identity/currency, with debt and refund obligations shown separately rather than silently offset.

Complete return/refund/detail request and response types are exported in [purchase-contract.ts](purchase-contract.ts): ReturnInput, ReverseInput, RefundInput, PurchaseReturnItem, PurchaseReturn, PurchaseRefund and PurchaseDetails. PurchaseReturn contains id/shopId/purchaseId/kind/returnDate/reason/supplierCreditAmount/purchaseValue/inventoryValue/costVariance/requestId/createdBy/createdAt/items. Each return line contains id/shopId/purchaseId/returnId/purchaseItemId/productId/stockUnit/stockQuantity/purchaseValue/inventoryUnitCost/inventoryValue. Refund contains id/shopId/purchaseId/amount/refundDate/paymentMethod/paymentReference/reason/requestId/createdBy/createdAt. Optional reference is returned as null.

Gross today/month/weekly/daily/monthly document totals include CONFIRMED, PARTIALLY_RETURNED and RETURNED; drafts/cancelled are excluded. Returns are separate by return date, refunds by refund date. This prevents a later return from erasing a historical receipt or payment from its original reporting date. `paidAmount`/cashPaid remain gross outgoing payments; supplierRefunds is separate incoming cash. Summary scalars are in summary.currency and never mix MMK/JPY. Outstanding figures reflect current net obligations rather than as-of historical balances.

### Future bulk-to-packed-product model

Keep bulk onions as product A with canonical stock unit viss; create a separate packed-onion product B with stock unit pack and zero opening stock. One 10-kyattha pack consumes exactly 0.10 viss. Ten viss can yield 100 such packs with no loss; at average 16500, transferred onion cost is 1650 per pack before packaging costs. Selling B at 2000 is independent from A's 19500/viss selling price.

A future repacking transaction must use the same authenticated shop/advisory lock, deterministic product locks and idempotency; freeze input/output units, exact consumed/output quantities, cost snapshots, packaging costs and explicit loss/yield in an immutable transformation document. Decrease A's available stock at its current weighted cost, capitalize that value plus directly attributable packing costs into B using its weighted average, and write linked REPACK_OUT/REPACK_IN movements atomically. Reject unknown cost, insufficient input, fractional whole packs, cross-shop products and arbitrary value creation. Preserve source product identity on the transformation; a per-product carton conversion must never consume another SKU. Existing V71 return links demonstrate the audit linkage pattern; new repacking operation constraints/tables belong in a later additive migration, not an unused placeholder table now. Repacking execution, packaging BOM/waste accounting and general-ledger posting remain explicitly outside the current API.

### Current audit evidence and test results

A fresh read-only inspection of the configured `.env` database during this bulk-inventory audit found **no purchase records** and **one ACTIVE supplier in shop 5036**. The earlier dashboard audit's all-shop supplier count of zero is a historical observation; the configured database has since gained this supplier. No records were created or modified by this audit. A frontend JWT/session was not supplied, so no production owner identity or successful live HTTP capture is claimed.

Current V71 response examples are in [purchase-workflow-examples.json](purchase-workflow-examples.json): actual isolated integration-service outputs for the red-onion draft, confirmation, partial return, summary, purchase page (size 15) and supplier page (size 100). [purchase-return-response-example.json](purchase-return-response-example.json) contains a complete paid/partially-returned/fully-returned/refunded purchase history, including original payments and immutable return lines/refund receipts. These are **disposable test fixtures**, not application seed records or production HTTP captures.

Validation completed with PostgreSQL 16 in a separate disposable `purchase_test` container. The full `mvnw.cmd -q test` run passed 748 tests: 445 executed successfully, 303 other opt-in tests skipped, zero failures/errors. After final migration uniqueness and zero-stock API coverage updates, `mvnw.cmd -q -Dtest=Purchase*,ProductUnitApiTest test` passed **65/65**, including 24 PostgreSQL purchase/inventory/POS tests and 20 controller/security tests. This final focused run covers the current source and V71 SQL. `git diff --check` passed.

New coverage verifies UNIT/TOTAL aliases and exact 10000 TOTAL value across three one-unit returns (3333.33/3333.34/3333.33), zero-stock creation through multipart API and actual product service, the 10-viss onion receipt, unchanged 19500 selling price, 10-kyattha COGS 1650 remaining frozen after returns and later purchases, paid/unpaid/partial return balances, refund history, return/refund idempotency under concurrency, excess credit/quantity/refund rejection, insufficient stock, unknown cost/stale version rejection, and cross-shop/role checks. An injected database failure after inventory flush proves the transaction rolls back stock, return documents, movements and idempotency cache together. The real V26/V69/V70/V71 migration chain preserves an existing partially paid purchase's 165000 total/100000 paid/65000 outstanding and existing POS/stock history.

V71 is an additive release migration, not a database reset. It has **not been applied** to the configured application database. Deploy it with this backend through the existing migration process before enabling return/refund UI. No new runtime secrets or environment variables are required.

### Files changed by the bulk-inventory improvement

| File (relative to repository root) | Change |
| --- | --- |
| `src/main/java/com/binhlaig/pos/modules/purchase/PurchaseDtos.java` | UNIT/TOTAL aliases and return/reverse/refund request records |
| `src/main/java/com/binhlaig/pos/modules/purchase/PurchaseController.java` | Three owner-protected return/reverse/refund routes |
| `src/main/java/com/binhlaig/pos/modules/purchase/PurchaseService.java` | Atomic, versioned returns/reversals/refunds and net payment limits |
| `src/main/java/com/binhlaig/pos/modules/purchase/PurchaseStore.java` | Complete return lines/refund arrays in purchase details |
| `src/main/java/com/binhlaig/pos/modules/purchase/PurchaseReportService.java` | Received-status reporting, net balances, return credits and refund cash totals; retained earlier dashboard aliases |
| `src/main/java/com/binhlaig/pos/modules/product/StockService.java` | Linked negative PURCHASE_RETURN movement and stock accounting |
| `src/main/java/com/binhlaig/pos/modules/product/StockMovement.java` | Return document FK field |
| `src/main/resources/db/migration/V71__purchase_returns.sql` | Additive return/refund ledger, net balance checks, movement links |
| `src/test/java/com/binhlaig/pos/modules/purchase/PurchaseCalculationTest.java` | Mode alias/canonicalization coverage |
| `src/test/java/com/binhlaig/pos/modules/purchase/PurchaseMigrationTest.java` | V71 chain and preservation of existing financial history |
| `src/test/java/com/binhlaig/pos/modules/purchase/PurchasePostgresTest.java` | Onion/zero-stock/COGS, returns, refund, concurrency, rejection and rollback coverage |
| `src/test/java/com/binhlaig/pos/modules/purchase/PurchaseSecurityTest.java` | New route authorization and request validation |
| `src/test/java/com/binhlaig/pos/modules/product/ProductUnitApiTest.java` | Omitted/zero stock in actual multipart controller/service flow |
| `docs/purchase-api.md`, `docs/purchase-contract.ts` | Verified frontend contract, financial semantics and future repacking model |
| `docs/purchase-workflow-examples.json`, `docs/purchase-return-response-example.json` | Actual V71 isolated-service response fixtures |

The existing working-tree supplier fixes from this conversation are retained: SupplierController/SupplierService creation default and GlobalExceptionHandler field errors. The earlier `docs/purchase-api-response-examples.json` remains the explicitly labeled pre-V71 read-only audit artifact. No changes were made to the Next.js repository or to POS sale/pricing implementation.

## Draft creation and editing

```json
{
  "requestId":"550e8400-e29b-41d4-a716-446655440000",
  "supplierId":1,
  "purchaseDate":"2026-12-12",
  "invoiceNo":"INV-001",
  "discountAmount":0,
  "transportCost":3000,
  "otherCost":0,
  "note":"Daily stock purchase; otherCost contains acquisition costs only",
  "items":[
    {"productId":23,"quantity":10,"purchaseUnit":"ပိဿာ","calculationMode":"UNIT_COST","unitCost":2500},
    {"productId":25,"quantity":20,"purchaseUnit":"ခု","calculationMode":"UNIT_COST","unitCost":1500}
  ],
  "expectedGrandTotal":58000
}
```

Use IDs from the authenticated shop; the numbers above are examples. Draft creation does not receive inventory or create payments. Omitted `purchaseDate` defaults to today in `ShopTime`; future dates and years outside 1900–9999 are rejected. Currency is server-derived from the shop region: MMK for MYANMAR, JPY for JAPAN. Omitted acquisition adjustments default to zero. `expectedGrandTotal` is required and must exactly match the server's currency-ledger result. Client subtotal, landed cost, stock quantity, and payment status are never input fields.

PUT uses the same body, a new request UUID, and the current `version`. Draft items are replaced; the original server-generated `purchaseNo` remains unchanged even if the draft date changes. Purchase numbering uses a transactional PostgreSQL per-shop/per-date sequence row and UPSERT, not a count. Numbers look like `PUR-20261212-0001`; numbering grows beyond four digits if needed.

Each item explicitly chooses `UNIT_COST` or `TOTAL_PRICE`; input aliases `UNIT` and `TOTAL` are also accepted and stored/returned in the canonical spelling. `UNIT_COST` requires `unitCost` and rejects `totalPrice`. `TOTAL_PRICE` requires `totalPrice` and rejects `unitCost`; the server derives the unit cost to eight decimal places. For that mode the supplied total is authoritative for the line; multiplying the rounded derived unit cost can have a sub-cent residual. Quantities are positive and have at most two decimal places. Purchases accept 1–200 lines, including repeated products at different costs.

```json
{"productId":23,"quantity":3,"purchaseUnit":"viss","calculationMode":"TOTAL_PRICE","totalPrice":10000}
```

Line subtotals use HALF_UP rounding to two decimals. Purchase totals are `subtotal - discountAmount + transportCost + otherCost`. Discount cannot exceed subtotal. Costs must be nonnegative. Unrelated operating expenses must not be entered as `otherCost`.

Discount, transport and other acquisition amounts are allocated by line purchase value. Each share is the difference between consecutive cumulative rounded proportional allocations; the final cumulative target is the exact total. This conserves every adjustment deterministically. When all lines have zero value, equal shares per line are used (summing incompatible physical units is avoided). Landed cost equals line subtotal minus allocated discount plus allocated acquisition costs. Original purchase prices and landed values are both frozen on the line.

## Units and conversion configuration

Stock remains in the product's existing unit and NUMERIC(12,2) capacity. Viss spellings `ပိဿာ`, `ပိသာ`, `viss` are equivalent. `ကျပ်သား` / `kyattha` converts at 100 per viss. For a viss product, 75 kyattha receives 0.75 viss, 2.5 viss receives 2.5 viss, and 5 viss receives 5 viss. Multiple lines can express a mixed purchase. Existing POS minimum-sale rules are unchanged; purchase receipts do not impose the POS five-kyattha minimum.

Known piece units (`ခု`, `ဘူး`, `ထုပ်`, `ပုလင်း`, piece/bottle/pack/box/carton aliases) require whole stock quantities. Kyattha stock units also require whole quantities. Other legacy units retain the existing two-decimal stock precision. No global pyi-to-kg conversion exists.

Configure a product-specific carton conversion first:

```http
PUT /api/purchases/products/25/conversions
Content-Type: application/json
```

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440010","purchaseUnit":"carton","factor":24}
```

The factor means stock units per purchase unit. Two cartons then receive 48 bottles for that product. The server accepts only a previously configured factor for non-intrinsic conversions; the purchase body cannot invent a factor. Conversion entries bind the current stock unit, so changing a product's stock unit invalidates the old mapping. A draft freezes its factor; later conversion edits do not change that draft. Changing the underlying product stock unit before confirmation requires editing the draft. Intrinsic same-unit/viss conversions cannot be overridden.

## Confirmation and initial payment

```http
POST /api/purchases/1/confirm
```

```json
{
  "requestId":"550e8400-e29b-41d4-a716-446655440001",
  "version":0,
  "expectedGrandTotal":58000,
  "initialPayment":{"paymentMethod":"CASH","amount":50000}
}
```

Omit `initialPayment` for a credit purchase. A supplied payment must be positive and cannot exceed the total. Its optional fields are `paymentReference` (160 characters) and `note` (2000). A credit purchase is not a payment method. Confirmation atomically locks the shop, request, purchase and products, updates stock and average cost, writes `PURCHASE_IN` movements, inserts initial payment if supplied, and marks the document CONFIRMED. Any failure rolls back everything, including request cache and sequence increments. Repeated product lines aggregate quantity and exact landed value before costing, avoiding line-order rounding effects. Product selling prices are unchanged.

Selected header values from the full details response:

```json
{"id":1,"purchaseNo":"PUR-20261212-0001","status":"CONFIRMED","paymentStatus":"PARTIAL","currency":"MMK","subtotal":55000,"transportCost":3000,"discountAmount":0,"otherCost":0,"grandTotal":58000,"paidAmount":50000,"outstandingAmount":8000,"version":2}
```

Version increments once for confirmation and once for each inserted payment. Read the returned version rather than predicting it. The full details object also includes `items` and `payments`; see `purchase-contract.ts` for all fields. GET list returns headers without these arrays.

## Additional payments and history

```http
POST /api/purchases/1/payments
```

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440002","paymentMethod":"BANK_TRANSFER","amount":8000,"paymentReference":"TRANSFER-123","note":"Balance settlement"}
```

Supported methods: CASH, MOBILE_PAY, BANK_TRANSFER. Optional `paymentDate` defaults to today in the shop timezone; it cannot predate the purchase or lie in the future. The server locks the confirmed purchase, sums actual payment records, rejects overpayment and updates paid/outstanding/status atomically. Zero-total purchases are PAID with no payment record. Positive-total purchases with no payments are UNPAID. Partial settlements are PARTIAL. Payments never receive stock. There are no edit or delete payment endpoints.

## Draft cancellation

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440003","version":0,"reason":"Duplicate draft"}
```

Send to POST `/api/purchases/{id}/cancel`. Only DRAFT can be cancelled. It preserves document audit data and does not touch stock or payments. Use the V71 return/reverse/refund endpoints below for confirmed purchases. PARTIALLY_RETURNED and RETURNED describe actual returned stock quantities, independently of whether the supplier has paid a cash refund. Budgets remain unavailable.

## Inventory cost and POS profit

`products.average_inventory_cost` is nullable NUMERIC(24,8). The migration does not backfill unknown costs, including the legacy SQL `cost` column whose meaning is not represented by ProductService. For nonzero inventory with unknown cost, confirmation fails with `INVENTORY_COST_UNKNOWN`. Initialize only after reviewing opening quantity/value:

```http
PUT /api/purchases/products/23/opening-cost
```

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440011","expectedStock":10,"averageCost":2000,"reason":"Reviewed supplier invoices and physical stock"}
```

This endpoint requires the exact current stock and an unknown current cost. It changes valuation only, writes an immutable initialization audit row, and cannot overwrite a known average. Get current quantity from the existing product API. Unknown is not equivalent to zero. Zero existing stock can start with the incoming landed value without initialization.

Average = `(oldStock * knownOldAverage + exactIncomingLandedValue) / (oldStock + receivedStock)`, rounded HALF_UP to eight decimal places. Example: 10 at 2000 plus 20 with landed value 60000 gives 2666.66666667. Negative stock is rejected. Manual unpriced stock additions/positive corrections, changed stock-unit labels, and receipt voids invalidate the average to NULL; a reviewed initialization is then necessary. This prevents unsupported stock from silently inheriting a misleading average.

POS checkout captures `unitCostAtSale` using the product row already locked for deduction. New nullable receipt-item response fields are `unitCostAtSale`, `costOfGoodsSold`, `grossProfit`. COGS = stock-unit qty × captured cost, eight decimals. Gross profit uses line revenue after item/custom prices and the allocated receipt-level discount, excluding tax. Cumulative rounding allocates receipt discounts exactly. Historical costs remain NULL; old receipt totals, printing data and custom-price validation are unchanged. Future purchases never recalculate existing receipt costs. A VOIDED receipt's financial snapshot remains available for audit; sales/profit reporting must exclude voided receipts as before. Gross profit is not net profit or sales minus total purchases.

## Idempotency and concurrency

Every purchase mutation requires a canonical UUID `requestId`, scoped by authenticated shop and operation. Operation names are CREATE, UPDATE, CONFIRM, PAYMENT, CANCEL, OPENING_COST, CONVERSION, RETURN, REVERSE, REFUND. The existing `stock_requests` table stores SHA-256 fingerprints and original successful JSON responses under `PUR_<OPERATION>_<UUID>`. Payload keys and numeric spellings are canonicalized; array order remains significant. Target IDs are included in mutation fingerprints. UUID spelling should remain unchanged on retries.

An identical retry returns the original successful response, even if the current purchase has since changed. A changed payload or target returns 409 `IDEMPOTENCY_CONFLICT`. Duplicate detection happens before revalidating mutable stock/status/cost. PostgreSQL advisory locks and database uniqueness persist protection across processes and restarts. Payments additionally have `(shop_id,operation,request_id)` uniqueness. Purchase creation has `(shop_id,request_id)` uniqueness.

On a timeout retain the request UUID and unchanged body. GET `/api/purchases/requests/CONFIRM/<uuid>` returns the original committed result. A 404 means no committed result was visible at lookup time; an in-flight transaction may still commit. Retry the same mutation with the same key/body, never generate a replacement key just because the response was lost. Successful POST replays retain the endpoint's normal HTTP status (201 for create/payment).

All purchase mutations acquire the same shop advisory transaction lock used by POS and StockRequestService, then deterministic product row locks. This serializes stock changes across application instances. Purchase row locks and shop serialization prevent concurrent overpayment. The JDBC ledger and JPA product updates share the existing datasource/JPA transaction. There is no separate HTTP stock-in call, in-memory mutex, or duplicate inventory system.

## Reports

`summary` returns `timezone`, selected `fromDate/toDate`, and:

- `totals[]`: per-currency today/month count and document value, selected-period document value, and all-time current outstanding. Drafts and cancelled purchases are excluded.
- `cashPaid[]`: actual payment-date outflow during the selected period, grouped by currency. This does not reuse document dates.
- `currency`, `todayPurchaseTotal`, `monthPurchaseTotal`, `paidAmount`, `outstandingAmount`: dashboard scalars in the current shop currency. `paidAmount` is actual payment-date outflow in the selected range, matching `cashPaid[]`; outstanding is the all-time current confirmed balance. These values never combine currencies.
- `activeSupplierCount`, `lastSevenDays[]` (seven zero-filled dates per currency, with both `total` and the existing `purchaseTotal`), `recentPurchases[]` (10 confirmed headers).
- `topProducts[]`: selected-period quantities in each stock unit and landed values, grouped by currency; top 10 by acquisition value.
- `outstandingSuppliers[]`: all-time current received-purchase debt and supplier-refund balances; registered suppliers group by ID, local purchases group by optional supplier-name snapshot. Fetch supplier names from the supplier API for registered IDs.
- `returnsEnabled:true`; `returnedPurchaseValue` is agreed supplier credit by return date, and `supplierRefunds` is cash received by refund date, during the selected period in the current shop currency. Original purchase totals remain gross and are not silently rewritten by returns.

Daily/monthly reports return `{period,currency,purchaseCount,purchaseTotal}` arrays; only the seven-day chart fills absent dates. Outstanding entries contain `supplierId,localSupplierName,currency,purchaseValue,paidAmount,outstandingAmount`. These are balances as of now, not historical as-of balances. Report document dates are shop business dates, while audit timestamps are UTC instants. Backdated documents affect date-based purchase reports but never rewrite historical POS costs. Distinct currencies are never added together.

## Errors and precision

Notable codes: PURCHASE_NOT_FOUND, SUPPLIER_NOT_FOUND, SUPPLIER_DUPLICATE_CODE, SUPPLIER_INACTIVE, PRODUCT_NOT_FOUND, PURCHASE_PERMISSION_DENIED, PURCHASE_NOT_EDITABLE, PURCHASE_INVALID_STATUS, PURCHASE_VERSION_CONFLICT, INVALID_PURCHASE_QUANTITY, INVALID_PURCHASE_UNIT, INVALID_PURCHASE_COST, PURCHASE_TOTAL_MISMATCH, PURCHASE_PAYMENT_EXCEEDS_BALANCE, PURCHASE_REVERSAL_NOT_ALLOWED, INVENTORY_COST_UNKNOWN, INVENTORY_COST_ALREADY_KNOWN, PURCHASE_INVALID_DATE, PURCHASE_INVALID_REQUEST_ID, PURCHASE_REQUEST_NOT_FOUND, IDEMPOTENCY_CONFLICT, INVALID_REQUEST, VALIDATION_ERROR. Cross-shop product selection during the shared bulk lock can use the existing BAD_REQUEST code. Existing StockService range/factory conflicts retain existing error conventions. Missing JWT is 401 JSON; unauthorized roles receive 403. Unexpected purchase database failures return sanitized 500 JSON.

Money totals use NUMERIC(15,2), maximum 9999999999999.99. Unit and average costs use NUMERIC(24,8). Purchase and stock quantities use NUMERIC(12,2), maximum 9999999999.99. All financial and quantity calculations use BigDecimal. MMK/JPY display digits remain the existing region setting (zero), while the ledger retains the existing POS two-decimal monetary precision. Do not round browser inputs to display precision or calculate trusted totals with JavaScript floating-point arithmetic. Responses contain JSON numbers; use a lossless JSON/decimal library when retaining eight-decimal costs and high amounts. Frontend totals are previews only; the server validates `expectedGrandTotal`.

## Deployment and configuration

No new application environment variables or secrets are required. Existing PostgreSQL datasource, JWT/session and CORS configuration apply. No `.env` changes are needed. Review and back up production, stop writers during deployment, and apply Flyway V70/V71 through the established release process only after approval. The application automatically runs configured Flyway migrations at startup: do not start the new build against production before migration approval. Keep `ddl-auto=none`; never use test schema generation in deployment. V71 adds return/refund tables, credit/refund balance columns, a generated refund-due balance and stock-movement return links; it replaces gross-only outstanding/payment checks with net balance checks. Existing document totals, payments, quantities and POS cost snapshots are not backfilled or replaced. V71 was tested only on a disposable database during this audit and was not applied to the configured application database.

V70 adds suppliers, purchases, purchase_items, purchase_payments, purchase_number_sequences, purchase_unit_conversions and purchase_cost_initializations. It extends products, pos_receipt_items and existing stock_movements, with shop-scoped foreign keys, constraints and indexes. No existing rows or historical totals are replaced. The new unique product shop/index and added foreign keys take PostgreSQL schema locks; schedule the migration appropriately for production table size. Preserve stock_requests and audit tables in backups. Deploy the migration and new application together before enabling frontend actions. Reconcile opening inventory costs before receiving stock for products with nonzero unknown opening balances.

For isolated tests set `PURCHASE_TEST_URL=jdbc:postgresql://127.0.0.1:<test-port>/purchase_test` and optionally `PURCHASE_TEST_PASSWORD`. The integration suite refuses other database names/remote hosts and creates/drops schema only in that dedicated database. `mvnw.cmd clean test` and `mvnw.cmd clean package` run all ordinary tests; purchase PostgreSQL tests opt in through that variable. Never point these variables at a database containing useful data.

## Differences from the proposed frontend API

- Added explicit item `calculationMode`; TOTAL_PRICE uses `totalPrice`. Raw conversion factors are configured separately, never trusted on a purchase line.
- Added optimistic `version` to edit, confirm and draft cancellation requests. There is no implicit post-confirmation editing.
- Drafts do not store proposed initial payments; send the actual initial payment on confirmation.
- Actual owner role is ADMIN. MANAGER/OWNER labels are not added to the existing role model.
- Supplier deletion deactivates. No physical document/payment deletion endpoints exist.
- Responses use direct objects/Spring Page, with complete details for financial mutations. Summary includes dashboard scalars in the current shop currency and retains currency-grouped arrays; cash payments are separated from document value.
- Returns/reversals/supplier refunds are available with V71; budgets and repacking execution remain future work.
- Internal architecture follows the existing PostgreSQL JDBC ledger pattern instead of introducing another set of JPA inventory entities.

The separate Next.js repository was not modified. Use the accompanying TypeScript contract to implement supplier management, draft editing, version-aware confirmation, return/refund workflows, payment history, request-status recovery and reports. Refresh details after mutations; preserve UUIDs across retries; explain unknown inventory costs to owners. Show return controls only when `returnsEnabled` is true on the deployed backend.

## Dashboard integration audit (2026-12-14)

Verified implementation paths: `PurchaseController -> PurchaseService.list -> PurchaseStore/JdbcTemplate`, `PurchaseController.summary -> PurchaseReportService -> PurchaseStore/JdbcTemplate`, and `SupplierController -> SupplierService -> PurchaseStore/JdbcTemplate`. These ledgers use JDBC SQL rather than purchase/supplier JPA repositories. `PurchaseDtos` defines mutation inputs and enums, not response DTO classes. Responses are `JsonNode`, `List<JsonNode>`, or `Page<JsonNode>`. `PurchaseStore.node` converts SQL snake_case column names to camelCase and SQL DATE to ISO `YYYY-MM-DD`; audit timestamps are UTC instant strings. The complete wire interfaces are in [purchase-contract.ts](purchase-contract.ts).

### Verified findings and compatibility fix

| Symptom | Finding | Integration |
| --- | --- | --- |
| Summary cards missing | Previous summary exposed document totals only inside `totals[]` and payments inside `cashPaid[]` | Summary now also exposes top-level `todayPurchaseTotal`, `monthPurchaseTotal`, `paidAmount`, `outstandingAmount`, plus their `currency` |
| Weekly chart missing fields | Existing points already contained `date`, but used `purchaseTotal` rather than `total` | Each point now contains both `total` and `purchaseTotal`, with equal decimal values; an absent date was not reproduced |
| History empty | Purchase list already returns `content`, `totalPages`, `totalElements`; the configured database has zero purchases | Read `response.content` directly; do not expect a `data` envelope or fabricate rows |
| Supplier list empty | Supplier list already returns the same Page format; the configured database has zero suppliers | Read `response.content` directly; `size=100` is valid |

All previous summary properties and list shapes remain present. The earlier dashboard-only fix did not alter inventory, purchase mutations, payments, POS, authorization or schema. The subsequent V71 return/refund changes are described separately above. SQL `SUM(NUMERIC)` and Java `BigDecimal` preserve financial precision. Zero is a valid aggregate of qualifying zero-value purchases too; `purchaseCount` distinguishes that case from an empty day. Drafts must not be presented as confirmed expenditure merely to make cards nonzero.

### Authentication, isolation, status and dates

Use the existing owner USER session's access JWT, including its persistent session ID. `JwtAuthFilter` validates the token, persistent session, current user and active shop before creating `AccountPrincipal`. A decoded JWT claim alone is insufficient. `ROLE_ADMIN` and `AccountContextService.requireOwner` are both required. `requireOwner` reloads the user and verifies its shop matches the principal; staff cannot obtain owner rights by having an ADMIN label. `PurchaseService` also requires SUPERMARKET or MINI_SHOP. Existing report/supplier service owner checks remain unchanged.

The three endpoints take their shop ID from this authenticated context, never a query parameter. Purchase list count and content use the same `shop_id` and optional filters; supplier count and content also share their shop filter. Summary aggregates, payment joins, chart, recent purchases, top products and outstanding queries all constrain the authenticated shop. Summary includes CONFIRMED/PARTIALLY_RETURNED/RETURNED document totals and excludes DRAFT/CANCELLED; the history endpoint includes all statuses unless `status` is explicitly supplied. The supplier list includes ACTIVE and INACTIVE unless filtered. Return statuses are produced by the V71 return/reverse APIs. Existing `cashPaid` uses immutable actual payment records by payment date; draft/cancelled purchases cannot receive payments through the service.

The database inspected via `.env` was `posdb`. Read-only queries verified both ledger tables exist and found **zero purchases and zero suppliers across all shops**, including all SUPERMARKET shops. Therefore status/date/shop filters cannot be hiding existing purchase rows in that database. Its PostgreSQL session timezone was Asia/Tokyo; shop timezones were Asia/Tokyo or Asia/Yangon. Reports use `ShopTime.workDate(shopId, Instant.now())`, so the database or JVM timezone does not determine today. Purchase dates are business DATE values; the month runs inclusively from local day 1 through today, and the chart runs inclusively from today minus six days through today. Payment dates determine `paidAmount`; backdated purchase dates determine document totals. Optional report ranges affect selected-period payments/products/totals, not the today/month cards or weekly window.

No browser access token/session or frontend repository was supplied. The frontend's specific authenticated shop and deployed HTTP response therefore could not be verified. The all-shop record count establishes emptiness for any owner shop in this configured database, but does not establish the state of another deployment. No application startup or Flyway migration was run against it.

### Frontend consumption

```ts
// Each call must include the normal owner access token and handle 401/403 explicitly.
const summary = await summaryResponse.json() as PurchaseSummary;
const cards = {
  todayPurchaseTotal: summary.todayPurchaseTotal,
  monthPurchaseTotal: summary.monthPurchaseTotal,
  paidAmount: summary.paidAmount,
  outstandingAmount: summary.outstandingAmount,
};
const chart = summary.lastSevenDays
  .filter(point => point.currency === summary.currency)
  .map(({ date, total }) => ({ date, total }));
const history = await purchasesResponse.json() as Page<PurchaseHeader>;
const suppliers = await suppliersResponse.json() as Page<Supplier>;
// history.content, history.totalPages, history.totalElements; suppliers.content
```

`lastSevenDays` retains seven consecutive calendar dates **per currency** for compatibility. A shop with historical purchases in another currency has multiple series; filter by `summary.currency` to obtain exactly seven chart points. Do not add different currencies. ISO dates are calendar labels and should not be converted through browser-local midnight. Do not silently convert HTTP errors, missing fields, or failed requests to financial zero.

### Complete response contracts for the three GET endpoints

The following types are all direct response objects, with no success envelope. `Decimal` is a JSON number backed by database NUMERIC/Java BigDecimal. `ISODate` is `YYYY-MM-DD`; `Instant` is an ISO UTC timestamp. Nullable fields are present as null. IDs/counts/version are JSON integers. `Currency` is MMK or JPY for current purchases; historical report currency labels are strings.

```ts
type Decimal = number;
type ISODate = string;
type Instant = string;
type Currency = 'MMK' | 'JPY';
type PurchaseStatus = 'DRAFT' | 'CONFIRMED' | 'CANCELLED' | 'PARTIALLY_RETURNED' | 'RETURNED';
type PaymentStatus = 'UNPAID' | 'PARTIAL' | 'PAID';
interface Sort { empty: boolean; sorted: boolean; unsorted: boolean }
interface Page<T> {
  content: T[]; totalPages: number; totalElements: number;
  number: number; size: number; numberOfElements: number;
  first: boolean; last: boolean; empty: boolean; sort: Sort;
  pageable: {
    pageNumber: number; pageSize: number; offset: number;
    paged: boolean; unpaged: boolean; sort: Sort;
  };
}
interface PurchaseHeader {
  id: number; shopId: number; supplierId: number | null;
  supplierNameSnapshot: string | null; purchaseNo: string; invoiceNo: string | null;
  purchaseDate: ISODate; currency: Currency;
  subtotal: Decimal; discountAmount: Decimal; transportCost: Decimal; otherCost: Decimal;
  grandTotal: Decimal; paidAmount: Decimal; outstandingAmount: Decimal;
  returnedAmount: Decimal; refundedAmount: Decimal; refundDueAmount: Decimal;
  status: PurchaseStatus; paymentStatus: PaymentStatus; note: string | null;
  requestId: string; createdBy: number; createdAt: Instant; updatedAt: Instant;
  confirmedBy: number | null; confirmedAt: Instant | null;
  cancelledBy: number | null; cancelledAt: Instant | null;
  cancellationReason: string | null; version: number;
}
interface Supplier {
  id: number; shopId: number; supplierCode: string; name: string;
  contactName: string | null; phone: string | null; email: string | null;
  address: string | null; note: string | null; status: 'ACTIVE' | 'INACTIVE';
  createdAt: Instant; updatedAt: Instant;
}
interface OutstandingSupplier {
  supplierId: number | null; localSupplierName: string | null; currency: string;
  purchaseValue: Decimal; paidAmount: Decimal; outstandingAmount: Decimal;
  returnedAmount: Decimal; refundedAmount: Decimal; refundDueAmount: Decimal;
}
interface PurchaseSummary {
  currency: Currency; timezone: string; fromDate: ISODate; toDate: ISODate;
  todayPurchaseTotal: Decimal; monthPurchaseTotal: Decimal;
  paidAmount: Decimal; outstandingAmount: Decimal;
  totals: {
    currency: string; todayPurchaseTotal: Decimal; todayPurchaseCount: number;
    monthPurchaseTotal: Decimal; monthPurchaseCount: number;
    periodPurchaseTotal: Decimal; outstandingAmount: Decimal;
  }[];
  cashPaid: { currency: string; paidAmount: Decimal }[];
  activeSupplierCount: number;
  lastSevenDays: {
    date: ISODate; currency: string; total: Decimal;
    purchaseTotal: Decimal; purchaseCount: number;
  }[];
  recentPurchases: PurchaseHeader[];
  topProducts: {
    productId: number; stockUnit: string; currency: string;
    stockQuantity: Decimal; landedCost: Decimal;
  }[];
  outstandingSuppliers: OutstandingSupplier[];
  returnedPurchaseValue: Decimal; supplierRefunds: Decimal; returnsEnabled: boolean;
}
// GET /api/purchases/summary -> PurchaseSummary
// GET /api/purchases?page=0&size=15 -> Page<PurchaseHeader>
// GET /api/suppliers?page=0&size=100 -> Page<Supplier>
```

`paidAmount` means selected-period cash paid, default current month, rather than lifetime paid against purchases dated this month. `outstandingAmount` means all-time received-purchase net debt in the current shop currency. Use `totals[]` and `cashPaid[]` when displaying other historical currencies. `recentPurchases` includes received lifecycle states and is limited to ten; it is not a replacement for the paginated history endpoint. Header responses do not contain the detail arrays.

### Actual database-backed JSON examples

See [purchase-api-response-examples.json](purchase-api-response-examples.json) for the **pre-V71 dashboard audit** response objects for all three URLs, generated by invoking the services with a read-only connection to the configured database on 2026-12-14. The capture uses the existing SUPERMARKET shop 2040 (JPY, Asia/Tokyo) as a controlled owner context, with mocked account resolution; it is explicitly **not** a live JWT-authenticated HTTP capture and does not identify the frontend's current session. No database records were inserted, updated or deleted. Its summary contains the seven dates 2026-12-08 through 2026-12-14 and zero amounts because the ledger was empty. Both pages contain `content:[]`, `totalPages:0`, `totalElements:0`, with sizes 15 and 100 respectively. This historical capture predates V71's return fields/returnsEnabled flag; use the current TypeScript contract and V71 fixture examples below for the updated backend. These artifacts are response examples, not purchase seed data.

### Validation results

`mvnw.cmd -q test` completed successfully with `PURCHASE_TEST_URL=jdbc:postgresql://127.0.0.1:15439/purchase_test` pointing only to a newly created disposable PostgreSQL 16 container, separate from `pos_db`. Surefire reported 728 tests: 425 passed, 303 skipped, zero failures/errors. Other opt-in database suites remained skipped; this is not evidence those skipped suites ran. All 38 purchase tests passed, including 15 PostgreSQL integration tests, 10 controller security tests, owner-context checks, migration checks and BigDecimal calculations. Existing ordinary POS/inventory tests ran as part of the full suite.

Added regressions cover nonzero scalar cards, the `total`/`purchaseTotal` alias, seven ordered ISO dates and zero-filled gaps, empty-shop isolation, paginated history including drafts/cancelled purchases, explicit confirmed filtering, fractional money, and the Tokyo/Yangon midnight/month boundary. The fixed-instant boundary test also checks that payment-date totals differ correctly from purchase-date totals. The existing PostgreSQL tests cover payment/stock atomicity, confirmation, costs and POS snapshots. `git diff --check` passed. Test fixtures existed only in the disposable test database; the configured application database was accessed read-only.
