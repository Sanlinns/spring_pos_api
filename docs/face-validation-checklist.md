# Face validation and approval checklist

> Update 2026-12-22: see [anti-spoof-mn3 implementation report](face-liveness-implementation.md).
> The local ONNX liveness adapter and startup probe now exist. Statements below about a
> missing liveness artifact/default stub describe the earlier state. Trusted capture,
> capture receipt replay protection and independent approval remain release blockers.


## Current conclusion

YuNet and SFace are implemented CPU adapters, not missing adapters. The local artifacts match
the pinned official Git LFS SHA-256/size definitions. The runtime creates
`FaceModelMetadata(..., false)` deliberately: there was no approval provider, reference-image
parity evidence, or authorized biometric evaluation. Successful startup and blank-image inference
cannot change that conclusion. There is no evidence of a local checksum mismatch or incompatible
tensor shape. These findings concern this checkout, not a remotely inspected production process.

The default PAD bean always rejects and `available()` defaults to false. Both installers install
only detection and embedding. No approved `face-liveness.onnx` or protected capture provider is
included; a file alone would not implement PAD or enable authentication.

The legacy `FaceVerificationService` configuration bean is also a fail-closed placeholder.
Production challenge/register/verify/redeem routes use `FaceWorkflow` and `FaceSessionService`,
not that legacy single-image interface; implementing it alone would not enable those routes.

Redacted inspection of the supplied local `.env` found blank `FACE_TEMPLATE_KEYS_JSON`,
`FACE_TEMPLATE_ACTIVE_KEY_VERSION`, `FACE_VERIFICATION_THRESHOLD`, `FACE_CALIBRATION_ID` and
`FACE_CALIBRATION_MODEL_VERSION`. Their values were not printed or changed. This explains
additional local blockers; it does not establish the running server's environment.

## Runtime stages

`modelReadiness` retains its existing enum contract. A loaded, unapproved model reports
`NOT_VALIDATED`. The new status `diagnostics.backend` contains independent loaded, inference,
and approval booleans for each model, plus a `stage`:

| Stage | Meaning |
| --- | --- |
| MODEL_MISSING | Configured file absent |
| MODEL_LOADED | ORT session exists; adapter functional inference has not passed |
| INFERENCE_READY | Exact model schema/checksum and synthetic functional inference passed |
| NOT_VALIDATED | Existing modelReadiness label for lack of biometric approval |
| VALIDATED | Functional inference plus deployment-owned independent approval |
| FAILED / INCOMPATIBLE | Loader, inference, tensor schema or adapter failure |

Disabled, not configured and loading states are also preserved. Loading a liveness file is
independent of provider availability; a supported remote provider need not use a local model.
No admin HTTP request loads a model or executes biometric inference.

## Exact adapter contract

