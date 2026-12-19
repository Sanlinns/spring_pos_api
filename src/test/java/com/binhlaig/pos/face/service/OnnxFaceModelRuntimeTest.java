package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.model.FaceModelStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static com.binhlaig.pos.face.model.FaceModelType.*;

/** Real native CPU tests. Fixture is Microsoft's MIT-licensed 130-byte Mul graph, not a face model. */
class OnnxFaceModelRuntimeTest {
    @TempDir Path directory;

    Path fixture() throws Exception {
        Path file = directory.resolve("arithmetic.onnx");
        try (var input = getClass().getResourceAsStream("/face/mul_1.onnx")) {
            assertThat(input).isNotNull();
            Files.copy(input, file);
        }
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))))
                .isEqualTo("71f431c4e9321ec6fbeb158d02ed240459a7dcc98673fa79a4f439ce42efaf10");
        return file;
    }

    @Test void actualCpuInferenceCopiesResultsAndClosesSession() throws Exception {
        var handle = new OnnxFaceModelRuntime().open(fixture(), 2);
        try {
            assertThat(handle.metadata().biometricValidated()).isFalse();
            assertThat(handle.metadata().inputs().get("X")).containsExactly(3L, 2L);
            // Every call creates and closes real OnnxTensor inputs and OrtSession.Result outputs.
            for (int i = 0; i < 50; i++) {
                var result = handle.infer(Map.of("X", new float[]{1, 1, 1, 1, 1, 1}), Map.of("X", new long[]{3, 2}));
                assertThat(result.get("Y")).containsExactly(1, 2, 3, 4, 5, 6);
            }
            assertThatThrownBy(() -> handle.infer(Map.of("X", new float[]{Float.NaN}), Map.of("X", new long[]{3, 2})))
                    .isInstanceOf(FaceException.class);
            // Failure must leave the reusable session usable; outputs have independent Java storage.
            assertThat(handle.infer(Map.of("X", new float[]{2, 2, 2, 2, 2, 2}), Map.of("X", new long[]{3, 2})).get("Y"))
                    .containsExactly(2, 4, 6, 8, 10, 12);
        } finally { handle.close(); }
        assertThatThrownBy(() -> handle.infer(Map.of("X", new float[]{1, 1, 1, 1, 1, 1}), Map.of("X", new long[]{3, 2})))
                .isInstanceOf(Exception.class);
    }

    @Test void realCorruptModelDoesNotCrashInitialization() throws Exception {
        var properties = new FaceProperties();
        properties.setAuthEnabled(true);
        properties.setModelDirectory(directory.toString());
        Files.writeString(properties.modelPath(FACE_DETECTION), "deliberately corrupt model test input");
        try (var service = new FaceModelService(properties)) {
            service.initialize();
            assertThat(service.readiness().detectionModel()).isEqualTo(FaceModelStatus.FAILED);
            assertThat(service.readiness().embeddingModel()).isEqualTo(FaceModelStatus.MODEL_MISSING);
            assertThat(service.readiness().available()).isFalse();
        }
    }

    @Test void realRuntimeReadyIsNeverBiometricReadyAndCanBeReleased() throws Exception {
        var properties = new FaceProperties();
        properties.setAuthEnabled(true);
        properties.setModelDirectory(directory.toString());
        Files.copy(fixture(), properties.modelPath(FACE_DETECTION));
        try (var service = new FaceModelService(properties)) {
            service.initialize();
            assertThat(service.readiness().detectionModel()).isEqualTo(FaceModelStatus.NOT_VALIDATED);
            assertThat(service.readiness().available()).isFalse();
            assertThat(service.infer(FACE_DETECTION, Map.of("X", new float[]{1, 1, 1, 1, 1, 1}),
                    Map.of("X", new long[]{3, 2})).get("Y")).containsExactly(1, 2, 3, 4, 5, 6);
        }
        // Windows cannot delete an actively held file mapping. Loader uses memory and closes all sessions.
        Files.delete(properties.modelPath(FACE_DETECTION));
    }
}
