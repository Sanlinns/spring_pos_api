package com.binhlaig.pos.modules.product;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "products", indexes = {
        @Index(name = "idx_products_sku", columnList = "sku", unique = true),
        @Index(name = "idx_products_barcode", columnList = "barcode"),
        @Index(name = "idx_products_created_by_user_id", columnList = "created_by_user_id"),
        @Index(name = "idx_products_shop_id", columnList = "shop_id"),
        @Index(name = "idx_products_shop_code", columnList = "shop_code")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="product_master_id")
    private Long productMasterId;

    @Column(nullable = false, length = 64, unique = true)
    private String sku;

    // Keep the legacy NOT NULL name column populated.
    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Column(name = "product_name", nullable = false, length = 255)
    private String productName;

    @Column(name = "product_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal productPrice;

    // NULL means legacy/opening valuation is unknown; never infer cost from selling price.
    @Column(name = "average_inventory_cost", precision = 24, scale = 8)
    private BigDecimal averageInventoryCost;

    @Column(name = "product_quantity_amount", nullable = false, precision = 13, scale = 3)
    private BigDecimal productQuantityAmount;

    @Column(nullable = false, precision = 20, scale = 3)
    private BigDecimal openingBalance;

    @Column(nullable = false, precision = 20, scale = 3)
    private BigDecimal totalStock;

    @Column(nullable = false, precision = 20, scale = 3)
    private BigDecimal soldQuantity;

    @Column(nullable = false, precision = 20, scale = 3)
    private BigDecimal stockCorrection;

    @Column(nullable = false, precision = 20, scale = 3)
    private BigDecimal historicalSoldQuantity;

    @Column(nullable = false)
    private Instant stockTrackingStartedAt;

    @Column(nullable = false, length = 32)
    private String stockTrackingBasis;

    @Builder.Default
    @Column(name = "available_for_sale", nullable = false)
    private Boolean availableForSale = true;

    @Column(length = 64)
    private String barcode;

    @Column(length = 64)
    private String category;

    @Column(name = "unit", length = 30)
    private String unit;

    @Column(name="pyi_cup_enabled", nullable=false)
    @Builder.Default
    private boolean pyiCupEnabled=false;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", length = 32)
    private ProductType productType;

    @Column(name = "product_discount", nullable = false, precision = 12, scale = 2)
    private BigDecimal productDiscount;

    @Column(columnDefinition = "text")
    private String note;

    @Column(name = "image_path", length = 512)
    private String imagePath;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    @Column(name = "created_by_staff_id")
    private Long createdByStaffId;

    @Column(name = "created_by_username", length = 150)
    private String createdByUsername;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(name = "created_by_role", length = 100)
    private String createdByRole;

    @Column(name = "shop_id")
    private Long shopId;

    @Column(name = "shop_code", length = 100)
    private String shopCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "created_by", columnDefinition = "jsonb")
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }

        if (productPrice == null) {
            productPrice = BigDecimal.ZERO;
        }

        if (productQuantityAmount == null) {
            productQuantityAmount = BigDecimal.ZERO;
        }

        if (productDiscount == null) {
            productDiscount = BigDecimal.ZERO;
        }

        if (productType == null) {
            productType = ProductType.OTHER;
        }

        if (availableForSale == null) {
            availableForSale = true;
        }

        syncAndClean();
    }

    @PreUpdate
    void onUpdate() {
        if (productPrice == null) {
            productPrice = BigDecimal.ZERO;
        }

        if (productQuantityAmount == null) {
            productQuantityAmount = BigDecimal.ZERO;
        }

        if (productDiscount == null) {
            productDiscount = BigDecimal.ZERO;
        }

        if (productType == null) {
            productType = ProductType.OTHER;
        }

        if (availableForSale == null) {
            availableForSale = true;
        }

        syncAndClean();
    }

    private void syncAndClean() {
        if (sku != null) {
            sku = sku.trim();
        }

        if (barcode != null) {
            barcode = emptyToNull(barcode);
        }

        if (category != null) {
            category = emptyToNull(category);
        }

        unit = emptyToNull(unit);

        if (shopCode != null) {
            shopCode = emptyToNull(shopCode);
        }

        if (createdByUsername != null) {
            createdByUsername = emptyToNull(createdByUsername);
        }

        if (createdByName != null) {
            createdByName = emptyToNull(createdByName);
        }

        if (createdByRole != null) {
            createdByRole = emptyToNull(createdByRole);
        }

        if (note != null) {
            note = emptyToNull(note);
        }

        if (name == null || name.isBlank()) {
            name = productName;
        }

        if (productName == null || productName.isBlank()) {
            productName = name;
        }

        if (name != null) {
            name = name.trim();
        }

        if (productName != null) {
            productName = productName.trim();
        }
    }

    private String emptyToNull(String value) {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
