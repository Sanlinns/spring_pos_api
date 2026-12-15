# Product Category and Product Master API

## Verified repository and scope

Inspected branch `main`, HEAD `1371a9b94b603fd9acb69e679306269a791107fc` (`update product`). Fetched `origin/main` before implementation; it matched HEAD (0 commits ahead/behind). The initial working tree was clean. Migration history contained V1–V71; the new migration is **V72__product_category_and_master.sql**. Existing migrations were not changed. No merge, push, deployment, production migration, legacy-product backfill or automatic catalog merge was performed.

The application uses Java 21/Spring Boot 3.5.10, JPA/PostgreSQL, JWT plus persistent sessions and AccountContextService. ProductService already owns product creation, stock initialization, creator audit and plan-limit checks. Purchases/stock/POS own actual inventory, moving-average costs and sale snapshots. Catalog services are separate JPA modules and never create products, purchases, payments, stock movements or receipts. The shared StockRequestService is used only for its transaction-scoped shop advisory lock during catalog mutations.

Workflow: create a category → create a reusable master → select a master in the existing Create Product form → enter the actual SKU/barcode/selling price/opening quantity/discount/note → POST the existing product endpoint with productMasterId. Master definitions are not sellable inventory. POS, purchases, receipts and stock continue to use the saved **product ID**, not a master ID.

## Data and concurrency model

`shops → product_categories → product_masters → products`, with one shop per category/master and many actual products per master. Categories and masters have shop-scoped composite identity keys. Composite foreign keys enforce matching shop IDs at category/master and master/product boundaries. Products gain exactly one nullable column, `product_master_id`, plus a composite FK, a shop-presence CHECK and `(shop_id,product_master_id)` index. Legacy products keep null master IDs. Existing IDs, names, SKU/barcodes, stock balances, valuations and receipt/purchase foreign keys are not rewritten.

Category codes are trimmed/uppercased and unique within a shop. Names are unique using PostgreSQL `lower(btrim(name))`, including inactive categories. Category codes may change only before any master or product snapshot uses them; legacy product category matching is trimmed/case-insensitive. Codes remain reserved after deactivation. Category names/descriptions can change without changing existing product snapshots.

Master uniqueness is `(shop_id,category_id,lower(btrim(product_name)),lower(btrim(unit)))`, including inactive masters. Different categories/default units can distinguish otherwise identical names. This normalization is trim/case folding; it does not merge Unicode normalization forms, unit aliases or physically equivalent units. Reactivate/edit the existing definition instead of recreating an inactive duplicate.

All catalog mutations and all product creates acquire the existing shop advisory transaction lock before resource/product writes. This serializes category deactivation, master creation/reassignment/deactivation and product creation with the existing inventory lock order. Master PUT additionally requires the current optimistic `version`; stale versions receive 409. Database unique constraints independently protect duplicate definitions. No new purchase/POS idempotency mechanism is introduced or changed.

## Authentication and permissions

Use `Authorization: Bearer <existing-owner-access-token>`. Existing JwtAuthFilter validates the token, persistent session, account and shop. **All category/master endpoints are owner-only in this release**, including reads. SecurityConfig checks ROLE_ADMIN before controller binding, and services independently call `accounts.requireOwner(authentication)`. The actual owner role is ADMIN; a STAFF principal labelled ADMIN is still rejected. Cashiers/staff do not gain catalog management permission. No new authentication provider or permitAll matcher was added.

Every catalog service operation enforces PRODUCTS through ShopFeatureService and the existing subscription/shop access check through PlanLimitService. Master-based product creation enforces these guards and the existing actual-product quota. Catalog definitions do not consume actual-product quota. Ownership, creator IDs and shop IDs come from authenticated context; request ownership fields are not used. All resource lookups and searches are shop-scoped; foreign-shop and missing IDs return the same 404. Default public `/uploads/**` serving is unchanged.

## Endpoints

