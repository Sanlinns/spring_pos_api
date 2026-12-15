package com.binhlaig.pos.modules.product;
import com.binhlaig.pos.modules.productcategory.CatalogAccess;
import com.binhlaig.pos.modules.product.dto.ProductResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static com.binhlaig.pos.modules.productcategory.CatalogException.*;

@RestController @RequiredArgsConstructor
@RequestMapping("/api/products")
public class PyiConversionController {
 private final CatalogAccess access;
 private final ProductRepository products;
 public record Configuration(@NotNull Boolean enabled, @NotNull BigDecimal unitsPerBase) {}
 @PutMapping("/{id}/sale-conversion") @Transactional
 public ProductResponse configure(Authentication auth, @PathVariable Long id, @Valid @RequestBody Configuration request) {
  long shop=access.owner(auth,true).getShopId();
  Product p=products.findByIdAndShopIdForUpdate(id,shop).filter(x->x.getDeletedAt()==null)
   .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Product not found"));
  if(!QuantityPolicy.isPyi(p.getUnit()) || request.unitsPerBase().compareTo(PyiSaleConversion.UNITS_PER_BASE)!=0)
   throw invalid("INVALID_SALE_CONVERSION","Only the explicit eight-can pyi convention is supported");
  p.setPyiCupEnabled(request.enabled());
  return ProductResponse.from(products.save(p));
 }
}
