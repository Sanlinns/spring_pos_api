package com.binhlaig.pos.factory.costing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class CostingCalculatorTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String BASE = """
        {"clientItemId":"local-1","product":"Rice","productType":"WEIGHT",
        "weightKg":10,"purchasePriceMode":"total","purchase":100000,"processing":10000,
        "lossKg":1,"packGrams":500,"packaging":200,"sellingPrice":8500,"discount":10,
        "minimumMargin":15,"mode":"price","rounding":100,"basis":"margin","targetPercent":20}
        """;
    static CostingInput input(Object... changes) {
        try {
            var node = JSON.readTree(BASE);
            for (int n = 0; n < changes.length; n += 2)
                ((com.fasterxml.jackson.databind.node.ObjectNode) node).set((String) changes[n], JSON.valueToTree(changes[n + 1]));
            return JSON.treeToValue(node, CostingInput.class);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    CostingCalculator calculator = new CostingCalculator();
    @Test void requiredRegression() {
        var r = calculator.calculate(input()); assertThat(r.ready()).isTrue();
        Map<String, String> expected = Map.of("saleUnits","18", "packedCost","113600", "revenue","153000",
                "profit","39400", "discountedPrice","7650", "discountedRevenue","137700", "discountedProfit","24100");
        expected.forEach((k,v) -> assertThat(r.values().get(k)).as(k).isEqualByComparingTo(v));
        assertThat(r.values().get("costPerUnit")).isCloseTo(new BigDecimal("6311.111111"), within(new BigDecimal("0.000001")));
    }
    @Test void volumeAndAllCountTypesAndContainerPurchase() {
        assertThat(calculator.calculate(input("productType","VOLUME")).values().get("saleUnits")).isEqualByComparingTo("18");
        for (String type : List.of("COUNT","BOTTLED_DRINK","PACKAGED_SNACK")) {
            var r = calculator.calculate(input("productType",type,"containers",2,"unitsPerContainer",10,
                    "lossKg",2,"packGrams",3,"purchasePriceMode","container","purchase",100));
            assertThat(r.values().get("saleUnits")).isEqualByComparingTo("6");
            assertThat(r.values().get("purchaseTotal")).isEqualByComparingTo("200");
        }
    }
    @Test void remainderReceivesProportionalMaterialCost() {
        var v = calculator.calculate(input("weightKg",1,"lossKg",0,"packGrams",300,
                "purchase",1000,"processing",0,"packaging",10)).values();
        assertThat(v.get("saleUnits")).isEqualByComparingTo("3");
        assertThat(v.get("remainder")).isEqualByComparingTo("100");
        assertThat(v.get("packedMaterialCost")).isEqualByComparingTo("900");
        assertThat(v.get("remainderMaterialCost")).isEqualByComparingTo("100");
        assertThat(v.get("packedCost")).isEqualByComparingTo("930");
    }
    @Test void marginMarkupAndManualPriceRounding() {
        var margin = calculator.calculate(input("mode","margin","basis","margin")).values();
        var markup = calculator.calculate(input("mode","margin","basis","markup")).values();
        assertThat(margin.get("price")).isEqualByComparingTo("7900");
        assertThat(markup.get("price")).isEqualByComparingTo("7600");
        assertThat(calculator.calculate(input("sellingPrice",8501)).values().get("price")).isEqualByComparingTo("8501");
        assertThat(calculator.calculate(input("mode","margin","basis","markup","targetPercent",150)).ready()).isTrue();
    }
    @Test void zeroRevenueAndMinimumDiscountCompensation() {
        var v = calculator.calculate(input("sellingPrice",0)).values();
        assertThat(v.get("margin")).isNull(); assertThat(v.get("discountedMargin")).isNull();
        assertThat(v.get("profit")).isEqualByComparingTo("-113600");
        assertThat(v.get("minimumListPrice").multiply(new BigDecimal("0.9")))
                .isCloseTo(v.get("minimumPrice"), within(new BigDecimal("0.000000000000000000001")));
    }
    @Test void incompletePreservesNullAndNoTotals() {
        CostingInput i = input("purchase",null,"sellingPrice",null);
        assertThat(i.purchase()).isNull(); var r = calculator.calculate(i);
        assertThat(r.ready()).isFalse(); assertThat(r.errors()).contains("purchase required","sellingPrice required");
        assertThat(r.values()).isEmpty();
        assertThat(calculator.calculate(input("packGrams",100000)).errors()).contains("No complete sale units");
    }
    @Test void rejectsInvalidBoundsLossPrecisionAndPercentages() {
        for (Object[] changes : List.of(new Object[]{"lossKg",10},new Object[]{"lossKg",-1},
                new Object[]{"weightKg",0},new Object[]{"weightKg",1.0001},new Object[]{"packGrams",0},
                new Object[]{"packGrams",1.2},new Object[]{"discount",100},new Object[]{"minimumMargin",100},
                new Object[]{"targetPercent",100},new Object[]{"rounding",0},new Object[]{"purchase",-1},
                new Object[]{"productType","COUNT","containers",1.5},
                new Object[]{"productType","COUNT","lossKg",0.5}))
            assertThatThrownBy(() -> calculator.calculate(input(changes))).isInstanceOf(IllegalArgumentException.class);
    }
}
