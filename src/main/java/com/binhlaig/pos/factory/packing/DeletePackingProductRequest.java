package com.binhlaig.pos.factory.packing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record DeletePackingProductRequest(
    @NotNull @Positive Long costingSheetId,
    @NotNull @Positive Long costingItemId,
    @NotNull @PositiveOrZero Long sourceVersion,
    @NotNull @Positive Long warehouseId,
    @NotNull @Positive Long locationId,
    @NotBlank @Size(max=100) String batch,
    @NotEmpty @Size(max=1000) List<@NotNull @Valid ProductionVersion> productions,
    @Size(max=1000) String reason
) {
    public record ProductionVersion(@NotNull @Positive Long id, @NotNull @PositiveOrZero Long version) {}
}
