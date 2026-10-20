package com.binhlaig.pos.factory.costing;

import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;

public interface PhotoStorage {
    record Metadata(String contentType, long size, int width, int height) {}
    record Stored(String key, Metadata metadata) {}
    Stored write(MultipartFile file) throws IOException;
    Stored copy(String key, Metadata metadata) throws IOException;
    byte[] read(String key) throws IOException;
    void delete(String key) throws IOException;
}
