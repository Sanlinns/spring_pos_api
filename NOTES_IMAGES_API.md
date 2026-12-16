# Private Notes Images API

The existing `/api/notes` CRUD contract remains in `NOTES_API.md`. This extension
stores validated images on a private filesystem and stores only metadata in
PostgreSQL. It never embeds Base64 or binary data into the notes table.

## Authentication and ownership

Every endpoint requires the existing POS Bearer JWT and validated AccountPrincipal.
The existing JWT/session, USER/STAFF, shop status and subscription rules apply.
Each request verifies the parent note and attachment against shopId, accountType,
accountId, noteId and imageId. A USER and STAFF with the same numeric ID remain
separate owners. Ownership fields sent by clients are never used.

A foreign/missing note returns `NOTE_NOT_FOUND`; an attachment not belonging to
the requested owned note returns `IMAGE_NOT_FOUND`. These responses do not reveal
other accounts' records. No public image endpoint or resource handler was added.
Storage keys and absolute filesystem paths are never returned.

## Endpoints

| Method | Path | Success |
| --- | --- | --- |
| POST | `/api/notes/{noteId}/images` | 201, image metadata |
| GET | `/api/notes/{noteId}/images` | 200, metadata array or `[]` |
| GET | `/api/notes/{noteId}/images/{imageId}` | 200, validated image bytes |
| DELETE | `/api/notes/{noteId}/images/{imageId}` | 200, deletion acknowledgement |

IDs must be standard UUIDs. Metadata responses are plain JSON objects/arrays with
no `data` envelope. Timestamps are Unix epoch milliseconds.

### Upload

Send multipart/form-data with exactly one file part named `file`. Upload multiple
selected images with separate requests. Do not manually set a multipart boundary
when sending FormData; let the HTTP client supply it.

```bash
curl -X POST "http://localhost:8080/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503/images" \
  -H "Authorization: Bearer <POS_ACCESS_TOKEN>" \
  -F "file=@example.jpg;type=image/jpeg"
```

201 Created, including a relative Location header matching `url`:

```json
{
  "id": "0b5be2da-a0f3-4ee2-9cc8-f595b246e2c3",
  "noteId": "f5c401c7-1d82-4f48-9505-cff47d994503",
  "originalFilename": "example.jpg",
  "contentType": "image/jpeg",
  "fileSize": 125000,
  "width": 1200,
  "height": 800,
  "url": "/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503/images/0b5be2da-a0f3-4ee2-9cc8-f595b246e2c3",
  "createdAt": 1797408000000
}
```

Values above are illustrative. IDs, size, dimensions, MIME type and timestamp
come from the backend. `originalFilename` may be null if no filename was supplied.
Client filenames are metadata only and are never used to construct storage paths.

Uploading does not change note content, revision or updatedAt. After uploading,
insert this Markdown into the local draft:

```markdown
![example.jpg](/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503/images/0b5be2da-a0f3-4ee2-9cc8-f595b246e2c3)
```

Then save the complete draft with the normal revision-protected PATCH:

```json
{"content":"![example.jpg](/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503/images/0b5be2da-a0f3-4ee2-9cc8-f595b246e2c3)","revision":0}
```

PATCH still advances the note revision once. A stale revision still returns 409.
A PATCH containing this note's internal image URL after that image was deleted
returns 404 `IMAGE_NOT_FOUND`, preserving the current saved content/revision.

### List

GET `/api/notes/{noteId}/images` returns `[]` when no images exist, otherwise an
array of the exact metadata objects shown above, ordered by createdAt then id.
An unknown/foreign parent is 404, rather than an empty array.

### Download

GET the returned relative URL with the existing Bearer access token. Response:

```http
HTTP/1.1 200 OK
Content-Type: image/jpeg
Content-Disposition: inline
Cache-Control: private, no-store
X-Content-Type-Options: nosniff
Content-Length: 125000
```

The body is the original validated image, streamed from private storage. The
original filename is not included in a response header. A physically missing
image returns `IMAGE_NOT_FOUND`. Filesystem failures return `IMAGE_STORAGE_ERROR`.

### Delete one image

1. Remove every matching reference from the local Markdown draft.
2. PATCH the note using its latest revision, and wait for a successful save.
3. DELETE the image URL. No revision parameter is required on this image endpoint.

```json
{"ok":true,"id":"0b5be2da-a0f3-4ee2-9cc8-f595b246e2c3"}
```

If the current saved content still mentions the image UUID, DELETE returns
409 `IMAGE_STILL_REFERENCED`. The check is intentionally conservative: references
in code blocks, reference-style Markdown, HTML, uppercase IDs and percent/entity
encoded URLs also block deletion. Remove the UUID from saved content first.

