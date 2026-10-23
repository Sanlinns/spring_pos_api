package com.binhlaig.pos.factory.production;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import static com.binhlaig.pos.factory.production.ProductionDtos.*;

@RestController @RequestMapping("/api/factory/productions") @RequiredArgsConstructor
public class ProductionController {
 private final ProductionService service;
 @PostMapping public ResponseEntity<JsonNode> create(Authentication a,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Save r) {
  var result=service.create(a,key,r);return ResponseEntity.created(java.net.URI.create("/api/factory/productions/"+result.path("id").asLong())).body(result);
 }
 @PutMapping("/{id}") public JsonNode update(Authentication a,@PathVariable long id,@Valid @RequestBody Save r){return service.update(a,id,r);}
 @GetMapping("/{id}") public JsonNode get(Authentication a,@PathVariable long id){return service.get(a,id);}
 @GetMapping public Page<JsonNode> history(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
  @RequestParam(required=false) Status status,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
  @RequestParam(required=false) String barcode,@RequestParam(required=false) String outputBatch){return service.history(a,page,size,status,from,to,barcode,outputBatch);}
 @PostMapping("/{id}/confirm") public JsonNode confirm(Authentication a,@PathVariable long id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Version r){return service.confirm(a,id,key,r);}
 @PostMapping("/{id}/cancel") public JsonNode cancel(Authentication a,@PathVariable long id,@Valid @RequestBody Version r){return service.cancel(a,id,r);}
}