| Method | Path | Request/result |
| --- | --- | --- |
| GET | `/api/product-categories` | Spring Page of category responses |
| GET | `/api/product-categories/{id}` | Category, including inactive definitions |
| POST | `/api/product-categories` | JSON create; 201 category |
| PUT | `/api/product-categories/{id}` | JSON update; 200 category |
| DELETE | `/api/product-categories/{id}` | Deactivate; 200 category |
| PATCH | `/api/product-categories/{id}/availability` | JSON active flag; 200 category |
| GET | `/api/product-masters` | Spring Page of master/category DTOs |
| GET | `/api/product-masters/{id}` | Master with category information, including inactive definitions |
| POST | `/api/product-masters` | Multipart create; 201 master |
| PUT | `/api/product-masters/{id}` | Multipart replacement/update; 200 master |
| DELETE | `/api/product-masters/{id}` | Deactivate; 200 master |
| PATCH | `/api/product-masters/{id}/availability` | JSON active flag; 200 master |
| POST | `/api/products` | Existing multipart create; **200** existing product DTO plus productMasterId |
| PUT | `/api/products/{id}` | Existing product update; preserves master relationship |

Lists accept `page=0`, `size=20` (1–100), `search`, `active=true` by default. `active=false` requests inactive definitions. Category search covers code/name; master search covers master name and category code/name, including Burmese. Master lists also accept `categoryId`; an inaccessible category filter returns 404. Default master lists include only active masters in active categories. For inactive lists, the category need not be active. Sort is ID descending, which is stable and deterministic. Product master pages project the category information in the database query; product lists use scalar master IDs and introduce no master lookup/N+1 queries.

Responses are direct objects, not wrapped in `data`. Pages contain `content,totalPages,totalElements,number,size,numberOfElements,first,last,empty,sort,pageable`. Complete TypeScript contracts: [product-master-contract.ts](product-master-contract.ts). Exact isolated-service fixture responses: [product-master-api-examples.json](product-master-api-examples.json). Those examples are not seeded production records or live JWT-authenticated captures.

## Category requests and responses

POST body:

```json
{"code":" vegetable ","name":"ဟင်းသီးဟင်းရွက်","description":"Vegetables","active":true}
```

Required: nonblank code/name. Code maximum 64, name 120, description 1000. Creation active defaults to true for omitted/null values. Codes are validated again after uppercasing to catch Unicode uppercase expansion. Names support Unicode. PUT requires name; optional code preserves the current code when omitted, description omitted/null clears it, and active omitted/null preserves current availability. Used-code edits receive 409. All deactivation paths reject with 409 PRODUCT_CATEGORY_IN_USE while any active master references the category. Deactivate/reassign the masters first; sellable products are never deactivated automatically.

PATCH availability body (also used for masters):

```json
{"active":true}
```

Category response shape (IDs/timestamps below are illustrative; exact fixture values are in the response artifact):

```json
{
  "id":1,"shopId":10,"code":"VEGETABLE","name":"ဟင်းသီးဟင်းရွက်",
  "description":"Vegetables","active":true,"createdByUserId":1,
  "createdAt":"2026-12-14T15:00:00Z","updatedAt":"2026-12-14T15:00:00Z"
}
```

DELETE/PATCH return the same full response shape with active changed; DELETE does not physically delete a category. Reactivation is allowed subject to ordinary owner/feature/subscription guards.

## Master multipart requests and responses

POST required text parts: `productName`, `categoryId`, `unit`. Optional: `productType` (DRINK/FOOD/SNACK/OTHER, default OTHER), `note` (maximum 2000), `image` (file). Product name is trimmed/nonblank, maximum 255. Unit is trimmed/nonblank, at most 30 Unicode code points using the existing product convention. Category must exist in the same shop and be active. New masters are active. No SKU, barcode, price or quantity is accepted as master inventory data.

Omit optional multipart parts for undefined/null values; do not send the literal string `"null"` for an enum or ID.

```text
productName = ကြက်သွန်နီ
categoryId = 1
unit = ပိဿာ
productType = OTHER
note = Optional catalog note
image = optional JPEG/PNG/WebP file
```

PUT requires `productName`, `categoryId`, `unit`, **`version`**. Optional productType preserves its current value; omitted/null note clears note. Omit image to preserve the old image reference. `removeImage=true` clears the reference. A nonempty replacement file plus removeImage=true is rejected. Updates/reassignment require an active same-shop target category; they never synchronize existing products. Use availability endpoints to deactivate/reactivate; reactivation requires an active same-shop category.

```json
{
  "id":12,"shopId":10,"productName":"ကြက်သွန်နီ","unit":"ပိဿာ",
  "categoryId":1,"categoryCode":"VEGETABLE","categoryName":"ဟင်းသီးဟင်းရွက်",
  "productType":"OTHER","imagePath":null,"note":null,"active":true,"version":0,
  "createdAt":"2026-12-14T15:00:00Z","updatedAt":"2026-12-14T15:00:00Z"
}
```

