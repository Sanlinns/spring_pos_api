package com.binhlaig.pos.modules.productcategory;
import com.binhlaig.pos.modules.productcategory.dto.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/product-categories") @RequiredArgsConstructor @PreAuthorize("hasRole('ADMIN')")
public class ProductCategoryController {
    private final ProductCategoryService service;
    @GetMapping public Page<ProductCategoryResponse> list(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="true") Boolean active) { return service.list(a,page,size,search,active); }
    @GetMapping("/{id}") public ProductCategoryResponse get(Authentication a,@PathVariable long id) { return service.get(a,id); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public ProductCategoryResponse create(Authentication a,@Valid @RequestBody ProductCategoryCreateRequest r) { return service.create(a,r); }
    @PutMapping("/{id}") public ProductCategoryResponse update(Authentication a,@PathVariable long id,@Valid @RequestBody ProductCategoryUpdateRequest r) { return service.update(a,id,r); }
    @DeleteMapping("/{id}") public ProductCategoryResponse delete(Authentication a,@PathVariable long id) { return service.availability(a,id,false); }
    @PatchMapping("/{id}/availability") public ProductCategoryResponse availability(Authentication a,@PathVariable long id,@Valid @RequestBody CatalogAvailabilityRequest r) { return service.availability(a,id,r.active()); }
}
