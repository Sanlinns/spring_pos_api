# anti-spoof-mn3 implementation and validation report

## Implemented

The default Spring liveness bean now uses `OnnxFaceLivenessService`, backed by the existing
ONNX Runtime sessions. `AntiSpoofMn3` pins the installed original ONNX SHA-256, input and
output names, float NCHW [1,3,128,128] and [1,2] output schemas. The installed file also matches
the official Open Model Zoo SHA-384 manifest:
`6de4534964b723397b3e8c995cadcf43bc007cc2f9930b95ae25f76adccece5d1d4d058d0b15117b9e4a9f758424f92a`.

The detected bounding box is resized bilinearly to 128x128 with clamped edge sampling.
RGB channels are normalized by means [151.2405,119.5950,107.8395] and scales
[63.0105,56.4570,55.0035]. This is the original ONNX contract, not the converted OpenVINO
IR BGR contract. Output is already probabilities: index 0 real, index 1 spoof. Reject wrong
length, nonfinite/out-of-range values and a sum differing from one by more than 1e-4.
No second softmax is applied. Input/output buffers are cleared after inference.

Sources: [official model contract](https://github.com/openvinotoolkit/open_model_zoo/blob/master/models/public/anti-spoof-mn3/README.md)
and [official artifact manifest](https://github.com/openvinotoolkit/open_model_zoo/blob/master/models/public/anti-spoof-mn3/model.yml).

Startup runs actual synthetic inference for all three adapters when FACE_AUTH_ENABLED is
explicitly enabled. Synthetic inference advances INFERENCE_READY only. Biometric approval
remains separate, false by default, and liveness approval uses `AntiSpoofMn3.VERSION`.
Existing YuNet detection and SFace embedding adapters and POS workflows are retained.

Production liveness requires an approved model, calibrated PAD policy and a configured
`FaceCaptureEvidenceVerifier`. The evidence verifier is invoked before local PAD inference;
exceptions reject the capture. Legacy image/challenge-only calls always reject. Oversize,
missing and malformed capture context/evidence is rejected. No client score/live flag is used.
FaceAvailability checks the local liveness model as well as provider readiness and includes
its missing approval among diagnostic blockers. No model readiness or liveness result is
hardcoded successful.

The Docker image creates /app/models/face and sets FACE_MODEL_DIRECTORY to that path.
The optional compose override mounts the host directory read-only, names all three files,
and defaults FACE_AUTH_ENABLED to false. Weights remain outside the application image.

## Remaining security work: release is blocked

**Trusted live capture and cross-replica evidence replay protection are not implemented by a
concrete provider in this change.** `FaceCaptureEvidenceVerifier` defines that integration
boundary; it is not evidence validation itself. No trusted capture SDK, device attestation
format, pinned issuer keys or capture service was supplied. A single uploaded frame and
anti-spoof score cannot establish camera provenance or prevent recorded-video injection.
No default evidence verifier is registered, so registration/verification stay unavailable.

A deployment-owned implementation must validate a signed/attested receipt against the exact
frame digest, shop, staff, session, purpose, challenge, audience, approved policy/version and
capture time/expiry. It must atomically consume a unique capture ID in durable shared storage
before returning. Signature/frame/context substitution, expired receipts, repeated IDs,
concurrency across replicas and database/provider failure need negative integration tests.
The existing FaceStore challenge/grant replay protections remain in place; they are distinct
from trusted capture receipt replay protection.

Independent biometric and PAD evaluation on authorized real captures, crop/reference parity,
print/screen/video/injection testing, device-specific APCER/BPCER, identity threshold calibration,
model approvals and deployment encryption keys remain prerequisites. No production settings,
keys, approvals, shop toggles or authentication defaults were enabled or invented.

Set FACE_LIVENESS_THRESHOLD, FACE_LIVENESS_CALIBRATION_ID and
FACE_LIVENESS_CALIBRATION_MODEL_VERSION only after reviewed evaluation. The version must
exactly match `AntiSpoofMn3.VERSION`; a configured ID alone is not proof of approval.

## Verification on 2026-12-22

- Windows / Java 21, FACE_REAL_MODELS_TEST=true, `.\mvnw.cmd verify`: BUILD SUCCESS.
  1008 tests discovered, 600 passed, 408 skipped; no failures or errors.
- Actual YuNet, SFace and anti-spoof-mn3 CPU inference passed. The four new tests cover original
  ONNX preprocessing, probability semantics/rejection, absent capture-provider rejection,
  and actual native liveness inference without biometric approval.
- Isolated PostgreSQL 16 Docker container, `.\mvnw.cmd -Dtest=FaceStorePostgresTest test`:
  13 passed, zero skipped/failures/errors. Includes durable existing challenge/result handling.
  No application/production database was used; temporary container was removed afterwards.
- Full-suite skips include external reference/evaluation manifests and other opt-in integration
  suites. PostgreSQL face tests were subsequently run separately as recorded above.
- Logs: face-liveness-verify.log and face-liveness-postgres.log (local ignored artifacts).
- Docker runtime image build, Linux native inference, real camera capture, PAD accuracy and
  multi-replica trusted capture receipt replay tests were not run.

## Files changed by this task

Pre-existing uncommitted changes were retained. This task added or edited:

- Dockerfile
- docker/docker-compose.face.yml
- src/main/resources/application.yml
- src/main/java/com/binhlaig/pos/face/config/FaceProperties.java
- src/main/java/com/binhlaig/pos/face/config/FaceConfiguration.java
- src/main/java/com/binhlaig/pos/face/service/AntiSpoofMn3.java (new)
- src/main/java/com/binhlaig/pos/face/service/OnnxFaceLivenessService.java (new)
- src/main/java/com/binhlaig/pos/face/service/FaceCaptureEvidenceVerifier.java (new)
- src/main/java/com/binhlaig/pos/face/service/FaceModelService.java
- src/main/java/com/binhlaig/pos/face/service/FaceAvailability.java
- src/test/java/com/binhlaig/pos/face/service/AntiSpoofMn3Test.java (new)
- docs/face-liveness-implementation.md (new)
- docs/face-validation-checklist.md (current-status cross-reference)
