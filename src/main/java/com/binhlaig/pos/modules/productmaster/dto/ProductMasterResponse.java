package com.binhlaig.pos.modules.productmaster.dto;
import com.binhlaig.pos.modules.product.ProductType;
import com.binhlaig.pos.modules.productmaster.ProductMaster;
import com.binhlaig.pos.modules.productcategory.ProductCategory;
import java.time.Instant;
public record ProductMasterResponse(Long id,Long shopId,String productName,String unit,Long categoryId,String categoryCode,
        String categoryName,ProductType productType,String imagePath,String note,boolean active,Long version,Instant createdAt,Instant updatedAt) {
    public static ProductMasterResponse from(ProductMaster m,ProductCategory c) {
        return new ProductMasterResponse(m.getId(),m.getShopId(),m.getProductName(),m.getUnit(),m.getCategoryId(),c.getCode(),c.getName(),m.getProductType(),m.getImagePath(),m.getNote(),m.isActive(),m.getVersion(),m.getCreatedAt(),m.getUpdatedAt());
    }
}
