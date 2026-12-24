# Better Auth customer bridge

Better Auth and Google OAuth run in the Next.js server. They do not create POS users/staff or grant merchant privileges. The trusted Next.js server validates the session and verified email, then creates a fresh signed assertion for Spring. Spring accepts no Google password or OAuth token. Identity is `auth_subject` (the stable Better Auth user ID), never an email match. Keep this subject namespace stable across deployments.

## Assertion

Header: `{"alg":"HS256","typ":"JWT"}`. Sign with the bytes decoded from server-only `MARKET_BRIDGE_SECRET`. Required payload:

```json
{"iss":"binhlaig-market-auth","aud":"binhlaig-market-api","sub":"better-auth-user-id","scope":"customer","iat":1798110000,"exp":1798110060,"email":"customer@example.com","name":"Customer Name","email_verified":true}
```

Use current epoch seconds, not the illustrative dates above. Require `iat <= now < exp`, `exp > iat`, and `exp - iat <= 60 seconds`. There is no clock-skew allowance. Subject must be nonblank and <=255 characters, name nonblank <=180, email valid <=254, `email_verified` a JSON Boolean true. No alternate algorithm or scope is accepted. Align server clocks. Empty Better Auth display names must be resolved from trusted account data before minting; never fill identity from browser request parameters.

```http
POST /api/market/customer/me
Authorization: Bearer <customer bridge JWT>
```

No body required. 200:

```json
{"id":"1","name":"Customer Name","email":"customer@example.com"}
```

Synchronization atomically inserts/updates by subject, returning the same string ID on repeats and concurrent requests. Profile name/email can change for the same subject. Two subjects sharing an email remain distinct customers. There is no shop parameter: the customer is shared across all storefronts. Call after a verified server session is established, and after trusted profile changes. No customer list, order, address or payment endpoint is implemented.

Invalid/missing/expired/wrong-scope assertions return 401 with `{ "status":401,"code":"UNAUTHORIZED","message":"Invalid Market assertion" }`. Disabled/misconfigured Market returns 503. Methods other than POST on the customer bridge return 405. Customer assertions cannot authenticate POS, catalog or merchant operations. Assertions are sensitive bearer credentials; keep them out of browser storage, URLs, logs and shared caches.