DELETE changes active only. Products already referencing that master continue working in POS/Purchase/Inventory; new product creation from it is blocked. Inactive duplicate definitions remain reserved. No hard-delete endpoint exists.

## Existing product creation: both modes

Legacy request remains multipart with existing names and HTTP 200:

```text
sku = ONION-LEGACY
product_name = ကြက်သွန်နီ
product_price = 19500
product_quantity_amount = 0
barcode = optional existing-format barcode
category = VEGETABLE
unit = ပိဿာ
product_type = OTHER
product_discount = 0
note = Optional retail note
image = optional product-specific file
```

Required legacy parts remain sku, product_name, product_price. Name is now conditionally validated because it can be omitted only in master mode; blank/missing legacy names still receive 400. Existing type alias/fallback behavior and product-specific image handling remain. Omitted stock and discount still default to zero. No opening cost is inferred from selling price.

Master mode adds **only** the optional `productMasterId` selector to the existing form:

```text
productMasterId = 12
sku = ONION-RED-LOOSE
barcode = ONION-LOOSE-001
product_price = 19500
product_quantity_amount = 0
product_discount = 0
note = Optional retail note
image = optional product-specific replacement
```

Omit product_name/category/unit/product_type entirely: server resolves the same-shop active master and active category, then copies name, category **code**, unit, type and image into the existing Product. Supplied nonblank name/category/unit must match the selected default after trimming (case-sensitive); supplied type must match. Blank derived text is treated as omitted. `product_type` and `productType` must agree if both supplied. Arbitrary unit overrides are rejected, including a physically equivalent but differently spelled unit; use the selected default in this release. Unsupported ownership/categoryId/image-path fields are never used to set ownership or image references.

The existing ProductService creation workflow runs once, with its plan limit, audit, legacy NOT NULL name, stock initialization and opening movement. ProductMasterId is copied into the scalar FK field. Existing create overloads and ProductResponse constructor remain source-compatible; existing JSON fields are unchanged and only nullable `productMasterId` is added. Master name/category ID are available from the selection DTO rather than per-product live joins.

Image precedence: nonempty product-specific upload → selected master image reference → null. The browser never downloads/re-uploads the master image and cannot provide a filesystem path or external image URL. Editing a master/category later does not change product snapshots, SKU/barcode, selling price, unit, stock, valuation or historical purchase/receipt snapshots. Existing PUT /api/products/{id} preserves product_master_id and does not support implicit reassignment. Existing authorized product unit/stock safety rules remain unchanged. Display product.product_name/category/unit for an existing product, not the current values of its master.

The existing SKU database constraint is global; this release does not rewrite it or existing SKU values. Master-mode creates reject an already-used same-shop barcode (including soft-deleted product history) under the shop lock. **Legacy barcode storage is indexed but not database-unique**; this change does not silently add a unique index that could fail on existing duplicate data or change legacy update behavior. Existing legacy barcode behavior remains a known compatibility limitation, not a new catalog identity key.

Multiple products may reference one master, each with its own actual inventory, SKU/barcode and price. This release always uses the selected master unit. A future packed variant needs explicit validated unit/repacking support (or a separate pack-unit master today). No automatic stock sharing, bulk-to-pack conversion, yield/waste accounting or cost transfer is implemented. Those require an explicit atomic transaction and linked inventory ledger; neither category nor master creation can manufacture packed stock.

## Image validation and lifecycle

