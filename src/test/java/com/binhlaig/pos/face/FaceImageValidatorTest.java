package com.binhlaig.pos.face;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.validation.FaceImageValidator;
import com.binhlaig.pos.face.service.FaceEmbeddingService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.*;
import static com.binhlaig.pos.face.FaceConfigurationTest.rejects;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

class FaceImageValidatorTest {
    FaceProperties properties = new FaceProperties();
    FaceImageValidator validator = new FaceImageValidator(properties);

    static byte[] image(String format, int width, int height) throws Exception {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        try (var bytes = new ByteArrayOutputStream()) {
            assertThat(ImageIO.write(image, format, bytes)).isTrue();
            return bytes.toByteArray();
        } finally { image.flush(); }
    }

    @Test void rejectsEmptyInvalidOversizedAndUnsupportedContent() throws Exception {
        rejects(() -> validator.validate((byte[]) null), FACE_IMAGE_EMPTY);
        rejects(() -> validator.validate(new byte[0]), FACE_IMAGE_EMPTY);
        rejects(() -> validator.validate("not an image".getBytes()), FACE_IMAGE_INVALID);
        rejects(() -> validator.validate(new byte[5 * 1024 * 1024 + 1]), FACE_IMAGE_TOO_LARGE);
        rejects(() -> validator.validate(image("GIF", 10, 10)), FACE_IMAGE_UNSUPPORTED);
        rejects(() -> validator.validate(image("BMP", 10, 10)), FACE_IMAGE_UNSUPPORTED);
        byte[] png = image("PNG", 10, 10);
        rejects(() -> validator.validate(Arrays.copyOf(png, 30)), FACE_IMAGE_INVALID);
    }

    @Test void acceptsPngJpegUsingActualContentInsteadOfMimeOrFilename() throws Exception {
        for (String format : new String[]{"PNG", "JPEG"}) {
            var upload = new MockMultipartFile("image", "misleading.exe", "application/octet-stream", image(format, 32, 24));
            BufferedImage decoded = validator.validate(upload);
            try {
                assertThat(decoded.getWidth()).isEqualTo(32);
                assertThat(decoded.getHeight()).isEqualTo(24);
            } finally { decoded.flush(); }
        }
        rejects(() -> validator.validate(new MockMultipartFile("image", "face.jpg", "image/jpeg", image("GIF", 10, 10))), FACE_IMAGE_UNSUPPORTED);
    }

    @Test void rejectsDimensionsBeforeRasterAllocation() throws Exception {
        properties.setMaxImageWidth(20);
        rejects(() -> validator.validate(image("PNG", 21, 10)), FACE_IMAGE_TOO_LARGE);
        properties.setMaxImageHeight(20);
        rejects(() -> validator.validate(image("JPEG", 10, 21)), FACE_IMAGE_TOO_LARGE);
        // Forged large PNG IHDR: limit checking must occur before full decode or allocation.
        byte[] png = image("PNG", 10, 10);
        java.nio.ByteBuffer.wrap(png, 16, 4).putInt(100000);
        rejects(() -> validator.validate(png), FACE_IMAGE_TOO_LARGE);
    }

    @Test void embeddingContractRejectsInvalidResultsAndRedactsValues() {
        rejects(() -> new FaceEmbeddingService.Embedding("v1", new float[]{Float.NaN}, 1), FACE_MODEL_INVALID);
        rejects(() -> new FaceEmbeddingService.Embedding("v1", new float[]{Float.POSITIVE_INFINITY}, 1), FACE_MODEL_INVALID);
        rejects(() -> new FaceEmbeddingService.Embedding("v1", new float[]{0}, 1), FACE_MODEL_INVALID);
        rejects(() -> new FaceEmbeddingService.Embedding("v1", new float[]{1}, 2), FACE_MODEL_INVALID);
        try (var embedding = new FaceEmbeddingService.Embedding("v1", new float[]{1, 2}, 2)) {
            assertThat(embedding.toString()).isEqualTo("Embedding[redacted]");
            float[] copy = embedding.values();
            copy[0] = 99;
            assertThat(embedding.values()[0]).isEqualTo(1);
        }
    }
}