Image deletion does not increment the note revision. Repeated deletion of an
already-deleted image returns 404. Metadata becomes inaccessible on commit;
physical deletion normally follows immediately, with durable retry on failure.

### Delete an entire note

Use existing `DELETE /api/notes/{noteId}?revision=<latestRevision>`. The same
transaction removes its attachment metadata and queues all its files for deletion.
The last note can still be deleted. A stale revision rolls back the entire
operation and preserves files. It is not necessary to remove Markdown references
first when deleting the whole parent note.

## Validation and limits

- JPEG, PNG and WebP only. Existing TwelveMonkeys ImageIO WebP support is reused.
- At most 10 MiB (10485760 bytes) per image and 30 images per note. Pending uploads
  count toward the limit until deleted or cleaned up.
- Actual magic bytes, ImageIO format, dimensions and full first-frame decoding
  are checked. The client Content-Type must agree with the validated format.
- File extensions do not determine format. The server generates a UUID filename
  and derives its extension from validated bytes.
- Each dimension must be at most 8192 pixels; decoded area at most 20000000 pixels.
- Empty, invalid, unsupported, excessive-dimension and oversized files are rejected.
  SVG/HTML/executable signatures are unsupported, regardless of claimed MIME type.
- Original filenames are limited to 255 Unicode code points. Path separators,
  traversal names, control characters and unsafe platform filename characters
  are rejected. Original names are never used as filesystem paths.
- Upload streams are copied to bounded private staging files in 8 KiB chunks;
  declared sizes are not trusted. Decoding dimensions are checked before allocating
  image pixels. The server does not read an unbounded upload into a byte array.

The multipart file limit is 10 MiB. The servlet request ceiling is now 101 MiB
for public batch submissions; the route-aware resolver retains the existing
11 MiB aggregate request limit for private uploads, including these image routes. The multipart threshold is zero (spool to disk). Existing
product/avatar storage services retain their own 5 MiB checks; their code and
supported formats were not changed.

## Errors

The existing global error envelope is reused:

```json
{"timestamp":"2026-12-16T00:00:00Z","status":409,"code":"IMAGE_STILL_REFERENCED","error":"IMAGE_STILL_REFERENCED","message":"Remove the image reference from the note before deleting it.","path":"/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503/images/0b5be2da-a0f3-4ee2-9cc8-f595b246e2c3"}
```

| HTTP | Code | Meaning |
| --- | --- | --- |
| 400 | INVALID_IMAGE | Empty, invalid/malformed upload, MIME mismatch, unsafe filename, missing/duplicate file parts |
| 400 | UNSUPPORTED_IMAGE_TYPE | Actual signature is not JPEG, PNG or WebP |
| 400 | IMAGE_DIMENSIONS_EXCEEDED | Width, height or decoded pixel area is excessive |
| 400 | NOTE_INVALID_ID | An ID is not a standard UUID |
| 401 | UNAUTHORIZED | Missing/invalid JWT or validated account session |
| 403 | FORBIDDEN | Existing authorization restrictions deny access |
| 404 | NOTE_NOT_FOUND | Parent note is absent or owned by another account |
| 404 | IMAGE_NOT_FOUND | Attachment is absent, mismatched or physically missing |
| 409 | IMAGE_LIMIT_EXCEEDED | The note already has its maximum images |
| 409 | IMAGE_STILL_REFERENCED | Current saved content still references the image |
| 413 | IMAGE_TOO_LARGE | File/parser size limit exceeded |
| 500 | IMAGE_STORAGE_ERROR | Private image operation/storage unavailable |

Existing note PATCH/DELETE revision conflicts continue to use `NOTE_VERSION_CONFLICT`.
Error messages and cleanup logs do not include note contents, filesystem paths,
SQL details, JWTs or credentials.

## Persistence, concurrency and cleanup

Migration: `V76__private_note_attachments.sql`. It adds:

- `note_attachments`: id, note_id, shop_id, account_type, account_id,
  original_filename, storage_key, content_type, file_size, width, height,
  created_at. Owner/list and created_at indexes support access and cleanup.
- A composite FK to the existing notes owner identity, with ON DELETE CASCADE;
  attachment metadata cannot point at a different note owner.
- `note_image_deletions`, a durable filesystem deletion outbox with timestamps.

No existing migration was edited. Flyway applies V76 on the next normal backend
startup; keep ddl-auto=none/validate.

Storage layout beneath the configured private root:

```text
{shopId}/{USER|STAFF}/{accountId}/{noteId}/{imageId}.{jpg|png|webp}
.staging/upload-<server-generated-id>.tmp
```

