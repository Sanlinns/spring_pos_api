# Rice volume API and frontend handoff

This contract extends the existing shop product and POS APIs. All decimal JSON fields remain numbers. Inventory uses BigDecimal; quantities are never rounded to make them fit. Money retains two decimals and HALF_UP rounding at the existing line/receipt boundaries. Average acquisition cost and purchase conversion factors retain eight decimals; effective sale prices retain twelve decimals.

## Units and precision

- Pyi aliases: ပြည်, pyi; trim, NFC normalization and case-insensitive Latin matching apply. Pyi permits three fractional digits: 0.125, 0.250, 0.500, 1.500. Extra trailing zeros are harmless; 0.1234 is rejected.
- Viss aliases and kyattha aliases remain unchanged. Viss stock quantities retain two fractional digits. Minimum individual sale is 0.05 viss (5 kyattha); KYATTHA display quantities are positive integers, at least 5, divided by 100 exactly. 0.001 viss remains invalid.
- Existing piece, bottle, pack, box, carton and kyattha stock sale units require integers. Other units retain their existing two-decimal sale behavior and do not acquire CUP eligibility.
- Sales require positive quantities. Stock corrections may be signed; opening stock may be zero. Available stock cannot become negative. Existing absolute quantity limit remains 9999999999.99. Cumulative ledger columns retain their existing larger integer capacity.
- Product supportedQuantityPrecision describes stock storage/input precision (3 for pyi, 2 otherwise); existing whole-piece sale rules still apply.
- No volume-to-weight density conversion is provided.

## Explicit product conversion activation

PUT /api/products/{id}/sale-conversion with existing owner JWT:

```json
{"enabled":true,"unitsPerBase":8}
```

Only pyi products and the explicit eight-can convention are supported in this release. unitsPerBase is required even when disabling. Other values, including zero, 7 and 16, are rejected with INVALID_SALE_CONVERSION. This API uses CatalogAccess: owner authentication, active POS plan, PRODUCTS feature permission, shop advisory lock and shop-scoped product write lock. Another shop's product returns 404. Changing enabled is an idempotent desired-state update; it does not use a request ID or change stock. Concurrent changes serialize, with the last committed setting taking effect.

Existing products default to disabled. This is a product-specific retail convention, independent of purchase_unit_conversions. Do not activate products measured with a different can/cup. Configuring a different factor or label is not supported yet. Disable conversion before changing to a non-pyi unit; unit edits also must preserve representable current stock.

The response is the existing ProductResponse with additive fields:

```json
{"supportedQuantityPrecision":3,"saleConversion":{"baseUnit":"ပြည်","saleUnit":"CUP","displayUnitName":"နို့ဆီဘူး","unitsPerBase":8,"stockQuantityPerSaleUnit":0.125}}
```

saleConversion is null when disabled or ineligible. All existing fields, including productMasterId, image_path, unit and remainingStock, remain. Product Master accepts pyi through its existing unit field. Master-based creation inherits unit, category, name, type and image with existing validation/security. Opening stock 25.125 is accepted for a pyi product. Catalog edits do not remeasure stock. Master definitions do not activate retail conversions; activation belongs to each stocked product.

## Checkout request

POST /api/pos/receipts with existing JWT/POS_REGISTER permissions. The stock deduction field is **qty** (quantity remains an accepted input alias). productId is a string. There is no new checkout endpoint. STOCK and KYATTHA remain valid; CUP is additive. Both saleUnit and saleQuantity may be omitted for legacy sales. When either is supplied, both are required and must agree exactly with qty. CUP requires enabled configuration and a positive integer can count. Fractional cans are rejected; use STOCK for a representable fractional pyi sale.

Complete one-can checkout request at a 6000 catalog price, with zero catalog/receipt discounts and no configured tax:

