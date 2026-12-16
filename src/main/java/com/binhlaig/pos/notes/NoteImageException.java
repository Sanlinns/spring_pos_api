package com.binhlaig.pos.notes;

import org.springframework.http.HttpStatus;

public class NoteImageException extends NoteException {
    public NoteImageException(HttpStatus status, String code, String message) { super(status, code, message); }
    static NoteImageException invalid(String code, String message) {
        return new NoteImageException(HttpStatus.BAD_REQUEST, code, message);
    }
    static NoteImageException storage() {
        return new NoteImageException(HttpStatus.INTERNAL_SERVER_ERROR, "IMAGE_STORAGE_ERROR", "Unable to access private image storage.");
    }
    static NoteImageException missing() {
        return new NoteImageException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "Image not found.");
    }
    static NoteImageException tooLarge() {
        return new NoteImageException(HttpStatus.PAYLOAD_TOO_LARGE, "IMAGE_TOO_LARGE", "Image exceeds the upload size limit.");
    }
}
