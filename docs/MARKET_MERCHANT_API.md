# Market merchant API

All routes use the existing **POS** `Authorization: Bearer <POS access JWT>` and persistent session validation. The principal must resolve to a current USER with `Role.ADMIN` in its authoritative database shop. Staff, CASHIER, customer/catalog assertions and global super-admin strings do not qualify. Client-supplied shop IDs never select a tenant. Existing POS authentication blocks suspended/expired sessions before controllers. Existing merchant feature guards still apply.

## Register and retrieve

```http
GET /api/market/merchant/store
Authorization: Bearer <POS access JWT>
```

200 returns the storefront below, or 404 if the owner has not registered one.

```http
POST /api/market/merchant/store
Authorization: Bearer <POS access JWT>
Content-Type: application/json

{"name":"Binhlaig Yangon","slug":"binhlaig-yangon","currency":"MMK","description":"Groceries","logoUrl":null,"coverImageUrl":null,"deliveryEnabled":true,"pickupEnabled":true}
```

201:

```json
{"id":"1","shopId":"8967","slug":"binhlaig-yangon","name":"Binhlaig Yangon","description":"Groceries","logoUrl":null,"coverImageUrl":null,"currency":"MMK","status":"ACTIVE","published":false,"deliveryEnabled":true,"pickupEnabled":true}
```

Name, slug and currency are required on creation. Name max 180, slug max 80, description max 2000, image URLs max 512 characters. Slugs must already be normalized lowercase ASCII letters/digits separated by single hyphens. Uppercase, spaces and leading/trailing/repeated hyphens return 400. Globally unique slugs are enforced under concurrency. Currency is MMK, JPY or THB and must agree with POS region/settings. Images accept HTTPS URLs or `/uploads/` paths; upload files using the existing authorized POS image workflow.

## Edit the current store

```http
PATCH /api/market/merchant/store
Authorization: Bearer <POS access JWT>
Content-Type: application/json

{"description":"Fresh groceries every day","pickupEnabled":false,"logoUrl":"https://cdn.example.com/store-logo.webp"}
```

200 returns the complete storefront. The same fields as registration are editable. Omitted or null fields are preserved; an empty description/logo/cover string clears that field. Empty name or slug is invalid. Status and published are not writable through this route. An edited slug changes the public route immediately; update frontend links and invalidate caches. Store publication state is preserved by edits.

## Store publication

```http
PATCH /api/market/merchant/store/publication
Authorization: Bearer <POS access JWT>
Content-Type: application/json

{"published":true}
```

200 returns the complete storefront with `published:true`. Send `{"published":false}` to hide it. Store must be ACTIVE and POS-eligible before publishing. Publication does not automatically publish products. Unpublication changes only online visibility and leaves original products and stock intact. Database state/audit updates are transactional.

## POS products and online publication

```http
GET /api/market/merchant/products?page=0&size=24&search=Rice
Authorization: Bearer <POS access JWT>
```

200:

```json
{"items":[{"id":"23","name":"Rice","price":6000,"unit":"ပြည်","category":"FOOD","imagePath":"/uploads/products/rice.webp","published":false}],"page":0,"size":24,"totalElements":1,"totalPages":1}
```

This route lists the current tenant's nondeleted products, including unavailable/unpublished products; no registered store is required for browsing. It intentionally excludes internal POS fields. Default page 0/size 24; size 1–100, page 0–100000, search max 120, literal case-insensitive name search. Stable numeric product-ID ordering. Empty results contain `items:[]`, zero totals.

```http
PUT /api/market/merchant/products/23/publication
Authorization: Bearer <POS access JWT>
Content-Type: application/json

{"published":true}
```

200:

```json
{"productId":"23","published":true}
```

The product must belong to the authenticated tenant, have stock, valid unit/price, be available for sale and not deleted. Another tenant's product returns 404. Unpublish with `{"published":false}`; unpublication also works for previously deleted/unavailable products. Neither operation changes POS stock. Repeated PUT updates the same unique publication. A product may be prepared as published while the store is unpublished, but remains publicly hidden until the store is published and eligible.

Missing/invalid Boolean `published` returns 400. Store/slug conflicts return 409; ineligible permissions/features return 403; no registered store returns 404. All operations record actor/tenant/action in `market_audit_events`. See [setup error contract](MARKET_MULTIVENDOR_SETUP.md#api-and-errors).
