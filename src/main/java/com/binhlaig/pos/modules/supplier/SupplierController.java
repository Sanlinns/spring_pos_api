package com.binhlaig.pos.modules.supplier;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/suppliers") @RequiredArgsConstructor
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class SupplierController {
    private final SupplierService service;
    @GetMapping public Page<JsonNode> list(Authentication a,@RequestParam(defaultValue="") String search,
            @RequestParam(required=false) SupplierService.Status status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.list(a,search,status,page,size);
    }
    @GetMapping("/{id}") public JsonNode get(Authentication a,@PathVariable long id) { return service.get(a,id); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public JsonNode create(Authentication a,@Valid @RequestBody SupplierService.Save r) { return service.save(a,null,r); }
    @PutMapping("/{id}") public JsonNode update(Authentication a,@PathVariable long id,@Valid @RequestBody SupplierService.Save r) { return service.save(a,id,r); }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(Authentication a,@PathVariable long id) { service.deactivate(a,id); }
}
