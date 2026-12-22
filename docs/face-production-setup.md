# Face status/settings production setup and diagnosis

## Current implementation update

The authoritative validation process is [face-validation-checklist.md](face-validation-checklist.md).
Status now includes `diagnostics` with independent loaded/inference/approval flags, encryption
configuration flags and all blockers. `/api/staff/face/diagnostics` exposes the same details to
authorized shop administrators. Existing status fields remain compatible.

Shop enable uses enrollment prerequisites (`require(false)`), allowing the first authorized
enrollment before verification calibration exists. Verification and redemption still require
calibration. No existing registration is required for enrollment or shop enable.

The default biometric approval and PAD providers reject. An independently reviewed
`FaceModelApproval` and supported protected-capture `FaceLivenessService` must be integrated
before activation. No production keys, fabricated approval IDs or calibration values were added.
The new optional multipart `padEvidence` field carries a provider receipt, never a client decision.

## Confirmed evidence and remaining uncertainty

Inspection started from backend commit `04da439` and the existing face module. Confirmed before
this change: no GET/PUT `/api/staff/face/settings` mappings; `/status` lacked `ok`, settings,
registration aggregate, update timestamp and detailed authentication-readiness fields. No
persistent shop face opt-in existed. Generic `shop_settings` contains currency/tax/locale data,
so V79 introduces an isolated table instead of coupling biometric switches to those updates.

Backend controller/configuration are unconditionally registered. Security requires existing
authenticated sessions and owner/admin authorization on management routes. Global disablement
is not conditional controller removal and must not produce NOT_FOUND.

The accessible frontend default branch was read through GitHub, without edits:

