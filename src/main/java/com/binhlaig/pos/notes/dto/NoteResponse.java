package com.binhlaig.pos.notes.dto;
import java.util.UUID;
public record NoteResponse(UUID id,String title,String content,long createdAt,long updatedAt,long revision,
        String source,String submittedBy,Long submittedAt,UUID shareLinkId) {}