| Property | YuNet 2023mar | SFace 2021dec |
| --- | --- | --- |
| SHA-256 | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` | `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79` |
| Input | float32 NCHW `[1,3,640,640]` | float32 NCHW `[1,3,112,112]` |
| Channels | BGR, raw 0..255; isotropic resize; zero right/bottom padding | RGB, raw 0..255; normalization already in model graph |
| Output | `cls_s`, `obj_s`: `[1,N,1]`; `bbox_s`: `[1,N,4]`; `kps_s`: `[1,N,10]` | one `[1,128]` tensor |
| Decoding | s=8,16,32; N=6400,1600,400; grid offsets times stride; exponential width/height | finite, nonzero vector; L2 normalize |
| Decision | sqrt(clamp(cls)*clamp(obj)); proposal .6, IoU NMS .3; final geometric quality and .9 confidence | one-to-one cosine dot/(norms); calibrated threshold only |

Five landmark pairs follow the OpenCV order: two eyes, nose, two mouth corners. Source points
are mapped by a least-squares similarity transform to `(38.2946,51.6963)`, `(73.5318,51.5014)`,
`(56.0252,71.7366)`, `(41.5493,92.3655)`, `(70.7299,92.2041)` and bilinearly sampled.
The Java sampler uses floating interpolation; OpenCV uses pixel rounding and interpolation
tables. This is a parity dependency, not proof of bitwise equivalence. Test transformed faces,
image edges, scale, aspect ratio, compressed images, orientations and unsupported faces.
Detector proposal/quality constants are existing engineering gates, not calibrated identity or
PAD thresholds. Evaluate their rejection effects on every supported camera.

Reference source: OpenCV 4.10.0
[detector](https://github.com/opencv/opencv/blob/4.10.0/modules/objdetect/src/face_detect.cpp),
[recognizer](https://github.com/opencv/opencv/blob/4.10.0/modules/objdetect/src/face_recognize.cpp).

## Repeatable authorized reference evaluation

1. Obtain explicit permission for each evaluation subject and capture; record consent, purpose,
   access controls, retention/deletion date and permitted evaluation uses outside Git.
2. In an isolated Python 3.11 evaluation environment install `opencv-python==4.10.0.84` and
   `numpy==1.26.4`. These are offline evaluation dependencies, not server runtime requirements.
3. Use the exact installed model artifacts. Generate a fixture for each authorized image:

   ```sh
   python scripts/face-reference-fixture.py /protected/sample.jpg --models models/face --authorized > /protected/reference.json
   ```

   PowerShell: use `py -3.11` and `| Set-Content -Encoding utf8` for the JSON destination.
   The authorization flag records operator intent; it does not replace actual consent records.
   Fixtures contain biometric embeddings and absolute private paths. Keep them outside Git,
   restrict ACLs, never publish them as ordinary build artifacts, and apply retention rules.
4. Run the Java production adapters against that independent fixture:

   ```powershell
   $env:FACE_PARITY_FIXTURE='C:\protected\reference.json'
   .\mvnw.cmd '-Dtest=FaceReferenceParityTest' test
   Remove-Item Env:FACE_PARITY_FIXTURE
   ```

   ```sh
   FACE_PARITY_FIXTURE=/protected/reference.json ./mvnw -Dtest=FaceReferenceParityTest test
   ```

   The fixture binds image bytes by SHA-256. Current engineering checks allow 2 pixels for
   boxes/landmarks and require embedding cosine > .999. These are parity acceptance criteria,
   not login thresholds. Repeat for the whole authorized corpus, investigate every failure,
   and record OpenCV/ORT/JDK/OS versions, model hashes, corpus digest and adapter revision.
   No authorized fixtures were supplied in this task, so real-image parity remains unexecuted.

## Biometric model approval boundary

Supply a deployment-owned Spring `FaceModelApproval` bean only after independent review.
It must match the model type, full SHA-256, complete tensor schema, and exact adapter version;
reject mismatches, unavailable evidence, revoked approval and expired review policies.
Cache reviewed evidence locally; never perform network calls or inference from `approved()`.
The default implementation rejects everything. This change does not ship an approving bean,
invent a report ID, create a `validated=true` environment switch, or claim evaluation results.
The SPI is a trusted application-code boundary, not an HTTP permission or automatic evaluator.

Required evidence: authorized dataset manifest and consent audit, independent parity results,
detector precision/recall and quality failure analysis, held-out identity evaluation, camera and
lighting cohort results, PAD report, license notices, reviewer identity/date, deployment scope,
immutable report digest and documented revocation process. Use separate approval for detector
and embedding. Changing preprocessing, model bytes or relevant code requires renewed review.

`OpenCvFaceModels.VERSION` is exactly:

```text
sface-2021dec:0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79:java-align-v1
```

## Verification calibration

Keep enrollment prerequisites separate: no prior profile, comparison threshold or calibration ID
is required for enrollment. Administrator, active same-shop staff, consent, shop opt-in, validated
adapters, protected PAD and encryption remain required. Shop enable now checks these enrollment
dependencies. Verification and redemption still require full authentication readiness.

Collect multiple independent sessions per subject across actual Windows/Ubuntu server and tablet
capture configurations. Separate development and held-out evaluation subjects/sessions; avoid
leakage and correlated near-duplicate frames. Compute genuine and impostor one-to-one scores
using the Java adapter and `FaceWorkflow.cosine`. Preserve failed captures/quality rejections in
the evaluation report rather than dropping them silently. Balance and stratify camera, tablet,
lighting and quality; document enrollment versus verification conditions.

Input CSV header for the offline reporting tool:

To generate scores with the production Java adapters, prepare a protected JSON manifest:

```text
{"authorizationRecord":"real approved consent/evaluation record reference",
 "pairs":[{"left":"absolute authorized enrollment image path",
           "right":"absolute authorized verification image path",
           "leftSubject":"pseudonymous subject identity",
           "rightSubject":"pseudonymous subject identity",
           "camera":"actual camera cohort","lighting":"actual lighting cohort",
           "quality":"actual quality cohort","tablet":"actual tablet model"}]}
