package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.model.*;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

public class FaceModelService implements AutoCloseable {
    private final FaceProperties properties;
    private final FaceModelRuntime runtime;
    private final Map<FaceModelType, FaceModelStatus> states = new ConcurrentHashMap<>();
    private final Map<FaceModelType, FaceModelRuntime.Handle> models = new EnumMap<>(FaceModelType.class);
    private final ReentrantReadWriteLock lifecycle = new ReentrantReadWriteLock();
    private final Semaphore inferenceSlots;
    private final ExecutorService loader = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "face-model-loader");
        thread.setDaemon(true);
        return thread;
    });
    private boolean initialized;
    private boolean closed;

    public FaceModelService(FaceProperties properties) {
        // Referencing this lambda does not initialize OrtEnvironment or load native libraries.
        this(properties, (path, threads) -> new OnnxFaceModelRuntime().open(path, threads));
    }

    FaceModelService(FaceProperties properties, FaceModelRuntime runtime) {
        this.properties = properties;
        this.runtime = runtime;
        inferenceSlots = new Semaphore(properties.validLimits() ? properties.getMaxConcurrentRequests() : 1);
        for (var type : FaceModelType.values()) states.put(type,
                properties.isAuthEnabled() ? FaceModelStatus.NOT_CONFIGURED : FaceModelStatus.DISABLED);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (properties.isAuthEnabled() && !loader.isShutdown()) {
            try { loader.submit(this::initialize); }
            catch (RejectedExecutionException ignored) { /* Shutdown raced with the ready event. */ }
        }
    }

    /** Explicit internal initialization is idempotent; HTTP requests never call this. */
    public void initialize() {
        lifecycle.writeLock().lock();
        try {
            if (initialized || closed) return;
            initialized = true;
            if (!properties.isAuthEnabled() || !properties.validLimits()) return;
            for (var type : FaceModelType.values()) load(type);
        } finally {
            lifecycle.writeLock().unlock();
        }
    }

    private void load(FaceModelType type) {
        try {
            var path = properties.modelPath(type);
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                states.put(type, FaceModelStatus.MODEL_MISSING);
                return;
            }
            var directory = path.getParent().toRealPath();
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || !path.toRealPath().getParent().equals(directory)) {
                states.put(type, FaceModelStatus.INCOMPATIBLE);
                return;
            }
            states.put(type, FaceModelStatus.LOADING);
            var handle = runtime.open(path, properties.getInferenceThreads());
            models.put(type, handle);
            states.put(type, FaceModelStatus.READY);
        } catch (IllegalArgumentException ex) {
            states.put(type, FaceModelStatus.NOT_CONFIGURED);
        } catch (FaceException ex) {
            states.put(type, ex.getCode() == FACE_MODEL_INCOMPATIBLE
                    ? FaceModelStatus.INCOMPATIBLE : FaceModelStatus.FAILED);
        } catch (Exception | LinkageError ex) {
            // Native messages can contain paths and model internals. Never log or propagate them.
            states.put(type, FaceModelStatus.FAILED);
        }
    }

    public record Readiness(boolean enabled, boolean available, FaceModelStatus detectionModel,
                            FaceModelStatus embeddingModel, FaceModelStatus livenessModel) {}

    public Readiness readiness() {
        return new Readiness(properties.isAuthEnabled(), false, states.get(FaceModelType.FACE_DETECTION),
                states.get(FaceModelType.FACE_EMBEDDING), states.get(FaceModelType.FACE_LIVENESS));
    }

    /** Internal only; not included in Actuator details or any API response. */
    public Optional<FaceModelMetadata> metadata(FaceModelType type) {
        if (!lifecycle.readLock().tryLock()) return Optional.empty();
        try {
            var handle = models.get(type);
            return handle == null ? Optional.empty() : Optional.of(handle.metadata());
        } finally { lifecycle.readLock().unlock(); }
    }

    public void requireModel(FaceModelType type) {
        if (!properties.isAuthEnabled()) throw new FaceException(FACE_AUTH_DISABLED);
        switch (states.get(type)) {
            case MODEL_MISSING -> throw new FaceException(FACE_MODEL_MISSING);
            case INCOMPATIBLE -> throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            case FAILED -> throw new FaceException(FACE_MODEL_LOAD_FAILED);
            case READY -> { }
            default -> throw new FaceException(FACE_SERVICE_UNAVAILABLE);
        }
    }

    /** Raw infrastructure inference only. No public biometric API until validated adapters exist. */
    Map<String, float[]> infer(FaceModelType type, Map<String, float[]> values, Map<String, long[]> shapes) {
        requireModel(type);
        if (!inferenceSlots.tryAcquire()) throw new FaceException(FACE_SERVICE_BUSY);
        boolean locked = false;
        try {
            locked = lifecycle.readLock().tryLock();
            if (!locked) throw new FaceException(FACE_SERVICE_BUSY);
            if (closed || !models.containsKey(type)) throw new FaceException(FACE_SERVICE_UNAVAILABLE);
            return models.get(type).infer(values, shapes);
        } catch (FaceException ex) {
            throw ex;
        } catch (Exception | LinkageError ex) {
            throw new FaceException(FACE_SERVICE_UNAVAILABLE);
        } finally {
            if (locked) lifecycle.readLock().unlock();
            inferenceSlots.release();
        }
    }

    @Override
    @PreDestroy
    public void close() {
        loader.shutdownNow();
        lifecycle.writeLock().lock();
        try {
            if (closed) return;
            closed = true;
            for (var handle : models.values()) {
                try { handle.close(); } catch (Exception | LinkageError ignored) { /* Close remaining sessions too. */ }
            }
            models.clear();
            states.replaceAll((type, state) -> properties.isAuthEnabled()
                    ? FaceModelStatus.NOT_CONFIGURED : FaceModelStatus.DISABLED);
        } finally {
            lifecycle.writeLock().unlock();
        }
    }
}
