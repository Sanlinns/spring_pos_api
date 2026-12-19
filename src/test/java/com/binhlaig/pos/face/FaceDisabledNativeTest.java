package com.binhlaig.pos.face;

import com.binhlaig.pos.face.config.FaceConfiguration;
import com.binhlaig.pos.face.service.FaceModelService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.nio.file.*;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

class FaceDisabledNativeTest {
    @TempDir Path directory;

    @Test void freshJvmDisabledContextDoesNotInitializeAnyOrtClass() throws Exception {
        Path output = directory.resolve("class-initialization.log");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process process = new ProcessBuilder(java, "-Xlog:class+init=info", "-cp",
                System.getProperty("java.class.path"), Probe.class.getName())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
            String logs = Files.readString(output);
            assertThat(logs).contains("FACE_DISABLED_CONTEXT_STARTED");
            assertThat(logs.lines().filter(line -> line.contains("Initializing 'ai/onnxruntime/")).toList()).isEmpty();
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }

    public static class Probe {
        public static void main(String[] args) {
            try (var context = new AnnotationConfigApplicationContext(FaceConfiguration.class)) {
                var models = context.getBean(FaceModelService.class);
                models.initialize();
                if (models.readiness().enabled()) throw new IllegalStateException("Expected disabled module");
                System.out.println("FACE_DISABLED_CONTEXT_STARTED");
            }
        }
    }
}
