package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.*;
import com.binhlaig.pos.face.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.Map;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.binhlaig.pos.face.model.FaceModelType.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** Mocked native boundary tests; actual ORT coverage is in OnnxFaceModelRuntimeTest. */
class FaceModelServiceTest {
    @TempDir Path directory;

    FaceProperties enabled() {
        FaceProperties properties = new FaceProperties();
        properties.setAuthEnabled(true);
        properties.setModelDirectory(directory.toString());
        return properties;
    }

    @Test void disabledNeverTouchesRuntimeAndRejectsInference() {
        var runtime = mock(FaceModelRuntime.class);
        try (var service = new FaceModelService(new FaceProperties(), runtime)) {
            service.initialize();
            assertThat(service.readiness().detectionModel()).isEqualTo(FaceModelStatus.DISABLED);
            assertThatThrownBy(() -> service.infer(FACE_DETECTION, Map.of(), Map.of()))
                    .isInstanceOfSatisfying(FaceException.class, ex -> assertThat(ex.getCode()).isEqualTo(FACE_AUTH_DISABLED));
            verifyNoInteractions(runtime);
        }
    }

    @Test void missingModelsDoNotTouchRuntime() {
        var runtime = mock(FaceModelRuntime.class);
        try (var service = new FaceModelService(enabled(), runtime)) {
            service.initialize();
            assertThat(service.readiness()).isEqualTo(new FaceModelService.Readiness(true, false,
                    FaceModelStatus.MODEL_MISSING, FaceModelStatus.MODEL_MISSING, FaceModelStatus.MODEL_MISSING));
            assertThatThrownBy(() -> service.requireModel(FACE_EMBEDDING))
                    .isInstanceOfSatisfying(FaceException.class, ex -> assertThat(ex.getCode()).isEqualTo(FACE_MODEL_MISSING));
            verifyNoInteractions(runtime);
        }
    }

    @Test void invalidConfigurationIsContained() {
        var runtime = mock(FaceModelRuntime.class);
        var properties = enabled();
        properties.setInferenceThreads(-1);
        try (var service = new FaceModelService(properties, runtime)) {
            service.initialize();
            assertThat(service.readiness().detectionModel()).isEqualTo(FaceModelStatus.NOT_CONFIGURED);
            verifyNoInteractions(runtime);
        }
    }

    @Test void rejectsTraversalAndAbsoluteFilenames() {
        var properties = enabled();
        for (String name : new String[]{"../evil.onnx", "..\\evil.onnx", "C:\\evil.onnx", "/evil.onnx", "bad.txt", "a/evil.onnx"}) {
            properties.setDetectionModel(name);
            assertThatThrownBy(() -> properties.modelPath(FACE_DETECTION)).isInstanceOf(IllegalArgumentException.class);
        }
        properties.setDetectionModel("valid.onnx");
        properties.setModelDirectory("models/../private");
        assertThatThrownBy(() -> properties.modelPath(FACE_DETECTION)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void concurrentInitializationOpensEachOnceAndCloseReleasesAllEvenOnFailure() throws Exception {
        var properties = enabled();
        for (var type : FaceModelType.values()) Files.writeString(properties.modelPath(type), "intentionally corrupt test input");
        var runtime = mock(FaceModelRuntime.class);
        var detection = mock(FaceModelRuntime.Handle.class);
        var embedding = mock(FaceModelRuntime.Handle.class);
        var liveness = mock(FaceModelRuntime.Handle.class);
        when(runtime.open(properties.modelPath(FACE_DETECTION), 2)).thenReturn(detection);
        when(runtime.open(properties.modelPath(FACE_EMBEDDING), 2)).thenReturn(embedding);
        when(runtime.open(properties.modelPath(FACE_LIVENESS), 2)).thenReturn(liveness);
        var service = new FaceModelService(properties, runtime);
        try {
            try (var executor = Executors.newFixedThreadPool(8)) {
                var tasks = java.util.stream.IntStream.range(0, 16)
                        .mapToObj(i -> executor.submit(service::initialize)).toList();
                for (var task : tasks) task.get(5, TimeUnit.SECONDS);
            }
            for (var type : FaceModelType.values()) verify(runtime, times(1)).open(properties.modelPath(type), 2);
            assertThat(service.readiness().available()).isFalse();
            doThrow(new IllegalStateException("private path must not escape")).when(detection).close();
        } finally { service.close(); }
        service.close();
        verify(detection, times(1)).close();
        verify(embedding, times(1)).close();
        verify(liveness, times(1)).close();
        assertThatThrownBy(() -> service.infer(FACE_DETECTION, Map.of(), Map.of())).isInstanceOf(FaceException.class);
    }

    @Test void nativeLinkFailureIsContainedPerModel() throws Exception {
        var properties = enabled();
        Files.writeString(properties.modelPath(FACE_DETECTION), "corrupt fixture");
        var runtime = mock(FaceModelRuntime.class);
        when(runtime.open(any(), anyInt())).thenThrow(new UnsatisfiedLinkError("private native path"));
        try (var service = new FaceModelService(properties, runtime)) {
            service.initialize();
            assertThat(service.readiness().detectionModel()).isEqualTo(FaceModelStatus.FAILED);
            assertThat(service.readiness().embeddingModel()).isEqualTo(FaceModelStatus.MODEL_MISSING);
        }
    }

    @Test void concurrencyLimitFailsFastAndExceptionReleasesPermit() throws Exception {
        var properties = enabled();
        properties.setMaxConcurrentRequests(1);
        Files.writeString(properties.modelPath(FACE_DETECTION), "corrupt fixture behind mocked runtime");
        var runtime = mock(FaceModelRuntime.class);
        var handle = mock(FaceModelRuntime.Handle.class);
        when(runtime.open(any(), anyInt())).thenReturn(handle);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(handle.infer(anyMap(), anyMap())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            throw new IllegalStateException("inference failed");
        });
        try (var service = new FaceModelService(properties, runtime);
             var executor = Executors.newSingleThreadExecutor()) {
            service.initialize();
            var first = executor.submit(() -> service.infer(FACE_DETECTION, Map.of(), Map.of()));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> service.infer(FACE_DETECTION, Map.of(), Map.of()))
                        .isInstanceOfSatisfying(FaceException.class, ex -> assertThat(ex.getCode()).isEqualTo(FACE_SERVICE_BUSY));
            } finally { release.countDown(); }
            assertThatThrownBy(() -> first.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
            assertThatThrownBy(() -> service.infer(FACE_DETECTION, Map.of(), Map.of()))
                    .isInstanceOfSatisfying(FaceException.class, ex -> assertThat(ex.getCode()).isEqualTo(FACE_SERVICE_UNAVAILABLE));
        }
    }
}
