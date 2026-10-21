package com.binhlaig.pos.factory.receiving;

import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.validation.constraints.*;

public final class ReceivingDtos {
    private ReceivingDtos() {}
    public enum Status { DRAFT, CONFIRMED, CANCELLED }
    public record Save(@NotNull @Positive Long costingSheetId, @NotNull @Positive Long costingItemId,
            @NotNull @PositiveOrZero Long sourceVersion, Long version,
            @NotNull @DecimalMin("1") @Digits(integer=24,fraction=0) BigDecimal actualQuantity,
            @Size(max=500) String varianceReason, @NotBlank @Size(max=100) String batch,
            @NotNull @Positive Long warehouseId, @NotNull @Positive Long locationId,
            @NotNull LocalDate receivedDate, LocalDate expiryDate, @Size(max=2000) String note) {}
    public record Version(@NotNull @PositiveOrZero Long version) {}
    public record Place(@NotBlank @Size(max=200) String name, @NotNull Boolean active) {}
}
