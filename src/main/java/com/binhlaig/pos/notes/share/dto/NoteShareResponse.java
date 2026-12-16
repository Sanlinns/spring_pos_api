package com.binhlaig.pos.notes.share.dto;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
@JsonInclude(JsonInclude.Include.NON_NULL)
public record NoteShareResponse(UUID id,String linkName,String token,boolean active,boolean allowImages,
        int maxImages,int maxSubmissions,int submissionCount,String status,long expiresAt,long createdAt,long updatedAt,Long revokedAt) {
    @Override public String toString() {return "NoteShareResponse[REDACTED]";}
}
