# Factory Costing API and frontend integration

Authenticated owner/admin `USER` (`ROLE_ADMIN`, persisted role ADMIN) in a FACTORY shop only.
Uses the existing validated JWT/session `AccountPrincipal`. Ownership comes from the account;
client ownership, currency, status, calculations and image keys are never accepted.
All record and photo lookups are shop scoped; inaccessible sheets/items/photos return 404.
No product, price, stock, sales, production or subscription data is changed.

Base: `/api/factory/costings`. Existing authentication and error envelope apply:
`{timestamp,error,message,path}`. Invalid inputs: 400; missing authentication: 401;
disallowed accounts/business: 403; inaccessible records: 404; stale version/read-only: 409.

| Method | Path | Input / result |
|---|---|---|
| POST | base | Save body below; 201 with Location and full sheet |
| GET | base | `page=0&size=20&search=rice&status=DRAFT`; Spring Page, size 1–100, newest first |
| GET | `/{id}` | Full sheet including items, readiness and totals |
| PUT | `/{id}` | Whole-sheet Save body with current version; full updated sheet |
| DELETE | `/{id}?version=0` | Permanently delete DRAFT or FINALIZED sheet, items and photos; 204 |
| DELETE | `/{id}/items/{itemId}?version=0` | Permanently delete one item in either status; 200 with updated sheet |
| POST | `/{id}/finalize` | `{"version":0}`; full finalized sheet |
| POST | `/{id}/copy` | `{"version":1}`; new independent draft, same currency, independent photo files |
| PUT | `/{id}/items/{itemId}/images/{slot}?version=0` | multipart `file`; full updated sheet |
| GET | `/{id}/items/{itemId}/images/{slot}` | Authenticated JPEG/PNG bytes, no-store |
| DELETE | `/{id}/items/{itemId}/images/{slot}?version=1` | Explicit deletion; full updated sheet |

`slot` is `ORIGINAL` (purchased package) or `PACKAGED` (processed/repacked product).
API paths have no trailing slash. Keep the latest returned sheet `version` after **every** mutation.
Versions may increase by more than one during a replacement of deleted items; never increment locally.
Use the returned version for repeated finalization; it returns the same snapshot without side effects.
A retry using an obsolete version returns 409, including after an earlier successful finalization.

## Save example and field mapping

```json
{
  "title": "Rice batch costing",
  "version": 0,
  "items": [{
    "clientItemId": "temporary-uuid-from-browser",
    "product": "Rice",
    "productType": "WEIGHT",
    "containers": null,
    "unitsPerContainer": null,
    "containerName": "bag",
    "unitName": "pack",
    "purchasePriceMode": "total",
    "weightKg": 10,
    "purchase": 100000,
    "processing": 10000,
    "lossKg": 1,
    "packGrams": 500,
    "packaging": 200,
    "sellingPrice": 8500,
    "targetPercent": 20,
    "minimumMargin": 15,
    "discount": 10,
    "rounding": 100,
    "mode": "price",
    "basis": "margin"
  }]
}
```

Omit `version` on creation. Each frontend calculation field has the same name in
`CostingInput`, nested under `items[]` on requests and `items[].inputs` on responses.
`product` is the costing product name, unrelated to catalogue product IDs.
`productType`: WEIGHT, VOLUME, COUNT, BOTTLED_DRINK, PACKAGED_SNACK (costing-specific enum).
`weightKg` means kg for WEIGHT, L for VOLUME; both convert exactly to integer g/mL.
`containers × unitsPerContainer` is purchased count for all other types.
`lossKg` means lost kg/L for bulk types or damaged integer units for count types.
`packGrams` means positive integer g, mL or units per sale bundle.
`containerName` and `unitName` are optional display labels.
`purchasePriceMode`: `total` or `container`; container multiplies purchase by containers.
`processing` is batch cost; `packaging` is cost per sale unit.
`mode`: `price` uses the manual `sellingPrice`; `margin` calculates a suggested price from
`targetPercent` and `basis` (`margin` or `markup`) rounded upward to `rounding`.
Manual prices are never rounded. `discount`, `targetPercent`, `minimumMargin` are percentages.
Minimum price targets minimum margin; minimum list price also compensates for discount.

