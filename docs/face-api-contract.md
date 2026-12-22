# Staff face backend API contract

## Current release status

The 2026-12-20 settings/status update adds persistent shop opt-in (Flyway V79), real
registration statistics and full diagnostic DTOs. See [production setup and NOT_FOUND evidence](face-production-setup.md)
and [model installation](face-model-installation.md). Previous validation totals and the file
inventory at the end of this document describe the earlier backend increment.

Java 21, Spring Boot 3.5.10, PostgreSQL/Flyway and ONNX Runtime Java CPU 1.22.0.
Phase 1 was present and has been extended. **No production face enrollment, verification
or face session issuance is enabled in this release.** The two commercially permitted
detection/embedding models have real Java adapters and were executed on synthetic pixels.
No commercially cleared, validated presentation-attack-detection (PAD) provider/evidence
protocol is available. `FaceLivenessService.available()` therefore stays false and its
production implementation rejects every presentation. There is no liveness bypass setting.

The successful responses below define implemented workflow behavior exercised with explicitly
mocked biometric providers. They are conditional examples for a future approved PAD provider,
not claims that end-to-end biometric authentication currently works. Do not build a UI that
interprets generic model `READY`, or merely setting `FACE_AUTH_ENABLED=true`, as authentication approval.

No frontend was changed and no production deployment or existing database was modified.

## Authorization and identifiers

All endpoints require an existing `Authorization: Bearer <access token>`. The JWT filter must
validate an active persistent session; anonymous face login is deliberately unsupported.
Existing session/account/shop validation is repeated before challenge finalization.

- Owner/admin means the application's existing tenant-bound `USER` account whose current role
  is `ADMIN`, validated through `AccountContextService.requireOwner`. It does not mean a staff
  row labeled ADMIN, MANAGER or OWNER. Global SUPER_ADMIN tokens are not tenant enrollment credentials.
- `staffId` in **all face requests and paths is `staff.id`, the database primary key**,
  not `staff.staff_id`, the staff login/barcode business identifier. Obtain it from existing
  authorized staff management data; never trust a browser-selected shop or authorization result.
- Shop is always derived from the authenticated session. There is no request `shopId` field.
- Enrollment, status, deletion and key rotation require owner/admin authorization. Staff may
  verify only their own primary key. An authenticated owner POS session may select an active
  staff member belonging to the same shop for shared-POS handoff.
- Inactive staff cannot enroll, request a challenge, verify or redeem. Owners can inspect,
  delete or rotate an existing profile for inactive staff, so withdrawal is not blocked.

## Endpoints

| Method and path | Authorization | Request | Response |
| --- | --- | --- | --- |
| GET `/api/staff/face/status` | Owner/admin | None | Dynamic module `Status`; legacy registered=false because no staff selected |
| GET `/api/staff/face/settings` | Owner/admin | None | Same diagnostic fields; enabled reflects persisted shop setting |
| PUT `/api/staff/face/settings` | Owner/admin | JSON enabled; optional version | Persisted authoritative settings and diagnostics |
| GET `/api/staff/face/{staffId}` | Owner/admin, same shop | Staff PK in path | Staff `Status` |
| POST `/api/staff/face/challenge` | Owner for ENROLL; owner or same staff for VERIFY | JSON `ChallengeRequest` | `Challenge`, 200 |
| POST `/api/staff/face/register` | Owner/admin, same shop | Multipart fields below | Staff `Status`, 200 |
| POST `/api/staff/face/verify` | Owner or same staff, same shop | Multipart fields below | `Result`, 200 |
| POST `/api/staff/face/redeem` | Same actor/session as Result; same installation | JSON and device headers | Existing `AuthResponse`, 200; HttpOnly refresh cookie |
| DELETE `/api/staff/face/{staffId}` | Owner/admin, same shop | None | 204 |
| POST `/api/staff/face/{staffId}/rotate-key` | Owner/admin, same shop | None | 204 |

All face responses forbid caching (`Cache-Control` contains `no-store`). Never cache the
multipart body, challenge, result, JWT or refresh token in telemetry, browser analytics or logs.
No response includes embeddings, ciphertext, key material, similarity scores or filesystem paths.