FileStorageService and its existing upload root (`app.upload.dir`) and server-generated UUID `/uploads/products/...` URLs are reused. JPEG/JPG, PNG and WebP are accepted with matching extension/MIME and **decoded content**; maximum file size remains 5 MB and total multipart request limit 6 MB. Decoded images are limited to 40 million pixels. Invalid/truncated files, disguised content, unsupported SVG/GIF files and conflicting remove/replace operations are rejected. A [TwelveMonkeys ImageIO WebP decoder](https://github.com/haraldk/TwelveMonkeys) is included so WebP no longer passes on its 12-byte signature alone. No external storage service or image download is used.

Original filenames never determine storage paths. New files are removed on copy failure, and catalog/master-mode product uploads register transaction rollback cleanup. Storage failure returns a sanitized error. Old image files are deliberately retained after replacement/removal/deactivation because existing product snapshots may reference them. Product soft-delete never deletes shared master images. Unreferenced historical files require a future reviewed garbage-collection operation; failed rollback cleanup is best-effort and logs a generic warning without exposing paths to API clients.

## Errors

The existing envelope is retained: `timestamp,status,code,error,message,path`, plus `fieldErrors:[{field,message}]` for Bean Validation. Missing authentication is JSON 401; authenticated unauthorized roles/accounts are 403. Resource IDs from another shop are indistinguishable from missing IDs (404).

| HTTP | Code | Meaning |
| --- | --- | --- |
| 400 | VALIDATION_ERROR | Missing/blank/oversized DTO fields, including master PUT version |
| 400 | INVALID_REQUEST / BAD_REQUEST | Malformed parameters/JSON, unsupported Content-Type, or missing legacy product fields |
| 400 | INVALID_PRODUCT_MASTER / INVALID_PRODUCT_UNIT | Invalid catalog fields or unit |
| 400 | PRODUCT_MASTER_FIELD_MISMATCH | Supplied defaults/type aliases conflict with master |
| 400 | INVALID_PRODUCT_IMAGE | Invalid/oversized image or conflicting image operations |
| 400 | INVALID_PRODUCT_DATA | Product database field constraints rejected input |
| 404 | PRODUCT_CATEGORY_NOT_FOUND / PRODUCT_MASTER_NOT_FOUND | Missing same-shop resource |
| 409 | PRODUCT_CATEGORY_DUPLICATE / PRODUCT_MASTER_DUPLICATE | Normalized identity already reserved |
| 409 | PRODUCT_CATEGORY_IN_USE | Active masters block deactivation, or used code edit |
| 409 | PRODUCT_CATEGORY_INACTIVE / PRODUCT_MASTER_INACTIVE | Ineligible selection/reactivation |
| 409 | PRODUCT_MASTER_VERSION_CONFLICT / CONCURRENT_UPDATE | Stale/concurrent edit |
| 409 | PRODUCT_SKU_DUPLICATE / PRODUCT_BARCODE_DUPLICATE / PRODUCT_IDENTITY_CONFLICT | Product identity conflict |
| 403 | FEATURE_DISABLED | PRODUCTS not enabled |
| 503 | IMAGE_STORAGE_UNAVAILABLE | Image could not be stored |
| 500 | INTERNAL_SERVER_ERROR | Sanitized unexpected catalog failure |

Existing subscription/quota guards retain their current response conventions. SQL, rejected values, internal paths, tokens and stack traces are not added to catalog API error bodies. Duplicate constraints caused by concurrent writes are translated into the same conflict codes as ordinary duplicates.

## Next.js integration example

Import the types from [product-master-contract.ts](product-master-contract.ts). The exact category/master/product/page response shapes used here are captured in [product-master-api-examples.json](product-master-api-examples.json).

```ts
import type { ProductCategory, ProductMaster, ProductMasterPage, ProductResponse } from './product-master-contract';

export async function createCatalogProduct(apiBase: string, accessToken: string): Promise<ProductResponse> {
async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  headers.set('Authorization', `Bearer ${accessToken}`); // existing session access token
  const response = await fetch(`${apiBase}${path}`, { ...init, headers });
  if (!response.ok) throw await response.json();
  return response.json() as Promise<T>;
}

const category = await api<ProductCategory>('/api/product-categories', {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ code: 'VEGETABLE', name: 'ဟင်းသီးဟင်းရွက်' }),
});
const masterForm = new FormData();
masterForm.set('productName', 'ကြက်သွန်နီ');
masterForm.set('categoryId', String(category.id));
masterForm.set('unit', 'ပိဿာ');
// if (masterImage) masterForm.set('image', masterImage);
const createdMaster = await api<ProductMaster>('/api/product-masters', { method: 'POST', body: masterForm });

const page = await api<ProductMasterPage>('/api/product-masters?page=0&size=20&active=true');
// Render page.content and use totalPages/totalElements for server-side pagination.
const selected = await api<ProductMaster>(`/api/product-masters/${createdMaster.id}`);
// Display selected.productName/categoryCode/categoryName/unit/productType/imagePath as defaults.
// When editing the master, send selected.version and refresh it after each mutation.

const productForm = new FormData();
productForm.set('productMasterId', String(selected.id));
productForm.set('sku', 'ONION-RED-LOOSE');
productForm.set('barcode', 'ONION-LOOSE-001');
productForm.set('product_price', '19500');
productForm.set('product_quantity_amount', '0');
productForm.set('product_discount', '0');
productForm.set('note', 'Retail product');
// if (productImage) productForm.set('image', productImage); // overrides inherited reference
const product = await api<ProductResponse>('/api/products', { method: 'POST', body: productForm });
// POS/Purchase/Stock use product.id. Never substitute selected.id.
// product.productMasterId records provenance; product.product_name/unit/category are snapshots.
return product;
}
```

The browser generates the multipart boundary. **Do not manually set Content-Type for FormData.** Add category/master management screens, active paginated master selection, readonly derived defaults, explicit image remove/replace controls and master-version handling. Preserve the legacy manual-create option when no master is selected. Handle 401/403/409 explicitly and map fieldErrors to the form rather than converting failures into empty successful selections.

## Applying V72 safely

1. Review the diff and back up the existing database through the normal release process. Verify Flyway through V71 is applied and healthy; do not edit migration checksums or use repair to conceal mismatches.
2. Run the documented isolated tests/build below. Test the migration on a restored non-production copy with existing rows and account for PostgreSQL FK/index/table locks.
3. Stop writers for the schema change according to the existing deployment procedure. Keep `ddl-auto=none`; deploy this backend with V72 available to the existing Flyway startup process.
4. Apply V72 once through that approved deployment. It adds empty catalog tables and a nullable relationship; it does not backfill, merge, rename, delete or revalue any product.
5. Verify categories/masters are empty initially, existing products still have null productMasterId, and existing product/POS/Purchase operations work before enabling the new frontend screens.

No production migration was run during implementation. Do not run the new application against production merely to try the endpoints before this release step. No new application secrets, runtime database or external storage configuration is required.

For the approved release operator, after backup/maintenance and with the existing secure datasource/JWT environment already loaded, the packaged application applies the pending Flyway migration on startup:

```powershell
java -jar target/pos-0.0.1-SNAPSHOT.jar --spring.flyway.enabled=true --spring.jpa.hibernate.ddl-auto=none --app.admin.bootstrap-enabled=false
```

This command is a deployment instruction, not a command executed during this task. Confirm Flyway records V72 successfully before enabling the frontend. If an application rollback is needed, retain the additive schema and catalog records; do not drop tables or clear master IDs as an automatic rollback.

## Verification and file manifest

### Actual test and build results (2026-12-15, Asia/Tokyo)

All databases below existed only in a newly created disposable PostgreSQL 16 container on loopback port 15439, with no application data mounts. Production/application database migrations were not run, and no real records were inserted, reset or deleted.

The Maven wrapper clean run used these explicit test variables:

```powershell
$env:CATALOG_TEST_URL='jdbc:postgresql://127.0.0.1:15439/catalog_test'
$env:PURCHASE_TEST_URL='jdbc:postgresql://127.0.0.1:15439/purchase_test'
$env:STOCK_TEST_URL='jdbc:postgresql://127.0.0.1:15439/stock_test'
$env:SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE='4'
.\mvnw.cmd clean test '-Dspring.test.context.cache.maxSize=4'
```

Result: **775 discovered, 510 passed, 0 failures, 0 errors, 265 skipped; BUILD SUCCESS**. This includes all 26 new catalog/image/selection tests. Actual PostgreSQL tests in this run: 13 catalog tests (12 service/concurrency/snapshot tests plus actual Flyway V72 migration/history/legacy-data preservation), 25 purchase tests (24 integration plus one migration), and 38 stock/receipt tests (30 integration, six stock migrations, two receipt-void migrations). Ordinary product creation/update/soft-delete/availability, POS/receipts, factory and authorization tests also ran. Skipped counts refer to other opt-in suites, not successful executions.

Additional real Factory checkout regressions were run with:

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://127.0.0.1:15439/costing_test'
.\mvnw.cmd '-Dtest=FactoryCheckoutSpringPostgresTest,FactoryCheckoutPostgresTest' test
```

Result: **20 executed, 20 passed, 0 failures/errors/skipped; BUILD SUCCESS** (15 Spring checkout/stock tests plus five JDBC checkout tests). The first additional run exposed five setup errors in the older JDBC fixture at V56 because its factory-only V35 baseline had no login_sessions table. Its migration target is now explicitly V55, matching the factory schema it supplies. All business assertions remain unchanged. The Spring factory fixture already selects its appropriate factory/receipt migration subset. V72 is independently tested using Flyway against a populated schema; production migration ranges were not restricted. Other opt-in database suites, including the full-application smoke test, were not enabled; no claim is made that all database suites or a live frontend session were exercised.

`.\mvnw.cmd -DskipTests package` completed with **BUILD SUCCESS**, producing `target/pos-0.0.1-SNAPSHOT.jar`. The test phase was intentionally skipped by this packaging command after the clean test run above. There were no outstanding compilation or packaging errors. The new WebP dependency initially required permission to populate Maven's ordinary dependency cache; the authorized download and subsequent builds completed. `git diff --check` passed. The final diff was reviewed for unrelated runtime changes; no purchase/POS calculation files or older migrations were modified.

New coverage includes category normalization/duplicates/Unicode pagination, master uniqueness/category/type/unit checks, owner/staff/feature/subscription guards, active filtering, deactivation/reassignment eligibility, master version conflicts, multipart binding, legacy creation, master-derived snapshots, zero opening stock, quota/SKU/barcode checks, exactly-once stock initialization, image inheritance/override/removal/rollback cleanup, decoded WebP/PNG validation, preserved soft-deleted shared images, and concurrent duplicate/deactivation/product-creation races. Exact new service responses are in [product-master-api-examples.json](product-master-api-examples.json).

No Next.js source repository was modified and no production owner JWT was supplied for a live HTTP capture. The provided frontend contract/example is ready for the frontend integration step. Legacy barcode non-uniqueness, owner-only catalog reads, retained historical image files and future repacking are the intentional limitations described above.

### Existing files modified

- `pom.xml`
- `src/main/java/com/binhlaig/pos/common/GlobalExceptionHandler.java`
- `src/main/java/com/binhlaig/pos/config/SecurityConfig.java`
- `src/main/java/com/binhlaig/pos/modules/product/Product.java`
- `src/main/java/com/binhlaig/pos/modules/product/ProductController.java`
- `src/main/java/com/binhlaig/pos/modules/product/ProductRepository.java`
- `src/main/java/com/binhlaig/pos/modules/product/ProductService.java`
- `src/main/java/com/binhlaig/pos/modules/product/dto/ProductResponse.java`
- `src/main/java/com/binhlaig/pos/storage/FileStorageService.java`
- `src/test/java/com/binhlaig/pos/factory/costing/FactoryCheckoutPostgresTest.java`

### Files created

- `docs/product-master-api-examples.json`
- `docs/product-master-api.md`
- `docs/product-master-contract.ts`
- `src/main/java/com/binhlaig/pos/modules/productcategory/CatalogAccess.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/CatalogException.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/CatalogRules.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/ProductCategory.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/ProductCategoryController.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/ProductCategoryRepository.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/ProductCategoryService.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/dto/CatalogAvailabilityRequest.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/dto/ProductCategoryCreateRequest.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/dto/ProductCategoryResponse.java`
- `src/main/java/com/binhlaig/pos/modules/productcategory/dto/ProductCategoryUpdateRequest.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/CatalogImages.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/ProductMaster.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/ProductMasterController.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/ProductMasterRepository.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/ProductMasterService.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/dto/ProductMasterCreateRequest.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/dto/ProductMasterResponse.java`
- `src/main/java/com/binhlaig/pos/modules/productmaster/dto/ProductMasterUpdateRequest.java`
- `src/main/resources/db/migration/V72__product_category_and_master.sql`
- `src/test/java/com/binhlaig/pos/modules/productmaster/CatalogAccessTest.java`
- `src/test/java/com/binhlaig/pos/modules/productmaster/CatalogApiTest.java`
- `src/test/java/com/binhlaig/pos/modules/productmaster/CatalogMigrationTest.java`
- `src/test/java/com/binhlaig/pos/modules/productmaster/CatalogPostgresTest.java`
- `src/test/java/com/binhlaig/pos/modules/productmaster/ProductMasterSelectionApiTest.java`
- `src/test/java/com/binhlaig/pos/storage/ProductImageStorageTest.java`

Suggested commit message: `feat: add shop-scoped product categories and master catalog`.
