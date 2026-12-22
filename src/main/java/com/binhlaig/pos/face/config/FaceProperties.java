package com.binhlaig.pos.face.config;

import com.binhlaig.pos.face.model.FaceModelType;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/** Optional settings must never prevent the rest of the POS from starting. */
@Getter
@Setter
@ConfigurationProperties(prefix = "face", ignoreInvalidFields = true)
public class FaceProperties {
    private boolean authEnabled = false;
    private String modelDirectory = "./models/face";
    private String detectionModel = "face-detection.onnx";
    private String embeddingModel = "face-embedding.onnx";
    private String livenessModel = "face-liveness.onnx";
    private int maxImageSizeMb = 5;
    private int maxImageWidth = 1920;
    private int maxImageHeight = 1920;
    private int inferenceThreads = 2;
    private int maxConcurrentRequests = 2;
    // No production decision threshold exists until a provider is calibrated.
    private Double verificationThreshold;
    private Double livenessThreshold;
    private String livenessCalibrationId = "";
    private String livenessCalibrationModelVersion = "";
    private String calibrationId = "";
    private String calibrationModelVersion = "";
    private String templateKeysJson = "";
    private String templateActiveKeyVersion = "";

    public boolean validLimits() {
        return maxImageSizeMb > 0 && maxImageSizeMb <= 20
                && maxImageWidth > 0 && maxImageWidth <= 4096
                && maxImageHeight > 0 && maxImageHeight <= 4096
                && inferenceThreads > 0 && inferenceThreads <= 8
                && maxConcurrentRequests > 0 && maxConcurrentRequests <= 8
                && (verificationThreshold == null || Double.isFinite(verificationThreshold)
                && verificationThreshold >= -1 && verificationThreshold <= 1);
    }

    public String filename(FaceModelType type) {
        return switch (type) {
            case FACE_DETECTION -> detectionModel;
            case FACE_EMBEDDING -> embeddingModel;
            case FACE_LIVENESS -> livenessModel;
        };
    }

    public Path modelPath(FaceModelType type) {
        String name = filename(type);
        if (modelDirectory == null || modelDirectory.isBlank() || name == null
                || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]*\\.onnx") || name.contains("..")) {
            throw new IllegalArgumentException("Invalid face model configuration");
        }
        Path directory = Path.of(modelDirectory);
        for (Path part : directory) {
            if (part.toString().equals("..")) throw new IllegalArgumentException("Invalid face model configuration");
        }
        return directory.toAbsolutePath().normalize().resolve(name);
    }
}