### Status DTO

```json
{
  "ok": true,
  "enabled": false,
  "serverEnabled": false,
  "available": false,
  "backendReady": false,
  "authenticationReady": false,
  "enrollmentSupported": false,
  "verificationSupported": false,
  "settingsSupported": true,
  "shopEnabled": false,
  "registeredCount": 0,
  "updatedAt": null,
  "registered": false,
  "registeredAt": null,
  "version": 0,
  "modelReadiness": {
    "enabled": false,
    "available": false,
    "detectionModel": "DISABLED",
    "embeddingModel": "DISABLED",
    "livenessModel": "DISABLED"
  },
  "code": "FACE_AUTH_DISABLED",
  "message": "Face authentication is disabled."
}
```

`registeredAt` is an ISO-8601 timestamp with offset when a profile exists. `registered` is
independent of enablement: owners can inspect/delete an enrolled profile with face auth disabled.
Module-level `/status` does not query all employees and does not imply that no employee is enrolled.
The nested readiness is approval-aware model state; its `available` requires all three approved
models. A successfully loaded graph without biometric approval is `NOT_VALIDATED`, even when
its synthetic inference probe succeeds. Top-level availability additionally requires valid keys,
approved PAD, calibrated policy and the authenticated shop's persistent opt-in.
Public Actuator health keeps details hidden and the optional face indicator never marks POS DOWN.

### Status field semantics and shop settings

- `ok=true`: authenticated diagnostics and database reads succeeded; this indicates connectivity,
  not biometric authentication success. A failed statistics/settings query returns HTTP 503
  `FACE_SETTINGS_UNAVAILABLE`; it never fabricates a zero count or a successful status body.
- `/status.enabled` and `serverEnabled`: actual backend `FACE_AUTH_ENABLED` flag. The Next.js
  process's same-named flag is separate and cannot be inferred from the backend response.
- `/settings.enabled` and `shopEnabled`: stored shop preference (false when no row exists).
- `backendReady`: all backend authentication prerequisites pass, independently of shop opt-in.
- `authenticationReady`, `verificationSupported`, `available`: backendReady AND shopEnabled.
- `enrollmentSupported`: enrollment prerequisites (including PAD, keys and biometric approval)
  AND shopEnabled; enrollment alone does not require a matching threshold.
- `settingsSupported=true`: these authenticated settings endpoints exist and their reads succeeded,
  even when biometric authentication is disabled or files are missing.
- `registeredCount`: active, consented, structurally valid 128-float encrypted profiles joined to
  active staff of the current authenticated shop. Excludes deleted/inactive/moved staff and
  inactive/malformed profiles. No ciphertext is loaded or decrypted to count registrations.
  This is a registration count, not a claim of current model compatibility or successful decryption.
- `updatedAt`: latest applicable persisted profile registration/update timestamp or shop face
  setting update timestamp; null if neither exists. It is not the current request/check time.
- `registered`/`registeredAt`: retained per-staff legacy fields on numeric staff status; module
  status/settings preserve false/null because no individual staff was selected.
- `version`: settings revision; 0 for an absent row. Stored updates increase it by one.

Literal `/status` and `/settings` mappings are independent of `/{staffId:[0-9]+}`.
They require an existing tenant-bound owner/admin session, regardless of the feature flag.

```http
PUT /api/staff/face/settings
Authorization: Bearer <owner-access-token>
Content-Type: application/json

{"enabled":false}
```

`enabled` is a required JSON boolean. Optional `version` enables compare-and-set updates:
`{"enabled":false,"version":3}`. A stale version returns HTTP 409 `FACE_SETTINGS_CONFLICT`;
reload settings before retrying. Without version, updates serialize and the last committed
writer wins. No shop ID is accepted as authority.

Disabling remains allowed with missing models/PAD/keys or global FACE_AUTH_ENABLED=false.
It transactionally invalidates all shop challenges/results, including in-flight enrollment,
and preserves profiles. All face issue/consume/finalize/redeem operations enforce shop opt-in.
Shared settings-row locks order these mutations against disabling across application replicas.
Deletion and key rotation remain possible while disabled. Enabling first requires every backend
enrollment prerequisite; blocked enable returns its exact 503 face code without persisting true.
It cannot currently succeed because no validated PAD provider is approved.

