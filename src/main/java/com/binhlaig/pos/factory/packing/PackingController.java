package com.binhlaig.pos.factory.packing;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController @RequiredArgsConstructor @RequestMapping("/api/factory")
public class PackingController {
 private final PackingService service;
 @DeleteMapping("/packing/products") public Object deletePackingProduct(Authentication authentication,@jakarta.validation.Valid @RequestBody DeletePackingProductRequest request){return service.deletePackingProduct(authentication,request);}
 @GetMapping("/customers") public Object customers(Authentication a,@RequestParam(defaultValue="") String search,@RequestParam(required=false) Boolean active,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size){return service.customers(a,search,active,page,size);}
 @PostMapping("/customers") public Object createCustomer(Authentication a,@RequestBody PackingService.Customer r){return service.saveCustomer(a,null,r);}
 @GetMapping("/customers/{id}") public Object customer(Authentication a,@PathVariable UUID id){return service.getCustomer(a,id);}
 @PutMapping("/customers/{id}") public Object updateCustomer(Authentication a,@PathVariable UUID id,@RequestBody PackingService.Customer r){return service.saveCustomer(a,id,r);}
 @GetMapping("/packing/products") public Object products(Authentication a,@RequestParam(defaultValue="") String search,@RequestParam(required=false) String barcode,@RequestParam(required=false) Long warehouseId,@RequestParam(required=false) Long locationId,@RequestParam(required=false) String batch,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size){return service.products(a,search,barcode,warehouseId,locationId,batch,page,size);}
 @GetMapping("/packing/lookup") public Object lookup(Authentication a,@RequestParam String barcode){return service.lookup(a,barcode);}
 @PostMapping("/orders") public Object create(Authentication a,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode r){return service.create(a,key,r);}
 @GetMapping("/orders") public Object orders(Authentication a,@RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size){return service.orders(a,status,page,size);}
 @GetMapping("/orders/{id}") public Object get(Authentication a,@PathVariable UUID id){return service.getOrder(a,id);}
 @DeleteMapping("/orders/{id}") public Object delete(Authentication a,@PathVariable UUID id,@RequestBody JsonNode r){return service.delete(a,id,r);}
 @PutMapping("/orders/{id}") public Object update(Authentication a,@PathVariable UUID id,@RequestBody JsonNode r){return service.update(a,id,r);}
 @PostMapping("/orders/{id}/confirm") public Object confirm(Authentication a,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode r){return service.transition(a,id,"confirm",key,r);}
 @PostMapping("/orders/{id}/cancel") public Object cancel(Authentication a,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode r){return service.transition(a,id,"cancel",key,r);}
 @PostMapping("/orders/{id}/reprice") public Object reprice(Authentication a,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode r){return service.transition(a,id,"reprice",key,r);}
}
