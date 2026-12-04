package com.binhlaig.pos.modules.product.dto;

import com.binhlaig.pos.modules.product.Product;
import com.binhlaig.pos.modules.product.ProductType;

import java.math.BigDecimal;

public record ProductResponse(
        Long id,
        String sku,
        String product_name,
        BigDecimal product_price,
        BigDecimal product_quantity_amount,
        Boolean availableForSale,
        String barcode,
        String category,
        String unit,
        ProductType product_type,
        BigDecimal product_discount,
        String note,
        String image_path,
        BigDecimal totalStock,
        BigDecimal soldQuantity,
        BigDecimal remainingStock,
        BigDecimal stockCorrection,
        BigDecimal openingBalance,
        BigDecimal historicalSoldQuantity,
        java.time.Instant stockTrackingStartedAt,
        String stockTrackingBasis
) {
    public static ProductResponse from(Product p) {
        return new ProductResponse(
                p.getId(),
                p.getSku(),
                p.getProductName(),
                p.getProductPrice(),
                p.getProductQuantityAmount(),
                p.getAvailableForSale(),
                p.getBarcode(),
                p.getCategory(),
                p.getUnit(),
                p.getProductType(),
                p.getProductDiscount(),
                p.getNote(),
                p.getImagePath(),
                p.getTotalStock(),
                p.getSoldQuantity(),
                p.getProductQuantityAmount(),
                p.getStockCorrection(),
                p.getOpeningBalance(),
                p.getHistoricalSoldQuantity(),
                p.getStockTrackingStartedAt(),
                p.getStockTrackingBasis()
        );
    }
}