### Challenges

```json
{"staffId":42,"purpose":"ENROLL","consent":true}
```

For verification:

```json
{"staffId":42,"purpose":"VERIFY","consent":false}
```

Conditional successful response:

```json
{"challenge":"<43-character-server-token>","purpose":"ENROLL","staffId":42,"expiresInSeconds":60}
```

Purpose must be exactly `ENROLL` or `VERIFY`. Enrollment requires explicit consent both when
requesting the challenge and when submitting enrollment. `consent=true` is the authorized
operator's attestation that staff explicitly consented; it is not an independent electronic
signature or a substitute for the shop's approved consent process.

Tokens contain 256 random bits, generated server-side; only SHA-256 token hashes are persisted.
They are bound to purpose, actor account type/ID, authenticated shop, target staff PK and source
session UUID. VERIFY also captures the enrolled profile UUID. Challenges expire after 60 seconds
and are atomically consumed in a separate committed transaction **before** image/PAD processing.
An invalid image, failed comparison, busy capture slot or rejected PAD cannot reuse that challenge.
Request a new one after failure; do not automatically resubmit the same form.

Expired, consumed, wrong-purpose, wrong-session and invalidated challenges share the safe
`FACE_CHALLENGE_INVALID` error. There is no client-controlled challenge expiry or score.
Finalization rechecks active staff/session and profile identity under the staff row lock.
Deletion/re-registration invalidates pending and already-consumed in-flight challenges/results,
so an operation started before withdrawal cannot restore the deleted profile afterward.

### Enrollment multipart fields

| Field | Type | Required |
| --- | --- | --- |
| `staffId` | Staff database PK | Yes |
| `challenge` | Server ENROLL token | Yes |
| `consent` | Boolean `true` | Yes |
| `image` | JPEG or PNG file part | Yes |

Default file limit: 5 MiB; dimensions at most 1920×1920. Actual content is validated,
including dimensions before raster allocation, regardless of MIME type or filename.
Missing/multiple faces and insufficient quality are rejected. Approved PAD must accept
the capture before an embedding is generated or stored. A normal single photo is never
accepted as proof of liveness by the current provider.

Conditional request example (the file must be a consented live camera capture under the
future PAD evidence protocol, not a stored portrait):

```sh
curl -X POST https://api.binhlaig.com/api/staff/face/register \
  -H 'Authorization: Bearer <owner-access-token>' \
  -F 'staffId=42' -F 'challenge=<server-enrollment-challenge>' \
  -F 'consent=true' -F 'image=@<approved-live-capture.png>;type=image/png'
```

Authorized re-registration replaces the encrypted embedding and profile UUID, records fresh
consent/registration timestamps and invalidates previous challenges/results transactionally.
There are no raw image files in the profile or audit tables. The servlet may use its existing
private multipart temporary storage; Spring cleans request parts when the request completes.
The validator itself uses memory-only ImageIO and clears its upload byte copy; workflow images
are flushed and embedding arrays cleared. Java memory cleanup is not forensic erasure.

### Verification and POS session exchange

1. The POS must already have a valid owner/admin or same-staff session. Shared-POS bootstrap
   therefore uses an authorized operator session and existing non-biometric login; a device ID,
   shop code, staff barcode or arbitrary `verified=true` flag cannot bootstrap authentication.
2. Request a VERIFY challenge for the authorized `staff.id`.
3. Submit multipart `staffId`, `challenge`, and `image` to `/verify`. No consent field, enrolled
   template, shop ID, similarity score, role or desired token privileges is accepted.
4. The server consumes the challenge, checks required PAD, generates the current model's
   embedding, decrypts only that staff member's shop-bound profile, validates version and
   compares normalized cosine similarity with the explicitly calibrated threshold.
5. Conditional success returns a separate short-lived server result:

