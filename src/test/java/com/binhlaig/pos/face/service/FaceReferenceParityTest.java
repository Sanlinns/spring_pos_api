package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** REAL authorized-image inference; external reference fixtures are never test mocks or approval. */
class FaceReferenceParityTest {
    @Test
    @EnabledIfEnvironmentVariable(named="FACE_PARITY_FIXTURE",matches=".+")
    void compareProductionAdaptersAgainstIndependentOpenCvReference() throws Exception {
        var fixture=new ObjectMapper().readTree(Path.of(System.getenv("FACE_PARITY_FIXTURE")).toFile());
        assertThat(fixture.path("reference").asText()).isEqualTo("opencv-4.10.0");
        Path imagePath=Path.of(fixture.path("image").asText());
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(imagePath))))
                .isEqualTo(fixture.path("imageSha256").asText());
        var properties=new FaceProperties();properties.setAuthEnabled(true);
        properties.setModelDirectory(System.getenv().getOrDefault("FACE_MODEL_DIRECTORY","./models/face"));
        var image=ImageIO.read(imagePath.toFile());assertThat(image).isNotNull();
        try(var models=new FaceModelService(properties)) {
            models.initialize();var adapter=new OpenCvFaceModels(models);
            var face=adapter.detectExactlyOne(image);
            double[] box={face.x(),face.y(),face.width(),face.height()};
            for(int i=0;i<4;i++) assertThat(box[i]).isCloseTo(fixture.path("box").get(i).asDouble(),within(2.0));
            for(int i=0;i<5;i++) {
                assertThat(face.landmarks().get(i).x()).isCloseTo(fixture.path("landmarks").get(i).get(0).asDouble(),within(2.0));
                assertThat(face.landmarks().get(i).y()).isCloseTo(fixture.path("landmarks").get(i).get(1).asDouble(),within(2.0));
            }
            assertThat(fixture.path("embedding").size()).isEqualTo(128);
            float[] expected=new float[128],actual=null;
            try(var embedding=adapter.generate(image,face)) {
                for(int i=0;i<128;i++) expected[i]=(float)fixture.path("embedding").get(i).asDouble();
                actual=embedding.values();
                // Engineering parity criterion, never a production identity threshold.
                assertThat(FaceWorkflow.cosine(actual,expected)).isGreaterThan(.999);
            } finally {Arrays.fill(expected,0);if(actual!=null)Arrays.fill(actual,0);}
            assertThat(models.biometricReady(com.binhlaig.pos.face.model.FaceModelType.FACE_EMBEDDING)).isFalse();
        } finally {image.flush();}
    }
}