All notes/image mutations serialize on an owner-scoped database parent-row lock.
PATCH retains JPA @Version concurrency checks. Concurrent uploads cannot exceed
30 files; image removal cannot race an autosave into a dangling internal reference.
Uploading/listing/downloading do not advance the note revision.

New files are deleted on a confirmed database rollback. Unknown transaction
outcomes retain files for later reconciliation. File deletions occur only after
database commit: a committed outbox record survives process crashes and retries
failed deletions. A rolled-back delete leaves metadata and bytes intact.

The default hourly cleanup retries the outbox and removes images older than
24 hours that are absent from the parent's current saved Markdown. Recent uploads
are preserved to allow pending autosaves. Cleanup takes the same parent lock as
PATCH and rechecks the current content. An unsaved draft held past the grace
period may need its unused images uploaded again before saving.

A filesystem reconciliation pass removes aged untracked UUID files and staging
files (e.g. after a crash between writing a file and inserting metadata). Only
server-generated key patterns inside the normalized private root are eligible;
symlinks are rejected, and directory walking does not follow them. Empty owner
folders may remain. There is no public cleanup endpoint.

Keep this directory writable only by the backend OS account. Back up the database
and private image directory together. Multiple backend instances need the same
persistent private filesystem; local per-instance image directories are insufficient.

## Configuration

No new credential is required. Existing PostgreSQL and POS JWT settings remain.
All image settings have defaults; set an absolute storage path in production.

| Environment variable | Default | Meaning |
| --- | --- | --- |
| NOTES_STORAGE_PATH | ./private-note-images | Private filesystem directory |
| NOTES_MAX_IMAGE_SIZE | 10485760 | Byte limit; may be reduced, not increased above 10 MiB |
| NOTES_MAX_IMAGES_PER_NOTE | 30 | Count limit; between 1 and 30 |
| NOTES_ORPHAN_GRACE_SECONDS | 86400 | Minimum age for unused upload cleanup; at least 3600 |
| NOTES_CLEANUP_INTERVAL_MS | 3600000 | Cleanup initial delay and interval |
| NOTES_CLEANUP_ENABLED | true | Enable scheduled cleanup (manual integration-test calls remain possible) |

`app.notes.max-image-dimension` and `app.notes.max-decoded-pixels` can be reduced
through Spring configuration, with hard upper bounds of 8192 and 20000000.
Keep reverse-proxy upload limits at least 11 MiB if accepting the maximum file size.

The existing `/uploads/**` handler is public, so the default is a separate
`./private-note-images` directory. Configuration rejects overlap with
`app.upload.dir`, including `./uploads/private/notes`. Do not expose the notes
root through a web server alias, static-resource mapping or public volume.

### Windows development

Use the existing POS environment and optionally choose a private path:

```powershell
New-Item -ItemType Directory -Force 'C:\Binhlaig\notes-private'
$env:NOTES_STORAGE_PATH='C:/Binhlaig/notes-private'
.\mvnw.cmd spring-boot:run
```

Restrict directory access to the account running Java. `.env` is not automatically
imported by the base Spring configuration; supply it through your existing IDE/
process setup. If no path override is set, the backend creates private-note-images
relative to its working directory. That default directory is ignored by Git.

### Ubuntu production

Create the private directory with your actual backend service account (example:
`binhlaig`):

```bash
sudo install -d -m 0700 -o binhlaig -g binhlaig /var/lib/binhlaig/notes
```

Set `NOTES_STORAGE_PATH=/var/lib/binhlaig/notes` in the service environment and run
Java as that account. Keep ownership/permissions intact when restoring backups.
Do not put this path under a web server document root. Restart through your normal
service manager after installing the built JAR.

### Docker persistence

The existing compose setup's public uploads volume does not persist the private
notes directory. Merge this into the API service/volumes configuration:

```yaml
services:
  api:
    environment:
      NOTES_STORAGE_PATH: /var/lib/binhlaig/notes
    volumes:
      - pos_notes_images:/var/lib/binhlaig/notes
volumes:
  pos_notes_images:
```

Retain the existing database/uploads/photos volumes. Match filesystem ownership to
the container's runtime user. Rebuild/recreate the API container through the normal
deployment workflow; rebuilding a host JAR alone does not update an existing image.
Never remove the persistent volume during an update.

## Next.js integration

Use the existing server-side session and Bearer-JWT proxy for uploads, lists,
downloads and deletes. Browser `<img>` requests cannot attach an Authorization
header themselves: the relative `/api/notes/.../images/...` frontend route must
verify the POS session and forward its access JWT to Spring, then stream bytes
and the image headers back without JSON parsing. Do not place JWTs in image URLs.
Preserve `private, no-store` and `nosniff`; disable proxy/fetch/shared caching.
Keep your existing mutation origin verification.