```json
{"verificationResult":"<43-character-server-result>","staffId":42,"expiresInSeconds":30}
```

6. **This result is not a JWT and cannot authorize any existing POS API.** Within 30 seconds,
   exchange it using the same source bearer session and installation device ID:

```sh
curl -X POST https://api.binhlaig.com/api/staff/face/redeem \
  -H 'Authorization: Bearer <same-source-access-token>' \
  -H 'Origin: https://minishop.binhlaig.com' \
  -H 'X-Device-ID: <same-installation-id-as-source-session>' \
  -H 'X-Device-Name: Counter tablet' -H 'Content-Type: application/json' \
  --data '{"staffId":42,"verificationResult":"<server-verification-result>"}'
```

The Next.js request must use the existing credentialed CORS flow (`credentials: "include"`)
to accept the HttpOnly refresh cookie. Origin and device metadata follow existing session rules.
Device name is required and at most 200 characters; device IDs follow the existing 16–128
character installation identifier rules. The submitted device ID must equal the source session's.

Redemption consumes the result and creates a `STAFF` session using existing `SessionService`,
device/subscription limits and `JwtService.generateStaffToken`. It atomically revokes the source
session with reason `FACE_POS_SWITCH`. The old owner token therefore becomes invalid; there is
no retained owner authority in the cashier handoff. A failed session creation rolls back both
grant consumption and session mutation. A successful result can produce only one session.

The response is the existing `AuthResponse` (`token`, `tokenType`, `username`, sanitized staff
`role`, `shopId`, `shopCode`, `businessType`, business `staffId`, image URL, region, subscription,
features and limits). Note the existing AuthResponse's `staffId` is the business login identifier;
face request/result `staffId` is the staff database PK. Retain these distinct fields in frontend code.
The refresh cookie uses the existing `/api/auth` path/security settings. Staff access/refresh
lifetimes follow existing session configuration; the **single-use result** has the 30-second TTL.
There is no new owner-token issuer, unrestricted session type or boolean success endpoint.
Current staff role mapping in the JWT filter still controls privileges. Even a malformed staff
role label `ADMIN` yields only staff authority; the new response also sanitizes such labels.

Frontend must replace its current access token/account state with the server's `AuthResponse`,
discard source credentials, and use existing `/api/auth/refresh` behavior afterward. Never mint
tokens client-side or use a local flag to bypass server checks. If redeem succeeds but its HTTP
response is lost, do not replay the result; use the existing refresh-cookie flow if received,
otherwise authenticate again using the non-biometric method.

### Withdrawal, deletion and key rotation

```sh
curl -X DELETE https://api.binhlaig.com/api/staff/face/42 \
  -H 'Authorization: Bearer <owner-access-token>'
```

Deletion physically removes encrypted template data, invalidates outstanding challenges/results
and records a minimal DELETE audit entry in one transaction. It is safe to repeat for an existing
staff member without a profile and remains available when face auth is disabled. It does not
revoke ordinary staff password sessions already issued; existing owner device/session controls
remain the way to revoke those sessions. Staff request withdrawal through the authorized owner
workflow; this endpoint does not grant staff enrollment-administrator permissions.

For key rotation, provision old and new dedicated key versions, select the new active version,
restart with those settings, then call:

```sh
curl -X POST https://api.binhlaig.com/api/staff/face/42/rotate-key \
  -H 'Authorization: Bearer <owner-access-token>'
```

The server decrypts the existing profile with its recorded key version and re-encrypts using the
new active key with a fresh nonce. It invalidates outstanding face challenges/results. Verify
all rows have been rotated before retiring old keys; never drop an old key first. Losing a
dedicated key requires profile deletion and fresh consented enrollment. Rotation needs no PAD
or image and works with face auth disabled. No endpoint returns key material.

## Encryption, migration and retention

Flyway `V78__staff_face_infrastructure.sql` creates:

- `staff_face_profiles`: UUID, shop/staff foreign keys, AES-GCM ciphertext, key/model version,
  active flag, consent/registration/update timestamps and authorized registering user. Uniqueness
  on staff PK and `(shop_id,staff_id)` permits only one current profile. A trigger checks staff and
  registering owner tenant membership on writes without changing existing staff/user table keys.
