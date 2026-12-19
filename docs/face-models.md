# Approved candidate artifacts and installation

Research/verification date: 2026-12-19. Official OpenCV Zoo commit:
`48b10fa505aeb51fbd127fc60a5c660040e823b7`.
These two exact FP32 artifacts are permitted candidates for commercial use under their
directory-specific weight licenses. No PAD model has been cleared, and neither installation
nor a successful ONNX load enables biometric authentication.

| Purpose | Exact artifact | Weight license / commercial usage | Bytes | Input / output |
| --- | --- | --- | --- | --- |
| Detection | YuNet `face_detection_yunet_2023mar.onnx` | MIT, explicit all-directory-files coverage; retain notice | 232589 | float32 [1,3,640,640]; cls/obj [1,N,1], bbox [1,N,4], kps [1,N,10], strides 8/16/32, N=6400/1600/400 |
| Embedding | SFace `face_recognition_sface_2021dec.onnx` | Apache-2.0, explicit all-directory-files coverage; retain license/notices | 38696353 | float32 [1,3,112,112] -> [1,128] |
| PAD | MiniFASNetV2 (candidate only) | Source Apache-2.0; separate pretrained-weight commercial grant NOT confirmed | No approved ONNX size/hash | Expected export [1,3,80,80] -> [1,3]; unverified artifact |

Weight licensing is separately established by the model README statements, not inferred from
OpenCV Zoo's top-level source license:

- [YuNet model/weight statement](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/README.md),
  [MIT notice](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/LICENSE).
- [SFace model/weight statement](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/README.md),
  [Apache license](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/LICENSE).
- [PAD upstream](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing),
  [source license](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/LICENSE).
  No unverified third-party ONNX conversion is downloaded or supported. Required dependency:
  a commercially cleared PAD weight artifact plus a validated live-evidence protocol/provider.

Training-data rights, biometric/privacy obligations and actual authentication suitability still
require review. License permission is not an accuracy, non-infringement or anti-spoof guarantee.

## Fixed URLs and integrity

YuNet:

```text
https://media.githubusercontent.com/media/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/face_detection_yunet_2023mar.onnx
SHA256 8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4
```

SFace:

```text
https://media.githubusercontent.com/media/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/face_recognition_sface_2021dec.onnx
SHA256 0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79
```

Digests and sizes match the official Git LFS pointers at that commit:
[YuNet pointer](https://raw.githubusercontent.com/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/face_detection_yunet_2023mar.onnx),
[SFace pointer](https://raw.githubusercontent.com/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/face_recognition_sface_2021dec.onnx).
The raw pointer is not the model file. Do not replace a checksum merely to make installation pass.

Windows PowerShell, from repository root:

```powershell
.\scripts\install-face-models.ps1
# Optional explicitly chosen private destination:
.\scripts\install-face-models.ps1 -ModelDirectory '<private-model-directory>'
```

The script uses curl.exe/HTTPS, a pinned commit, fixed sizes/digests, temporary files and atomic
file moves. It refuses existing mismatching files and downloads required model-specific notices
alongside the weights. It installs the configured default placeholders `face-detection.onnx` and
`face-embedding.onnx`; it does not obtain any PAD artifact or edit `.env`. Repeat runs validate
existing weights. Models/notices remain ignored local artifacts, outside the production jar.

Ubuntu uses the equivalent pinned installer with standard `sh`, `curl`, `sha256sum` and coreutils:

```sh
sh scripts/install-face-models.sh
```

Both installers preserve model-specific LICENSE/README files from the same pinned commit.
Mount this operator-controlled directory read-only using the existing face Compose override.
There are no runtime downloads, GPU requirements or Python dependencies.

## Implemented Java processing

YuNet: BGR float32 raw pixel values (scale 1, mean 0), NCHW. Isotropic resize to fit 640×640,
zero padding at right/bottom. Decode stride-grid centers, exponential box sizes, five landmarks,
sqrt(clamped classification × objectness), then IoU NMS and inverse coordinate scaling. Exactly
one retained face is required; small, clipped or low-confidence detections fail the geometric gate.
Proposal/NMS/quality defaults are not production biometric calibration.
[Official decoding reference](https://github.com/opencv/opencv/blob/4.x/modules/objdetect/src/face_detect.cpp).

SFace: five-point least-squares similarity alignment to the official 112×112 landmark positions,
inverse bilinear sampling with zero borders, RGB float32 raw pixels (scale 1, mean 0), NCHW.
Check 128 finite, nonzero output components, then L2-normalize. Compare only with the claimed
staff's decrypted template using normalized cosine similarity and an explicitly calibrated
version-bound threshold. Java alignment/interpolation is versioned `java-align-v1`.
[Official alignment/feature reference](https://github.com/opencv/opencv/blob/4.x/modules/objdetect/src/face_recognize.cpp).

The runtime checks the exact artifact hash and schema before these adapters run; an unrelated
valid graph is rejected. The generic Phase 1 tensor loader still accepts other compatible graphs
internally, but those cannot become authentication providers through filename changes.

Actual CPU inference was executed for both pinned artifacts on synthetic non-biometric pixels.
Blank detection rejection, output dimensions and finite normalized embeddings were verified;
this does not establish genuine-face accuracy, exact reference-pixel parity or PAD. Occlusion,
small faces, pose, illumination, camera/domain and demographic error differences remain concerns
requiring consented target-population evaluation before enabling authentication.

PAD candidate preprocessing, export parity, model size/checksum, class mapping and postprocessing
must be documented for the eventual approved artifact. MiniFASNet's source example uses scaled
face crops, 80×80 NCHW input, softmax class decisions and potentially multi-scale fusion; do not
infer a trusted ONNX model or production threshold from that code. Its documented camera/scene
limitations make tablet-specific evaluation essential. Blinks/head movement alone are not PAD.
