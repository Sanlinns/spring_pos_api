package com.binhlaig.pos.receipt.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.*;
import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReceiptItemRequest {
    @JsonAlias({"dbId", "id", "product_id"})
    private String productId;
    private String barcode;
    private String sku;

    @JsonAlias({"product_name"})
    private String productName;

    @JsonAlias({"quantity"})
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = ReceiptQuantitySerializer.class)
    private BigDecimal qty;
    private BigDecimal price;
    private BigDecimal discountPercent;
    private Boolean taxable;
    private BigDecimal lineTotal;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private BigDecimal customLineTotal;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String saleUnit;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private BigDecimal saleQuantity;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Boolean priceOverride;
}
