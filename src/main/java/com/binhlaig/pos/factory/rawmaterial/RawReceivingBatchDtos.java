package com.binhlaig.pos.factory.rawmaterial;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class RawReceivingBatchDtos {
 private RawReceivingBatchDtos() {}
 public record Mapping(@NotNull @Positive Long sheetId,@NotNull @Positive Long itemId,
                       @NotNull @Positive Long materialId,@NotNull @PositiveOrZero Long sourceVersion) {}
 public record Line(@NotNull @Positive Long mappingId,
   @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=21,fraction=3) BigDecimal expectedQuantity,
   @DecimalMin(value="0",inclusive=false) @Digits(integer=21,fraction=0) BigDecimal actualPackageCount,
   @DecimalMin(value="0",inclusive=false) @Digits(integer=21,fraction=3) BigDecimal actualQuantity,
   @DecimalMin("0") @Digits(integer=21,fraction=6) BigDecimal actualPurchaseCost,
   @NotBlank @Size(max=200) String supplier,@NotBlank @Size(max=100) String batch,
   @NotNull @Positive Long warehouseId,@NotNull @Positive Long locationId,
   @NotNull LocalDate receivedDate,LocalDate expiryDate,@Size(max=500) String varianceReason,@Size(max=2000) String note) {}
 public record Create(@NotNull @Positive Long sheetId,@NotNull @PositiveOrZero Long sourceVersion,
   @NotBlank @Size(max=100) String tripReference,
   @NotNull @DecimalMin("0") @Digits(integer=21,fraction=6) BigDecimal sharedTripExpense,
   @Size(max=2000) String note,@NotEmpty @Size(max=100) List<@NotNull @Valid Line> items) {}
 public record Update(@NotNull @PositiveOrZero Long batchVersion,@NotNull @PositiveOrZero Long version,
   @NotNull @PositiveOrZero Long sourceVersion,@NotNull @Valid Line item) {}
 public record ItemVersion(@NotNull @Positive Long receivingId,@NotNull @PositiveOrZero Long version) {}
 public record Selection(@NotNull @PositiveOrZero Long batchVersion,
                         @NotEmpty @Size(max=100) List<@NotNull @Valid ItemVersion> items) {}
}
