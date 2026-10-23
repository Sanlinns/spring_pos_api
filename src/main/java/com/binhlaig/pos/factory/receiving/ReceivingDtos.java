package com.binhlaig.pos.factory.receiving;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.validation.constraints.*;

public final class ReceivingDtos {
    private ReceivingDtos() {}
    public enum Status { DRAFT, CONFIRMED, CANCELLED }
    public enum StockKind { FINISHED, BULK }
    public record Save(@NotNull @Positive Long costingSheetId, @NotNull @Positive Long costingItemId,
                       @NotNull @PositiveOrZero Long sourceVersion, Long version,
                       @DecimalMin("1") @Digits(integer=24,fraction=0) BigDecimal actualQuantity,
                       @Size(max=500) String varianceReason, @NotBlank @Size(max=100) String batch,
                       @NotNull @Positive Long warehouseId, @NotNull @Positive Long locationId,
                       @NotNull LocalDate receivedDate, LocalDate expiryDate, @Size(max=2000) String note,
                       StockKind stockKind, @DecimalMin("1") @Digits(integer=12,fraction=0) BigDecimal bulkPackageCount) {
        // Existing Java callers/tests can still construct the legacy DTO.
        public Save(Long sheet,Long item,Long sourceVersion,Long version,BigDecimal actual,String reason,
                    String batch,Long warehouse,Long location,LocalDate received,LocalDate expiry,String note) {
            this(sheet,item,sourceVersion,version,actual,reason,batch,warehouse,location,received,expiry,note,null,null);
        }
        @JsonIgnore public boolean bulk() { return stockKind == StockKind.BULK; }
        @JsonIgnore @AssertTrue(message="BULK requires bulkPackageCount only; FINISHED requires actualQuantity only")
        public boolean isQuantityKindValid() {
            return bulk() ? bulkPackageCount!=null && actualQuantity==null && (varianceReason==null || varianceReason.isBlank())
                    : actualQuantity!=null && bulkPackageCount==null;
        }
    }
    public record Version(@NotNull @PositiveOrZero Long version, StockKind stockKind) {
        public Version(Long version) { this(version,null); }
    }
    public record Place(@NotBlank @Size(max=200) String name, @NotNull Boolean active) {}
}