- `staff_face_challenges`: hashed ENROLL/VERIFY/RESULT tokens, actor/session/subject binding,
  profile generation, expiry, consumption and invalidation timestamps. No raw token or photo.
- `staff_face_auth_logs`: UUID, shop/staff FK, event, fixed outcome code and timestamp only.
  No embedding, ciphertext, similarity, image, IP, challenge or authentication token.
- `staff_face_rate_limits`: shared per-minute counters across replicas for shop/staff/session.

V79 adds `shop_face_settings` with one row per shop, a false default, owner/shop foreign keys,
timestamps, updater and revision. It adds an index for active-profile statistics and never rewrites
V78 or existing registration data. Existing generic `shop_settings` has financial/locale fields;
this dedicated table isolates biometric opt-in from unrelated settings updates.

AES-256-GCM uses JCA's established implementation, 96-bit random nonces and 128-bit tags.
Authenticated associated data binds format, shop, staff, model and key version. A ciphertext
copied to another tenant/staff/model fails authentication. A separate configured key ring is
required; JWT key reuse is rejected, and no key is derived from JWT/session secrets.

Rate limits are fixed windows: 120 shop operations/minute, 12 per target staff/minute and 30
per source session/minute. These cover challenge issue, capture submission and result redemption.
One complete verification normally uses three operations. Capture processing and native inference
also fail fast at `FACE_MAX_CONCURRENT_REQUESTS` per process. Rate counters commit independently
so rejected attempts count. Boundary bursts are possible with fixed windows; native/capture limits
bound local concurrency. Keep network-level abuse controls in the existing deployment.

Scheduled cleanup runs every 15 minutes, even with face auth disabled: expired challenges and
rate counters are removed after one hour and audit entries after 30 days. Application downtime
delays cleanup. No template auto-expiry is implemented; the shop must approve a lawful retention
policy and perform withdrawal/deletion, including backup-retention handling. Encryption does not
make biometric data anonymous. No automatic background identification or cross-staff search exists.

## Configuration and setup

Defaults remain safe and optional. Model files are external read-only inputs; a missing or corrupt
model/native library/key must affect only face operations. Standard POS startup does not load ONNX
native code when disabled. Flyway still requires its normal database connectivity and migration
permissions; model optionality does not bypass schema integrity checks.

```dotenv
FACE_AUTH_ENABLED=false
FACE_MODEL_DIRECTORY=./models/face
FACE_DETECTION_MODEL=face-detection.onnx
FACE_EMBEDDING_MODEL=face-embedding.onnx
FACE_LIVENESS_MODEL=face-liveness.onnx
FACE_MAX_IMAGE_SIZE_MB=5
FACE_MAX_IMAGE_WIDTH=1920
FACE_MAX_IMAGE_HEIGHT=1920
FACE_INFERENCE_THREADS=2
FACE_MAX_CONCURRENT_REQUESTS=2
FACE_VERIFICATION_THRESHOLD=
FACE_CALIBRATION_ID=
FACE_CALIBRATION_MODEL_VERSION=
FACE_TEMPLATE_KEYS_JSON=
FACE_TEMPLATE_ACTIVE_KEY_VERSION=
```

Provision `FACE_TEMPLATE_KEYS_JSON` as a secret JSON map of version to Base64-encoded 32-byte
random keys, for example `{"v1":"<dedicated-key-from-secure-provisioning>"}`. Never put a real key
in source, docs, an image, command history or logs. Use separate protected deployment secrets;
no cloud service is required. `FACE_TEMPLATE_ACTIVE_KEY_VERSION=v1` selects the encryption key.
Both blank/invalid settings fail closed without breaking unrelated application startup.

The cosine threshold has no default. It must be finite and strictly between zero and one,
with a nonempty `FACE_CALIBRATION_ID` referring to an approved evaluation report and
`FACE_CALIBRATION_MODEL_VERSION` exactly matching:

```text
sface-2021dec:0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79:java-align-v1
```

