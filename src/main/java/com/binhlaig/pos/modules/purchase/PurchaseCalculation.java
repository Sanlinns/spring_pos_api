package com.binhlaig.pos.modules.purchase;

import java.math.*;
import java.text.Normalizer;
import java.util.*;
import static com.binhlaig.pos.modules.purchase.PurchaseException.*;

/** Acquisition amounts use the existing POS two-decimal ledger precision, independent of display digits. */
public final class PurchaseCalculation {
    private PurchaseCalculation() {}
    public static BigDecimal money(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.stripTrailingZeros().scale() > 2
                || value.compareTo(new BigDecimal("9999999999999.99")) > 0)
            throw invalid("INVALID_PURCHASE_COST", "Nonnegative money with at most two decimals required");
        return value.setScale(2);
    }
    public static BigDecimal optionalMoney(BigDecimal value) { return money(value == null ? BigDecimal.ZERO : value); }
    public static BigDecimal round(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP); }
    public static BigDecimal cost(BigDecimal value) {
        if(value == null || value.signum()<0 || value.stripTrailingZeros().scale()>8
                || value.compareTo(new BigDecimal("9999999999999999.99999999"))>0)
            throw invalid("INVALID_PURCHASE_COST", "Cost requires nonnegative NUMERIC(24,8)");
        return value;
    }
    public static BigDecimal quantity(BigDecimal value) {
        if(value == null || value.signum()<=0 || value.stripTrailingZeros().scale()>2
                || value.compareTo(new BigDecimal("9999999999.99"))>0)
            throw invalid("INVALID_PURCHASE_QUANTITY", "Positive stock quantity with at most two decimals required");
        return value;
    }
    public static String unit(String value) {
        return value == null ? "" : Normalizer.normalize(value.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }
    public static boolean viss(String value) { return Set.of("ပိဿာ", "ပိသာ", "viss").contains(unit(value)); }
    public static boolean kyattha(String value) { return Set.of("ကျပ်သား", "kyattha").contains(unit(value)); }
    public static BigDecimal conversion(String stock, String purchase, BigDecimal configured) {
        if(unit(stock).isEmpty() || unit(purchase).isEmpty()) throw invalid("INVALID_PURCHASE_UNIT", "Product stock unit is required");
        if(unit(stock).equals(unit(purchase)) || (viss(stock) && viss(purchase))) return BigDecimal.ONE;
        if(viss(stock) && kyattha(purchase)) return new BigDecimal("0.01");
        if(kyattha(stock) && viss(purchase)) return new BigDecimal("100");
        if(configured == null || configured.signum()<=0) throw invalid("INVALID_PURCHASE_UNIT", "Configure a product-specific conversion first");
        return configured;
    }
    public static BigDecimal stockQuantity(BigDecimal purchased, BigDecimal factor, String stockUnit) {
        quantity(purchased);
        BigDecimal stock = quantity(purchased.multiply(factor));
        if(Set.of("ခု","ဘူး","ထုပ်","ပုလင်း","piece","pieces","bottle","bottles","pack","packs",
                "package","packages","box","boxes","carton","cartons","kyattha","ကျပ်သား").contains(unit(stockUnit))
                && stock.stripTrailingZeros().scale()>0)
            throw invalid("INVALID_PURCHASE_QUANTITY", "Product stock unit requires whole quantities");
        return stock;
    }
    /** Cumulative rounded shares distribute residuals deterministically and conserve the exact amount.
     * Zero total value falls back to equal shares per line, independent of incompatible stock units. */
    public static List<BigDecimal> allocate(BigDecimal amount, List<BigDecimal> values) {
        money(amount);
        if(values.isEmpty()) throw invalid("INVALID_PURCHASE_QUANTITY", "Items required");
        BigDecimal total = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal denominator = total.signum()==0 ? BigDecimal.valueOf(values.size()) : total;
        List<BigDecimal> result = new ArrayList<>();
        BigDecimal cumulative = BigDecimal.ZERO, assigned = BigDecimal.ZERO;
        for(int i=0; i<values.size(); i++) {
            cumulative = cumulative.add(total.signum()==0 ? BigDecimal.ONE : values.get(i));
            BigDecimal target = i==values.size()-1 ? amount : amount.multiply(cumulative).divide(denominator, 2, RoundingMode.HALF_UP);
            result.add(target.subtract(assigned)); assigned = target;
        }
        return result;
    }
    public static BigDecimal average(BigDecimal stock, BigDecimal oldCost, BigDecimal received, BigDecimal landed) {
        if(stock == null || stock.signum()<0) throw conflict("INVALID_PURCHASE_QUANTITY", "Invalid existing stock");
        if(stock.signum()>0 && oldCost == null) throw conflict("INVENTORY_COST_UNKNOWN", "Initialize reviewed opening inventory cost before receipt");
        return cost((stock.signum()==0 ? BigDecimal.ZERO : stock.multiply(cost(oldCost)))
                .add(landed).divide(stock.add(quantity(received)), 8, RoundingMode.HALF_UP));
    }
}
