package com.binhlaig.pos.factory.rawmaterial;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import static com.binhlaig.pos.factory.rawmaterial.RawReceivingBatchDtos.*;
import com.binhlaig.pos.factory.rawmaterial.RawReceivingBatchDtos.Mapping;

@RestController @RequestMapping("/api/factory/raw-receiving-batches") @RequiredArgsConstructor
public class RawReceivingBatchController {
 private final RawReceivingBatchService service;
 @GetMapping("/sources") public Page<JsonNode> sources(Authentication a,@RequestParam long sheetId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.selectable(a,sheetId,page,size);}
 @PostMapping("/mappings") public ResponseEntity<JsonNode> mapping(Authentication a,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Mapping r) {return ResponseEntity.status(201).body(service.map(a,key,r));}
 @GetMapping public Page<JsonNode> history(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.history(a,page,size);}
 @PostMapping public ResponseEntity<JsonNode> create(Authentication a,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Create r) {var result=service.create(a,key,r);return ResponseEntity.created(URI.create("/api/factory/raw-receiving-batches/"+result.path("id").asLong())).body(result);}
 @GetMapping("/{id}") public JsonNode get(Authentication a,@PathVariable long id) {return service.get(a,id);}
 @PutMapping("/{id}/items/{receivingId}") public JsonNode update(Authentication a,@PathVariable long id,@PathVariable long receivingId,@Valid @RequestBody Update r) {return service.update(a,id,receivingId,r);}
 @PostMapping("/{id}/confirm") public JsonNode confirm(Authentication a,@PathVariable long id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Selection r) {return service.transition(a,id,key,r,true);}
 @PostMapping("/{id}/cancel") public JsonNode cancel(Authentication a,@PathVariable long id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Selection r) {return service.transition(a,id,key,r,false);}
}