```json
{
  "requestId":"rice-can-001",
  "paymentMethod":"CASH",
  "subtotal":750,"taxAmount":0,"discountPercent":0,"grandTotal":750,
  "cashGiven":1000,"changeAmount":250,
  "items":[{"productId":"23","qty":0.125,"price":6000,"discountPercent":0,"taxable":true,"saleUnit":"CUP","saleQuantity":1,"lineTotal":750}]
}
```

Catalog price/discount and server tax settings remain authoritative. price, lineTotal and expected totals can be omitted; when supplied they must agree with backend calculation. cashGiven can be omitted by legacy clients; explicit cash tender must cover the total. Non-cash payments keep their existing handling and must not send nonzero cashGiven. staffId, staffName and staffRole remain accepted request fields; stored identity comes from authentication.

Item examples (other request fields as above, totals adjusted):

| Sale | qty | saleUnit | saleQuantity | Total at 6000/pyi |
|---|---:|---|---:|---:|
| Whole pyi | 1 | STOCK | 1 | 6000 |
| Half pyi | 0.5 | STOCK | 0.5 | 3000 |
| One configured can | 0.125 | CUP | 1 | 750 |
| Two configured cans | 0.25 | CUP | 2 | 1500 |
| Four configured cans | 0.5 | CUP | 4 | 3000 |
| Eight configured cans | 1 | CUP | 8 | 6000 |
| One and a half pyi | 1.5 | STOCK | 1.5 | 9000 |
| Ordinary piece product | 1 | STOCK | 1 | its catalog price |
| Existing viss product, 25 kyattha | 0.25 | KYATTHA | 25 | 0.25 x its catalog price |

original proportional amount is product price x exact qty; existing discounts then apply. For 6000.03 x 0.125 the existing money rounding yields 750.00. Fractional pricing requires no override permission. Custom prices and customLineTotal continue through the existing permission policy; pyi is not automatically added to weight-only custom-total eligibility.

## Checkout and receipt responses

POST returns the existing compact ReceiptResponse (IDs/time below are illustrative):

```json
{"id":128,"receiptNo":"R-20261215090000000-7dc9d7fa-55b0-4f7a-a3e1-01982b47a1fa","status":"COMPLETED","grandTotal":750,"createdAt":"2026-12-15T09:00:00Z"}
```

GET /api/pos/receipts/{receiptNo} returns ReceiptListResponse, including these exact fields. Nullable identity/address/time fields depend on the authenticated shop; timestamps retain the service's existing serialization.

```json
{
 "id":128,"receiptNo":"R-20261215090000000-7dc9d7fa-55b0-4f7a-a3e1-01982b47a1fa","staffId":null,"staffName":null,"staffRole":null,
 "paymentMethod":"CASH","subtotal":750,"taxAmount":0,"discountPercent":0,"grandTotal":750,"cashGiven":1000,"changeAmount":250,
 "shopId":10,"shopCode":"S10","shopName":"Binhlaig","shopAddress":null,
 "createdByUserId":7,"createdByStaffId":null,"createdByUsername":"owner","createdByName":"Owner","createdByRole":"ADMIN",
 "voidedAt":null,"voidedByUserId":null,"voidedByStaffId":null,"voidReason":null,"status":"COMPLETED","createdAt":"2026-12-15T09:00:00Z",
 "items":[{
  "id":129,"productId":"23","barcode":null,"sku":"RICE","productName":"Rice",
  "qty":0.125,"price":6000,"originalUnitPrice":6000,"priceOverridden":false,
  "priceOverrideUserId":null,"priceOverrideStaffId":null,"priceOverriddenAt":null,
  "customLineTotal":null,"normalLineTotal":750,"effectiveUnitPrice":6000,"priceDifference":0,
  "saleUnit":"cup","saleQuantity":1,"stockUnit":"ပြည်","saleUnitLabel":"နို့ဆီဘူး","conversionFactorSnapshot":0.125,
  "discountPercent":0,"taxable":true,"lineTotal":750,"unitCostAtSale":null,"costOfGoodsSold":null,"grossProfit":null
 }]
}
```

