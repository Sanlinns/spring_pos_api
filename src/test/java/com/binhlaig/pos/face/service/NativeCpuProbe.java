package com.binhlaig.pos.face.service;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/** Standalone, dependency-light smoke probe for the existing Linux Docker runtime image. */
public final class NativeCpuProbe {
    private NativeCpuProbe() {}

    public static void main(String[] args) throws Exception {
        try (var model = new OnnxFaceModelRuntime().open(Path.of(args[0]), 2)) {
            float[] result = model.infer(Map.of("X", new float[]{1, 1, 1, 1, 1, 1}),
                    Map.of("X", new long[]{3, 2})).get("Y");
            if (!Arrays.equals(result, new float[]{1, 2, 3, 4, 5, 6})) throw new IllegalStateException("CPU inference failed");
            System.out.println("ONNX_CPU_INFERENCE_OK " + System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        }
    }
}
