# Non-biometric native inference fixture

`mul_1.onnx` is the unmodified Microsoft ONNX Runtime v1.22.0 test graph:
https://github.com/microsoft/onnxruntime/blob/v1.22.0/onnxruntime/test/testdata/mul_1.onnx

Source bytes: https://raw.githubusercontent.com/microsoft/onnxruntime/v1.22.0/onnxruntime/test/testdata/mul_1.onnx

130 bytes; SHA-256 `71f431c4e9321ec6fbeb158d02ed240459a7dcc98673fa79a4f439ce42efaf10`.
Input X: float32 [3,2]; output Y: float32 [3,2]; elementwise multiplication by
the constant matrix [[1,2],[3,4],[5,6]]. No faces, biometric weights or training data.

MIT license: https://github.com/microsoft/onnxruntime/blob/v1.22.0/LICENSE
The required notice is included in LICENSE-MICROSOFT.txt.
This file is test-only and is not included in the production application jar.
