package com.binhlaig.pos.notes.share;
import java.time.Instant;
import java.util.Map;
final class NoteShareErrors {
    private NoteShareErrors() {}
    static Map<String,Object> body(int status,String code,String message) {
        return Map.of("timestamp",Instant.now().toString(),"status",status,"code",code,"error",code,"message",message);
    }
}