Do not invent a threshold to enable the UI. These settings attest an external evaluation; the
application cannot independently establish that calibration took place. Approved PAD remains
mandatory even when keys and calibration are configured. No PAD availability environment switch exists.

Install approved detection/embedding models using [face-models.md](face-models.md). Existing
`docker/docker-compose.face.yml` mounts the external directory read-only. All face settings are
forwarded by Compose. No key was added to the private `.env` and no migration was run on an
existing POS database during implementation.

## Errors and compatibility

The existing API error envelope is preserved: `timestamp`, `status`, `code`, `error`, `message`,
`path`. Specific face failures use fixed messages; causes, paths and vectors are suppressed.

| Status | Codes |
| --- | --- |
| 400 | FACE_SETTINGS_INVALID, FACE_CONSENT_REQUIRED, FACE_IMAGE_EMPTY, FACE_IMAGE_INVALID, FACE_IMAGE_UNSUPPORTED, FACE_NOT_DETECTED, FACE_MULTIPLE_DETECTED, FACE_QUALITY_LOW |
| 401 | Existing authentication/session validation errors |
| 403 | FACE_FORBIDDEN, FACE_LIVENESS_FAILED, FACE_VERIFICATION_FAILED |
| 404 | FACE_STAFF_UNAVAILABLE, FACE_NOT_REGISTERED |
| 409 | FACE_SETTINGS_CONFLICT, FACE_CHALLENGE_INVALID, FACE_MODEL_VERSION_MISMATCH |
| 413 | FACE_IMAGE_TOO_LARGE |
| 429 | FACE_RATE_LIMITED, FACE_SERVICE_BUSY |
| 503 | FACE_AUTH_DISABLED, FACE_SHOP_DISABLED, FACE_SETTINGS_UNAVAILABLE, FACE_MODEL_NOT_VALIDATED, FACE_MODEL_MISSING, FACE_MODEL_INVALID, FACE_MODEL_INCOMPATIBLE, FACE_MODEL_LOAD_FAILED, FACE_SERVICE_UNAVAILABLE, FACE_LIVENESS_UNAVAILABLE, FACE_THRESHOLD_UNAVAILABLE, FACE_ENCRYPTION_UNAVAILABLE, FACE_TEMPLATE_INVALID |

Read-only status/settings GETs return HTTP 200 with the disabled/unavailable face code inside
the diagnostic body when storage is available. Expected disabled states are never generic NOT_FOUND
or HTTP 500. Unsupported methods retain HTTP 405. Errors keep the existing timestamp/status/code/
error/message/path envelope and `private, no-store` headers.

Malformed multipart/JSON/required fields are safely rejected. Existing session device limits,
origin rules, subscription failures and account authorization retain their existing statuses.
Wrong-tenant staff identifiers do not reveal other shops' enrollment data.

Existing staff ID/password login, any existing barcode path, JWT verification, checkout,
inventory, sales and receipts are unchanged. A **Staff ID-only or barcode-only fallback is not
equivalent authentication security**: an identifier is not proof of possession or identity.
Continue using the existing authenticated non-biometric path; this release does not add a weaker fallback.

## Test boundaries and production blockers

Face workflow success tests explicitly mock biometric detection/embedding/PAD; they test
authorization and orchestration only. Real ONNX tests execute the pinned YuNet and SFace on
synthetic non-biometric pixels, verify shapes, reject a blank frame and exercise the embedding
adapter. They do not establish genuine-face accuracy, spoof resistance, tablet capture quality
or reference OpenCV pixel-level equivalence. PostgreSQL tests apply the real V78 migration in a
fresh disposable schema and test transactional consumption/encryption/deletion/rotation.

For local reproducibility after model installation:

```powershell
$env:FACE_REAL_MODELS_TEST='true'
$env:FACE_TEST_URL='jdbc:postgresql://localhost:15489/face_test'
$env:FACE_TEST_PASSWORD='<disposable-database-password>'
.\mvnw.cmd test
.\mvnw.cmd clean package
```

