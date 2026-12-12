# Shop purchase API

## Scope and authentication

Phase 1 is implemented for SUPERMARKET / MINI_SHOP shops. Use the existing session-backed JWT in `Authorization: Bearer <token>`. The actual owner role is `ADMIN`; there is no `OWNER` or `MANAGER` enum in this repository. Controllers require `ROLE_ADMIN`, and services independently call `AccountContextService.requireOwner`. A staff account labelled ADMIN does not gain owner access. Shop and creator IDs always come from the authenticated account. Cross-shop resources return 404 without exposing their existence.

Purchase returns and confirmed reversals are disabled. There is no return endpoint. A confirmed cancellation returns 409 `PURCHASE_REVERSAL_NOT_ALLOWED`. The factory finance service only accepts FACTORY shops and does not provide a supermarket supplier-credit/refund ledger. Connecting purchase cash out to that service would misstate factory accounting. Supplier payment transactions and outstanding reports are available; they are not a general cashbook or bank-balance calculation. Purchase budgets are not implemented.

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

POST and PUT require `supplierCode`, `name`, `status`. Optional fields: `contactName`, `phone`, `email`, `address`, `note`. Codes are trimmed and uppercased; uniqueness is shop-scoped. Names are trimmed and required. Maximum lengths: code 64, name/contact/email 255, phone 64, address 1000, note 2000. An inactive supplier retains all historical purchases. A new or edited draft requires an active supplier. Local-market purchases omit `supplierId` and may provide `supplierNameSnapshot`.

```json
{"supplierCode":"SUP-001","name":"Wholesale Market","contactName":"Supplier contact","phone":"09123456789","status":"ACTIVE"}
```

Supplier response adds `id,shopId,createdAt,updatedAt`, with optional fields represented as null. DELETE sets `status=INACTIVE`; there is no permanent deletion or `deletedAt`.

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

Each item explicitly chooses `UNIT_COST` or `TOTAL_PRICE`. `UNIT_COST` requires `unitCost` and rejects `totalPrice`. `TOTAL_PRICE` requires `totalPrice` and rejects `unitCost`; the server derives the unit cost to eight decimal places. For that mode the supplied total is authoritative for the line; multiplying the rounded derived unit cost can have a sub-cent residual. Quantities are positive and have at most two decimal places. Purchases accept 1–200 lines, including repeated products at different costs.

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

## Cancellation and disabled phase 2

```json
{"requestId":"550e8400-e29b-41d4-a716-446655440003","version":0,"reason":"Duplicate draft"}
```

Send to POST `/api/purchases/{id}/cancel`. Only DRAFT can be cancelled. It preserves document audit data and does not touch stock or payments. Confirmed reversal, supplier refunds, purchase returns and purchase budgets are intentionally unavailable. Reserved lifecycle enum values PARTIALLY_RETURNED and RETURNED cannot be produced by any current endpoint. Reports explicitly return `returnsEnabled:false`, `returnedPurchaseValue:0`, `supplierRefunds:0`. Do not show working return or reversal buttons in the frontend.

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

Every purchase mutation requires a canonical UUID `requestId`, scoped by authenticated shop and operation. Operation names are CREATE, UPDATE, CONFIRM, PAYMENT, CANCEL, OPENING_COST, CONVERSION. The existing `stock_requests` table stores SHA-256 fingerprints and original successful JSON responses under `PUR_<OPERATION>_<UUID>`. Payload keys and numeric spellings are canonicalized; array order remains significant. Target IDs are part of update/confirmation/payment fingerprints. UUID spelling should remain unchanged on retries.

An identical retry returns the original successful response, even if the current purchase has since changed. A changed payload or target returns 409 `IDEMPOTENCY_CONFLICT`. Duplicate detection happens before revalidating mutable stock/status/cost. PostgreSQL advisory locks and database uniqueness persist protection across processes and restarts. Payments additionally have `(shop_id,operation,request_id)` uniqueness. Purchase creation has `(shop_id,request_id)` uniqueness.

On a timeout retain the request UUID and unchanged body. GET `/api/purchases/requests/CONFIRM/<uuid>` returns the original committed result. A 404 means no committed result was visible at lookup time; an in-flight transaction may still commit. Retry the same mutation with the same key/body, never generate a replacement key just because the response was lost. Successful POST replays retain the endpoint's normal HTTP status (201 for create/payment).

All purchase mutations acquire the same shop advisory transaction lock used by POS and StockRequestService, then deterministic product row locks. This serializes stock changes across application instances. Purchase row locks and shop serialization prevent concurrent overpayment. The JDBC ledger and JPA product updates share the existing datasource/JPA transaction. There is no separate HTTP stock-in call, in-memory mutex, or duplicate inventory system.

## Reports

`summary` returns `timezone`, selected `fromDate/toDate`, and:

- `totals[]`: per-currency today/month count and document value, selected-period document value, and all-time current outstanding. Drafts and cancelled purchases are excluded.
- `cashPaid[]`: actual payment-date outflow during the selected period, grouped by currency. This does not reuse document dates.
- `activeSupplierCount`, `lastSevenDays[]` (seven zero-filled dates per currency), `recentPurchases[]` (10 confirmed headers).
- `topProducts[]`: selected-period quantities in each stock unit and landed values, grouped by currency; top 10 by acquisition value.
- `outstandingSuppliers[]`: all-time current confirmed outstanding balances; registered suppliers group by ID, local purchases group by optional supplier-name snapshot. Fetch supplier names from the supplier API for registered IDs.
- `returnsEnabled:false`, zero returned value/refunds.

