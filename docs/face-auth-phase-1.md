# Staff face verification — Phase 1

Historical Phase 1 record. The subsequent backend adds persistence, enrollment/verification APIs,
real YuNet/SFace adapters and server-result redemption. See [current API contract](face-api-contract.md)
and [pinned model installation/licensing](face-models.md) for the current implementation and blockers.
Validated PAD remains unavailable, so production biometric authentication is still disabled.

## Scope and existing architecture

The repository is a Java 21 / Spring Boot 3.5.10 Maven application (`com.binhlaig.pos`).
The Maven 3.9.12 wrapper builds a Spring MVC executable jar. Spring Data JPA and some
JDBC services use PostgreSQL; Flyway migrations V1–V77 own schema changes (`ddl-auto=none`).
There is no face migration or biometric persistence in this phase.

`staff.entity.Staff` / `staff.repository.StaffRepository` map staff accounts, including
shop ID, shop code, staff identifier and existing password. `admin.Shop` / `ShopRepository`
map tenants. `AuthService`, `JwtService`, `JwtAuthFilter`, `SessionService` and
`AccountContextService` implement existing login, persistent refresh sessions, account
context and authorization. The stateless `SecurityConfig` uses method security and
explicit staff authorities; Office/Sheet has a separate security chain. None are changed.

`GlobalExceptionHandler` supplies timestamp/status/code/error/message/path responses.
It now has a specific fixed-message face exception handler. Existing handlers remain intact.
Tests use JUnit 5, AssertJ, Mockito, MockMvc and Spring contexts. PostgreSQL tests require
explicit disposable database environment variables; the test suite never needs the local `.env` secrets.
No separate code quality plugin is configured in the POM.

## Architecture and availability

`face.config.FaceConfiguration` registers optional configuration, model management,
image validation and the four internal biometric service contracts. There are **no new
HTTP routes, authentication tokens, security filters, staff lookups or database writes**.

`FaceModelService` initializes after `ApplicationReadyEvent` on one dedicated daemon
thread. Missing files are checked before touching native code. Concurrent initialization
is idempotent. Session objects are reused until shutdown. Readiness is nonblocking;
inference uses a fail-fast semaphore and lifecycle read lock, with no request queue.
Shutdown excludes active inference, closes every session even if one close fails, and
stops the loader. ORT's environment is a process singleton whose close is a no-op in
this version; its own JVM shutdown hook owns final environment destruction.

Model states: `DISABLED`, `NOT_CONFIGURED`, `MODEL_MISSING`, `LOADING`, `READY`,
`INCOMPATIBLE`, `FAILED`. Invalid settings remain local to the face module. Malformed
optional typed property values use their safe defaults (`ignoreInvalidFields=true`);
out-of-range numeric settings leave enabled models `NOT_CONFIGURED`. Invalid names or
directory traversal are rejected per model. Symlink model files are rejected. The configured
directory is an administrator-controlled trust boundary; never allow uploads or other
untrusted users to write there or replace it during initialization.

Only float32 tensor schemas of rank 1–4, 1–32 inputs/outputs, nonzero dimensions and
at most 16,777,216 statically known elements per tensor are supported. Symbolic dimensions
are allowed; concrete inference inputs must match fixed dimensions and fit the same bound.
Models are limited to 256 MiB and loaded from bounded in-memory bytes. Graphs using
external tensor files are unsupported. Input/output shapes and SHA-256 version metadata
are held internally. These checks do **not** establish model identity or biometric accuracy.
Only administrator-approved trusted graphs may be installed: runtime shape checks cannot
bound arbitrary graph intermediate allocations or execution time.

**READY means generic tensor/runtime readiness only. It never means biometric approval.**
`FaceModelMetadata.biometricValidated` is false and `Readiness.available` is always false
in Phase 1. There is no switch to approve an arbitrary graph. Detection and embedding
contracts first report disabled/missing/failed states, then reject until validated adapters
exist. Liveness always rejects when enabled because no PAD provider is approved.
Verification requires liveness and unconditionally rejects even if PAD is replaced alone.