The existing service normalizes persisted saleUnit to lowercase (stock, kyattha, cup); request identifiers are case insensitive. qty is already the stockQuantity snapshot; no competing stockQuantity field is added. New stockUnit, saleUnitLabel and conversionFactorSnapshot fields are stored on each item. CUP factor is 0.125, kyattha-to-viss factor 0.01, base factor 1. Historical rows have null new metadata and must retain their original display fallback. Current configuration must never reinterpret historical receipts. Daily/monthly revenue, payment summaries and existing monetary amounts are unchanged.

Render CUP using saleQuantity and saleUnitLabel. Render STOCK using qty and stockUnit (optionally localize 0.5 pyi as half-pyi). Show up to three quantity decimals without reducing 0.125 to 0.13. Format MMK separately.

## Stock, reversals and purchases

25.000 - 0.125 = 24.875. Eight separate one-can sales leave 24.000. Reversing one restores 24.125. The existing DELETE /api/pos/receipts/{receiptNo} void flow restores each original exact qty, maintains audit fields, and retains its date/role/factory restrictions. Reversal does not depend on current CUP activation. Existing reversal inventory-cost invalidation remains unchanged.

All mutations retain the ledger equation remaining = totalStock - soldQuantity + stockCorrection. Shop/request advisory locks and product write locks remain, as do receipt/stock atomic transactions. Identical checkout request-ID retries return the original response without another deduction; reusing an ID for a different payload returns conflict. Combined demand is checked while products are locked, and individual sale restrictions are checked before aggregation.

Purchase APIs and DTOs remain unchanged. A pyi purchase Item uses quantity=10.125, purchaseUnit=pyi, calculationMode=TOTAL_PRICE, totalPrice=50625 (omit unitCost). Stored purchaseQuantity and stockQuantity are both 10.125; lineSubtotal remains exactly 50625. UNIT_COST instead uses unitCost=5000 and omits totalPrice. Existing conversion factors are separate acquisition conventions and must produce a representable stock quantity. Pyi aliases are equivalent base purchase units. Non-pyi purchase quantities retain their earlier validation. Average inventory cost remains eight decimals and uses acquisition value, never retail price. Partial returns and full reversals use exact three-decimal stored stock quantities. Full reversal retains the existing requirement of a confirmed purchase without previous returns; finish partially returned purchases through ordinary return requests. Supplier payments, refunds, optimistic versions and request IDs retain their contracts.

## Errors and compatibility

| Status/code | Meaning |
|---|---|
| 400 INVALID_SALE_QUANTITY | Nonpositive, excessive precision/magnitude, invalid unit or inconsistent metadata |
| 400 INVALID_SALE_CONVERSION | Non-pyi product or unsupported eight-can configuration |
| 400 INVALID_PURCHASE_QUANTITY | Invalid acquisition/returned quantity or unrepresentable stock conversion |
| 400 INVALID_CUSTOM_PRICE | Existing custom-price validation |
| 403 PRICE_OVERRIDE_NOT_ALLOWED | Existing override permission policy |
| 409 PRICE_TOTAL_MISMATCH | Supplied expected money disagrees with backend |
| 409 INSUFFICIENT_STOCK | Combined checkout exceeds availability |
| 409 request-ID conflict | Existing ID used for different payload; existing generic stock response shape |
| 401/403 | Existing authentication, owner, plan or feature restriction |
| 404 | Product not found in authenticated shop |

Stock precision errors retain the existing generic BAD_REQUEST response; no new stock error envelope is introduced. Existing clients need no new fields for ordinary sales. New receipt metadata is nullable and product conversion metadata is additive.

## Sanlinns/binhlaig-shop handoff

The frontend repository has not been modified here. The named paths below are the requested integration targets; this backend contract is definitive. Review their current implementations before editing.

