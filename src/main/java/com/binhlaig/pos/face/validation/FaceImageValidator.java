package com.binhlaig.pos.face.validation;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.Semaphore;

import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** No disk caching, MIME trust, logging or retention. Caller owns and must flush decoded images. */
public class FaceImageValidator {
    private final FaceProperties properties;
    private final Semaphore slots;

    public FaceImageValidator(FaceProperties properties) {
        this.properties = properties;
        slots = new Semaphore(properties.validLimits() ? properties.getMaxConcurrentRequests() : 1);
    }

    public BufferedImage validate(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw new FaceException(FACE_IMAGE_EMPTY);
        requireLimits();
        if (upload.getSize() > maxBytes()) throw new FaceException(FACE_IMAGE_TOO_LARGE);
        try (InputStream stream = upload.getInputStream()) {
            byte[] bytes = stream.readNBytes((int) maxBytes() + 1);
            try { return validate(bytes); }
            finally { Arrays.fill(bytes, (byte) 0); }
        } catch (IOException ex) {
            throw new FaceException(FACE_IMAGE_INVALID);
        }
    }

    public BufferedImage validate(byte[] bytes) {
        if (bytes == null || bytes.length == 0) throw new FaceException(FACE_IMAGE_EMPTY);
        requireLimits();
        if (bytes.length > maxBytes()) throw new FaceException(FACE_IMAGE_TOO_LARGE);
        if (!slots.tryAcquire()) throw new FaceException(FACE_SERVICE_BUSY);
        try {
            boolean png = bytes.length >= 8 && bytes[0] == (byte) 137 && bytes[1] == 80 && bytes[2] == 78
                    && bytes[3] == 71 && bytes[4] == 13 && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10;
            boolean jpeg = bytes.length >= 3 && bytes[0] == (byte) 255 && bytes[1] == (byte) 216 && bytes[2] == (byte) 255;
            if (!png && !jpeg) {
                if (knownUnsupported(bytes)) throw new FaceException(FACE_IMAGE_UNSUPPORTED);
                throw new FaceException(FACE_IMAGE_INVALID);
            }
            if (jpeg && (bytes.length < 4 || bytes[bytes.length - 2] != (byte) 255
                    || bytes[bytes.length - 1] != (byte) 217)) throw new FaceException(FACE_IMAGE_INVALID);
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new FaceException(FACE_IMAGE_INVALID);
                ImageReader reader = readers.next();
                BufferedImage decoded = null;
                try {
                    reader.setInput(input, true, true);
                    reader.addIIOReadWarningListener((source, warning) -> { throw new FaceException(FACE_IMAGE_INVALID); });
                    String format = reader.getFormatName();
                    if (!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG"))
                        throw new FaceException(FACE_IMAGE_UNSUPPORTED);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    dimensions(width, height);
                    if (png) validatePngChunks(bytes);
                    // Header limits are checked before allocating the raster.
                    decoded = reader.read(0);
                    if (decoded == null) throw new FaceException(FACE_IMAGE_INVALID);
                    dimensions(decoded.getWidth(), decoded.getHeight());
                    BufferedImage result = decoded;
                    decoded = null;
                    return result;
                } finally {
                    if (decoded != null) decoded.flush();
                    reader.dispose();
                }
            } catch (FaceException ex) {
                throw ex;
            } catch (IOException | RuntimeException ex) {
                throw new FaceException(FACE_IMAGE_INVALID);
            }
        } finally {
            slots.release();
        }
    }

    private boolean knownUnsupported(byte[] bytes) {
        return bytes.length >= 3 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'
                || bytes.length >= 2 && bytes[0] == 'B' && bytes[1] == 'M'
                || bytes.length >= 4 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                || bytes.length >= 4 && (bytes[0] == 'I' && bytes[1] == 'I' || bytes[0] == 'M' && bytes[1] == 'M');
    }

    private void validatePngChunks(byte[] bytes) {
        int offset = 8;
        boolean first = true;
        while (offset <= bytes.length - 12) {
            int length = java.nio.ByteBuffer.wrap(bytes, offset, 4).getInt();
            if (length < 0 || length > bytes.length - offset - 12) throw new FaceException(FACE_IMAGE_INVALID);
            int type = java.nio.ByteBuffer.wrap(bytes, offset + 4, 4).getInt();
            if (first && (type != 0x49484452 || length != 13)) throw new FaceException(FACE_IMAGE_INVALID);
            first = false;
            var crc = new java.util.zip.CRC32();
            crc.update(bytes, offset + 4, length + 4);
            long expected = Integer.toUnsignedLong(java.nio.ByteBuffer.wrap(bytes, offset + 8 + length, 4).getInt());
            if (crc.getValue() != expected) throw new FaceException(FACE_IMAGE_INVALID);
            offset += length + 12;
            if (type == 0x49454e44) {
                if (length != 0 || offset != bytes.length) throw new FaceException(FACE_IMAGE_INVALID);
                return;
            }
        }
        throw new FaceException(FACE_IMAGE_INVALID);
    }

    private void requireLimits() {
        if (!properties.validLimits()) throw new FaceException(FACE_SERVICE_UNAVAILABLE);
    }

    private long maxBytes() { return properties.getMaxImageSizeMb() * 1024L * 1024; }

    private void dimensions(int width, int height) {
        if (width <= 0 || height <= 0) throw new FaceException(FACE_IMAGE_INVALID);
        if (width > properties.getMaxImageWidth() || height > properties.getMaxImageHeight())
            throw new FaceException(FACE_IMAGE_TOO_LARGE);
    }
}
