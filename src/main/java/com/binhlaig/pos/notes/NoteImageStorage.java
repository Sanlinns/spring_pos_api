package com.binhlaig.pos.notes;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.FileImageInputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

@Component
public class NoteImageStorage {
    private static final String UUID_PART = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String KEY = "[0-9]+/(USER|STAFF)/[0-9]+/" + UUID_PART + "/" + UUID_PART + "\\.(jpg|png|webp)";
    private final Path root;
    private final long maxBytes;
    private final int maxDimension;
    private final long maxPixels;
    public record Stored(String key, String contentType, long size, int width, int height) {}

    public NoteImageStorage(@Value("${app.notes.storage-path:./private-note-images}") String directory,
            @Value("${app.upload.dir:./uploads}") String publicDirectory,
            @Value("${app.notes.max-image-size:10485760}") long maxBytes,
            @Value("${app.notes.max-image-dimension:8192}") int maxDimension,
            @Value("${app.notes.max-decoded-pixels:20000000}") long maxPixels) {
        if (maxBytes < 1 || maxBytes > 10485760 || maxDimension < 1 || maxDimension > 8192
                || maxPixels < 1 || maxPixels > 20000000) throw new IllegalArgumentException("Invalid notes image limits");
        this.maxBytes = maxBytes; this.maxDimension = maxDimension; this.maxPixels = maxPixels;
        try {
            Path configured = Path.of(directory).toAbsolutePath().normalize();
            Path publicRoot = Path.of(publicDirectory).toAbsolutePath().normalize();
            if (overlaps(configured, publicRoot)) throw new IllegalArgumentException("Notes storage must be outside public uploads");
            Files.createDirectories(configured);
            root = configured.toRealPath();
            if (Files.exists(publicRoot)) publicRoot = publicRoot.toRealPath();
            if (overlaps(root, publicRoot)) throw new IllegalArgumentException("Notes storage must be outside public uploads");
            safeDirectory(root.resolve(".staging"));
        } catch (IOException ex) { throw new IllegalStateException("Private notes storage is unavailable"); }
    }

    private boolean overlaps(Path first, Path second) { return first.startsWith(second) || second.startsWith(first); }