All numeric inputs are nullable; missing/empty browser fields must become JSON null, not 0 or `""`.
0 must be explicitly supplied for no processing, packaging, loss or discount.
Common readiness fields: product/type, purchase mode/cost, processing, loss, sale quantity,
packaging, discount, minimumMargin and mode; bulk needs weightKg, count needs containers and
unitsPerContainer. Container pricing additionally needs containers. Manual mode needs sellingPrice;
suggested mode needs basis, targetPercent and rounding. Non-required fields remain nullable.
Drafts can have 0–100 items. Finalization requires 1–100 complete valid items.
Bounds: inputs 0–10^12, up to 6 decimals; purchased quantities and rounding must be positive;
kg/L and bulk loss support 3 decimals, count quantities and sale-unit quantities are integers.
Loss must be below purchased quantity. Discount/minimum margin/target margin must be below 100;
markup may exceed 100 within the general bound. Text fields max 200, clientItemId max 100.
Malformed numbers, enums, negatives, duplicate client IDs and invalid bounds are rejected on save.

## Calculation and storage contract

`items[].calculation` is `{ready, errors, values}`. Incomplete items have `ready:false`, field errors
and empty values. Never replace their missing values with zero in the UI.
`totals` includes `includedItems` and `totalItems`; only ready items are aggregated. When none are
ready, monetary totals are null. Partial totals must be labelled with included/total counts.

The example yields 18 packs, packedCost 113600, costPerUnit ~6311.111111, revenue 153000,
profit 39400, discountedPrice 7650, discountedRevenue 137700 and discountedProfit 24100.
`values` also includes purchasedQuantity, usableQuantity, remainder, purchaseTotal, materialCost,
packedMaterialCost, remainderMaterialCost, packagingCost, price, profitPerUnit, margin,
discountedProfitPerUnit, discountedMargin, minimumPrice, minimumListPrice,
margin15Price, margin20Price and margin25Price.

Sale units floor usable quantity / bundle quantity. Material cost is allocated proportionally to
packed quantity and unpacked usable remainder. Loss cost remains in usable materials.
Only packed material plus packaging is charged to packed goods; remainder retains its allocation.
All calculations use BigDecimal; divisions use DECIMAL128 (34 significant digits, HALF_EVEN).
No intermediate currency-display rounding. Suggested/comparison prices use CEILING to the increment;
comparison prices are unrounded when no increment is supplied. Minimum prices are raw thresholds.
Zero revenue yields null margin. Combined margin uses aggregate revenue and cost, never averages.
Frontend display rounding is separate and must not overwrite inputs or authoritative calculations.

Finalization stores authoritative per-item snapshots and calculationVersion=1, and makes the sheet,
items and photos read-only for ordinary updates and image mutations. Dedicated sheet/item DELETE
operations remain available to the authenticated FACTORY owner with the current version. Item deletion
preserves all sibling IDs, client IDs, inputs, image slots and calculation snapshots; totals use the
remaining items. Status, title, currency and finalizedAt stay unchanged, including when the last item
is deleted and an empty sheet is retained. Use the returned version for subsequent requests.
Copy to edit. Saved currency is immutable, including when shop region
changes; new sheets use the existing RegionCurrency service, copies preserve source currency.
V36 creates the costing schema. V37 replaces its guards to permit deletion and parent timestamp/version
updates while keeping finalized business fields and surviving items immutable. Applied migrations
are unchanged. JSONB preserves nullable input
DTOs and snapshots. Stored generated PostgreSQL NUMERIC(24,6) input columns and constraints provide
typed purchase/quantity/pricing fields without maintaining a second independently writable input set.
Stable client IDs and server IDs have separate meanings; `displayOrder` derives from request order.

## Whole-sheet synchronization and conflict handling

Generate `clientItemId` once per local item (UUID recommended). Save the sheet first. Match each
response item by clientItemId to obtain server `items[].id` before photo requests.
PUT replaces the complete item list: an existing clientItemId retains server ID and both photos;
new IDs insert; omitted IDs delete items and their files; array order sets display order.
Photos omitted from JSON always remain. Only explicit image DELETE removes a slot.
Do not send another sheet's server IDs or storage keys. No image upload before server creation.

Serialize saves and photo mutations for each sheet. On 409, retain the local edited draft,
load the latest server sheet and ask the user to reconcile or create a draft copy; do not blindly
retry with a newer version. After a timeout, load the server to determine whether the operation
already succeeded. Item changes and image changes share the sheet's optimistic version.

