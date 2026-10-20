package com.binhlaig.pos.factory.costing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;
import java.io.*;
import java.nio.file.*;
import java.util.*;

@Service
public class FilesystemPhotoStorage implements PhotoStorage {
    private final Path root;
    private final long maxBytes;
    private final int maxDimension;
    public FilesystemPhotoStorage(@Value("${app.factory.costing.photo-dir:./private-costing-photos}") String dir,
            @Value("${app.upload.dir:./uploads}") String publicDir,
            @Value("${app.factory.costing.max-photo-bytes:5242880}") long maxBytes,
            @Value("${app.factory.costing.max-photo-dimension:6000}") int maxDimension) {
        root = Path.of(dir).toAbsolutePath().normalize();
        if (root.startsWith(Path.of(publicDir).toAbsolutePath().normalize()))
            throw new IllegalArgumentException("Costing photos must be outside public upload directory");
        this.maxBytes = maxBytes; this.maxDimension = maxDimension;
    }
    private Path path(String key) {
        if (key == null || !key.matches("[a-f0-9-]{36}\\.(jpg|png)")) throw new IllegalArgumentException("Invalid storage key");
        return root.resolve(key);
    }
    @Override public Stored write(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() > maxBytes) throw new IllegalArgumentException("Photo empty or exceeds upload limit");
        byte[] bytes;
        try (InputStream input = file.getInputStream()) { bytes = input.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE)); }
        if (bytes.length > maxBytes) throw new IllegalArgumentException("Photo exceeds upload limit");
        String format; int width, height;
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Cannot decode photo; JPEG or PNG required");
            ImageReader reader = readers.next();
            try {
                format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!Set.of("jpeg", "png").contains(format)) throw new IllegalArgumentException("JPEG or PNG required");
                reader.setInput(input); width = reader.getWidth(0); height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > maxDimension || height > maxDimension
                        || (long) width * height > 20000000) throw new IllegalArgumentException("Photo dimensions exceed limit");
                if (reader.read(0) == null) throw new IllegalArgumentException("Cannot decode photo");
            } finally { reader.dispose(); }
        } catch (IOException ex) { throw new IllegalArgumentException("Cannot decode photo; JPEG or PNG required", ex); }
        String key = UUID.randomUUID() + (format.equals("jpeg") ? ".jpg" : ".png");
        Files.createDirectories(root);
        try { Files.write(path(key), bytes, StandardOpenOption.CREATE_NEW); }
        catch (IOException ex) { Files.deleteIfExists(path(key)); throw ex; }
        return new Stored(key, new Metadata(format.equals("jpeg") ? "image/jpeg" : "image/png", bytes.length, width, height));
    }
    @Override public byte[] read(String key) throws IOException { return Files.readAllBytes(path(key)); }
    @Override public Stored copy(String key, Metadata metadata) throws IOException {
        String next = UUID.randomUUID() + (metadata.contentType().equals("image/jpeg") ? ".jpg" : ".png");
        try { Files.copy(path(key), path(next)); }
        catch (IOException ex) { Files.deleteIfExists(path(next)); throw ex; }
        return new Stored(next, metadata);
    }
    @Override public void delete(String key) throws IOException { if (key != null) Files.deleteIfExists(path(key)); }
}
