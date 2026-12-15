package com.binhlaig.pos.modules.productcategory.dto;
import jakarta.validation.constraints.NotNull;
public record CatalogAvailabilityRequest(@NotNull Boolean active) {}
