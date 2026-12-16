package com.binhlaig.pos.notes.share;
import org.springframework.http.HttpStatus;
public class NoteShareException extends RuntimeException {
    final HttpStatus status;
    final String code;
    NoteShareException(HttpStatus status,String code,String message) {super(message);this.status=status;this.code=code;}
    static NoteShareException bad(String code,String message) {return new NoteShareException(HttpStatus.BAD_REQUEST,code,message);}
    static NoteShareException invalid() {return new NoteShareException(HttpStatus.NOT_FOUND,"SHARE_LINK_INVALID","Share link is invalid or unavailable.");}
    static NoteShareException forbidden() {return new NoteShareException(HttpStatus.FORBIDDEN,"FORBIDDEN","This action is not permitted.");}
    static NoteShareException limit() {return new NoteShareException(HttpStatus.CONFLICT,"SUBMISSION_LIMIT_REACHED","This link has reached its submission limit.");}
}