| Frontend area | Required change |
|---|---|
| lib/product-units.ts | Recognize pyi aliases separately from viss and pieces; consume supportedQuantityPrecision and saleConversion |
| lib/pos/types.ts | Add optional product conversion and nullable receipt snapshots; keep qty and string productId |
| lib/pos/sale-weight.ts | Preserve 100 kyattha/viss and five-kyattha minimum; add a separate pyi path, with CUP only when configured |
| POS cart calculation utilities | Use quantity milli-units and money minor units; retain exact stock quantities and existing discount rounding boundaries |
| lib/pos/server.ts | Forward qty, saleUnit, saleQuantity unchanged; preserve requestId across retries |
| components/pos/ProductSaleDialog.tsx | Offer whole/fractional pyi; show configured can label and conversion; disallow fractional cans |
| components/pos/MiniShopPOS.tsx | Keep display quantity separate from actual stock deduction and custom pricing permissions |
| app/api/pos/checkout/route.ts | Continue proxying POST /api/pos/receipts; preserve error codes, expected totals and retry identity |
| POS receipt rendering | Read stored metadata; render 0.125 accurately; retain fallback for historical null fields |
| CreateProductForm.tsx | Permit three decimal opening stock only for pyi; keep master selection/image inheritance |
| ProductMasterDashboard.tsx | Permit pyi unit through existing master API; activate CUP on each product with owner endpoint |
| Purchase quantity utilities | Allow exact pyi milli-units; preserve TOTAL_PRICE input rather than recomputing from rounded cost |
| Inventory stock-in form | Use three decimals for pyi; existing unit precision otherwise |
| Inventory stock adjustment form | Signed pyi milli-units, existing reason/request-ID requirements |

Use fixed-point **BigInt** internally: quantity scale 1000; money scale 100. Parse decimal input text exactly; reject excess nonzero digits rather than rounding. 0.125 pyi = 125 quantity units; half pyi = 500; 1.5 = 1500. One can maps to 125 quantity units from supplied conversion metadata (do not infer a convention from unit name alone). Kyattha-to-viss maps one kyattha to 10 quantity units, with minimum 50. Whole pieces require multiples of 1000. Non-pyi two-decimal stock input requires multiples of 10. For a positive undiscounted line, priceMinor x quantityMilli / 1000 is rounded HALF_UP to minor money units at the line boundary; apply discounts at the same existing backend boundary, not by prematurely rounding unit prices or quantities. For example 600000 x 125 / 1000 = 75000 minor money units. Serialize BigInt as decimal JSON numbers using a decimal-safe encoder (native JSON.stringify does not encode BigInt); do not serialize raw BigInt. Backend totals remain authoritative.

## Local migration and verification

V73__support_pyi_fractional_inventory_quantity.sql widens 15 quantity columns only: products product_quantity_amount to numeric(13,3); its five stock ledger totals to numeric(20,3); stock_movements quantity_delta/balance_before/balance_after to numeric(20,3); pos_receipt_items qty to numeric(13,3), sale_quantity to numeric(15,3); purchase_items purchase_quantity/stock_quantity and purchase_return_items/purchase_cost_initializations stock_quantity to numeric(13,3). Money columns and prior migrations are unchanged. Existing constraints and integer capacities are retained. There are no separate mini-shop transfer/correction tables; adjustments are the stock ledger. Factory warehouse/base quantity columns already have separate precision and remain unchanged. Restaurant quantities stay integer.

For a local copy only: back up the database, stop local writers, verify the JDBC URL points to that copy, then start the application with its existing Flyway configuration. Flyway applies V73 transactionally after V72. Do not edit old migrations, use ddl-auto=create, reset stock or run this against production. Type changes can take table locks; test the upgrade on representative restored data before scheduling a production change through the normal deployment process.

Tests use disposable PostgreSQL 16 databases with explicit STOCK_TEST_URL, PURCHASE_TEST_URL, CATALOG_TEST_URL and COSTING_TEST_URL; their database names are guarded. No .env database is used. Windows commands: .\mvnw.cmd clean test; .\mvnw.cmd -DskipTests package; git diff --check. Environment-gated suites without their isolated database variables are skipped, not passes. See pos-rice-unit-verification.md for executed results and file inventory.
