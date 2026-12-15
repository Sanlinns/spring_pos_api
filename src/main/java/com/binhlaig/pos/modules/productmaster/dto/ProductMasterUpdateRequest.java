package com.binhlaig.pos.modules.productmaster.dto;
import com.binhlaig.pos.modules.product.ProductType;
import jakarta.validation.constraints.*;
import org.springframework.web.multipart.MultipartFile;
public record ProductMasterUpdateRequest(@NotBlank @Size(max=255) String productName,@NotNull @Positive Long categoryId,
        @NotBlank String unit,ProductType productType,@Size(max=2000) String note,MultipartFile image,
        Boolean removeImage,@NotNull @PositiveOrZero Long version) {}
