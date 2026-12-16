package com.binhlaig.pos.notes.dto;

import java.util.UUID;

public record NoteImageResponse(UUID id, UUID noteId, String originalFilename, String contentType,
        long fileSize, Integer width, Integer height, String url, long createdAt) {}