```

Include both same-subject and different-subject pairs, and separate sessions. This describes
the format only; no evaluation identities or records are supplied. Set `FACE_EVALUATION_MANIFEST`
to that JSON and `FACE_EVALUATION_OUTPUT` to a new CSV file in a protected directory outside the
repository. Run `./mvnw -Dtest=FaceEvaluationScoresTest test` (Windows wrapper `.\mvnw.cmd`).
The opt-in evaluator derives genuine/impostor labels from subject identity equality, runs actual
Java detection/alignment/embedding/cosine and writes the CSV only if every pair succeeds.
The output uses CREATE_NEW and refuses a repository directory. Keep directory permissions private.
Record failed runs and quality failures separately; do not silently edit them out of the report.
Neither this evaluator nor the report tool performs model approval or PAD validation.

The generated CSV uses this header:

```text
label,score,model_version,camera,lighting,quality,tablet
```

Labels are `genuine` or `impostor`; scores must be finite in [-1,1]. Use the exact version above,
and populated cohort columns. Store scores as sensitive biometric evaluation data outside Git.

```sh
python scripts/face-calibration.py /protected/held-out-scores.csv --threshold "$EVALUATED_THRESHOLD" > /protected/calibration-report.json
```

PowerShell: replace `python` with `py -3` and `$EVALUATED_THRESHOLD` with a variable containing
the independently selected threshold. Run separate reports for candidate thresholds chosen on
development data. The tool returns genuine/impostor score distributions, counts, FAR, FRR and
camera/lighting/quality/tablet cohorts. A missing cohort class yields null rates, never zero.
It does not choose or approve a threshold. Report confidence intervals, sampling limitations,
capture failure rate and policy targets in the independent review; zero observed false accepts
does not establish zero risk. Set the three calibration environment values only after approval.
An ID is an externally governed report reference; the server does not authenticate that report.

## PAD research decision and supported-provider integration

Reviewed official [MiniVision project](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing),
[README](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/README_EN.md) and
[license](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/LICENSE), plus
[yakhyo export instructions](https://github.com/yakhyo/face-anti-spoofing).
The official repository has Apache-2.0 source licensing and pretrained PyTorch resources.
The third-party project offers ONNX releases and an export script. This inspection did not
establish an explicit commercial grant scoped to the exact pretrained weights and complete
reproducible export provenance. Do not infer that grant from a source license or another
project's approval. No candidate met every requested approval condition in this task.
This is an unresolved verification dependency, not a claim that commercial use is forbidden.

For a local model, obtain owner confirmation covering the exact weight digest, trusted immutable
source, reproducible exporter/dependency versions, original/exported checksums, CPU ORT schema,
crop scales/order/normalization, logits/softmax/class meanings and calibrated PAD policy. Validate
print, screen replay, recorded video, masks and digital injection, reporting APCER/BPCER and
device-specific limits. A binary file, a default score threshold or blinking alone is inadequate.
Installers intentionally have no arbitrary PAD download option; extend their pinned manifests
only when the reviewed artifact exists. No fake model or unverified URL is installed.

For a supported capture service/SDK, register a `FaceLivenessService` bean. The default bean backs
off with `ConditionalOnMissingBean`. Implement the context-aware overload, not merely the legacy
image method. `available()` must reflect approved configuration/health. The upload API accepts
optional opaque `padEvidence`; the selected provider must reject missing/invalid evidence.
For an approved local ONNX provider, it must own model loading/metadata, preprocessing, inference,
output interpretation and policy using the reviewed artifact contract; generic liveness ONNX
loading does not supply these semantics.

Required protected capture protocol:

1. Issue the existing short-lived server challenge for the authenticated session, shop, staff
   and ENROLL/VERIFY purpose. Send its binding to the approved capture SDK over TLS.
2. Capture via the approved trusted SDK; bind the submitted image's canonical frame digest to
   the signed/attested PAD result. Define frame encoding/canonicalization in the provider adapter.
   A browser photo upload does not prove camera provenance.
3. On the server validate issuer, allowed algorithm and pinned verification keys, audience,
   policy/model version, session/shop/staff/purpose/challenge bindings, frame digest, capture
   time/expiry, result and attestation. Ignore client confidence/live booleans. Bound payload sizes
   and processing time; never log evidence, tokens, raw frames or embeddings.
4. Atomically consume a provider capture ID in durable shared storage with a uniqueness constraint
   across replicas. Reject evidence replay even against a new challenge. Fail closed on provider
   timeout, malformed claims or missing replay storage. Existing challenge consumption already
   commits before inference and is bound to shop/staff/session/purpose with a 60-second expiry.
5. Include negative tests for changed frames, shop/staff/session substitution, expiry, altered
   receipts, reuse across challenges and concurrent replicas. No provider implementing this
   protocol is shipped or asserted to be approved by this change.

## Release gate

- Run full `./mvnw verify` (Windows `.\mvnw.cmd verify`). Mock workflow tests exercise security
  orchestration only; they are not biometric evidence.
- Opt into actual native synthetic model tests with `FACE_REAL_MODELS_TEST=true`.
- Run authorized reference fixtures and independent calibration/PAD evaluation as above.
- Preserve staff ID/barcode login, shared POS and idle lock; enable face only after all gates.
- Use administrator-only status/diagnostics, enable the shop, then enroll the first consenting
  active staff member. Missing verification calibration must still prevent authentication.
- Complete frontend capture/provider integration and session redemption before rollout. No
  production deployment or shop toggle is performed by these tools.

## Recorded verification for this change

Windows, Java 21.0.11, `FACE_REAL_MODELS_TEST=true .\mvnw.cmd verify` (environment set with
PowerShell syntax): BUILD SUCCESS; 1004 tests discovered, 596 passed, 408 skipped, zero failures
or errors. Maven built and repackaged `target/pos-0.0.1-SNAPSHOT.jar`.
Actual YuNet/SFace synthetic native CPU inference ran successfully; it did not grant approval.
The Microsoft arithmetic ONNX runtime tests also passed.

`py -3 -B scripts/test_face_calibration.py`: 3 synthetic arithmetic/CLI tests passed. Both
Python tools passed syntax compilation. External OpenCV fixture generation was not run because
no authorized capture corpus/reference environment was supplied. The reference-parity and
pair-score export tests are deliberately skipped without their external manifest variables.
The 13 face PostgreSQL integration tests were skipped without the isolated `FACE_TEST_URL`
database; other repository opt-in integration suites account for the remaining skips. No
production database was used for testing. Ubuntu execution, multi-replica replay validation,
target-tablet testing, real biometric accuracy and PAD evaluation remain required.
