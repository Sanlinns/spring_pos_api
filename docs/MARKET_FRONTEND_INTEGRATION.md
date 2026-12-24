# Frontend integration contracts

## Required binhlaig-shop changes

Add an Online Store screen under the existing owner/admin session. Use the existing POS access token and existing refresh/session handling. Do not introduce Better Auth here.

1. GET `/api/market/merchant/store`; display registration on 404 and unavailable on 503.
2. POST `/store` with name, normalized unique slug, region-compatible currency and optional presentation/delivery/pickup fields. Creation always starts unpublished. Handle 409 inline for slug/store/currency conflicts.
3. PATCH `/store` for edits; show server-returned fields as authoritative. Clear optional presentation fields with empty strings. Refresh market links if slug changes.
4. PATCH `/store/publication` with `{"published":true|false}` for explicit visibility control. Do not imply that store publication publishes all POS products.
5. GET `/api/market/merchant/products?page=0&size=24&search=...` and render the `items` page envelope and per-product `published` toggles.
6. PUT `/api/market/merchant/products/{id}/publication` with `{"published":true|false}`. Explain 409 when stock/price/unit/availability needs correction in POS. Refresh after mutation.
7. Hide write controls for staff/CASHIER. Respect 401 session expiry and 403 entitlement denial; never pass a client-selected shop ID. The server enforces tenant ownership even if the UI is bypassed.

These frontend changes are specified here; the binhlaig-shop repository is not present/edited in this backend checkout. Complete request/response examples are in [merchant API](MARKET_MERCHANT_API.md).

## Required binhlaig-market changes

Remove `MARKET_SHOP_ID`/`MARKET_CURRENCY` assumptions. Fetch shops dynamically, route storefronts by slug, and use each response's currency. Include slug in every product detail and category/catalog request and cache key. Preserve product IDs as strings; never convert IDs through JavaScript floating point. Use decimal-safe monetary handling and do not silently convert currencies.

Use a server-only module (`import 'server-only'`) to mint HS256 assertions. Install/use the frontend's established JOSE library; this illustrative contract uses `jose`:

```typescript
import 'server-only';
import { SignJWT } from 'jose';

const key = Buffer.from(process.env.MARKET_BRIDGE_SECRET!, 'base64');
if (key.length !== 32) throw new Error('Market bridge key unavailable');
async function assertion(subject: string, scope: 'catalog' | 'customer', claims = {}) {
  const now = Math.floor(Date.now() / 1000);
  return new SignJWT({ ...claims, scope })
    .setProtectedHeader({ alg: 'HS256', typ: 'JWT' })
    .setIssuer('binhlaig-market-auth').setAudience('binhlaig-market-api')
    .setSubject(subject).setIssuedAt(now).setExpirationTime(now + 60).sign(key);
}
// In server loaders/route handlers only:
const catalogJwt = await assertion('market-catalog', 'catalog');
const response = await fetch(`${process.env.POS_API_BASE_URL}/api/market/shops`, {
  headers: { Authorization: `Bearer ${catalogJwt}` }, cache: 'no-store',
});
// For customers, first call Better Auth's existing server session API with trusted
// incoming session headers. Require session.user.emailVerified === true.
// Then mint using session.user.id/email/name, never request-body identity fields:
// assertion(session.user.id, 'customer', {
//   email: session.user.email, name: session.user.name, email_verified: true
// }) -> POST /api/market/customer/me
```

Treat the bridge signing function as privileged; do not expose a browser-accessible endpoint that signs arbitrary subjects/claims. Catalog tokens have `sub=market-catalog`, `scope=catalog`; customer tokens use the verified Better Auth subject and `scope=customer`. Do not send Better Auth cookies or Google tokens to Spring. Never expose the signing key with `NEXT_PUBLIC_`.

## Catalog endpoints

Every request uses `Authorization: Bearer <catalog bridge JWT>` and GET. No anonymous/browser access to the backend catalog is enabled. Proxy via Next.js server loaders or route handlers.

| Route | Query | 200 response |
|---|---|---|
| `/api/market/shops` | `page=0&size=24&search=` | `{items:[store],page,size,totalElements,totalPages}` |
| `/api/market/shops/{slug}` | none | `store` |
| `/api/market/shops/{slug}/products` | `page=0&size=24&search=&category=` | `{shopSlug,currency,products:[product],page,size,totalElements,totalPages}` |
| `/api/market/shops/{slug}/categories` | `page=0&size=24` | `{items:["FOOD"],page,size,totalElements,totalPages}` |
| `/api/market/shops/{slug}/products/{productId}` | none | `product` |

Store example (no address or owner information):

```json
{"id":"1","shopId":"8967","slug":"binhlaig-yangon","name":"Binhlaig Yangon","description":"Groceries","logoUrl":null,"coverImageUrl":null,"currency":"MMK","status":"ACTIVE","published":true,"deliveryEnabled":true,"pickupEnabled":true}
```

Products example:

```json
{"shopSlug":"binhlaig-yangon","currency":"MMK","products":[{"id":"23","name":"Rice","price":6000,"unit":"ပြည်","category":"FOOD","imagePath":"/uploads/products/rice.webp","published":true}],"page":0,"size":24,"totalElements":1,"totalPages":1}
```

Product detail returns the same single `product` object; get currency from the selected storefront. Category strings come from visible POS product category snapshots and may be null on products. Category filter is an exact category string, max 64. Search is literal case-insensitive name search, max 120. Numeric ID ascending is the stable shop/product sort; categories sort lexically. Pagination is zero-based, default 24, maximum 100, page 0–100000. Unknown sort query parameters do not select alternate sorting. Empty lists have empty arrays and zero totals. Out-of-range pages are empty. Invalid slugs yield 400; hidden/unknown stores or unpublished/cross-shop product detail yield 404. Never fall back to another store on a 404.

`imagePath` is the existing POS public image reference; resolve relative paths against the configured POS public origin, and allow only approved HTTPS hosts in Next.js image configuration. No image upload API is added here. Use the supplied unit without translation that changes quantity semantics. Product prices do not constitute a checkout quote or reserve stock.

## Transition and verification

There are no legacy Market endpoints in this backend revision. `/api/market/products` and `/api/market/categories` are not aliases and do not select an arbitrary store. If a deployed frontend calls them, first add shop discovery/selection and replace them with `/api/market/shops/{selectedSlug}/products` and `/api/market/shops/{selectedSlug}/categories`. Replace global currency settings with the storefront response, product detail links with slug-qualified links, and the old product-list parser with the `products` envelope above. Customer identity synchronization remains global and needs no shop ID.

Return meaningful empty/unavailable/expired-session states. Refresh product/store views after merchant changes; do not let shared caches preserve revoked visibility. Bridge responses set private/no-store; initial integration should use `cache:'no-store'`. Review any later public Next.js caching policy explicitly.

Before release, run real Google verified/unverified logins, repeated synchronization across two stores, MMK/JPY/THB displays, real POS owner/staff sessions, duplicate-slug edits, stock depletion/deletion, suspension and expiration, and 401/403/404/409/503 UX. These frontend/OAuth end-to-end checks require the separate applications and deployment configuration and were not performed in this checkout.
