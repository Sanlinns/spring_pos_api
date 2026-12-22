# Face model installation and readiness

Current approval and reproducible reference/calibration tooling:
[face-validation-checklist.md](face-validation-checklist.md). Installation verifies artifact
integrity only. `FaceModelApproval` defaults to rejecting; actual biometric approval is external
reviewed evidence, never a loading result. Windows existing-file checks now verify size as well
as SHA-256, matching Ubuntu. Neither installer accepts an arbitrary unapproved PAD artifact.

The existing official Microsoft CPU dependency is `com.microsoft.onnxruntime:onnxruntime:1.22.0`.
No dependency upgrade, GPU, Python runtime or external AI service is required. The Java adapters
support only these exact FP32 artifacts. Do not substitute the newer dynamic YuNet or quantized
exports without changing and validating their adapter/schema/hash checks.

Official repository commit: `48b10fa505aeb51fbd127fc60a5c660040e823b7`.
Licenses rechecked on 2026-12-20 separately for weights through each model README's explicit
all-directory-files license statement. This is not inferred from Zoo's top-level source license.

| Model | Expected local filename | Weight license / commercial use | Size | Input / output |
| --- | --- | --- | --- | --- |
| YuNet `face_detection_yunet_2023mar.onnx` | face-detection.onnx | MIT; commercial use permitted with notice | 232589 bytes | float32 [1,3,640,640]; cls/obj [1,N,1], boxes [1,N,4], landmarks [1,N,10], N=6400/1600/400 |
| SFace `face_recognition_sface_2021dec.onnx` | face-embedding.onnx | Apache-2.0; commercial use permitted subject to license/notices | 38696353 bytes | float32 [1,3,112,112] -> [1,128] |

Official weight-license sources:
[YuNet statement](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/README.md),
[YuNet MIT license](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/LICENSE),
[SFace statement](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/README.md),
[SFace Apache license](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/LICENSE).

Actual binary artifact URLs (the raw GitHub `.onnx` path is only a Git LFS pointer):

```text
https://media.githubusercontent.com/media/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/face_detection_yunet_2023mar.onnx
SHA256 8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4

https://media.githubusercontent.com/media/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/face_recognition_sface_2021dec.onnx
SHA256 0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79
```

The existing installers remain applicable. They validate both byte size and
trusted SHA-256, reject existing mismatches, avoid replacing matching models, preserve notices,
and install through temporary files. They are operator-invoked; application startup and tests
never download models. Local weights stay excluded from Git, Docker contexts and the app jar.

Windows PowerShell, from the backend repository:

```powershell
.\scripts\install-face-models.ps1
Get-FileHash .\models\face\face-detection.onnx -Algorithm SHA256
Get-FileHash .\models\face\face-embedding.onnx -Algorithm SHA256
```

Ubuntu Server, from the backend repository (standard curl/coreutils required):

```sh
sh scripts/install-face-models.sh
sha256sum models/face/face-detection.onnx models/face/face-embedding.onnx
```

Custom directory: pass `-ModelDirectory <directory>` in PowerShell or the directory as the
first shell-script argument. Match `FACE_MODEL_DIRECTORY` to that location. In Docker the
existing override instead binds host `models/face` read-only at `/app/models/face` and sets
the container variable accordingly. The directory must exist before starting the override.

## Processing and validation levels

YuNet uses raw BGR float32 NCHW values, isotropic fit into 640x640 with right/bottom zero
padding, stride 8/16/32 grid decoding, classification/objectness score combination, landmark
decoding, NMS and inverse coordinate scaling. Exactly-one-face and geometric quality gates
follow. SFace uses a versioned five-landmark similarity alignment, bilinear sampling into
112x112, RGB raw float32 NCHW, dimension/finite/nonzero checks and L2 normalization of 128 outputs.
See [reference and implementation details](face-models.md).

When enabled, background initialization separately verifies native tensor types/dimensions,
artifact identity, model-specific schema, preprocessing/postprocessing and successful synthetic
inference for the supported two artifacts. Status requests read cached state and never trigger
inference or block POS threads on initialization. Every input tensor/result is closed as before.
Synthetic probe pixels and vectors are discarded; they are never staff templates or proof of identity.

| State | Meaning |
| --- | --- |
| DISABLED | Global face infrastructure disabled; no ONNX native initialization |
| NOT_CONFIGURED | Initialization pending or optional configuration invalid |
| MODEL_MISSING | Configured file absent |
| LOADING | Native model opening |
| INCOMPATIBLE | Rejected schema/type or supported-artifact compatibility |
| FAILED | Corrupt/load/native failure or failed supported-model inference probe |
| NOT_VALIDATED | Graph loaded; no biometric approval (even if schema and synthetic inference pass) |
| READY | Loaded, compatible, inference-tested and explicitly validated for biometric use |

The generic internal tensor loader can run the licensed arithmetic test graph, but its public
face readiness is NOT_VALIDATED. It cannot become a biometric provider by changing a filename.
`inferenceReady(type)` is internal evidence for a successful supported-model probe, separate
from `biometricReady(type)` and full backend/shop readiness. No environment flag can manufacture
biometric approval. The current runtime metadata has no such approval, which is intentional.

Current local evidence with opt-in native tests: YuNet and SFace files are present and actual
CPU inference works on synthetic pixels. Their reported authentication states remain NOT_VALIDATED.
No liveness file is provisioned; with infrastructure enabled it reports MODEL_MISSING. Default
disabled startup reports DISABLED for all three. Production filesystem/state is not known from
this workstation and must be checked through authenticated production diagnostics.

## PAD/liveness blocker

[Silent-Face-Anti-Spoofing/MiniFASNetV2](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing)
remains a candidate only. Its source Apache-2.0 license does not establish a separate explicit
commercial pretrained-weight grant or a verified ONNX export. No approved file, digest, input
contract, output calibration or replay-resistant tablet capture protocol has been confirmed.
The candidate architecture expects an 80x80 crop and three logits, but no artifact is approved.
Do not download third-party conversions or create placeholder files.

Required dependency: a commercially cleared PAD weight artifact and validated, challenge-bound
live-evidence protocol covering photograph/video replay, with reference-output and target-tablet
evaluation. A normal photograph, blink or head movement is not sufficient. The current provider
continues to report unavailable and returns FACE_LIVENESS_UNAVAILABLE after supported detection/
embedding prerequisites pass. Installation cannot change that result or enable Face Unlock.

Model licensing permits use of the two candidates; it does not establish training-data rights,
privacy compliance, biometric accuracy or PAD resistance. These remain production review items.
