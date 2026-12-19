package com.binhlaig.pos.face.service;

import ai.onnxruntime.*;
import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.model.FaceModelMetadata;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** Instantiated only after opt-in and file/configuration checks. CPU provider only. */
final class OnnxFaceModelRuntime implements FaceModelRuntime {
    private static final long MAX_MODEL_BYTES = 256L * 1024 * 1024;
    private static final long MAX_TENSOR_ELEMENTS = 16L * 1024 * 1024;

    @Override
    public Handle open(Path path, int threads) throws Exception {
        if (Files.size(path) <= 0 || Files.size(path) > MAX_MODEL_BYTES) throw new FaceException(FACE_MODEL_INVALID);
        // In-memory loading deliberately rejects models requiring external tensor files.
        // It prevents a model graph from directing ORT to arbitrary filesystem paths.
        byte[] bytes;
        try (var stream = Files.newInputStream(path)) {
            bytes = stream.readNBytes((int) MAX_MODEL_BYTES + 1);
        }
        if (bytes.length == 0 || bytes.length > MAX_MODEL_BYTES) throw new FaceException(FACE_MODEL_INVALID);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        OrtEnvironment environment = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_FATAL, "pos-face");
        OrtSession session;
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(threads);
            options.setInterOpNumThreads(1);
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL);
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_FATAL);
            session = environment.createSession(bytes, options);
        }
        try {
            var inputs = schema(session.getInputInfo());
            var outputs = schema(session.getOutputInfo());
            return new NativeHandle(environment, session, new FaceModelMetadata(hash, inputs, outputs, false));
        } catch (Exception | LinkageError ex) {
            session.close();
            throw ex;
        }
    }

    private static Map<String, List<Long>> schema(Map<String, NodeInfo> nodes) {
        if (nodes.isEmpty() || nodes.size() > 32) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        var result = new LinkedHashMap<String, List<Long>>();
        for (var entry : nodes.entrySet()) {
            if (!(entry.getValue().getInfo() instanceof TensorInfo tensor) || tensor.type != OnnxJavaType.FLOAT)
                throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            long[] shape = tensor.getShape();
            if (shape.length < 1 || shape.length > 4) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            long elements = 1;
            for (long dimension : shape) {
                if (dimension == 0 || dimension < -1 || dimension > MAX_TENSOR_ELEMENTS)
                    throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                elements = Math.multiplyExact(elements, Math.max(1, dimension));
                if (elements > MAX_TENSOR_ELEMENTS) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            }
            result.put(entry.getKey(), Arrays.stream(shape).boxed().toList());
        }
        return Map.copyOf(result);
    }

    private record NativeHandle(OrtEnvironment environment, OrtSession session,
                                FaceModelMetadata metadata) implements Handle {
        @Override
        public Map<String, float[]> infer(Map<String, float[]> values, Map<String, long[]> shapes) throws Exception {
            if (!values.keySet().equals(metadata.inputs().keySet()) || !shapes.keySet().equals(values.keySet()))
                throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            Map<String, OnnxTensor> tensors = new LinkedHashMap<>();
            try {
                for (var entry : values.entrySet()) {
                    long[] shape = shapes.get(entry.getKey());
                    var expected = metadata.inputs().get(entry.getKey());
                    if (shape == null || shape.length != expected.size() || entry.getValue() == null)
                        throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                    long size = 1;
                    for (int i = 0; i < shape.length; i++) {
                        if (shape[i] <= 0 || shape[i] > MAX_TENSOR_ELEMENTS
                                || expected.get(i) > 0 && expected.get(i) != shape[i])
                            throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                        size = Math.multiplyExact(size, shape[i]);
                        if (size > MAX_TENSOR_ELEMENTS) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                    }
                    if (size != entry.getValue().length) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                    for (float value : entry.getValue()) if (!Float.isFinite(value)) throw new FaceException(FACE_MODEL_INVALID);
                    tensors.put(entry.getKey(), OnnxTensor.createTensor(environment, FloatBuffer.wrap(entry.getValue()), shape));
                }
                try (OrtSession.Result result = session.run(tensors)) {
                    Map<String, float[]> copied = new LinkedHashMap<>();
                    for (var output : result) {
                        if (!(output.getValue() instanceof OnnxTensor tensor)) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                        FloatBuffer buffer = tensor.getFloatBuffer();
                        if (buffer.remaining() > MAX_TENSOR_ELEMENTS) throw new FaceException(FACE_MODEL_INVALID);
                        float[] data = new float[buffer.remaining()];
                        buffer.get(data);
                        for (float value : data) if (!Float.isFinite(value)) throw new FaceException(FACE_MODEL_INVALID);
                        copied.put(output.getKey(), data);
                    }
                    return Map.copyOf(copied);
                }
            } finally {
                tensors.values().forEach(OnnxTensor::close);
            }
        }

        @Override public void close() throws OrtException { session.close(); }
    }
}
