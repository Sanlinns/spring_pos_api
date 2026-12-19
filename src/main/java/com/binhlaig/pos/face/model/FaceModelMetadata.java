package com.binhlaig.pos.face.model;

import java.util.List;
import java.util.Map;

/** Internal runtime schema. READY describes tensor compatibility, never biometric approval. */
public record FaceModelMetadata(String sha256, Map<String, List<Long>> inputs,
                                Map<String, List<Long>> outputs, boolean biometricValidated) {
    public FaceModelMetadata {
        inputs = immutable(inputs);
        outputs = immutable(outputs);
    }

    private static Map<String, List<Long>> immutable(Map<String, List<Long>> source) {
        return source.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }
}
