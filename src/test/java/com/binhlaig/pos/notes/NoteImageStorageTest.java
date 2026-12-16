package com.binhlaig.pos.notes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.*;

class NoteImageStorageTest {
    @TempDir Path directory;
    static byte[] picture(String format) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), format, output);
        return output.toByteArray();
    }
    static byte[] webp() { return Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAfQ//73v/+BiOh/AAA="); }
    NoteImageStorage storage() { return new NoteImageStorage(directory.resolve("private").toString(), directory.resolve("public").toString(), 10485760, 8192, 20000000); }
    Note note() { return new Note((com.binhlaig.pos.auth.AccountPrincipal)NoteApiTest.OWNER.getPrincipal(), "Title", ""); }
    long storedFiles() throws Exception {
        try (var files = Files.walk(directory)) { return files.filter(Files::isRegularFile).count(); }
    }
    @Test void jpegPngWebpRoundTripAndSafeGeneratedPaths() throws Exception {
        var storage = storage(); var note = note();
        for (String type : List.of("jpeg", "png", "webp")) {
            byte[] bytes = type.equals("webp") ? webp() : picture(type);
            var id = UUID.randomUUID();
            var stored = storage.write(note, id, new MockMultipartFile("file", "image."+type, "image/"+type, bytes));
            assertThat(stored.key()).startsWith("1/USER/1/"+note.id+"/").contains(id.toString());
            assertThat(stored.size()).isEqualTo(bytes.length);
            try (var input = storage.open(stored.key())) { assertThat(input.readAllBytes()).isEqualTo(bytes); }
            storage.delete(stored.key());
        }
        assertThat(storedFiles()).isZero();
    }
    @Test void rejectsUnsafeFilenamesUnsupportedDataFakeMimeAndInvalidDecoding() throws Exception {
        var storage = storage(); var note = note();
        for (String name : List.of("../photo.png", "C:\\photo.png", "bad\nname.png", "..", "bad:name.png"))
            assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), new MockMultipartFile("file", name, "image/png", picture("png"))))
                    .isInstanceOf(NoteImageException.class).isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "INVALID_IMAGE");
        for (byte[] bytes : List.of("<svg/>".getBytes(), "<html>hello</html>".getBytes(), "MZexecutable".getBytes()))
            assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), new MockMultipartFile("file", "photo.png", "image/png", bytes)))
                    .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "UNSUPPORTED_IMAGE_TYPE");
        assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), new MockMultipartFile("file", "photo.jpg", "image/jpeg", picture("png"))))
                .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "INVALID_IMAGE");
        assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), new MockMultipartFile("file", "fake.webp", "image/webp", "RIFFxxxxWEBP".getBytes())))
                .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "INVALID_IMAGE");
        assertThat(storedFiles()).isZero();
    }
    @Test void rejectsEmptyOversizedAndMisreportedSizeStreamsWithoutLeavingFiles() throws Exception {
        var storage = storage(); var note = note();
        assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), new MockMultipartFile("file", "empty.png", "image/png", new byte[0])))
                .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "INVALID_IMAGE");
        var tooBig = new MockMultipartFile("file", "large.png", "image/png", new byte[10485761]);
        assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), tooBig)).isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_TOO_LARGE");
        var lying = new MockMultipartFile("file", "large.png", "image/png", new byte[10485761]) { @Override public long getSize() { return 1; } };
        assertThatThrownBy(() -> storage.write(note, UUID.randomUUID(), lying)).isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_TOO_LARGE");
        assertThat(storedFiles()).isZero();
    }
    @Test void rejectsExcessiveDimensionsBeforeAllocatingDecodedPixels() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8193, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        assertThatThrownBy(() -> storage().write(note(), UUID.randomUUID(), new MockMultipartFile("file", "wide.png", "image/png", output.toByteArray())))
                .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_DIMENSIONS_EXCEEDED");
        byte[] oversizedPixels = picture("png");
        java.nio.ByteBuffer.wrap(oversizedPixels, 16, 8).putInt(5000).putInt(5000);
        assertThatThrownBy(() -> storage().write(note(), UUID.randomUUID(), new MockMultipartFile("file", "pixels.png", "image/png", oversizedPixels)))
                .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_DIMENSIONS_EXCEEDED");
        assertThat(storedFiles()).isZero();
    }
    @Test void privateRootCannotOverlapPublicFilesAndKeysCannotTraverseDirectories() throws Exception {
        assertThatThrownBy(() -> new NoteImageStorage(directory.resolve("public/private").toString(), directory.resolve("public").toString(), 10485760, 8192, 20000000))
                .isInstanceOf(IllegalArgumentException.class);
        var storage = storage();
        assertThatThrownBy(() -> storage.open("../outside.jpg")).isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_STORAGE_ERROR");
        assertThatThrownBy(() -> storage.delete("C:/outside.jpg")).isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_STORAGE_ERROR");
    }
    @Test void encodedAndMixedCaseMarkdownReferencesCannotBypassDeletionCheck() {
        var id = UUID.randomUUID();
        assertThat(NoteImageReferences.contains("![photo](/api/notes/n/images/"+id.toString().toUpperCase(Locale.ROOT)+")", id)).isTrue();
        String encoded = id.toString().chars().mapToObj(c -> "%"+Integer.toHexString(c)).collect(java.util.stream.Collectors.joining());
        assertThat(NoteImageReferences.contains("20% done ![photo]("+encoded+")", id)).isTrue();
        assertThat(NoteImageReferences.contains("![photo]("+id.toString().replace("-", "&#45;")+")", id)).isTrue();
    }
}
