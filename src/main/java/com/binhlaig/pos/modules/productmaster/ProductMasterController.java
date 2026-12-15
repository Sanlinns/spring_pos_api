package com.binhlaig.pos.modules.productmaster;
import com.binhlaig.pos.modules.productmaster.dto.*;
import com.binhlaig.pos.modules.productcategory.dto.CatalogAvailabilityRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/product-masters") @RequiredArgsConstructor @PreAuthorize("hasRole('ADMIN')")
public class ProductMasterController {
    private final ProductMasterService service;
    @GetMapping public Page<ProductMasterResponse> list(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="") String search,@RequestParam(required=false) Long categoryId,@RequestParam(defaultValue="true") Boolean active) { return service.list(a,page,size,search,categoryId,active); }
    @GetMapping("/{id}") public ProductMasterResponse get(Authentication a,@PathVariable long id) { return service.get(a,id); }
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    public ProductMasterResponse create(Authentication a,@Valid @ModelAttribute ProductMasterCreateRequest r) { return service.create(a,r); }
    @PutMapping(value="/{id}",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProductMasterResponse update(Authentication a,@PathVariable long id,@Valid @ModelAttribute ProductMasterUpdateRequest r) { return service.update(a,id,r); }
    @DeleteMapping("/{id}") public ProductMasterResponse delete(Authentication a,@PathVariable long id) { return service.availability(a,id,false); }
    @PatchMapping("/{id}/availability") public ProductMasterResponse availability(Authentication a,@PathVariable long id,@Valid @RequestBody CatalogAvailabilityRequest r) { return service.availability(a,id,r.active()); }
}