Daily/monthly reports return `{period,currency,purchaseCount,purchaseTotal}` arrays; only the seven-day chart fills absent dates. Outstanding entries contain `supplierId,localSupplierName,currency,purchaseValue,paidAmount,outstandingAmount`. These are balances as of now, not historical as-of balances. Report document dates are shop business dates, while audit timestamps are UTC instants. Backdated documents affect date-based purchase reports but never rewrite historical POS costs. Distinct currencies are never added together.

## Errors and precision

Notable codes: PURCHASE_NOT_FOUND, SUPPLIER_NOT_FOUND, SUPPLIER_DUPLICATE_CODE, SUPPLIER_INACTIVE, PRODUCT_NOT_FOUND, PURCHASE_PERMISSION_DENIED, PURCHASE_NOT_EDITABLE, PURCHASE_INVALID_STATUS, PURCHASE_VERSION_CONFLICT, INVALID_PURCHASE_QUANTITY, INVALID_PURCHASE_UNIT, INVALID_PURCHASE_COST, PURCHASE_TOTAL_MISMATCH, PURCHASE_PAYMENT_EXCEEDS_BALANCE, PURCHASE_REVERSAL_NOT_ALLOWED, INVENTORY_COST_UNKNOWN, INVENTORY_COST_ALREADY_KNOWN, PURCHASE_INVALID_DATE, PURCHASE_INVALID_REQUEST_ID, PURCHASE_REQUEST_NOT_FOUND, IDEMPOTENCY_CONFLICT, INVALID_REQUEST, VALIDATION_ERROR. Cross-shop product selection during the shared bulk lock can use the existing BAD_REQUEST code. Existing StockService range/factory conflicts retain existing error conventions. Missing JWT is 401 JSON; unauthorized roles receive 403. Unexpected purchase database failures return sanitized 500 JSON.

Money totals use NUMERIC(15,2), maximum 9999999999999.99. Unit and average costs use NUMERIC(24,8). Purchase and stock quantities use NUMERIC(12,2), maximum 9999999999.99. All financial and quantity calculations use BigDecimal. MMK/JPY display digits remain the existing region setting (zero), while the ledger retains the existing POS two-decimal monetary precision. Do not round browser inputs to display precision or calculate trusted totals with JavaScript floating-point arithmetic. Responses contain JSON numbers; use a lossless JSON/decimal library when retaining eight-decimal costs and high amounts. Frontend totals are previews only; the server validates `expectedGrandTotal`.

## Deployment and configuration

No new application environment variables or secrets are required. Existing PostgreSQL datasource, JWT/session and CORS configuration apply. No `.env` changes are needed. Review and back up production, stop writers during deployment, and apply Flyway V70 through the established release process only after approval. The application automatically runs configured Flyway migrations at startup: do not start the new build against production before migration approval. Keep `ddl-auto=none`; never use test schema generation in deployment.

V70 adds suppliers, purchases, purchase_items, purchase_payments, purchase_number_sequences, purchase_unit_conversions and purchase_cost_initializations. It extends products, pos_receipt_items and existing stock_movements, with shop-scoped foreign keys, constraints and indexes. No existing rows or historical totals are replaced. The new unique product shop/index and added foreign keys take PostgreSQL schema locks; schedule the migration appropriately for production table size. Preserve stock_requests and audit tables in backups. Deploy the migration and new application together before enabling frontend actions. Reconcile opening inventory costs before receiving stock for products with nonzero unknown opening balances.

For isolated tests set `PURCHASE_TEST_URL=jdbc:postgresql://127.0.0.1:<test-port>/purchase_test` and optionally `PURCHASE_TEST_PASSWORD`. The integration suite refuses other database names/remote hosts and creates/drops schema only in that dedicated database. `mvnw.cmd clean test` and `mvnw.cmd clean package` run all ordinary tests; purchase PostgreSQL tests opt in through that variable. Never point these variables at a database containing useful data.

## Differences from the proposed frontend API

- Added explicit item `calculationMode`; TOTAL_PRICE uses `totalPrice`. Raw conversion factors are configured separately, never trusted on a purchase line.
- Added optimistic `version` to edit, confirm and draft cancellation requests. There is no implicit post-confirmation editing.
- Drafts do not store proposed initial payments; send the actual initial payment on confirmation.
- Actual owner role is ADMIN. MANAGER/OWNER labels are not added to the existing role model.
- Supplier deletion deactivates. No physical document/payment deletion endpoints exist.
- Responses use direct objects/Spring Page, with complete details for financial mutations. Summary totals are currency-grouped arrays, cash payments are separated from document value.
- Returns/reversals/budgets are disabled; outstanding reports and payment history are available.
- Internal architecture follows the existing PostgreSQL JDBC ledger pattern instead of introducing another set of JPA inventory entities.

The separate Next.js repository was not modified. Use the accompanying TypeScript contract to implement supplier management, draft editing, version-aware confirmation, payment history, request-status recovery and reports. Refresh details after mutations; preserve UUIDs across retries; hide disabled Phase 2 actions and explain unknown inventory costs to owners.
