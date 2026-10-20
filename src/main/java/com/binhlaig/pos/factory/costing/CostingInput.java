package com.binhlaig.pos.factory.costing;

import java.math.BigDecimal;

public record CostingInput(String clientItemId, String product, ProductType productType,
        BigDecimal containers, BigDecimal unitsPerContainer, String containerName, String unitName,
        PurchasePriceMode purchasePriceMode, BigDecimal weightKg, BigDecimal purchase, BigDecimal processing,
        BigDecimal lossKg, BigDecimal packGrams, BigDecimal packaging, BigDecimal sellingPrice,
        BigDecimal targetPercent, BigDecimal minimumMargin, BigDecimal discount, BigDecimal rounding,
        Mode mode, Basis basis) {
    public enum ProductType { WEIGHT, BOTTLED_DRINK, PACKAGED_SNACK, VOLUME, COUNT }
    public enum PurchasePriceMode { total, container }
    public enum Mode { price, margin }
    public enum Basis { margin, markup }
}