The contracts require exactly one face plus quality assessment, model-specific alignment,
finite/nonzero embeddings of an expected length, model version tracking, and one-to-one
comparison of a claimed staff identity within the authenticated shop. Embeddings defensively
copy their values, redact `toString`, and offer explicit zeroing on close. Never serialize them.
The future verification API accepts authenticated server context, not a caller-selected shop
or browser-provided registered template. No production threshold has been invented.

## Dependency and platform

Added only `com.microsoft.onnxruntime:onnxruntime:1.22.0`, the official Microsoft CPU
artifact. No GPU, OpenCV native dependency, Python runtime or cloud inference service.
Version existence is verified in Microsoft's [v1.22 release](https://github.com/microsoft/onnxruntime/releases/tag/v1.22.0);
the [official Java guide](https://onnxruntime.ai/docs/get-started/with-java.html) documents
Java 8+ and the CPU Maven artifact. Java 21 is compatible. The resolved jar contains
Windows x64, Linux x64/aarch64 and macOS x64/aarch64 native binaries. This phase targets
the existing Windows x64 development host and Linux amd64 deployment. Keep dependency
patch/security review in the normal maintenance process; this is a pinned stable release,
not a claim that it is the newest available release.

The existing `eclipse-temurin:21-jdk` builder / `eclipse-temurin:21-jre` runtime images
are retained. They use a glibc Linux environment, unlike Alpine/musl. Native extraction
needs writable temporary storage and sufficient disk space. Allow native library loading
from that location according to the deployment's mount policy. No library extraction or
native ORT initialization occurs with face authentication disabled.
See [ORT environment ownership](https://github.com/microsoft/onnxruntime/blob/v1.22.0/java/src/main/java/ai/onnxruntime/OrtEnvironment.java).

## Configuration

All values are optional. Nothing needs to be added to the existing private `.env` to keep
the POS operating. `.env.example` also includes these safe defaults. Spring's YAML explicitly
maps the environment names (including underscore-separated size limits) to typed settings.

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
# Optional future cosine threshold, deliberately unset and unused in Phase 1:
FACE_VERIFICATION_THRESHOLD=
```

The three filenames are placeholders. No face model is bundled, required, or automatically
downloaded. Filenames must be simple `.onnx` basenames, with letters/digits/dots/underscores/
hyphens only; separators, drive paths and `..` are rejected. Directory values cannot contain
parent traversal. Relative directories resolve from the process working directory. Absolute
administrator-specified deployment directories are allowed; none are hardcoded.

Operational bounds: image size 1–20 MiB, width/height 1–4096, inference threads 1–8,
concurrency 1–8. The unset threshold is a nullable `Double`; a configured value must be
finite and in [-1,1]. It does not authorize verification and must be calibrated for the
eventual model and distance metric before use. Liveness is mandatory; no disable-liveness
setting exists.

## Model candidates and commercial licensing

Research date: 2026-12-19. No candidate is activated, downloaded or redistributed by the
application. Code licenses alone do not clear pretrained weights, training data rights,
biometric regulatory obligations, patents or suitability for employment authentication.
Archive the exact repository commit, model artifact, license, notices and review record
before approving a provider. Public availability is insufficient.

### Detection: YuNet, OpenCV Zoo `face_detection_yunet_2023mar.onnx`

- [Official model directory and weight-license statement](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet),
  [model-specific MIT license](https://github.com/opencv/opencv_zoo/blob/main/models/face_detection_yunet/LICENSE).
  The statement covers all directory files, including weights; commercial use is permitted
  subject to preserving the notice. This is separate from Zoo's top-level Apache license.
- Exact size: 232,589 bytes; published LFS SHA-256
  `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4`.
  [Official artifact pointer](https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/face_detection_yunet/face_detection_yunet_2023mar.onnx).
- Float32 NCHW input [1,3,H,W]; this 2023 export has fixed H/W, which must be read
  from the selected artifact before writing its adapter. Do not assume OpenCV DNN's
  variable-size behavior carries over to ORT. Zoo now also documents a dynamic export.
- [Official decoder implementation](https://github.com/opencv/opencv/blob/4.x/modules/objdetect/src/face_detect.cpp):
  BGR values, scale 1, zero mean, NCHW; pad to stride 32. At strides 8/16/32,
  raw outputs are cls/obj [1,N,1], bbox [1,N,4], keypoints [1,N,10], N=(H/s)(W/s).
  Decode grid-relative boxes/landmarks, combine scores, apply NMS, map to original image.
- Standard CPU tensor operators are a viable ORT Java target, but exact graph execution
  and preprocessing parity are **not tested here**. Limitations include face scale,
  occlusion, lighting and pose; exactly-one-face and quality gates are still required.

### Embedding: SFace, OpenCV Zoo `face_recognition_sface_2021dec.onnx`

- [Official model and weight-license statement](https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface),
  [directory Apache-2.0 license](https://github.com/opencv/opencv_zoo/blob/main/models/face_recognition_sface/LICENSE).
  Explicit directory-wide coverage includes the ONNX files; commercial use is permitted
  with applicable license/notice requirements. This is not inferred solely from code licensing.
- Exact size: 38,696,353 bytes; published LFS SHA-256
  `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79`.
  [Official artifact pointer](https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/face_recognition_sface/face_recognition_sface_2021dec.onnx).
- Expected float32 input [1,3,112,112], output embedding [1,128]; verify the actual
  graph signature against the pinned artifact before enabling an adapter.
- [Official preprocessing and comparison reference](https://github.com/opencv/opencv/blob/4.x/modules/objdetect/src/face_recognize.cpp):
  five-landmark similarity alignment to 112×112, RGB channel order, raw scale 1 and
  zero mean; L2-normalize output and compare one-to-one using a validated metric.
- Candidate for CPU ORT Java; no OpenCV library is required to implement the math in Java.
  Exact model inference parity is untested in this phase. Limitations include domain and
  demographic error differences, masks/pose/lighting; an embedding model supplies no PAD.
  Do not adopt the demo's comparison threshold for production.

### PAD/liveness: MiniFASNetV2, Silent-Face-Anti-Spoofing

- [Official project](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing),
  [Apache-2.0 source license](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/LICENSE).
  A separate explicit pretrained-weight commercial grant and an official supported ONNX
  artifact were **not confirmed**. Provider stays unavailable; do not download or redistribute
  third-party conversions. Obtain written weight permission and an approved ONNX export.
- Candidate `2.7_80x80_MiniFASNetV2`: expected float32 [1,3,80,80] to [1,3]
  class logits, from the [official network definition](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/src/model_lib/MiniFASNet.py).
  Exact ONNX file size/checksum: unavailable because no approved artifact was identified.
  A parameter-count estimate is not an artifact size.
- [Official prediction path](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/src/anti_spoof_predict.py)
  and [evaluation path](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/test.py):
  crop the expanded face region at the weight-specific scale, resize to 80×80,
  preserve training channel/value conventions, convert HWC to NCHW, softmax logits and
  validate class mapping and any multi-scale fusion. Export parity must be demonstrated.
- CPU-targeted architecture; ONNX/ORT compatibility is conditional on the approved export.
  [Official limitations](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/README_EN.md)
  include camera/scene dependence and pose sensitivity. No tablet PAD reliability or attack
  resistance is established by the source demo. Blinking/head movement is insufficient.

### Artifact verification procedure (all candidates)

1. Pin the official repository to a reviewed full commit; archive that commit's model-specific
   weight license and notices. Record commercial approval separately from source approval.
2. Obtain bytes through an approved offline provisioning process. If Git LFS is used, compare
   the file size and SHA-256 with the pointer at that **same** pinned commit. A pointer text file
   is not an ONNX graph. An untrusted checksum delivered with an untrusted file proves nothing.
3. Windows: `Get-FileHash .\models\face\approved.onnx -Algorithm SHA256`.
   Ubuntu: `sha256sum ./models/face/approved.onnx`. Match a trusted recorded digest before mounting.
4. For a future approved PAD export, record its upstream source checkpoint hash, export tool
   version, exact file bytes, graph schema, output parity and independently approved digest.
5. Preserve the approval manifest outside the writable application directory. The loader records
   a digest for version tracking; it does not currently enforce a trusted model allowlist.

## Images and privacy

`FaceImageValidator` accepts actual JPEG/PNG content, never the declared MIME type or suffix.
It bounds upload reads, checks signatures and dimensions before raster decoding, validates PNG
chunk lengths/CRC and end marker, rejects JPEG truncation and decoding warnings, limits concurrent
decodes and uses memory-only ImageIO streams. Unsupported GIF/BMP/WebP/TIFF content is rejected.
Size is measured in MiB (default 5×1024×1024 bytes). No disk writes or ImageIO disk cache are used.
Multipart copies are wiped after validation; callers must flush returned images and release all
references immediately. Byte-array callers own disposal of their input. Java flushing/GC is not
a guarantee of forensic memory erasure. No raw image retention is approved by this implementation.

Do not use public `/uploads`, request-body logging, Base64 logging, tracing payloads, heap dumps
with uncontrolled access or analytics for biometric data. No staff photos or templates are included.
Local models, biometric test data and sensitive `.env` settings are excluded from Git and Docker
contexts. The only committed ONNX file is a Microsoft MIT-licensed 130-byte arithmetic test graph.

## Windows, Ubuntu and Docker

Windows PowerShell, from the repository (Java 21 required):

```powershell
.\mvnw.cmd test
.\mvnw.cmd clean package
$env:FACE_AUTH_ENABLED = 'false'
.\mvnw.cmd spring-boot:run
# Optional infrastructure exercise after legal review and provisioning:
$env:FACE_AUTH_ENABLED = 'true'
$env:FACE_MODEL_DIRECTORY = './models/face'
.\mvnw.cmd spring-boot:run
```

Ubuntu Server: install a supported Java 21 runtime and use the existing POS datasource/JWT
configuration. No Python, CUDA or GPU setup is needed. Example local checks:

```sh
./mvnw test
./mvnw clean package
FACE_AUTH_ENABLED=false java -jar target/pos-0.0.1-SNAPSHOT.jar
# Only after provisioning approved model files:
FACE_AUTH_ENABLED=true FACE_MODEL_DIRECTORY=./models/face java -jar target/pos-0.0.1-SNAPSHOT.jar
```

Enabling Phase 1 only exercises infrastructure; verification remains unavailable. Missing/corrupt
models never prevent normal POS startup. After provisioning/correcting files or settings, restart
the process; no runtime download, hot reload or retry loop exists.

Existing Docker deployment remains unchanged when disabled. Every required variable is forwarded
in `docker/docker-compose.yml`. For approved external model files, create `models/face` in advance
and use the optional override. These commands are examples, not a production deployment action:

```sh
docker compose --env-file .env -f docker/docker-compose.yml config --quiet
docker compose --env-file .env -f docker/docker-compose.yml -f docker/docker-compose.face.yml config --quiet
docker compose --env-file .env -f docker/docker-compose.yml -f docker/docker-compose.face.yml up --build
```

The override mounts `../models/face` relative to the base compose directory at `/app/models/face:ro`
and refuses to create an absent source directory. It overrides the container model directory;
filenames/limits still come from environment. Set `FACE_AUTH_ENABLED=true` explicitly to load files.
Do not place secrets or production staff data in build contexts or this model directory.

CPU: sequential execution, 2 intra-op threads and 1 inter-op thread per session by default, with
2 concurrent raw inference calls across all sessions. Per-session native thread pools, ORT arenas,
decoded images, output copies and model-load bytes all add to JVM heap and native RSS. Loading uses
up to a model-sized byte array plus native parsing/weights; model size is not peak RSS. Benchmark
the target tablet/network/server pipeline, budget container memory for native allocations, and
monitor POS latency under sustained face traffic before enabling Phase 2. Background loading
isolates request threads but still shares CPU/memory with the POS. There is no hard native inference
timeout in Phase 1; trusted graph approval and deployment resource limits remain necessary.

## Readiness and troubleshooting

Internal Java call: `faceModelService.readiness()` returns only enabled/available and three states.
For default configuration:

```json
{"enabled":false,"available":false,"detectionModel":"DISABLED","embeddingModel":"DISABLED","livenessModel":"DISABLED"}
```

`faceHealthIndicator` integrates with existing Actuator and always reports `UP`; its optional
details contain the safe readiness record, no paths or graph internals. The existing public
`/actuator/health` keeps default hidden components/details. **Do not set health details/components
to `always`**. No diagnostic route was added; if administrators need HTTP diagnostics later,
secure a dedicated group/route using the existing authorization rules first. Keep the internal
service method as the primary detailed diagnostic path for this phase.

- `NOT_CONFIGURED`: check typed limits, directory, placeholder filenames and traversal restrictions.
- `MODEL_MISSING`: provision the reviewed artifact into the externally mounted directory.
- `LOADING`: background initialization is underway. Initialization occurs once per process.
- `INCOMPATIBLE`: reject unsupported tensor schema, symlink file or unsupported graph requirements.
- `FAILED`: verify checksum, file bounds, ONNX graph/opset compatibility, platform/architecture,
  native extraction directory permissions and system libraries. Native exception strings are
  deliberately suppressed because they may contain private paths or graph information.
- `READY`, `available=false`: expected; generic loading is not biometric validation. Implement and
  test approved model-specific providers before proceeding to staff verification.
- `FACE_SERVICE_BUSY`: a face-only concurrency limit is saturated; do not queue POS request threads.
- `FACE_LIVENESS_UNAVAILABLE`: mandatory PAD has no approved provider; never bypass this failure.

Face errors follow the existing envelope with fixed safe messages and the requested internal
codes. No exception cause, native path, image content or biometric vector is returned or logged.

## Validation and Phase 2

`FaceModelServiceTest` mocks only the native resource boundary for concurrency, permit release,
duplicate initialization, close behavior and failure containment. `OnnxFaceModelRuntimeTest` runs
real CPU sessions, tensors and results using the licensed arithmetic fixture, including repeated
inference, invalid-input recovery, corrupt-model containment and session closure. These are
functional resource-lifecycle checks, **not a measured native-memory leak soak test** and not a
biometric accuracy evaluation. `FaceDisabledNativeTest` launches a fresh JVM and checks class
initialization logs for absence of initialized ORT classes. Image fixtures are synthetic rasters.
Spring context tests cover optional startup/binding, errors and fail-closed contracts;
`FacePosIsolationTest` checks an existing POS route and its actual security chain with mocked DB
collaborators while the face module has invalid settings. Full database-backed application startup
still requires the repository's explicitly configured disposable test databases.

Remaining Phase 2 work, in order:

1. Approve exact weight licenses, trusted hashes, version manifest and PAD export; implement CPU
   preprocessing/postprocessing adapters with graph-specific schemas and reference output tests.
2. Evaluate single-face/quality gates, embedding dimensions, PAD attack coverage, false accept/reject
   performance and calibrated thresholds on the actual tablet and deployment population.
3. Define explicit staff consent, permitted purposes, retention/deletion policy, owner/authorized
   administrator enrollment, withdrawal/re-registration and a password/PIN alternative.
4. Design tenant-bound encrypted template storage through a new reviewed Flyway migration and key
   management policy; include model/version/dimension metadata and deletion/rotation lifecycle.
   No existing table changes or storage implementation are included here.
5. Build authenticated-shop and claimed-staff-only lookup, per-account/shop/IP rate limits,
   short-lived server-issued single-use challenges bound to staff/shop/session, replay checks and
   server-side PAD/verification decisions. Never accept a browser-controlled success result.
6. Only then design enrollment/verification endpoints and integration with existing session issuance,
   after a separate security review. Keep existing login behavior and the non-biometric alternative.
   No cross-staff search, background identification or cross-shop comparison is permitted.
7. Add disposable PostgreSQL integration tests, privacy-safe auditing, native RSS/load/soak testing,
   secured operational diagnostics and a staged deployment plan. Frontend work and deployment
   require a later phase; neither is performed here.

## Recorded build results

Validated on 2026-12-19 with Temurin Java 21.0.11, using the existing Maven wrapper:

| Check | Result |
| --- | --- |
| `mvnw.cmd test` | BUILD SUCCESS; 927 discovered, 534 executed, 393 skipped, 0 failures/errors |
| `mvnw.cmd clean package` | BUILD SUCCESS; same test totals; executable jar produced |
| New face tests | All 20 passed; no skipped face tests |
| Disabled native initialization | Fresh-JVM class initialization test passed |
| Actual ORT inference | Windows x64 native tests passed; Linux amd64 standalone probe passed |
| Base and face override Compose validation | Both `config --quiet` checks passed; no services started |
| `git diff --check` | Passed |

The Linux probe ran in the already available `binhlaig/spring-pos-api:1.16` Java deployment
image, with networking disabled, read-only files and a disposable writable `/tmp`. The native
loader failed on a default noexec tmpfs and passed with `/tmp:rw,exec,nosuid,nodev`.
If hardened deployments use noexec temporary storage, explicitly provide a private directory
that permits native library mapping. The Dockerfile/base image were not changed or rebuilt.
This is a Linux native compatibility smoke check, not a new production deployment.

The 393 skipped tests are the repository's existing PostgreSQL/environment-gated tests.
Their exact blockers are absent `APPLICATION_TEST_URL`, `CALENDAR_TEST_URL`, `CATALOG_TEST_URL`,
`COSTING_TEST_URL`, `FINANCE_TEST_URL`, `MINI_SHOP_TEST_URL`, `NOTES_TEST_URL`, `PURCHASE_TEST_URL`,
`SESSION_TEST_URL`, `SHEET_TEST_URL`, `STOCK_TEST_URL`, `WAREHOUSE_ARCHIVE_TEST_URL`.
Provide their dedicated disposable databases and credentials according to each test's fixture
setup to execute them; do not point them at production or normal development databases.
Whole-application database startup is not claimed as tested. Existing runnable authentication,
staff login, checkout, receipt and inventory tests passed. No existing test was modified.

## File inventory

Created (paths relative to repository root):

```text
docker/docker-compose.face.yml
docs/face-auth-phase-1.md
src/main/java/com/binhlaig/pos/face/config/FaceConfiguration.java
src/main/java/com/binhlaig/pos/face/config/FaceProperties.java
src/main/java/com/binhlaig/pos/face/exception/FaceErrorCode.java
src/main/java/com/binhlaig/pos/face/exception/FaceException.java
src/main/java/com/binhlaig/pos/face/model/FaceModelMetadata.java
src/main/java/com/binhlaig/pos/face/model/FaceModelStatus.java
src/main/java/com/binhlaig/pos/face/model/FaceModelType.java
src/main/java/com/binhlaig/pos/face/service/FaceDetectionService.java
src/main/java/com/binhlaig/pos/face/service/FaceEmbeddingService.java
src/main/java/com/binhlaig/pos/face/service/FaceLivenessService.java
src/main/java/com/binhlaig/pos/face/service/FaceModelRuntime.java
src/main/java/com/binhlaig/pos/face/service/FaceModelService.java
src/main/java/com/binhlaig/pos/face/service/FaceVerificationService.java
src/main/java/com/binhlaig/pos/face/service/OnnxFaceModelRuntime.java
src/main/java/com/binhlaig/pos/face/validation/FaceImageValidator.java
src/test/java/com/binhlaig/pos/face/FaceConfigurationTest.java
src/test/java/com/binhlaig/pos/face/FaceDisabledNativeTest.java
src/test/java/com/binhlaig/pos/face/FaceImageValidatorTest.java
src/test/java/com/binhlaig/pos/face/FacePosIsolationTest.java
src/test/java/com/binhlaig/pos/face/service/FaceModelServiceTest.java
src/test/java/com/binhlaig/pos/face/service/NativeCpuProbe.java
src/test/java/com/binhlaig/pos/face/service/OnnxFaceModelRuntimeTest.java
src/test/resources/face/LICENSE-MICROSOFT.txt
src/test/resources/face/README.md
src/test/resources/face/mul_1.onnx
```

Modified:

```text
.dockerignore
.env.example
.gitignore
docker/docker-compose.yml
pom.xml
src/main/java/com/binhlaig/pos/common/GlobalExceptionHandler.java
src/main/resources/application.yml
```

Private `.env`, Dockerfile, all database migrations, existing tests, frontend, authentication,
staff login, checkout, receipt, inventory and stock implementation files are unchanged.
Ignored local build/test logs are diagnostic artifacts, not application changes.
