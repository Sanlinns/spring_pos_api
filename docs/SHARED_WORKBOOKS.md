# Persistent workbook share links

The normal owner flow is create once, list existing links, copy the stored original token, or delete the selected link. No manual token-recovery workflow is required or exposed. The former POST /api/sheet/shares/{shareId}/recover endpoint and its DTO/service method have been removed. No frontend files were changed.

## Owner API

All owner endpoints require the existing validated Office JWT. Ownership is derived from its string subject and checked against the existing UUID workbook ID. Other-owner/missing shares return 404 without exposing ownership details. Responses retain private/no-store cache headers.

| Method | Endpoint | Behavior |
|---|---|---|
| POST | /api/sheet/workbooks/{workbookId}/shares | Creates one share, generates a 32-byte SecureRandom token and returns id/token/workbookId/permission/enabled/expiresAt/createdAt with HTTP 201. |
| GET | /api/sheet/workbooks/{workbookId}/shares | Lists persisted shares, including disabled/expired records, without raw tokens, hashes or ciphertext. Never generates tokens or writes records. |
| GET | /api/sheet/shares/{shareId}/token | Returns HTTP 200 `{ "id": "SHARE_UUID", "token": "EXACT_ORIGINAL_TOKEN" }` after AES-GCM decryption and SHA-256 verification. Never rotates, re-encrypts, enables or renews a token. |
| DELETE | /api/sheet/shares/{shareId} | Permanently deletes only the selected share, returns empty HTTP 204 after commit, and leaves the workbook unchanged. |

The existing PATCH /api/sheet/shares/{shareId} remains available for permissions, expiration and temporary disabling. expiresInDays accepts integers 1-365; omission preserves expiration, explicit null removes it, and renewal is calculated from current server time. A disabled link stays disabled unless enabled=true is explicitly supplied. None of these settings changes its token/hash/ciphertext.

Copying is allowed for active, expired and temporarily disabled links. It does not grant public access to an expired or disabled link. Permanently revoked links return 410; permanently deleted links return 404. List recoverable indicates that authorized copying can decrypt and verify the stored original; expiry and temporary disabling do not make it false.

## Token storage and persistent key

The existing AES-256-GCM implementation is retained. PostgreSQL sheet.workbook_shares stores token_hash, encrypted_token, token_nonce and encryption_key_version. Plaintext tokens are never persisted. Each new share gets exactly 32 random token bytes, encoded as unpadded Base64URL (43 characters), plus a fresh 12-byte encryption nonce. The authenticated envelope binds ciphertext to the share ID, workbook ID and hash. The hash still exclusively authorizes public requests. Public access never decrypts tokens.

Configure SHEET_SHARE_ENCRYPTION_KEY_BASE64 as standard Base64 of the persistent dedicated 32-byte AES key in your deployment secret store. Keep the same key across restarts and instances. SHEET_SHARE_ENCRYPTION_KEY_VERSION defaults to v1 and must continue to match stored metadata. The older SHEET_SHARE_TOKEN_KEY_BASE64 setting remains a fallback for existing installations. Do not generate a replacement key on startup; the backend does not generate keys automatically. It generates only new tokens and nonces during explicit share creation.

Missing/invalid key configuration causes new share creation to fail with HTTP 503 ENCRYPTION_KEY_UNAVAILABLE, rather than silently creating an unrecoverable link. Copying encrypted records with an unavailable key/version returns the same 503; authenticated-decryption failure with wrong key bytes or damaged storage returns safe HTTP 500 TOKEN_DECRYPTION_FAILED. Existing public access remains governed by the token hash and share state, independently of encryption-key availability. Retain the persistent key in secure backup procedures; multi-key rotation is not implemented.

Existing Flyway migrations V61-V64 remain unchanged. V63 adds encrypted storage; V64 adds nonce/key-version metadata, backfills metadata from V63 envelopes without changing tokens, and prevents nonce reuse per key version. This simplification adds no migration and changes no existing records.

## Legacy links

