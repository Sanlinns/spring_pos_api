package com.binhlaig.pos.factory.rawmaterial;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.time.LocalDate;
import java.util.Map;
import static com.binhlaig.pos.factory.rawmaterial.RawMaterialDtos.*;

@RestController @RequestMapping("/api/factory") @RequiredArgsConstructor
public class RawMaterialController {
 private final RawMaterialService service;
 @GetMapping("/raw-materials") public Page<Map<String,Object>> materials(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.list(a,"materials",page,size,null,null,null,null,null,null,null);}
 @GetMapping("/raw-materials/{id}") public Map<String,Object> material(Authentication a,@PathVariable long id) {return service.material(a,id);}
 @PostMapping("/raw-materials") public ResponseEntity<Map<String,Object>> createMaterial(Authentication a,@Valid @RequestBody Material r) {var result=service.saveMaterial(a,null,r);return ResponseEntity.created(URI.create("/api/factory/raw-materials/"+result.get("id"))).body(result);}
 @PutMapping("/raw-materials/{id}") public Map<String,Object> updateMaterial(Authentication a,@PathVariable long id,@Valid @RequestBody Material r) {return service.saveMaterial(a,id,r);}
 @PostMapping("/raw-receivings") public ResponseEntity<JsonNode> create(Authentication a,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Save r) {var result=service.create(a,key,r);return ResponseEntity.created(URI.create("/api/factory/raw-receivings/"+result.path("id").asLong())).body(result);}
 @GetMapping("/raw-receivings/{id}") public JsonNode get(Authentication a,@PathVariable long id) {return service.get(a,id);}
 @PutMapping("/raw-receivings/{id}") public JsonNode update(Authentication a,@PathVariable long id,@Valid @RequestBody Save r) {return service.update(a,id,r);}
 @PostMapping("/raw-receivings/{id}/confirm") public JsonNode confirm(Authentication a,@PathVariable long id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Version r) {return service.confirm(a,id,key,r);}
 @PostMapping("/raw-receivings/{id}/cancel") public JsonNode cancel(Authentication a,@PathVariable long id,@Valid @RequestBody Version r) {return service.cancel(a,id,r);}
 @GetMapping({"/raw-receivings","/raw-stock","/raw-stock/movements"})
 public Page<Map<String,Object>> history(Authentication a,jakarta.servlet.http.HttpServletRequest request,
   @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
   @RequestParam(required=false) Long materialId,@RequestParam(required=false) Long warehouseId,@RequestParam(required=false) Long locationId,
   @RequestParam(required=false) Status status,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,@RequestParam(required=false) String batch) {
  String path=request.getRequestURI();String kind=path.endsWith("/movements")?"movements":path.endsWith("/raw-stock")?"stock":"receivings";
  return service.list(a,kind,page,size,materialId,warehouseId,locationId,status,from,to,batch);
 }
}
