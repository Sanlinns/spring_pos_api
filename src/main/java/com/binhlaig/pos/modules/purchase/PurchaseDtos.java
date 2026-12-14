package com.binhlaig.pos.modules.purchase;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class PurchaseDtos {
    private PurchaseDtos() {}
    public enum Status { DRAFT, CONFIRMED, CANCELLED, PARTIALLY_RETURNED, RETURNED }
    public enum PaymentStatus { UNPAID, PARTIAL, PAID }
    public enum CalculationMode {
        UNIT_COST, TOTAL_PRICE;
        @com.fasterxml.jackson.annotation.JsonCreator
        public static CalculationMode parse(String value) {
            return switch(value) {
                case "UNIT", "UNIT_COST" -> UNIT_COST;
                case "TOTAL", "TOTAL_PRICE" -> TOTAL_PRICE;
                default -> throw new IllegalArgumentException("Unknown calculationMode");
            };
        }
    }
    public enum PaymentMethod { CASH, MOBILE_PAY, BANK_TRANSFER }
    public record Item(@NotNull @Positive Long productId, @NotNull BigDecimal quantity,
                       @NotBlank @Size(max=30) String purchaseUnit, @NotNull CalculationMode calculationMode,
                       BigDecimal unitCost, BigDecimal totalPrice) {}
    public record Save(@NotBlank String requestId, Long supplierId,
                       @Size(max=255) String supplierNameSnapshot, LocalDate purchaseDate,
                       @Size(max=100) String invoiceNo, BigDecimal discountAmount, BigDecimal transportCost,
                       BigDecimal otherCost, @Size(max=2000) String note,
                       @NotEmpty @Size(max=200) List<@NotNull @Valid Item> items,
                       @NotNull BigDecimal expectedGrandTotal, Long version) {}
    public record InitialPayment(@NotNull PaymentMethod paymentMethod, @NotNull BigDecimal amount,
                                 @Size(max=160) String paymentReference, @Size(max=2000) String note) {}
    public record Confirm(@NotBlank String requestId, @NotNull BigDecimal expectedGrandTotal,
                          @NotNull Long version, @Valid InitialPayment initialPayment) {}
    public record Payment(@NotBlank String requestId, @NotNull PaymentMethod paymentMethod,
                          @NotNull BigDecimal amount, LocalDate paymentDate,
                          @Size(max=160) String paymentReference, @Size(max=2000) String note) {}
    public record Cancel(@NotBlank String requestId, @NotNull Long version,
                         @NotBlank @Size(max=500) String reason) {}
    public record OpeningCost(@NotBlank String requestId, @NotNull BigDecimal expectedStock,
                              @NotNull BigDecimal averageCost, @NotBlank @Size(max=500) String reason) {}
    public record Conversion(@NotBlank String requestId, @NotBlank @Size(max=30) String purchaseUnit,
                             @NotNull BigDecimal factor) {}
    public record ReturnItem(@NotNull @Positive Long purchaseItemId, @NotNull @Positive BigDecimal stockQuantity) {}
    public record ReturnGoods(@NotBlank String requestId, @NotNull Long version,
                              @NotBlank @Size(max=500) String reason, LocalDate returnDate,
                              @NotNull BigDecimal supplierCreditAmount,
                              @NotEmpty @Size(max=200) List<@NotNull @Valid ReturnItem> items) {}
    public record Reverse(@NotBlank String requestId, @NotNull Long version,
                          @NotBlank @Size(max=500) String reason, LocalDate returnDate,
                          @NotNull BigDecimal expectedCreditAmount) {}
    public record Refund(@NotBlank String requestId, @NotNull PaymentMethod paymentMethod,
                         @NotNull @Positive BigDecimal amount, LocalDate refundDate,
                         @Size(max=160) String paymentReference, @NotBlank @Size(max=500) String reason) {}
}