    String filename(MultipartFile file) {
        if (file == null) return null;
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) return null;
        if (name.codePointCount(0, name.length()) > 255 || name.equals(".") || name.equals("..")
                || name.chars().anyMatch(c -> Character.isISOControl(c) || c == '/' || c == '\\' || c == ':' || c == '<' || c == '>' || c == '"' || c == '|' || c == '?' || c == '*')) {
            throw NoteImageException.invalid("INVALID_IMAGE", "Unsafe original filename.");
        }
        return name;
    }

    public Stored write(Note note, UUID imageId, MultipartFile file) {
        if (file == null || file.isEmpty()) throw NoteImageException.invalid("INVALID_IMAGE", "An image file is required.");
        if (file.getSize() > maxBytes) throw NoteImageException.tooLarge();
        filename(file);
        Path staged = null;
        try {
            Path staging = root.resolve(".staging");
            safeDirectory(staging);
            staged = Files.createTempFile(staging, "upload-", ".tmp");
            long size = 0;
            try (InputStream input = file.getInputStream(); OutputStream output = Files.newOutputStream(staged)) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) {
                    size += count;
                    if (size > maxBytes) throw NoteImageException.tooLarge();
                    output.write(buffer, 0, count);
                }
            }
            if (size == 0) throw NoteImageException.invalid("INVALID_IMAGE", "An image file is required.");
            String mime = signature(staged);
            String declared = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
            if (!mime.equals(declared)) throw NoteImageException.invalid("INVALID_IMAGE", "Image content does not match its MIME type.");
            int[] dimensions = decode(staged, mime);
            String extension = switch (mime) { case "image/jpeg" -> "jpg"; case "image/png" -> "png"; default -> "webp"; };
            String key = note.shopId + "/" + note.accountType + "/" + note.accountId + "/" + note.id + "/" + imageId + "." + extension;
            Path target = path(key);
            safeDirectory(target.getParent());
            Files.move(staged, target); // Same private filesystem; never replaces an existing UUID.
            return new Stored(key, mime, size, dimensions[0], dimensions[1]);
        } catch (IOException ex) { throw NoteImageException.storage(); }
        finally { if (staged != null) try { Files.deleteIfExists(staged); } catch (IOException ignored) { /* Aged staging cleanup retries. */ } }
    }

    private String signature(Path file) throws IOException {
        byte[] header;
        try (InputStream input = Files.newInputStream(file)) { header = input.readNBytes(12); }
        if (header.length >= 3 && (header[0] & 255) == 255 && (header[1] & 255) == 216 && (header[2] & 255) == 255) return "image/jpeg";
        if (header.length >= 8 && Arrays.equals(Arrays.copyOf(header, 8), new byte[]{(byte)137,80,78,71,13,10,26,10})) return "image/png";
        if (header.length == 12 && header[0]=='R' && header[1]=='I' && header[2]=='F' && header[3]=='F'
                && header[8]=='W' && header[9]=='E' && header[10]=='B' && header[11]=='P') return "image/webp";
        throw NoteImageException.invalid("UNSUPPORTED_IMAGE_TYPE", "Only JPEG, PNG and WebP images are supported.");
    }

    private int[] decode(Path file, String mime) {
        try (var input = new FileImageInputStream(file.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw NoteImageException.invalid("INVALID_IMAGE", "Image cannot be decoded.");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (!reader.getFormatName().equalsIgnoreCase(mime.substring(6)))
                    throw NoteImageException.invalid("INVALID_IMAGE", "Image format mismatch.");
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > maxDimension || height > maxDimension || (long) width * height > maxPixels)
                    throw NoteImageException.invalid("IMAGE_DIMENSIONS_EXCEEDED", "Image dimensions exceed the permitted limit.");
                BufferedImage decoded = reader.read(0);
                if (decoded == null) throw NoteImageException.invalid("INVALID_IMAGE", "Image cannot be decoded.");
                decoded.flush();
                return new int[]{width, height};
            } finally { reader.dispose(); }
        } catch (IOException | IllegalArgumentException ex) { throw NoteImageException.invalid("INVALID_IMAGE", "Image cannot be decoded."); }
    }

    private Path path(String key) {
        if (key == null || !key.matches(KEY)) throw NoteImageException.storage();
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) throw NoteImageException.storage();
        assertNoSymlinks(target);
        return target;
    }

    private void assertNoSymlinks(Path target) {
        if (Files.isSymbolicLink(root)) throw NoteImageException.storage();
        Path current = root;
        for (Path part : root.relativize(target)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw NoteImageException.storage();
        }
    }

    private void safeDirectory(Path directory) throws IOException {
        assertNoSymlinks(directory);
        Files.createDirectories(directory);
        assertNoSymlinks(directory);
        if (!directory.toRealPath().startsWith(root)) throw NoteImageException.storage();
    }

    public InputStream open(String key) {
        try { return Files.newInputStream(path(key), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS); }
        catch (NoSuchFileException ex) { throw NoteImageException.missing(); }
        catch (IOException ex) { throw NoteImageException.storage(); }
    }

    public void delete(String key) {
        try { Files.deleteIfExists(path(key)); }
        catch (IOException ex) { throw NoteImageException.storage(); }
    }

    /** No symlinks followed; only generated keys and aged staging files are eligible. */
    void removeUntracked(Instant cutoff, Predicate<String> isTracked) {
        try (Stream<Path> files = Files.walk(root)) {
            var candidates = files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .filter(p -> { try { return Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff); }
                                   catch (IOException ex) { return false; } }).iterator();
            while (candidates.hasNext()) {
                Path candidate = candidates.next();
                String key = root.relativize(candidate).toString().replace('\\', '/');
                if (key.matches(KEY) && !isTracked.test(key)) delete(key);
                else if (key.matches("\\.staging/upload-[a-zA-Z0-9-]+\\.tmp")) {
                    assertNoSymlinks(candidate); Files.deleteIfExists(candidate);
                }
            }
        } catch (IOException ex) { throw NoteImageException.storage(); }
    }
}
