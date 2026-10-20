package com.binhlaig.pos.factory.costing;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.*;

class FilesystemPhotoStorageTest {
    @TempDir Path dir;
    static MockMultipartFile photo(int width, int height) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB),"jpeg",bytes);
        return new MockMultipartFile("file","../../evil.webp","image/webp",bytes.toByteArray());
    }
    @Test void decodesActualBytesGeneratedNamesCopyAndDelete() throws Exception {
        var storage = new FilesystemPhotoStorage(dir.resolve("private").toString(),dir.resolve("public").toString(),5242880,6000);
        var stored = storage.write(photo(20,30));
        assertThat(stored.metadata().contentType()).isEqualTo("image/jpeg");
        assertThat(stored.metadata().width()).isEqualTo(20);
        assertThat(stored.key()).matches("[a-f0-9-]{36}\\.jpg");
        var copy = storage.copy(stored.key(),stored.metadata()); storage.delete(stored.key());
        assertThat(storage.read(copy.key())).isNotEmpty(); storage.delete(copy.key());
        assertThatThrownBy(() -> storage.read("../secret")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsInvalidLargeAndDimensionsWithoutWriting() throws Exception {
        var storage = new FilesystemPhotoStorage(dir.toString(),dir.resolveSibling("public").toString(),2000,10);
        assertThatThrownBy(() -> storage.write(new MockMultipartFile("file",new byte[]{1,2,3}))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.write(new MockMultipartFile("file",new byte[2001]))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.write(photo(11,10))).isInstanceOf(IllegalArgumentException.class);
        try (var files = Files.list(dir)) { assertThat(files.count()).isZero(); }
        assertThatThrownBy(() -> new FilesystemPhotoStorage(dir.resolve("uploads/private").toString(),dir.resolve("uploads").toString(),2000,10)).isInstanceOf(IllegalArgumentException.class);
    }
}