The database must be a dedicated disposable `face_test` database. Tests create and remove only
a generated `face_<uuid>` schema; never provide production credentials. Other repository integration
tests still require their own existing test-database settings. Opt-in model tests are skipped
unless `FACE_REAL_MODELS_TEST=true`; model files are intentionally not committed or downloaded by tests.

Remaining blockers before production face rollout (verification calibration is not an enrollment gate):

1. Obtain an explicit commercial PAD weight grant, trusted ONNX artifact/export and checksums;
   approve and implement its challenge-bound live evidence protocol. A JPEG plus a blinking/head
   movement check is insufficient. Multipart now accepts `padEvidence` for a protected receipt;
   a provider requiring a frame sequence needs a further explicit contract extension.
2. Validate Java alignment/interpolation and model outputs against reference implementations,
   real consented capture data, demographic/lighting/pose coverage and target tablets. Geometric
   quality checks and detector proposal thresholds are engineering defaults, not calibrated assurance.
3. Evaluate attack coverage, false accepts/rejects and calibrate an approved one-to-one threshold;
   supply a version-bound calibration record. Conduct privacy/security and consent/retention review.
4. Provision dedicated encryption keys, backups and rotation procedures. Run deployment-specific
   native RSS/CPU/load/soak tests and the remaining database-backed POS regressions in staging.
5. Implement the frontend live-evidence flow, secure owner-to-staff handoff and non-biometric
   recovery from this contract only after those approvals. Deployment requires a separate action.

## Recorded validation and changed-file inventory

Final Windows validation on 2026-12-19 (Temurin Java 21.0.11, existing Maven wrapper):

| Check | Result |
| --- | --- |
| `mvnw.cmd test` | BUILD SUCCESS; 973 discovered, 580 executed, 393 skipped, zero failures/errors |
| `mvnw.cmd clean package` | BUILD SUCCESS; same totals; executable jar produced |
| Face tests | 66 executed, zero skipped/failures/errors |
| Real PostgreSQL tests | All 8 passed on a disposable PostgreSQL 16 `face_test` database |
| Real licensed model tests | Actual YuNet/SFace native CPU inference passed on synthetic pixels |
| Model installation | Windows installer executed; exact sizes/checksums and notices verified |
| Linux installer | `sh -n` passed in the existing Linux deployment image; full Linux installer not executed |
| Compose | Base and face override `config --quiet` passed without printing resolved secrets |
| `git diff --check` | Passed |

The 393 skipped tests are existing environment-gated PostgreSQL integrations. Their missing
settings are `APPLICATION_TEST_URL`, `CALENDAR_TEST_URL`, `CATALOG_TEST_URL`, `COSTING_TEST_URL`,
`FINANCE_TEST_URL`, `MINI_SHOP_TEST_URL`, `NOTES_TEST_URL`, `PURCHASE_TEST_URL`, `SESSION_TEST_URL`,
`SHEET_TEST_URL`, `STOCK_TEST_URL` and `WAREHOUSE_ARCHIVE_TEST_URL`. No tests were weakened,
removed or disabled. Full application startup against a complete disposable production-like
schema and end-to-end real PAD/session issuance are not claimed as tested. Existing runnable
authentication, staff login, checkout, receipt, inventory and security regressions passed.

Phase 1 was already present as uncommitted workspace changes and was preserved. This backend
increment created the following files (relative to the repository root):

