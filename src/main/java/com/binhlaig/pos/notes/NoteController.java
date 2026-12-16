package com.binhlaig.pos.notes;
import com.binhlaig.pos.notes.dto.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController @RequestMapping("/api/notes")
public class NoteController {
 // Reserve literal subresources even when their controller is absent from the context.
 // Other malformed IDs still reach explicit UUID validation and retain the existing 400 contract.
 static final String NOTE_ID_SEGMENT_REGEX = "(?!shares$).+";
 static final String NOTE_ID_PATH = "/{id:" + NOTE_ID_SEGMENT_REGEX + "}";
 private final NoteService notes;
 public NoteController(NoteService notes) { this.notes=notes; }
 @GetMapping public List<NoteResponse> list(Authentication auth) { return notes.list(auth); }
 @GetMapping(NOTE_ID_PATH) public NoteResponse get(Authentication auth,@PathVariable String id) { return notes.get(auth,id(id)); }
 @PostMapping public ResponseEntity<NoteResponse> create(Authentication auth,@RequestBody CreateNoteRequest body) {
  var n=notes.create(auth,body);return ResponseEntity.created(java.net.URI.create("/api/notes/"+n.id())).body(n);
 }
 @PatchMapping(NOTE_ID_PATH) public NoteResponse update(Authentication auth,@PathVariable String id,@RequestBody UpdateNoteRequest body) { return notes.update(auth,id(id),body); }
 @DeleteMapping(NOTE_ID_PATH) public Map<String,Object> delete(Authentication auth,@PathVariable String id,@RequestParam(required=false) String revision) {
  UUID uuid=id(id);long version;
  try { if(revision==null||!revision.matches("[0-9]+")) throw new NumberFormatException();version=Long.parseLong(revision); }
  catch(NumberFormatException ex) { throw NoteException.invalid("NOTE_INVALID_REVISION","Revision must be a non-negative integer."); }
  notes.delete(auth,uuid,version);return Map.of("ok",true,"id",uuid);
 }
 private UUID id(String s) {
  try { UUID id=UUID.fromString(s);if(!id.toString().equalsIgnoreCase(s)) throw new IllegalArgumentException();return id; }
  catch(IllegalArgumentException ex) { throw NoteException.invalid("NOTE_INVALID_ID","A valid UUID is required."); }
 }
}
