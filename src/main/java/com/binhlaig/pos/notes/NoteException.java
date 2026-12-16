package com.binhlaig.pos.notes;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
public class NoteException extends ResponseStatusException {
 private final String code;
 public NoteException(HttpStatus status,String code,String message) { super(status,message);this.code=code; }
 public String getCode() { return code; }
 static NoteException invalid(String code,String message) { return new NoteException(HttpStatus.BAD_REQUEST,code,message); }
 static NoteException conflict() { return new NoteException(HttpStatus.CONFLICT,"NOTE_VERSION_CONFLICT","This note was updated on another device."); }
}
