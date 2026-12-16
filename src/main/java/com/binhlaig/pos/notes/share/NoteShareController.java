package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.notes.share.dto.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/api/notes/shares")
public class NoteShareController {
    private final NoteShareService shares;
    public NoteShareController(NoteShareService shares) {this.shares=shares;}
    @PostMapping public ResponseEntity<NoteShareResponse> create(Authentication auth,@RequestBody CreateNoteShareRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(shares.create(auth,body));
    }
    @GetMapping public List<NoteShareResponse> list(Authentication auth) {return shares.list(auth);}
    @PatchMapping("/{id}/revoke") public Map<String,Object> revoke(Authentication auth,@PathVariable String id) {
        UUID uuid=id(id);shares.revoke(auth,uuid);return Map.of("ok",true,"id",uuid,"active",false);
    }
    @PostMapping("/{id}/rotate") public NoteShareResponse rotate(Authentication auth,@PathVariable String id) {return shares.rotate(auth,id(id));}
    private UUID id(String value) {
        try {UUID id=UUID.fromString(value);if(!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();return id;}
        catch(IllegalArgumentException ex) {throw NoteShareException.bad("NOTE_INVALID_ID","A valid UUID is required.");}
    }
}