Hash-only legacy records keep their exact IDs, hashes and current URLs. They remain usable under their existing permission/expiry/enabled rules and may still be listed, configured or deleted. Listing/copying never replaces them or creates new links. They report recoverable=false; owner copying returns HTTP 409 TOKEN_NOT_RECOVERABLE with a clear message that the original token was not stored and the existing URL is unchanged.

A SHA-256 hash cannot recover an unavailable original token. The backend reports that limitation rather than requiring a recovery wizard or silently rotating the URL. A known URL can still be used directly; no backend recovery POST is part of the normal share flow.

## Public access, deletion and history

GET/PUT /api/sheet/public/{token} remain anonymous token-authorized endpoints. Public requests reject unknown/deleted tokens with 404, expired/disabled/revoked links with 410, VIEW saves with 403, and stale revisions with 409. Guest EDIT saves still update the original workbook through the existing validation and JPA revision mechanism. Copying/listing leaves workbook data and revision unchanged.

Operations touching shares and workbooks retain the workbook-before-share lock order. A guest save that finishes before share deletion may commit; waiting/new saves after deletion cannot use the removed token. Deleting a share removes its encrypted token metadata and hash with the same row. The existing ON DELETE SET NULL history reference preserves snapshots and GUEST attribution. Unrelated links and workbooks remain unchanged.

Workbook DELETE continues to soft-delete the selected workbook and revoke its shares atomically. Restoring a workbook does not reactivate those shares. The separate permanent-workbook deletion cascades only that workbook's shares and history. Active workbook lists/pagination exclude trashed workbooks.

History remains sensitive data with the existing recommended 90-day retention while keeping at least the latest 50 snapshots per workbook. Retention is a maintenance task, not a share-dialog workflow. A bounded batch is:

```sql
WITH obsolete AS (
 SELECT h.id FROM sheet.workbook_edit_history h
 WHERE h.updated_at < CURRENT_TIMESTAMP - INTERVAL '90 days'
 AND h.new_revision < (
  SELECT max(recent.new_revision) - 50 FROM sheet.workbook_edit_history recent
  WHERE recent.workbook_id = h.workbook_id
 ) ORDER BY h.updated_at LIMIT 1000
)
DELETE FROM sheet.workbook_edit_history h USING obsolete o WHERE h.id=o.id;
```

Token-bearing paths and token responses must stay out of logs. Existing embedded Tomcat exclusions, framework logging restrictions, safe JSON errors, and no-store headers remain. Configure external proxy/APM/Next.js logging to omit token URLs, authorization headers and token-response bodies as well.

## Run and verify

Use existing database settings and OFFICE_JWT_SECRET_BASE64/ISSUER/AUDIENCE plus the persistent Sheet encryption key. From spring_pos_api:

```powershell
./mvnw.cmd spring-boot:run
```

Tests use only an explicitly configured disposable PostgreSQL database named sheet_test; never point them at application/production storage:

```powershell
$env:SHEET_TEST_URL = 'jdbc:postgresql://localhost:55439/sheet_test'
$env:SHEET_TEST_USER = 'sheet_test'
# Set SHEET_TEST_PASSWORD for that isolated test database.
./mvnw.cmd verify
```

Regression tests verify that repeated list/copy operations do not mutate share records, that expired/disabled links copy the same token but remain publicly inaccessible, and that hash-only links remain unchanged. The restart test creates a link in one Spring backend context, closes it and its persistence resources, starts another context against the same PostgreSQL database and persistent key, and copies the identical token without changing its stored row or workbook. Existing authorization, revision, deletion, history, encryption and POS/Factory security tests remain in the suite.

Files changed for simplification: WorkbookShareController.java, WorkbookShareService.java, WorkbookExceptionHandler.java, WorkbookApiTest.java, WorkbookPostgresTest.java, and this document. Removed: dto/RecoverShareRequest.java. No new schema, authentication system or configuration key was introduced.

Verification: Maven verify BUILD SUCCESS. 518 tests discovered: 262 passed, 256 skipped under existing opt-in conditions, zero failures/errors. All 22 PostgreSQL workbook tests and 27 workbook HTTP tests ran, including closing/restarting the Spring backend context with the same persistent key. POS BusinessTypeSecurityTest (7) and FactoryStockSecurityTest (2) passed. The isolated PostgreSQL 16 test container was removed. Application data and unrelated working-tree changes were untouched. No commit, push or deployment was performed.

