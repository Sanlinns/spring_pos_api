package com.binhlaig.pos.notes;

import com.binhlaig.pos.notes.dto.NoteImageResponse;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.*;
import java.net.URI;
import java.util.*;

@RestController
@RequestMapping("/api/notes/{noteId:" + NoteController.NOTE_ID_SEGMENT_REGEX + "}/images")
public class NoteImageController {
    private final NoteImageService images;
    public NoteImageController(NoteImageService images) { this.images = images; }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<NoteImageResponse> upload(Authentication auth, @PathVariable String noteId,
            @RequestPart("file") MultipartFile file, MultipartHttpServletRequest request) {
        if (request.getMultiFileMap().size() != 1 || request.getFiles("file").size() != 1)
            throw NoteImageException.invalid("INVALID_IMAGE", "Upload exactly one file per request.");
        NoteImageResponse image = images.upload(auth, uuid(noteId), file);
        return ResponseEntity.created(URI.create(image.url())).body(image);
    }

    @GetMapping
    public List<NoteImageResponse> list(Authentication auth, @PathVariable String noteId) {
        return images.list(auth, uuid(noteId));
    }

    @GetMapping("/{imageId}")
    public ResponseEntity<InputStreamResource> download(Authentication auth, @PathVariable String noteId, @PathVariable String imageId) {
        var download = images.download(auth, uuid(noteId), uuid(imageId));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(download.metadata().contentType()))
                .contentLength(download.metadata().fileSize())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff").body(download.resource());
    }

    @DeleteMapping("/{imageId}")
    public Map<String, Object> delete(Authentication auth, @PathVariable String noteId, @PathVariable String imageId) {
        UUID id = uuid(imageId);
        images.delete(auth, uuid(noteId), id);
        return Map.of("ok", true, "id", id);
    }

    private UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException ex) { throw NoteException.invalid("NOTE_INVALID_ID", "A valid UUID is required."); }
    }
}
