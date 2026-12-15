package com.binhlaig.pos.modules.productcategory.dto;
import com.binhlaig.pos.modules.productcategory.ProductCategory;
import java.time.Instant;
public record ProductCategoryResponse(Long id,Long shopId,String code,String name,String description,boolean active,
                                      Instant createdAt,Instant updatedAt,Long createdByUserId) {
    public static ProductCategoryResponse from(ProductCategory c) {
        return new ProductCategoryResponse(c.getId(),c.getShopId(),c.getCode(),c.getName(),c.getDescription(),c.isActive(),c.getCreatedAt(),c.getUpdatedAt(),c.getCreatedByUserId());
    }
}
