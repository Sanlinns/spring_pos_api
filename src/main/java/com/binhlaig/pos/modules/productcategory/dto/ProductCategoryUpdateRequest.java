package com.binhlaig.pos.modules.productcategory.dto;
import jakarta.validation.constraints.*;
public record ProductCategoryUpdateRequest(@Size(max=64) String code,@NotBlank @Size(max=120) String name,
                                           @Size(max=1000) String description,Boolean active) {}