```text
docs/face-api-contract.md
docs/face-models.md
scripts/install-face-models.ps1
scripts/install-face-models.sh
src/main/resources/db/migration/V78__staff_face_infrastructure.sql
src/main/java/com/binhlaig/pos/face/FaceController.java
src/main/java/com/binhlaig/pos/face/FaceApiAdvice.java
src/main/java/com/binhlaig/pos/face/service/FaceAccess.java
src/main/java/com/binhlaig/pos/face/service/FaceAvailability.java
src/main/java/com/binhlaig/pos/face/service/FaceCleanup.java
src/main/java/com/binhlaig/pos/face/service/FaceSessionService.java
src/main/java/com/binhlaig/pos/face/service/FaceStore.java
src/main/java/com/binhlaig/pos/face/service/FaceTemplateCipher.java
src/main/java/com/binhlaig/pos/face/service/FaceTokens.java
src/main/java/com/binhlaig/pos/face/service/FaceWorkflow.java
src/main/java/com/binhlaig/pos/face/service/OpenCvFaceModels.java
src/test/java/com/binhlaig/pos/face/FaceControllerTest.java
src/test/java/com/binhlaig/pos/face/service/FaceAccessTest.java
src/test/java/com/binhlaig/pos/face/service/FaceAuthSessionTest.java
src/test/java/com/binhlaig/pos/face/service/FaceSessionServiceTest.java
src/test/java/com/binhlaig/pos/face/service/FaceStorePostgresTest.java
src/test/java/com/binhlaig/pos/face/service/FaceTemplateCipherTest.java
src/test/java/com/binhlaig/pos/face/service/FaceWorkflowTest.java
src/test/java/com/binhlaig/pos/face/service/OpenCvFaceModelsTest.java
```

Modified by this increment:

```text
.env.example
.gitattributes
docker/docker-compose.yml
docs/face-auth-phase-1.md
src/main/resources/application.yml
src/main/java/com/binhlaig/pos/auth/AuthService.java
src/main/java/com/binhlaig/pos/face/config/FaceConfiguration.java
src/main/java/com/binhlaig/pos/face/config/FaceProperties.java
src/main/java/com/binhlaig/pos/face/exception/FaceErrorCode.java
src/main/java/com/binhlaig/pos/face/exception/FaceException.java
src/main/java/com/binhlaig/pos/face/service/FaceLivenessService.java
```

No additional Maven dependencies or version upgrades were needed beyond the existing official
ONNX CPU artifact. JCA supplies authenticated encryption and existing Spring/Jackson/JDBC
libraries supply the other infrastructure. Private `.env`, existing login methods, security
filters/configuration, Staff/Shop entities and existing business migrations were not changed.
No frontend changes, production database changes, model commits, secret commits or deployment occurred.
# Current readiness and protected capture additions

Administrator `GET /api/staff/face/status`, `/settings` and `/{staffId}` responses retain existing
fields and add `diagnostics`:

```text
diagnostics.shopEnabled
diagnostics.enrollmentReady
diagnostics.authenticationReady
diagnostics.blockers[]
diagnostics.backend.serverEnabled
diagnostics.backend.limitsValid
diagnostics.backend.detection.{loaded,inferenceReady,biometricValidated,stage}
diagnostics.backend.embedding.{loaded,inferenceReady,biometricValidated,stage}
diagnostics.backend.liveness.{loaded,inferenceReady,biometricValidated,stage}
diagnostics.backend.livenessProviderAvailable
diagnostics.backend.encryptionConfigured
diagnostics.backend.activeKeyAvailable
diagnostics.backend.encryptionReady
diagnostics.backend.thresholdReady
diagnostics.backend.enrollmentReady
diagnostics.backend.authenticationReady
diagnostics.backend.blockers[]
```

`GET /api/staff/face/diagnostics` returns this `diagnostics` object directly. Both route and
service enforce authenticated shop administrator access. Responses use `private, no-store`.
No key bytes, model paths, embeddings, evidence receipts or bearer tokens appear in diagnostics.
Readiness derives from actual cached model state and configured providers. Blockers aggregate
independent prerequisites; absent files may also cause dependent schema/inference/approval
blockers. Empty backend blockers do not override a disabled shop.

Shop settings enable checks enrollment prerequisites; it does not require a pre-existing
profile or verification calibration. Authentication and result redemption still require
verification calibration. `registeredCount=0` does not block first enrollment.

Enrollment and verification multipart requests additionally accept optional `padEvidence`,
an opaque protected capture receipt (provider maximum 16 KiB). A supported provider must reject
missing evidence and bind it to shop, staff, current session, purpose, challenge and submitted
frame. The context-aware PAD method fails closed by default, including for legacy image-only
providers. A client `live=true`, arbitrary receipt or challenge plus static photo is insufficient.
See [provider protocol and approval](face-validation-checklist.md). No supported provider or new
production capture semantics are claimed by accepting the field.