Replace browser-only IndexedDB persistence with authenticated POST/PUT/GET. Keep IndexedDB as
an offline/recovery cache until the server save **and all requested photo uploads** succeed.
After saving, use the latest returned version sequentially for each photo operation. Preserve
pending uploads/deletions locally if any request fails, and avoid creating duplicate sheets on retry.
Offer an explicit user-triggered “Import browser drafts” action with a preview; never silently import.
Import each old draft through POST, assign stable client UUIDs, map returned item IDs, then upload
the original and packaged images separately. Do not delete browser copies until all steps succeed.

```js
function base64JpegToBlob(dataUrl) {
  const [header, data] = dataUrl.split(',');
  if (!/^data:image\/jpeg;base64$/.test(header) || !data) throw new Error('JPEG required');
  return new Blob([Uint8Array.from(atob(data), c => c.charCodeAt(0))], {type: 'image/jpeg'});
}
async function uploadPhoto(sheet, itemId, slot, jpegDataUrl, token) {
  const form = new FormData();
  form.append('file', base64JpegToBlob(jpegDataUrl), 'photo.jpg');
  const result = await fetch(`/api/factory/costings/${sheet.id}/items/${itemId}/images/${slot}?version=${sheet.version}`, {
    method: 'PUT', headers: {Authorization: `Bearer ${token}`}, body: form
  }); // let the browser set multipart Content-Type and boundary
  if (!result.ok) throw new Error(`Photo upload failed: ${result.status}`);
  return result.json(); // replace local server version with this response's version
}
```

Authenticated reads should fetch bytes with the existing bearer session and create an object URL;
revoke object URLs after use. Private photos have no public `/uploads/**` URLs.

## Photo operations and configuration

JPEG and PNG only, verified with installed ImageIO decoders and full decoding (no WebP support).
Actual bytes determine format; user filenames and MIME declarations are not trusted.
Default maximum: 5 MiB/file, 6000 pixels per axis, 20 million pixels; multipart request limit 6 MiB.
Frontend should compress to JPEG, e.g. longest side 1600px and quality 0.8, and verify final byte size.
Original slot means the purchased-package photo, not a requirement to upload uncompressed camera bytes.

`FACTORY_COSTING_PHOTO_DIR` must be persistent, backed up, writable, and outside `APP_UPLOAD_DIR`.
Default `./private-costing-photos`; generated filenames and restricted storage-key paths.
`FACTORY_COSTING_MAX_PHOTO_BYTES` and `FACTORY_COSTING_MAX_PHOTO_DIMENSION` configure decoding limits;
if changing byte limits, align `spring.servlet.multipart.max-file-size` and `max-request-size` too.
Storage is behind PhotoStorage for later replacement. Database stores keys and decoded format/size/dimensions.
Replacement writes the new file first, cleans it on database rollback, and only deletes the old file
after commit. Item/sheet deletion in either status also cleans files after commit; rollback retains
the existing photos. Cleanup I/O failures are logged;
monitor logs and reconcile orphan files against database keys. A process crash between file write
and transaction completion can leave an orphan: include orphan reconciliation in operations/backups.
Do not mount this directory beneath a public static route or serve it directly from a reverse proxy.

## Verification

Run `./mvnw.cmd test` and `./mvnw.cmd package` on Windows. PostgreSQL suite follows existing opt-in
disposable-database tests: set COSTING_TEST_URL ending `/costing_test` and COSTING_TEST_PASSWORD.
It creates/drops only random test schemas, baselines V35 with minimal referenced parent tables,
applies V36 and V37 through Flyway, and validates JPA mappings against PostgreSQL. Never point it at production.
Normal application context tests additionally require the project's configured PostgreSQL and JWT secret.

Verification on 2026-10-20: all 30 costing tests passed, including 9 tests on disposable PostgreSQL
16 with real Flyway V36/V37, Hibernate validation, concurrent updates and filesystem transactions.
Deletion coverage includes both statuses, sibling snapshot preservation, empty sheets, controller
statuses, authorization/version errors, committed file cleanup and rollback preservation.
Full `mvnw.cmd package` ran 198 tests: 0 failures, 1 error, 47 skipped (existing opt-in tests).
PosApplicationTests cannot initialize a clean database because existing migration V26 references
missing `pos_receipts`. Tests were not disabled, and previously applied migrations were not changed.
