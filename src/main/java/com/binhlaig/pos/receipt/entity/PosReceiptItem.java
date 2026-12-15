package com.binhlaig.pos.receipt.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

@Entity
@Table(name = "pos_receipt_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PosReceiptItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "receipt_id", nullable = false)
    private PosReceipt receipt;

    @Column(name = "product_id")
    private String productId;

    @Column(name = "barcode")
    private String barcode;

    @Column(name = "sku")
    private String sku;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Column(nullable = false, precision = 13, scale = 3)
    private BigDecimal qty;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal price;

    @Column(name = "original_unit_price", precision = 15, scale = 2)
    private BigDecimal originalUnitPrice;
    @Column(name = "price_overridden")
    private Boolean priceOverridden;
    @Column(name = "price_override_user_id")
    private Long priceOverrideUserId;
    @Column(name = "price_override_staff_id")
    private Long priceOverrideStaffId;
    @Column(name = "price_overridden_at", columnDefinition = "timestamptz")
    private java.time.Instant priceOverriddenAt;
    @Column(name = "custom_line_total", precision = 15, scale = 2)
    private BigDecimal customLineTotal;
    @Column(name = "normal_line_total", precision = 15, scale = 2)
    private BigDecimal normalLineTotal;
    @Column(name = "effective_unit_price", precision = 30, scale = 12)
    private BigDecimal effectiveUnitPrice;
    @Column(name = "price_difference", precision = 15, scale = 2)
    private BigDecimal priceDifference;
    @Column(name = "sale_unit", length = 30)
    private String saleUnit;
    @Column(name = "sale_quantity", precision = 15, scale = 3)
    private BigDecimal saleQuantity;
    @Column(name="stock_unit", length=30)
    private String stockUnit;
    @Column(name="sale_unit_label", length=30)
    private String saleUnitLabel;
    @Column(name="conversion_factor_snapshot", precision=24, scale=8)
    private BigDecimal conversionFactorSnapshot;

    @Column(name = "discount_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Column(nullable = false)
    private Boolean taxable;

    @Column(name = "line_total", nullable = false, precision = 15, scale = 2)
    private BigDecimal lineTotal;

    @Column(name = "unit_cost_at_sale", precision = 24, scale = 8)
    private BigDecimal unitCostAtSale;
    @Column(name = "cost_of_goods_sold", precision = 38, scale = 8)
    private BigDecimal costOfGoodsSold;
    @Column(name = "gross_profit", precision = 38, scale = 8)
    private BigDecimal grossProfit;

    @PrePersist
    void prePersist() {
        if (qty == null) throw new IllegalArgumentException("qty is required");
        if (price == null) price = BigDecimal.ZERO;
        if (discountPercent == null) discountPercent = BigDecimal.ZERO;
        if (taxable == null) taxable = true;
        if (lineTotal == null) lineTotal = BigDecimal.ZERO;
    }
}