- [lib/face/server.ts](https://github.com/Sanlinns/binhlaig-shop/blob/main/lib/face/server.ts),
  blob `4777d11be91ece43809b0dc55c4f56780b704a32`: local unavailable stub, no Spring status fetch.
- [lib/face/client.ts](https://github.com/Sanlinns/binhlaig-shop/blob/main/lib/face/client.ts),
  blob `fbc2174390a9e3a8e15da723d941f7e6edd33bad`: GET `/api/face/status`, expects HTTP success and `ok=true`.
- [lib/face/types.ts](https://github.com/Sanlinns/binhlaig-shop/blob/main/lib/face/types.ts),
  blob `33b29740fbfe5972b650fb050de4dd4b764846d5`: literal false/null readiness/count types and proposed capture DTOs.
- [components/face/FaceSettings.tsx](https://github.com/Sanlinns/binhlaig-shop/blob/main/components/face/FaceSettings.tsx),
  blob `a73895aed481b69538f04d453a57ae920371d367`: disabled switch, static readiness/count descriptions.
- `app/api/face/status/route.ts` delegates to that stub.

These files do not match all labels in the supplied production display. Production may run
another frontend revision or an uncommitted adapter; its exact outgoing backend request is
unverified. Repository-level contract gaps are confirmed; the displayed production 404 cannot
be attributed conclusively to one of them without that request and deployment version.

Read-only unauthenticated production GET probes at 2026-12-19 14:57:43–44 UTC returned HTTP 401
for both `/api/staff/face/status` and `/api/staff/face/settings`, with Cloudflare and Spring-style
security/error headers. They prove connectivity to authentication handling, not controller
existence: security can reject before route resolution. No production credentials, authenticated
probe, proxy configuration, SSH access or deployed image digest were available. An outdated jar,
incorrect upstream prefix/method, frontend mismatch or proxy rewrite remains a hypothesis.
No evidence establishes Cloudflare as the cause, so no proxy/security bypass was added.

## API and frontend changes still required

Backend management routes, all owner/admin authenticated:

```text
GET    /api/staff/face/status
GET    /api/staff/face/settings
PUT    /api/staff/face/settings
GET    /api/staff/face/{numericStaffPrimaryKey}
DELETE /api/staff/face/{numericStaffPrimaryKey}
```

Existing challenge/register/verify/redeem and key-rotation routes are preserved. Exact JSON,
multipart fields, per-staff authorization and session exchange are in [face-api-contract.md](face-api-contract.md).
Settings are accessible when disabled or models are missing. GET returns 200 and a safe diagnostic
code; expected unavailable operations/blocked enable return 503 face codes, not generic NOT_FOUND.
All management responses use `Cache-Control: private, no-store`.

Required Next.js follow-up (not implemented in this backend repository):

1. Keep browser `/api/face/status` as a Next.js route, but change its server adapter to forward
   the validated server-side owner bearer to `${backendOrigin}/api/staff/face/status`. Do not
   call `${backendOrigin}/api/face/status` or leak the bearer to browser diagnostics/logs.
2. Add Next.js GET/PUT `/api/face/settings` forwarding to Spring `/api/staff/face/settings` using
   the same existing session validation and mutation origin checks. Never infer `shopId` from a
   request or forward an owner credential on behalf of a paired visitor/cashier. These management
   endpoints require admin access; the current requireFaceAccess(false) shared-terminal branch
   cannot be used to elevate a visitor to Spring owner status.
3. Replace literal false/null FaceStatus types with real booleans, numeric registeredCount,
   nullable ISO timestamps, the full diagnostic fields, and READY/NOT_VALIDATED/other model states.
   Preserve backend error codes/messages and HTTP status. `ok=true` means diagnostic success;
   only authenticationReady/available indicate biometric usability. A network error/503 must
   remain unknown/unavailable, never fabricated zero registrations.
4. Display the Next.js server FACE_AUTH_ENABLED flag separately from backend serverEnabled.
   Read `/settings.enabled` or shopEnabled as the switch preference; show backendReady separately
   from connectivity. Offer disabling even if dependencies fail. Enabling must await authoritative
   PUT success and the backend will currently reject it. A local switch must never enable login.
5. Adopt the actual challenge contract: `{staffId,purpose:"ENROLL"|"VERIFY",consent}`; response
   `challenge`, `purpose`, `staffId`, `expiresInSeconds`. Proposed frontend `id`/`challengeId` and
   `expiresAt` are not backend fields. Enrollment multipart also needs challenge and consent.
6. Use staff database PKs for face requests, distinct from the business/barcode staff identifier.
   Future approved live capture must follow the PAD protocol. Do not forward photos or offer
   real enrollment until enrollmentSupported. Successful `/verify` returns a 30-second opaque
   result; exchange at `/redeem` with the same source Spring session and installation. Only its
   server-issued STAFF AuthResponse/cookie can replace frontend account state; verified=true
   cannot. Redemption revokes the source owner session atomically as documented.

Backend changes alone cannot rewrite the existing stub, enable the Next.js server flag or
make a missing PAD provider ready. The UI must continue to show unavailable truthfully.

## Environment variables

No new readiness bypass flags were introduced. The backend uses YAML placeholders into the
existing typed FaceProperties; application.properties also remains intact. Compose forwards:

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
FACE_TEMPLATE_KEYS_JSON=
FACE_TEMPLATE_ACTIVE_KEY_VERSION=
FACE_VERIFICATION_THRESHOLD=
FACE_CALIBRATION_ID=
FACE_CALIBRATION_MODEL_VERSION=
```

`FACE_TEMPLATE_KEYS_JSON` is a secret JSON version -> standard Base64 32-byte AES key map.
`FACE_TEMPLATE_ACTIVE_KEY_VERSION` selects its encryption key. JWT/session key reuse is forbidden;
never derive biometric keys from those credentials. Key rotation/deletion are documented in
the API contract. Missing/invalid optional keys disable biometric operations without failing POS startup.

Threshold has no production default: obtain an evaluated cosine threshold, external calibration
record ID and exact model/preprocessing version before setting those three variables. The model
version is `sface-2021dec:0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79:java-align-v1`.
Even providing these cannot override absent PAD or biometric approval. There is no variable
that marks an unvalidated model READY or forces an authentication result.

## Secure local key provisioning

These are instructions only; no keys are generated, committed or printed by this change.
For a temporary local PowerShell process, generate directly into its environment without output:

```powershell
if ($env:FACE_TEMPLATE_KEYS_JSON -or $env:FACE_TEMPLATE_ACTIVE_KEY_VERSION) {
  throw 'Existing face key configuration detected. Preserve it; use the reviewed rotation procedure.'
}
$faceKeyBytes = New-Object byte[] 32
$faceRng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
  $faceRng.GetBytes($faceKeyBytes)
  $env:FACE_TEMPLATE_KEYS_JSON = (@{v1=[Convert]::ToBase64String($faceKeyBytes)} | ConvertTo-Json -Compress)
  $env:FACE_TEMPLATE_ACTIVE_KEY_VERSION = 'v1'
} finally {
  [Array]::Clear($faceKeyBytes,0,$faceKeyBytes.Length)
  $faceRng.Dispose()
  Remove-Variable faceKeyBytes,faceRng
}
```

For Ubuntu, generate once in a private directory outside the checkout/build context:

```sh
# Use a fresh shell with tracing disabled. Do not replace an existing production key ring.
set +x
[ -z "${FACE_TEMPLATE_KEYS_JSON:-}" ] && [ -z "${FACE_TEMPLATE_ACTIVE_KEY_VERSION:-}" ] || { echo 'Existing face keys: preserve them.' >&2; exit 1; }
umask 077
# Run in the operator's protected secrets directory. Noclobber preserves an existing key.
(set -C; openssl rand -base64 32 > face-v1.base64) || exit 1
face_key_value="$(cat face-v1.base64)"
export FACE_TEMPLATE_KEYS_JSON="{\"v1\":\"$face_key_value\"}"
export FACE_TEMPLATE_ACTIVE_KEY_VERSION=v1
unset face_key_value
```

These commands are for **first provisioning only** after checking the deployment secret store
for existing keys, even when the current shell has no face variables. The exact JSON format is
`{"v1":"<standard Base64 encoding of exactly 32 random bytes>"}`; the angle-bracket value is a
format description, not a valid key. Versions match `[A-Za-z0-9_-]{1,64}`, maximum 16 entries.
For rotation generate a new independent 32-byte key under an unused version, merge it into the
existing secret map without removing entries, then change `FACE_TEMPLATE_ACTIVE_KEY_VERSION`.
Use the existing per-staff rotate-key API and retain old keys until every dependent template and
backup has been addressed. Never run first-provisioning snippets as a rotation procedure.
Dedicated face keys must not reuse JWT, session or other application secrets. Avoid shell
transcripts/debug tracing and persist through the established secret manager without printing.

## Validation commands for Windows and Ubuntu

Windows, from the repository (Java 21):

```powershell
.\scripts\install-face-models.ps1
$env:FACE_REAL_MODELS_TEST='true'
.\mvnw.cmd verify
Remove-Item Env:FACE_REAL_MODELS_TEST
```

Ubuntu Server, from the repository (Java 21 and curl/coreutils):

```sh
sh scripts/install-face-models.sh
FACE_REAL_MODELS_TEST=true ./mvnw verify
```

Then execute authorized reference/camera evaluation, obtain reviewed model/PAD approvals and
verification calibration, provision/preserve encryption secrets, and inspect administrator status.
Keep server/shop opt-ins disabled until those dependencies are satisfied. These are validation
commands; deployment remains an explicit release operation. See the checklist for protected
capture and the external fixtures that are still required on both target operating systems.

Persist the same key ring in protected deployment secrets before storing templates; process-only
environment disappears on restart. Do not regenerate keys for every application start, replace an
existing active key, use `set -x`, paste real keys into shell commands, or print resolved Compose
configuration. Keep old versions until all profiles are re-encrypted. Loss of keys requires
deletion and fresh consented enrollment. Private .env was not modified by this implementation.

## Ubuntu Server and Docker deployment instructions

These are operator-run deployment steps, not actions executed against production here.

1. Review/pin this backend revision and take the normal PostgreSQL backup. Preserve current POS
   secrets, JWT/session settings, origins, uploads and all database/photo volumes. Keep
   FACE_AUTH_ENABLED=false and the frontend toggle disabled while PAD is unavailable.
2. On a build machine with Java 21, run the wrappers and build the image using the unchanged
   Dockerfile. The existing Temurin 21 JDK/JRE Linux base uses glibc and supports CPU ORT;
   Alpine/musl is not substituted. No GPU/native-library package installation is required.

```sh
./mvnw clean test
./mvnw clean package
docker compose --env-file .env -f docker/docker-compose.yml build api
```

3. Default disabled deployment needs no model directory. If provisioning reviewed models for
   infrastructure diagnostics, run the pinned installer and validate the optional override:

```sh
sh scripts/install-face-models.sh
docker compose --env-file .env -f docker/docker-compose.yml config --quiet
docker compose --env-file .env -f docker/docker-compose.yml -f docker/docker-compose.face.yml config --quiet
```

   The override maps `../models/face` relative to docker/docker-compose.yml to `/app/models/face:ro`
   and sets FACE_MODEL_DIRECTORY=/app/models/face inside the container. It refuses to create a
   missing host directory. Preserve these notices and weights outside the image.

4. Update only the API through the established release procedure; these are the concrete Compose
   forms when that is the existing deployment mechanism:

```sh
# Ordinary disabled deployment, no model mount needed:
docker compose --env-file .env -f docker/docker-compose.yml up -d --no-deps api
# Alternative, only when the optional read-only model mount is intended:
docker compose --env-file .env -f docker/docker-compose.yml -f docker/docker-compose.face.yml up -d --no-deps api
```

   Flyway applies V79 on normal startup after V78. It creates shop_face_settings with default false
   and a partial profile statistics index. It does not seed enabled shops, reset staff profiles,
   edit an applied migration or change unrelated shop settings. Do not run Hibernate schema update,
   delete Flyway history, drop volumes or issue destructive SQL. Settings change is opt-in per shop.

5. Confirm the running image/revision and Flyway history through existing secured operations.
   A read-only database check is `SELECT version,description,success FROM flyway_schema_history
   WHERE version IN ('78','79') ORDER BY installed_rank;`. Do not expose a new public actuator
   mappings/diagnostic endpoint. Check authenticated HTTP responses using the instructions below.
6. The JNI loader needs a writable extraction directory that permits native library mapping.
   On hardened containers with noexec /tmp, provide a private executable temp directory through
   the existing runtime's tmp/mount configuration. An isolated `rw,exec,nosuid,nodev` tmpfs passed
   the CPU smoke probe; do not weaken unrelated host mounts. CPU/native RSS/load/soak validation
   and full target-server testing remain required before future biometric activation.

Native extraction and background synthetic probes occur only with FACE_AUTH_ENABLED=true and
supported model files present. Model or key failure stays confined to face operations; the main
health remains unaffected. Enabling that flag alone does not enable shop authentication.

## Authenticated API diagnosis without storing production credentials

Run from a trusted operator shell. Read the short-lived owner access token interactively rather
than putting its value in command history; do not share response headers containing credentials.

```sh
read -r -s -p 'Owner access token: ' FACE_TEST_BEARER; printf '\n'
export FACE_TEST_BEARER
curl --silent --show-error --include \
  -H "Authorization: Bearer $FACE_TEST_BEARER" \
  https://api.binhlaig.com/api/staff/face/status
curl --silent --show-error --include \
  -H "Authorization: Bearer $FACE_TEST_BEARER" \
  https://api.binhlaig.com/api/staff/face/settings
curl --silent --show-error --include -X PUT \
  -H "Authorization: Bearer $FACE_TEST_BEARER" -H 'Content-Type: application/json' \
  --data '{"enabled":false}' https://api.binhlaig.com/api/staff/face/settings
unset FACE_TEST_BEARER
```

The PUT example intentionally disables only face opt-in; it is not a read-only diagnostic and
must be run only when that shop change is intended. PowerShell equivalents use curl.exe and a
securely prompted bearer held in a temporary variable; never embed a real token in examples/logs.

If authenticated public requests return NOT_FOUND, compare the exact same method/path against
the operator-accessible origin (for example localhost:8080 on the backend host, retaining its
normal security). If both fail, inspect running image digest/commit, controller registration and
deployment prefix. If origin succeeds and public routing fails, inspect proxy rewrites/Cloudflare
rules and Next.js upstream origin. If the browser calls /api/face/status, inspect the Next.js
server adapter, because Spring owns /api/staff/face/status. Unauthenticated 401 cannot prove
either a missing route or a successful deployment. Do not fix routing by making diagnostics public.

## Production readiness checklist

- [ ] Correct backend image/revision serving authenticated status and settings; V79 successful.
- [ ] Frontend dynamic contract/proxy aligned; settings/count/timestamp no longer fabricated.
- [ ] Server and per-shop opt-ins distinguishable; disable available independently of models.
- [ ] Approved detection/embedding artifacts and notices pinned; reference alignment/output parity
  and target-population evaluation completed. Synthetic inference alone is not biometric validation.
- [ ] Commercially permitted PAD artifact and challenge-bound tablet evidence protocol approved
  and implemented, including photograph/video replay testing. Current provider remains unavailable.
- [ ] Dedicated persistent AES keys provisioned, backups/rotation/deletion tested and protected.
- [ ] Version-bound threshold calibration evaluated and recorded; no invented default.
- [ ] Enrollment consent/withdrawal/retention policy approved; alternative authenticated login retained.
- [ ] Tenant/session authorization, source-owner revocation, rate limits and deployment load/soak tests passed.

Current expected blockers are PAD, biometric model validation/parity and calibrated policy/key
provisioning. Existing Staff ID/password, barcode, JWT, refresh, checkout and inventory are unchanged.
A Staff ID-only or barcode-only fallback does not provide equivalent authentication security.

## Validation performed for this update

2026-12-20, Windows Temurin Java 21.0.11 and the existing Maven wrapper:

| Check | Actual result |
| --- | --- |
| `mvnw.cmd clean test` | BUILD SUCCESS; 994 discovered, 601 executed, 393 skipped; no failures/errors |
| `mvnw.cmd clean package` | BUILD SUCCESS; same totals; executable jar includes V79 |
| Face test suites | All 87 passed, zero skipped |
| PostgreSQL face integration | All 13 passed on disposable PostgreSQL 16; actual V78 and V79 SQL applied |
| Real AI inference | YuNet and SFace native CPU synthetic probes and adapter tests passed |
| Disabled native startup | Fresh-JVM test passed; disabled face configuration initializes no ORT class |
| Linux native compatibility | Isolated existing Linux amd64 deployment image printed ONNX_CPU_INFERENCE_OK using the licensed arithmetic graph |
| Compose | Base and read-only face override `config --quiet` passed; no production services started |
| Packaging/privacy | V79 included; biometric model files and test arithmetic graph absent from production jar |
| Diff validation | `git diff --check` passed |

PostgreSQL tests cover real aggregates, latest timestamps, inactive/invalid/deleted profiles,
shop isolation, compare-and-set races, challenge invalidation and preservation of existing
registrations. A service/application-context restart with fresh connections proved settings
are persisted in PostgreSQL; full POS startup on a production-like schema is not claimed.
Biometric workflow success tests still use clearly labeled mocked providers. Synthetic real
model inference is not an end-to-end staff authentication or PAD validation test.

The 393 existing integration tests remain gated by missing dedicated database environment
variables: APPLICATION_TEST_URL, CALENDAR_TEST_URL, CATALOG_TEST_URL, COSTING_TEST_URL,
FINANCE_TEST_URL, MINI_SHOP_TEST_URL, NOTES_TEST_URL, PURCHASE_TEST_URL, SESSION_TEST_URL,
SHEET_TEST_URL, STOCK_TEST_URL and WAREHOUSE_ARCHIVE_TEST_URL. None were removed or disabled.
Existing runnable authentication, refresh, staff login, checkout, inventory and receipt tests
passed. Existing storage tests were extended to apply V79 and explicitly enable their isolated
synthetic fixture; production defaults and biometric validation were not relaxed.

No production database, private .env, deployment, frontend source, model weight or credential
was modified. Existing model installers were reused; local model hashes were checked against
the pinned official values. The disposable database container is removed after validation.

## Changed files

Created:

```text
docs/face-model-installation.md
docs/face-production-setup.md
src/main/resources/db/migration/V79__shop_face_settings.sql
src/main/java/com/binhlaig/pos/face/service/FaceSettingsService.java
src/test/java/com/binhlaig/pos/face/service/FaceAvailabilityTest.java
src/test/java/com/binhlaig/pos/face/service/FaceSettingsServiceTest.java
```

Modified:

```text
docs/face-api-contract.md
src/main/java/com/binhlaig/pos/face/FaceApiAdvice.java
src/main/java/com/binhlaig/pos/face/FaceController.java
src/main/java/com/binhlaig/pos/face/exception/FaceErrorCode.java
src/main/java/com/binhlaig/pos/face/exception/FaceException.java
src/main/java/com/binhlaig/pos/face/model/FaceModelStatus.java
src/main/java/com/binhlaig/pos/face/service/FaceAvailability.java
src/main/java/com/binhlaig/pos/face/service/FaceModelService.java
src/main/java/com/binhlaig/pos/face/service/FaceSessionService.java
src/main/java/com/binhlaig/pos/face/service/FaceStore.java
src/main/java/com/binhlaig/pos/face/service/FaceWorkflow.java
src/main/java/com/binhlaig/pos/face/service/OpenCvFaceModels.java
src/test/java/com/binhlaig/pos/face/FaceControllerTest.java
src/test/java/com/binhlaig/pos/face/service/FaceSessionServiceTest.java
src/test/java/com/binhlaig/pos/face/service/FaceStorePostgresTest.java
src/test/java/com/binhlaig/pos/face/service/FaceWorkflowTest.java
src/test/java/com/binhlaig/pos/face/service/OnnxFaceModelRuntimeTest.java
src/test/java/com/binhlaig/pos/face/service/OpenCvFaceModelsTest.java
```

No new dependencies, runtime feature variables or changes to existing applied migrations,
SecurityConfig, owner/staff login, SessionStore, Staff/Shop entities, pom.xml or Dockerfile.
