package com.binhlaig.pos.factory.receiving;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import java.time.LocalDate;
import java.util.*;
import static com.binhlaig.pos.factory.receiving.ReceivingDtos.*;
@RestController @RequestMapping("/api/factory/receivings") @RequiredArgsConstructor
public class ReceivingController {
 private final ReceivingService service;
 @PostMapping public ResponseEntity<JsonNode> create(Authentication a,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Save r) {
  var result=service.create(a,key,r);return ResponseEntity.created(java.net.URI.create("/api/factory/receivings/"+result.path("id").asLong())).body(result);
 }
 @GetMapping public Page<JsonNode> history(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
                                           @RequestParam(required=false) Status status,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
                                           @RequestParam(required=false) String receivingNumber,@RequestParam(required=false) String barcode,@RequestParam(required=false) String batch) {return service.history(a,page,size,status,from,to,receivingNumber,barcode,batch);}
 @GetMapping("/sources") public JsonNode source(Authentication a,@RequestParam String barcode) {return service.lookup(a,barcode);}
 @GetMapping("/stock-balances") public List<Map<String,Object>> balances(Authentication a) {return service.balances(a);}
 @GetMapping("/bulk-stock-balances") public List<Map<String,Object>> bulkBalances(Authentication a) {return service.bulkBalances(a);}
 @GetMapping("/bulk-stock-movements") public Page<Map<String,Object>> bulkMovements(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {return service.bulkMovements(a,page,size);}
 @GetMapping("/{id}/movements") public List<Map<String,Object>> movements(Authentication a,@PathVariable long id) {return service.movements(a,id);}
 @GetMapping("/{id}") public JsonNode get(Authentication a,@PathVariable long id) {return service.get(a,id);}
 @PutMapping("/{id}") public JsonNode update(Authentication a,@PathVariable long id,@Valid @RequestBody Save r) {return service.update(a,id,r);}
 @PostMapping("/{id}/confirm") public JsonNode confirm(Authentication a,@PathVariable long id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Version r) {return service.confirm(a,id,key,r);}
 @PostMapping("/{id}/cancel") public JsonNode cancel(Authentication a,@PathVariable long id,@Valid @RequestBody Version r) {return service.cancel(a,id,r);}
 @GetMapping("/warehouses") public List<Map<String,Object>> warehouses(Authentication a) {return service.warehouses(a);}
 @PostMapping("/warehouses") public Map<String,Object> warehouse(Authentication a,@Valid @RequestBody Place r) {return service.warehouse(a,null,r);}
 @PutMapping("/warehouses/{warehouse}") public Map<String,Object> warehouse(Authentication a,@PathVariable long warehouse,@Valid @RequestBody Place r) {return service.warehouse(a,warehouse,r);}
 @GetMapping("/warehouses/{warehouse}/locations") public List<Map<String,Object>> locations(Authentication a,@PathVariable long warehouse) {return service.locations(a,warehouse);}
 @PostMapping("/warehouses/{warehouse}/locations") public Map<String,Object> location(Authentication a,@PathVariable long warehouse,@Valid @RequestBody Place r) {return service.location(a,warehouse,null,r);}
 @PutMapping("/warehouses/{warehouse}/locations/{location}") public Map<String,Object> location(Authentication a,@PathVariable long warehouse,@PathVariable long location,@Valid @RequestBody Place r) {return service.location(a,warehouse,location,r);}
}
