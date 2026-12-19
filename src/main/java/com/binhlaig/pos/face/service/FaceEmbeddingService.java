package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.exception.FaceException;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import static com.binhlaig.pos.face.exception.FaceErrorCode.FACE_MODEL_INVALID;

public interface FaceEmbeddingService {
    /** Model-specific landmark alignment and normalization belong in the validated provider. */
    Embedding generate(BufferedImage image, FaceDetectionService.Detection detection);

    /** Short-lived internal data: never serialize, persist or log in Phase 1. */
    final class Embedding implements AutoCloseable {
        private final String modelVersion;
        private final float[] values;

        public Embedding(String modelVersion, float[] values, int expectedDimensions) {
            if (modelVersion == null || modelVersion.isBlank() || values == null || expectedDimensions <= 0
                    || expectedDimensions > 4096 || values.length != expectedDimensions)
                throw new FaceException(FACE_MODEL_INVALID);
            double norm = 0;
            for (float value : values) {
                if (!Float.isFinite(value)) throw new FaceException(FACE_MODEL_INVALID);
                norm += (double) value * value;
            }
            if (norm == 0) throw new FaceException(FACE_MODEL_INVALID);
            this.modelVersion = modelVersion;
            this.values = values.clone();
        }

        public String modelVersion() { return modelVersion; }
        public float[] values() { return values.clone(); }
        @Override public void close() { Arrays.fill(values, 0); }
        @Override public String toString() { return "Embedding[redacted]"; }
    }
}