## Share creation configuration diagnosis

The reported request was reproduced against the existing local backend on port 8080 using the existing Office JWT contract without printing credentials: owner GET shares returned 200, while owner POST creation returned 503 with code ENCRYPTION_KEY_UNAVAILABLE. The frontend's 502 is its proxy/service-unavailable presentation of this upstream failure. Read-only PostgreSQL inspection confirmed V63 and V64 succeeded and encrypted_token, token_nonce and encryption_key_version exist. The failure occurs in encryption configuration before INSERT, not in field mapping or a database constraint. Neither the canonical nor legacy Sheet AES key is configured in the local .env or .env.office files; Office JWT configuration is separate and must not be reused as the AES key.

The fix resolves canonical and legacy settings independently. A blank canonical variable now falls back to the existing legacy key, including when blank variables are forwarded by Compose. A nonblank invalid canonical key fails closed instead of silently switching to different key bytes. Empty optional key version defaults to v1; nonblank invalid versions are rejected. Surrounding whitespace is removed before strict standard-Base64 decoding, which must produce exactly 32 bytes. No key is generated or changed automatically.

Safe startup diagnostics and HTTP 503 responses now distinguish KEY_MISSING, KEY_INVALID_BASE64, KEY_WRONG_LENGTH and KEY_VERSION_INVALID. A requested historical version that is unavailable reports KEY_VERSION_UNAVAILABLE. The JSON retains code ENCRYPTION_KEY_UNAVAILABLE and adds a non-secret reason field. No key values, fingerprints, authorization headers or tokens are logged or returned in errors. An unavailable configuration still fails creation; it is never hidden with a fake success or plaintext/hash-only downgrade.

Supply the existing dedicated persistent key through SHEET_SHARE_ENCRYPTION_KEY_BASE64, or leave that blank and retain SHEET_SHARE_TOKEN_KEY_BASE64. Keep SHEET_SHARE_ENCRYPTION_KEY_VERSION at the version already in use (v1 by default). The same key bytes must remain configured across restarts. Compose now explicitly forwards canonical, legacy and version variables from the host/.env. Both .env.example and .env.office.example document these settings without real secrets. For direct local Spring startup, add only the Sheet settings to your existing .env.office or process environment; a repository .env by itself is not automatically imported by Spring, whereas Compose reads it through env_file. Do not overwrite existing Office/POS credentials or replace a persistent AES key.

The running backend was not restarted or deployed and actual secret files were not changed. Creation against that running service remains dependent on supplying its existing AES key through the approved configuration/restart process. If no dedicated key was ever provisioned, initial provisioning is required; the code intentionally does not invent one. No existing key was replaced and no application record was deleted or rotated. The failed diagnostic POST did not create a share.

Files changed for this fix: ShareTokenCipher.java, ShareTokenException.java, WorkbookExceptionHandler.java, application.properties, docker/docker-compose.yml, .env.example, .env.office.example, ShareTokenCipherTest.java, WorkbookApiTest.java, WorkbookPostgresTest.java, and this document. WorkbookShareService's existing encrypted transactional insert and database migrations required no changes. Unrelated POS/Factory source was preserved.

Tests cover Spring binding with blank canonical plus valid legacy key, canonical precedence, refusing an invalid nonblank canonical fallback, safe configuration categories, HTTP 503 propagation, no partial inserts or workbook changes on missing keys, successful encrypted creation with a legacy key, and copying after closing/restarting the backend context with the same bytes under the canonical key setting.

Creation/configuration verification: Maven verify BUILD SUCCESS, 523 tests discovered, 267 passed, 256 skipped under existing opt-in conditions, zero failures/errors. All 23 PostgreSQL workbook tests, 28 workbook HTTP tests, 5 cipher/configuration tests, POS BusinessTypeSecurityTest (7), and FactoryStockSecurityTest (2) passed. The isolated PostgreSQL 16 test container was removed. Actual application schema was queried read-only; no key was generated/replaced, no actual configuration secret file was changed, and nothing was committed, pushed, restarted or deployed.
