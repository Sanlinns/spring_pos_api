# Public Note Submission and Share Management

## Diagnosed share-list routing failure

The reported GET `/api/notes/shares` error was reproduced with authenticated
MockMvc: when only NoteController was registered, Spring selected
`NoteController.get(Authentication, String)` via `/api/notes/{id}`. The captured
id was `shares`; explicit UUID validation returned 400 NOTE_INVALID_ID.

The local JVM on port 8080 (PID 10484 when inspected) was running the older
`target/pos-0.0.1-SNAPSHOT.jar`, started at 21:24 on 2026-12-16. Its JAR contains
NoteController and image routes but contains neither NoteShareController nor
PublicNoteController. JVM class inspection confirmed NoteController was loaded
and NoteShareController was absent. The newer source contains both share
controllers under the normal `com.binhlaig.pos` scan. This is a stale running
artifact, not controller declaration order, missing authentication or a database
error. The global handler correctly reports the UUID validation exception.

The current source reserves the literal `shares` segment from note-ID routes
using Spring's path-variable regex `(?!shares$).+`, including the image parent
route. Other malformed note IDs still reach explicit UUID validation and return
400 NOTE_INVALID_ID. Valid UUID routes remain unchanged. If the share controller
is absent, the reserved path is now an unmapped resource (404), never a Note UUID.

Authenticated full-application tests assert the registered handler is
`NoteShareController.list`, returning 200 and `[]` for an owner with no links.
They also inspect all four registered share paths, verify creation/listing,
revocation/rotation, public token handling, private UUID routes and image access.

**Restart required:** no running backend was replaced or deployed automatically.
The old process will keep returning the old behavior until stopped and restarted
with a newly built artifact containing the share controllers and V77 migration.
Do not restart it with the existing old root target JAR.

## API and authentication

| Method | Path | Authentication | Success |
| --- | --- | --- | --- |
| GET | /api/notes/shares | Existing POS Bearer JWT; USER/ADMIN owner | 200 array |
| POST | /api/notes/shares | Existing POS Bearer JWT; USER/ADMIN owner | 201 link + one-time token |
| PATCH | /api/notes/shares/{id}/revoke | Same owner | 200 acknowledgement |
| POST | /api/notes/shares/{id}/rotate | Same owner | 200 link + replacement token |
| POST | /api/public/notes/info | Share token header and allowed Origin | 200 minimal info |
| POST | /api/public/notes/submit | Share token header and allowed Origin | 201 acknowledgement |

Management uses AccountPrincipal and the existing AccountContextService owner rule.
STAFF role labels do not grant owner permissions. Every management query is scoped
to shopId, accountType and accountId. Existing session/JWT, account, shop and
subscription restrictions remain in force. Other owners cannot manage a link.

Public requests require:

```http
X-Note-Share-Token: <raw-token>
Origin: https://your-configured-frontend.example
```

Only the two listed POST endpoints bypass login. Bearer authentication is not
used for them. Do not send share tokens in API paths or query strings. Responses
are private/no-store. Private notes and attachment downloads still require JWT.

## Management requests

POST /api/notes/shares, application/json:

```json
{"linkName":"Daily Purchase Notes","allowImages":true,"maxImages":5,"maxSubmissions":100,"expiresInDays":7}
```

201 example (token shown as a placeholder):

```json
{"id":"550e8400-e29b-41d4-a716-446655440000","linkName":"Daily Purchase Notes","token":"<one-time-url-safe-token>","active":true,"allowImages":true,"maxImages":5,"maxSubmissions":100,"submissionCount":0,"status":"ACTIVE","expiresAt":1797408000000,"createdAt":1796803200000,"updatedAt":1796803200000}
```

linkName is required, trimmed and nonblank, maximum 160 Unicode code points.
Defaults are allowImages=true, maxImages=5, maxSubmissions=100, expiresInDays=7.
Allowed ranges: maxImages 1..10, maxSubmissions 1..10000, expiresInDays 1..90.
Unknown fields and client ownership identifiers are rejected.

GET /api/notes/shares returns `[]` or plain metadata objects:

```json
[{"id":"550e8400-e29b-41d4-a716-446655440000","linkName":"Daily Purchase Notes","active":true,"allowImages":true,"maxImages":5,"maxSubmissions":100,"submissionCount":0,"status":"ACTIVE","expiresAt":1797408000000,"createdAt":1796803200000,"updatedAt":1796803200000}]
```

List responses never contain token or tokenHash. Status is ACTIVE, EXPIRED,
REVOKED or LIMIT_REACHED. revokedAt is included when present, in epoch milliseconds.