Insert the returned relative URL into Markdown, not an absolute filesystem path
or data URI. Serialize revision-based autosaves as before. Wait for reference
removal to save successfully before DELETE; on revision conflict, preserve the
draft and resolve it before deleting. The frontend repository was not changed.

## Files and testing

New production files under `src/main/java/com/binhlaig/pos/notes/`:
`NoteAttachment.java`, `NoteAttachmentRepository.java`, `NoteImageController.java`,
`NoteImageService.java`, `NoteImageStorage.java`, `NoteImageCleanup.java`,
`NoteImageJanitor.java`, `NoteImageReferences.java`, `NoteImageException.java`,
`dto/NoteImageResponse.java`.

Other new files: the V76 migration, this document,
`src/test/java/com/binhlaig/pos/notes/NoteImageStorageTest.java` and
`src/test/java/com/binhlaig/pos/notes/NoteImagesIntegrationTest.java`.

Modified: `NoteRepository.java`, `NoteService.java`, `NoteSecurity.java`,
`common/GlobalExceptionHandler.java`, `src/main/resources/application.yml`,
`.gitignore`, `.dockerignore`, plus existing `NoteApiTest`, `NotePostgresTest` and
`NoteApplicationIntegrationTest` to use the new collaborator/schema and isolated
private storage. No product/stock/sales/authentication logic was changed.

Use Java 21 and the Maven wrapper. PostgreSQL tests require explicit disposable
`notes_test` URL settings and create random schemas; storage uses temporary test
directories and is never the application's configured directory.

```powershell
$env:NOTES_TEST_URL='jdbc:postgresql://localhost:55475/notes_test'
$env:NOTES_TEST_PASSWORD='notes_test_only'
.\mvnw.cmd test
.\mvnw.cmd clean package
```

On Windows, stop a locally running `java -jar target/pos-0.0.1-SNAPSHOT.jar`
process before clean package so the JAR is not locked. After building, start it
with the existing environment:

```powershell
java -jar target/pos-0.0.1-SNAPSHOT.jar
```

The original Notes route remains registered by the normal application scan. Tests
verify authenticated GET /api/notes returns 200 and `[]`, all existing revision
behavior, and the attachment lifecycle against real PostgreSQL. Other modules'
optional database tests remain opt-in. The historical fresh-database migration gap
before V26 is unchanged; tests upgrade a minimal V74 baseline through V75/V76.

## Final verification (2026-12-16)

- `.\mvnw.cmd test`: BUILD SUCCESS, 879 tests, 0 failures, 0 errors,
  347 optional tests skipped (532 executed).
- `.\mvnw.cmd clean package`: BUILD SUCCESS with the same results after stopping
  the local JVM to release its Windows JAR lock.
- All 48 Notes tests executed. New image coverage includes 6 storage tests and
  11 real-application PostgreSQL integration tests: JPEG/PNG/WebP, streaming,
  invalid/oversized/fake MIME uploads, dimensions, safe paths, ownership isolation,
  STAFF access, count-limit races, reference removal, revision compatibility,
  whole-note deletion, database rollback, durable deletion retries, orphan cleanup
  and concurrent deletion/autosave.
- Isolated tests used PostgreSQL 16.15 in a disposable container and random schemas;
  all image test directories were temporary. No tests ran against application data.
- The local backend was restarted with the new JAR on port 8080 (PID 10484 at
  verification). Existing `.env` settings and `ddl-auto=validate` were retained.
- The actual local database records successful Flyway V76; `note_attachments`
  and `note_image_deletions` exist. Both Notes controllers are loaded in the JVM.
- Live anonymous GET requests to Notes and image routes returned JSON 401, while
  authenticated API behavior was verified in the isolated integration tests.
- `git diff --check` passed. The disposable test container was removed; the
  application database/volumes and new private storage were retained.
- `.gitignore` and `.dockerignore` exclude the default private image directory.
  Keep custom storage directories outside the repository/build context as well.
- No frontend edits, authentication-policy changes, commits, pushes or production
  deployment were performed. Production requires the documented persistent volume
  and its normal backend release/restart workflow.

## Public submission integration

Public share submissions reuse this private storage and validation implementation.
There is no anonymous attachment-download endpoint. Generated Markdown references
are visible only after the owner authenticates to their private notes. Public batch
submission limits and endpoint contracts are documented in NOTES_PUBLIC_SHARE_API.md.
