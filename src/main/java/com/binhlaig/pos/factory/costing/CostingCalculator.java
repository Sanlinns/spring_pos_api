package com.binhlaig.pos.factory.costing;

import java.math.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** DECIMAL128 (34 significant digits, HALF_EVEN); only unit counts and suggested prices round. */
@Component
public class CostingCalculator {
    public static final int VERSION = 1;
    public static final MathContext MC = MathContext.DECIMAL128;
    static final BigDecimal H = new BigDecimal("100"), THOUSAND = new BigDecimal("1000");
    public record Result(boolean ready, List<String> errors, Map<String, BigDecimal> values) {}
    static BigDecimal div(BigDecimal a, BigDecimal b) { return a.divide(b, MC); }
    static BigDecimal pct(BigDecimal a) { return div(a, H); }
    static BigDecimal price(BigDecimal c, BigDecimal m) { return div(c, BigDecimal.ONE.subtract(pct(m))); }
    static BigDecimal up(BigDecimal p, BigDecimal r) { return p.divide(r, 0, RoundingMode.CEILING).multiply(r); }
    static boolean bulk(CostingInput i) {
        return i.productType() == CostingInput.ProductType.WEIGHT || i.productType() == CostingInput.ProductType.VOLUME;
    }
    public void validate(CostingInput i) {
        if (i == null) throw new IllegalArgumentException("Item required");
        if (i.clientItemId() == null || i.clientItemId().isBlank() || i.clientItemId().length() > 100)
            throw new IllegalArgumentException("clientItemId required, max 100");
        for (String s : Arrays.asList(i.product(), i.containerName(), i.unitName()))
            if (s != null && s.length() > 200) throw new IllegalArgumentException("Text max 200");
        for (BigDecimal n : Arrays.asList(i.containers(), i.unitsPerContainer(), i.weightKg(), i.purchase(),
                i.processing(), i.lossKg(), i.packGrams(), i.packaging(), i.sellingPrice(), i.targetPercent(),
                i.minimumMargin(), i.discount(), i.rounding()))
            if (n != null && (n.signum() < 0 || n.compareTo(new BigDecimal("1000000000000")) > 0 || Math.max(0, n.scale()) > 6))
                throw new IllegalArgumentException("Numeric range 0..1000000000000, max 6 decimals");
        for (BigDecimal n : Arrays.asList(i.containers(), i.unitsPerContainer(), i.packGrams()))
            if (n != null && (n.signum() == 0 || n.stripTrailingZeros().scale() > 0))
                throw new IllegalArgumentException("Quantity must be a positive integer");
        if (i.weightKg() != null && (i.weightKg().signum() == 0 || i.weightKg().stripTrailingZeros().scale() > 3))
            throw new IllegalArgumentException("kg/L must be positive, max 3 decimals");
        if (i.lossKg() != null && i.productType() != null && i.lossKg().stripTrailingZeros().scale() > (bulk(i) ? 3 : 0))
            throw new IllegalArgumentException("Invalid loss precision");
        for (BigDecimal n : Arrays.asList(i.discount(), i.minimumMargin()))
            if (n != null && n.compareTo(H) >= 0) throw new IllegalArgumentException("Percentage must be below 100");
        if (i.basis() == CostingInput.Basis.margin && i.targetPercent() != null && i.targetPercent().compareTo(H) >= 0)
            throw new IllegalArgumentException("Target margin must be below 100");
        if (i.rounding() != null && i.rounding().signum() == 0) throw new IllegalArgumentException("Rounding must be positive");
        BigDecimal q = bulk(i) ? i.weightKg() : i.containers() != null && i.unitsPerContainer() != null
                ? i.containers().multiply(i.unitsPerContainer()) : null;
        if (q != null && i.lossKg() != null && i.lossKg().compareTo(q) >= 0)
            throw new IllegalArgumentException("Loss must be less than purchased quantity");
    }
    public Result calculate(CostingInput i) {
        validate(i);
        List<String> errors = new ArrayList<>();
        Map<String, Object> required = new LinkedHashMap<>();
        required.put("productType", i.productType());
        required.put("product", i.product() == null || i.product().isBlank() ? null : i.product());
        required.put("purchasePriceMode", i.purchasePriceMode()); required.put("purchase", i.purchase());
        required.put("processing", i.processing()); required.put("lossKg", i.lossKg());
        required.put("packGrams", i.packGrams()); required.put("packaging", i.packaging());
        required.put("discount", i.discount()); required.put("minimumMargin", i.minimumMargin()); required.put("mode", i.mode());
        if (bulk(i)) required.put("weightKg", i.weightKg());
        else { required.put("containers", i.containers()); required.put("unitsPerContainer", i.unitsPerContainer()); }
        if (i.purchasePriceMode() == CostingInput.PurchasePriceMode.container) required.put("containers", i.containers());
        if (i.mode() == CostingInput.Mode.price) required.put("sellingPrice", i.sellingPrice());
        else { required.put("basis", i.basis()); required.put("targetPercent", i.targetPercent()); required.put("rounding", i.rounding()); }
        required.forEach((k, v) -> { if (v == null) errors.add(k + " required"); });
        if (!errors.isEmpty()) return new Result(false, errors, Map.of());
        BigDecimal purchased = bulk(i) ? i.weightKg().multiply(THOUSAND) : i.containers().multiply(i.unitsPerContainer());
        BigDecimal usable = purchased.subtract(bulk(i) ? i.lossKg().multiply(THOUSAND) : i.lossKg());
        BigDecimal units = usable.divide(i.packGrams(), 0, RoundingMode.FLOOR);
        if (units.signum() == 0) return new Result(false, List.of("No complete sale units"), Map.of());
        BigDecimal remainder = usable.subtract(units.multiply(i.packGrams()));
        BigDecimal purchase = i.purchasePriceMode() == CostingInput.PurchasePriceMode.container
                ? i.purchase().multiply(i.containers()) : i.purchase();
        BigDecimal material = purchase.add(i.processing());
        BigDecimal packedMaterial = material.multiply(div(usable.subtract(remainder), usable), MC);
        BigDecimal packaging = units.multiply(i.packaging()), cost = packedMaterial.add(packaging), cpu = div(cost, units);
        BigDecimal selling = i.mode() == CostingInput.Mode.price ? i.sellingPrice()
                : up(i.basis() == CostingInput.Basis.margin ? price(cpu, i.targetPercent())
                : cpu.multiply(BigDecimal.ONE.add(pct(i.targetPercent())), MC), i.rounding());
        BigDecimal discounted = selling.multiply(BigDecimal.ONE.subtract(pct(i.discount())), MC);
        Map<String, BigDecimal> v = new LinkedHashMap<>();
        v.put("purchasedQuantity", purchased); v.put("usableQuantity", usable); v.put("saleUnits", units);
        v.put("remainder", remainder); v.put("purchaseTotal", purchase); v.put("materialCost", material);
        v.put("packedMaterialCost", packedMaterial); v.put("remainderMaterialCost", material.subtract(packedMaterial));
        v.put("packagingCost", packaging); v.put("packedCost", cost); v.put("costPerUnit", cpu);
        v.put("price", selling); v.put("discountedPrice", discounted);
        totals(v, false, selling, units, cost, cpu); totals(v, true, discounted, units, cost, cpu);
        BigDecimal min = price(cpu, i.minimumMargin()); v.put("minimumPrice", min);
        v.put("minimumListPrice", div(min, BigDecimal.ONE.subtract(pct(i.discount()))));
        for (int m : List.of(15, 20, 25)) v.put("margin" + m + "Price", i.rounding() == null
                ? price(cpu, BigDecimal.valueOf(m)) : up(price(cpu, BigDecimal.valueOf(m)), i.rounding()));
        return new Result(true, List.of(), Collections.unmodifiableMap(v));
    }
    static void totals(Map<String, BigDecimal> v, boolean discounted, BigDecimal price,
                       BigDecimal units, BigDecimal cost, BigDecimal cpu) {
        BigDecimal revenue = price.multiply(units), profit = revenue.subtract(cost);
        v.put(discounted ? "discountedRevenue" : "revenue", revenue);
        v.put(discounted ? "discountedProfit" : "profit", profit);
        v.put(discounted ? "discountedProfitPerUnit" : "profitPerUnit", price.subtract(cpu));
        v.put(discounted ? "discountedMargin" : "margin", revenue.signum() == 0 ? null : div(profit, revenue).multiply(H));
    }
}
