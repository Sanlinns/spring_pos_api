package com.binhlaig.pos.modules.product.dto;

import com.binhlaig.pos.modules.product.PyiSaleConversion;

import com.binhlaig.pos.modules.product.QuantityPolicy;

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
        String stockTrackingBasis,
        Long productMasterId,
        PyiSaleConversion saleConversion
) {
    public ProductResponse(Long id,String sku,String product_name,BigDecimal product_price,BigDecimal product_quantity_amount,
            Boolean availableForSale,String barcode,String category,String unit,ProductType product_type,BigDecimal product_discount,
            String note,String image_path,BigDecimal totalStock,BigDecimal soldQuantity,BigDecimal remainingStock,BigDecimal stockCorrection,
            BigDecimal openingBalance,BigDecimal historicalSoldQuantity,java.time.Instant stockTrackingStartedAt,String stockTrackingBasis,Long productMasterId) {
        this(id,sku,product_name,product_price,product_quantity_amount,availableForSale,barcode,category,unit,product_type,product_discount,
                note,image_path,totalStock,soldQuantity,remainingStock,stockCorrection,openingBalance,historicalSoldQuantity,stockTrackingStartedAt,stockTrackingBasis,productMasterId,null);
    }
    /** Retain source compatibility for existing callers of the original record constructor. */
    public ProductResponse(Long id,String sku,String product_name,BigDecimal product_price,BigDecimal product_quantity_amount,
            Boolean availableForSale,String barcode,String category,String unit,ProductType product_type,BigDecimal product_discount,
            String note,String image_path,BigDecimal totalStock,BigDecimal soldQuantity,BigDecimal remainingStock,BigDecimal stockCorrection,
            BigDecimal openingBalance,BigDecimal historicalSoldQuantity,java.time.Instant stockTrackingStartedAt,String stockTrackingBasis) {
        this(id,sku,product_name,product_price,product_quantity_amount,availableForSale,barcode,category,unit,product_type,product_discount,
                note,image_path,totalStock,soldQuantity,remainingStock,stockCorrection,openingBalance,historicalSoldQuantity,stockTrackingStartedAt,stockTrackingBasis,null,null);
    }
    @com.fasterxml.jackson.annotation.JsonProperty("supportedQuantityPrecision")
    public int supportedQuantityPrecision() { return QuantityPolicy.scale(unit); }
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
                p.getStockTrackingBasis(),
                p.getProductMasterId(),
                p.isPyiCupEnabled() && QuantityPolicy.isPyi(p.getUnit()) ? PyiSaleConversion.of(p.getUnit()) : null
        );
    }
}
