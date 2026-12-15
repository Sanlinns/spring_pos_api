package com.binhlaig.pos.receipt.dto;

import lombok.*;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReceiptItemResponse {
    private Long id;
    private String productId;
    private String barcode;
    private String sku;
    private String productName;
    private BigDecimal qty;
    private BigDecimal price;
    private BigDecimal originalUnitPrice;
    private Boolean priceOverridden;
    private Long priceOverrideUserId;
    private Long priceOverrideStaffId;
    private java.time.Instant priceOverriddenAt;
    private BigDecimal customLineTotal;
    private BigDecimal normalLineTotal;
    private BigDecimal effectiveUnitPrice;
    private BigDecimal priceDifference;
    private String saleUnit;
    private BigDecimal saleQuantity;
    private String stockUnit;
    private String saleUnitLabel;
    private BigDecimal conversionFactorSnapshot;
    private BigDecimal discountPercent;
    private Boolean taxable;
    private BigDecimal lineTotal;
    private BigDecimal unitCostAtSale;
    private BigDecimal costOfGoodsSold;
    private BigDecimal grossProfit;
}
