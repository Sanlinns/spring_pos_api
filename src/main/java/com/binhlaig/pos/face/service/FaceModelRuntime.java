package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.model.FaceModelMetadata;

import java.nio.file.Path;
import java.util.Map;

/** Package-private resource boundary for native lifecycle tests and future adapters. */
interface FaceModelRuntime {
    Handle open(Path path, int threads) throws Exception;

    interface Handle extends AutoCloseable {
        FaceModelMetadata metadata();
        Map<String, float[]> infer(Map<String, float[]> values, Map<String, long[]> shapes) throws Exception;
        @Override void close() throws Exception;
    }
}