PATCH /api/notes/shares/{id}/revoke returns:

```json
{"ok":true,"id":"550e8400-e29b-41d4-a716-446655440000","active":false}
```

Previously submitted notes remain private and available to their owner.
POST /api/notes/shares/{id}/rotate returns the link metadata with a new raw token.
The previous token immediately becomes invalid. Rotation preserves link identity,
quota, idempotency records and expiry. It rejects revoked or expired links.

Tokens are generated from 32 SecureRandom bytes and encoded as 43 URL-safe Base64
characters without padding. Only their SHA-256 hash is stored. A lost raw token
cannot be recovered from the list; rotate the link to obtain a replacement.
Share tokens are strings, not UUIDs. Share record IDs and note IDs are UUIDs.

## Public info and submission

POST /api/public/notes/info needs no body. Its only response fields are:

```json
{"linkName":"Daily Purchase Notes","allowImages":true,"maxImages":5,"expiresAt":1797408000000}
```

POST /api/public/notes/submit accepts multipart/form-data:

| Field | Rule |
| --- | --- |
| requestId | Required standard UUID; keep it unchanged for retries |
| title | Required nonblank text, trimmed, at most 160 Unicode code points |
| content | Optional Markdown text; preserved exactly, at most 100000 code points including appended image references |
| submittedBy | Optional trimmed name, at most 100 Unicode code points |
| images | Optional repeated file field, one part per selected/captured image |

Nonblank text or at least one image is required. Myanmar, English, Japanese,
emoji and multiline text are supported. NUL characters are rejected. Repeated
scalar fields, unknown fields and ownership identifiers are rejected.

Example FormData:

```ts
const data = new FormData();
data.set('requestId', requestId); // crypto.randomUUID() once per independent draft
data.set('title', title);
data.set('content', content);
if (submittedBy) data.set('submittedBy', submittedBy);
for (const file of selectedImages) data.append('images', file);
```

Let the client set the multipart boundary. 201 returns only:

```json
{"ok":true,"message":"Note submitted successfully","submittedAt":1797408000000}
```

No private note ID, owner/shop identifier, image URL or storage path is returned.
Each successful new request creates a new private note owned by the link creator.
Server-generated `![Image](/api/notes/{noteId}/images/{imageId})` references are
appended to the saved Markdown. New submitted notes start at revision 0 and appear
in the owner's updatedAt-descending notes list.

Visitors cannot supply inline image Markdown, raw HTML, private attachment links,
data URLs or executable URL schemes. These checks are conservative, including
encoded syntax and syntax inside code blocks. Ordinary text formatting remains
supported. Images can only come from the uploaded files; there are no public
attachment download routes.

JPEG, PNG and WebP validation/storage reuse the existing private Notes image
implementation, including signatures, decoding, dimensions, safe UUID filenames,
path containment and rollback cleanup. Each image is limited to 10 MiB, 8192 pixels
per side and 20000000 decoded pixels. The link allows at most 5 images by default,
configurable 1..10, subject to the existing per-note image cap. Camera files must
use supported formats; HEIC/SVG/executables are not accepted.

The public request limit is 101 MiB, including multipart overhead. Existing private
uploads retain their 11 MiB aggregate limit through the route-aware resolver.
The global individual file limit remains 10 MiB; existing product services retain
their own 5 MiB validation. No images are stored in note content as Base64.

## Transactions, limits and privacy

Every public request checks link validity, revocation, expiry and current owner/
shop/subscription status. Submissions lock the share row. The same link + requestId
with the same normalized fields and file bytes/metadata/order returns the original
successful acknowledgement. Different payloads return IDEMPOTENCY_CONFLICT.
Duplicate retries work even at the submission quota, but require a still-valid
link and remain subject to traffic rate limits. Failed attempts and successful
retries do not consume submission quota. Rotation preserves idempotency identity.

Notes, attachments, provenance, quota and idempotency are committed together.
Validation/storage failures roll back database changes and use existing file
rollback cleanup. No partial note or quota increment is retained.

PostgreSQL-backed limits apply independently to the socket client IP and link ID.
X-Forwarded-For/Forwarded are not read as arbitrary client identity. Behind a proxy,
visitors may share its peer IP; tune the limits or use trusted infrastructure
configuration rather than trusting client-provided headers. Request/content/token
logging is suppressed for share routes; reverse-proxy logging must also omit tokens.

## Errors

Errors use status/code/message fields in the existing style, without internal details.

