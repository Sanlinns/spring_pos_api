package com.binhlaig.pos.factory.rawmaterial;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;

public final class RawMaterialDtos {
 private RawMaterialDtos() {}
 public enum Unit { KG, L, PCS }
 public enum Status { DRAFT, CONFIRMED, CANCELLED }
 public record Material(@NotBlank @Size(max=200) String name, @NotNull Unit unit,
                        @NotNull Boolean active, @PositiveOrZero Long version) {}
 public record Save(@NotNull @Positive Long materialId, @NotBlank @Size(max=200) String supplier,
     @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=21,fraction=3) BigDecimal expectedQuantity,
     @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=21,fraction=3) BigDecimal actualQuantity,
     @NotNull @DecimalMin("0") @Digits(integer=21,fraction=6) BigDecimal purchaseCostPerUnit,
     @NotNull @Pattern(regexp="MMK|JPY") String currency, @NotBlank @Size(max=100) String batch,
     @NotNull @Positive Long warehouseId, @NotNull @Positive Long locationId,
     @NotNull LocalDate receivedDate, LocalDate expiryDate, @Size(max=500) String varianceReason,
     @Size(max=2000) String note, @PositiveOrZero Long version,
     @Positive @JsonInclude(JsonInclude.Include.NON_NULL) Long costingSheetId,
     @Positive @JsonInclude(JsonInclude.Include.NON_NULL) Long costingItemId,
     @PositiveOrZero @JsonAlias({"sourceVersion","costingVersion"}) @JsonInclude(JsonInclude.Include.NON_NULL) Long costingSourceVersion) {
  public Save(Long materialId,String supplier,BigDecimal expectedQuantity,BigDecimal actualQuantity,
    BigDecimal purchaseCostPerUnit,String currency,String batch,Long warehouseId,Long locationId,
    LocalDate receivedDate,LocalDate expiryDate,String varianceReason,String note,Long version) {
   this(materialId,supplier,expectedQuantity,actualQuantity,purchaseCostPerUnit,currency,batch,warehouseId,
     locationId,receivedDate,expiryDate,varianceReason,note,version,null,null,null);
  }
 }
 public record Version(@NotNull @PositiveOrZero Long version) {}
}
