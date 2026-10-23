package com.binhlaig.pos.factory.production;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;

public final class ProductionDtos {
 private ProductionDtos() {}
 public enum Status { DRAFT, CONFIRMED, CANCELLED }
 public record Save(@NotNull @Positive Long costingSheetId,@NotNull @Positive Long costingItemId,
  @NotNull @PositiveOrZero Long sourceVersion,@NotNull @Positive Long warehouseId,@NotNull @Positive Long locationId,
  @NotBlank @Size(max=100) String sourceBatch,@NotNull @DecimalMin("1") @Digits(integer=12,fraction=0) BigDecimal bulkPackageCount,
  @DecimalMin("1") @Digits(integer=24,fraction=0) BigDecimal actualOutputQuantity,
  @DecimalMin("0") @Digits(integer=30,fraction=6) BigDecimal actualWasteQuantity,
  @Size(max=500) String varianceReason,@NotBlank @Size(max=100) String outputBatch,@NotNull LocalDate productionDate,
  @Size(max=200) String responsibleName,@Size(max=2000) String note,@PositiveOrZero Long version) {}
 public record Version(@NotNull @PositiveOrZero Long version) {}
}