| HTTP | Codes |
| --- | --- |
| 400 | INVALID_NOTE_TITLE, INVALID_NOTE_CONTENT, INVALID_REQUEST_ID, INVALID_IMAGE, IMAGE_LIMIT_EXCEEDED, INVALID_SHARE_REQUEST, NOTE_INVALID_ID |
| 401 | UNAUTHORIZED (private endpoints) |
| 403 | FORBIDDEN, IMAGE_UPLOAD_DISABLED |
| 404 | SHARE_LINK_INVALID |
| 410 | SHARE_LINK_EXPIRED, SHARE_LINK_REVOKED |
| 409 | SUBMISSION_LIMIT_REACHED, IDEMPOTENCY_CONFLICT |
| 413 | IMAGE_TOO_LARGE |
| 429 | RATE_LIMIT_EXCEEDED, with Retry-After |
| 500 | PUBLIC_NOTE_SUBMISSION_FAILED |

## Database, configuration and frontend integration

V77__public_note_share_links.sql creates note_share_links, note_share_submissions
(unique share_link_id + request_id), and note_share_rate_limits. It adds nullable
source, share_link_id, submitted_by and submitted_at fields to shop_account_notes,
with source default PRIVATE and a share-link FK. Existing notes/revisions/content
are preserved. Authenticated Note responses now include those provenance fields;
all success timestamps are epoch milliseconds. PUBLIC_SHARE is used for submissions.

No new secret is required. Existing JWT/database/private storage settings remain.
Configure CORS_ALLOWED_ORIGINS with exact frontend origins; Origin is mandatory on
public requests. The base application does not automatically import .env: supply
its existing values through your normal process/IDE/deployment environment.

| Optional variable | Default |
| --- | --- |
| NOTES_PUBLIC_MAX_REQUEST_BYTES | 105906176 (hard upper bound) |
| NOTES_PUBLIC_IP_RATE | 20 submissions/window |
| NOTES_PUBLIC_LINK_RATE | 60 submissions/window |
| NOTES_PUBLIC_INFO_RATE | 120 info requests/window, separately per IP/link |
| NOTES_PUBLIC_RATE_WINDOW_SECONDS | 60 |
| NOTES_STORAGE_PATH | Existing private-note-images default |

Keep the private image volume and database persistent; see NOTES_IMAGES_API.md for
Windows/Ubuntu/Docker instructions. Set proxy request limits to support 101 MiB.

Next.js management routes keep getPOSSession/springRequest and JWT forwarding.
Anonymous info/submit proxies must not require a POS login. They must validate and
forward the allowed Origin, forward X-Note-Share-Token, and preserve FormData/binary
files without JSON conversion. Preserve no-store response headers. Use a frontend
page URL with a token fragment, e.g. `/note-submit#token=<token>`, so the token is
not sent in HTTP URL query strings. The frontend reads it and uses the header.
Generate a new requestId for each independent submission; reuse it for retries of
that exact draft/files. The frontend repository was not modified.

## Build and restart

Stop the old backend before replacing its Windows-locked root JAR, then use the
existing Java 21 environment:

```powershell
.\mvnw.cmd clean package
java -jar target/pos-0.0.1-SNAPSHOT.jar
```

Flyway applies V77 on normal startup. Do not reset the database or alter applied
migrations. A separate packaged artifact is prepared under
`target/notes-share-routing-build/target/pos-0.0.1-SNAPSHOT.jar` so the existing
running backend can remain untouched during verification. That artifact can be
started after the old backend is stopped, using the same working directory and
environment. No restart, commit, push or deployment was performed for this fix.

## Routing fix verification results

- Pre-fix authenticated reproduction selected NoteController.get for `shares`
  and produced 400 NOTE_INVALID_ID, proving the reported dispatch failure.
- `.\mvnw.cmd -Dtest=Note*Test test`: BUILD SUCCESS; 76 tests, 0 failures,
  0 errors, 0 skipped, using only disposable PostgreSQL schemas and temp storage.
- Compilation and packaging succeeded in an isolated source snapshot using
  `.\mvnw.cmd -f target/notes-share-routing-build/pom.xml -DskipTests package`.
  Tests were skipped only in this packaging command; the 76-test run above executed.
- The packaged artifact was inspected: it contains the reserved-route guard,
  NoteShareController, PublicNoteController and V77 migration.
- Code modified for this routing fix: NoteController.java, NoteImageController.java.
  Tests modified: NoteApiTest.java, NoteApplicationIntegrationTest.java,
  NotePublicShareIntegrationTest.java. This documentation was created.
- No controller-order workaround, UUID-validation removal, security weakening,
  frontend change, business-module change or database reset was made.
- The local backend remains the same old process; restart with the updated artifact
  is required. The disposable test database container was removed after tests;
  the actual application database was not changed.
