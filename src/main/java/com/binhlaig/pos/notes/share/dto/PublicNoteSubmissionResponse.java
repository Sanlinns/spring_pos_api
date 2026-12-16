package com.binhlaig.pos.notes.share.dto;
public record PublicNoteSubmissionResponse(boolean ok,String message,long submittedAt) {
    public static PublicNoteSubmissionResponse success(long time) {return new PublicNoteSubmissionResponse(true,"Note submitted successfully",time);}
}
