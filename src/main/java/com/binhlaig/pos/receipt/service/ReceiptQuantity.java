package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.modules.product.PyiSaleConversion;

import com.binhlaig.pos.modules.product.QuantityPolicy;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/** Receipt qty is always expressed in the original product stock unit. */
final class ReceiptQuantity {
    private ReceiptQuantity() {}
    static String normalize(String unit) {
        return QuantityPolicy.normalize(unit);
    }
    static boolean isViss(String unit) {
        return QuantityPolicy.isViss(unit);
    }
    static boolean isKyattha(String unit) {
        return QuantityPolicy.isKyattha(unit);
    }
    static boolean isWeight(String unit) {
        return isViss(unit) || isKyattha(unit)
                || Set.of("kg", "g", "kilogram", "kilograms", "gram", "grams").contains(normalize(unit));
    }
    static void validateSale(BigDecimal stockQty, String stockUnit, String saleUnit, BigDecimal saleQty) {
        if (saleUnit == null && saleQty == null) return;
        if (saleUnit == null || saleUnit.isBlank() || saleQty == null || saleQty.signum() <= 0
                || saleQty.compareTo(new BigDecimal("999999999999.99")) > 0)
            throw saleMismatch();
        BigDecimal expected;
        if (isKyattha(saleUnit) && !isViss(stockUnit)) throw saleMismatch();
        if (isViss(stockUnit) && isKyattha(saleUnit)) {
            if (saleQty.stripTrailingZeros().scale() > 0 || saleQty.compareTo(new BigDecimal("5")) < 0)
                throw saleMismatch();
            expected = saleQty.movePointLeft(2);
        } else if (normalize(saleUnit).equals("stock") || (isViss(stockUnit) && isViss(saleUnit))
                || (QuantityPolicy.isPyi(stockUnit) && QuantityPolicy.isPyi(saleUnit))
                || normalize(stockUnit).equals(normalize(saleUnit))) {
            if (saleQty.stripTrailingZeros().scale() > QuantityPolicy.scale(stockUnit)) throw saleMismatch();
            expected = saleQty;
        } else {
            throw saleMismatch();
        }
        if (expected.compareTo(stockQty) != 0) throw saleMismatch();
    }
    static void validateSale(BigDecimal qty, com.binhlaig.pos.modules.product.Product product, String saleUnit, BigDecimal saleQty) {
        if(normalize(saleUnit).equals("cup")) {
            if(!QuantityPolicy.isPyi(product.getUnit()) || !product.isPyiCupEnabled()
                || saleQty==null || saleQty.signum()<=0 || saleQty.stripTrailingZeros().scale()>0
                || saleQty.multiply(PyiSaleConversion.STOCK_PER_UNIT).compareTo(qty)!=0) throw saleMismatch();
            return;
        }
        validateSale(qty,product.getUnit(),saleUnit,saleQty);
    }
    private static ReceiptPricingException saleMismatch() {
        return new ReceiptPricingException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_SALE_QUANTITY",
                "saleUnit and saleQuantity must match qty in the product stock unit");
    }
    static BigDecimal validate(BigDecimal qty, String unit) {
        if (qty == null || qty.signum() <= 0 || qty.stripTrailingZeros().scale() > QuantityPolicy.scale(unit)
                || qty.compareTo(new BigDecimal("9999999999.99")) > 0)
            throw new ReceiptPricingException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_SALE_QUANTITY", "qty requires a positive value with supported unit precision");
        String normalized = normalize(unit);
        if (isViss(unit)) {
            if (qty.compareTo(new BigDecimal("0.05")) < 0)
                throw new ReceiptPricingException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_SALE_QUANTITY", "Minimum Viss sale is 0.05 (5 Kyattha)");
        } else if (Set.of("piece", "pieces", "ခု", "bottle", "bottles", "ဘူး", "pack", "packs", "package", "packages", "box", "boxes", "ထုပ်", "carton", "cartons",
                "ကျပ်သား", "kyattha").contains(normalized) && qty.stripTrailingZeros().scale() > 0) {
            throw new ReceiptPricingException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_SALE_QUANTITY", "This stock unit requires whole quantities");
        }
        return qty;
    }
}
