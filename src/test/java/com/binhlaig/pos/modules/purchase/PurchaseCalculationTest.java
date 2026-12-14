package com.binhlaig.pos.modules.purchase;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.binhlaig.pos.modules.purchase.PurchaseCalculation.*;

class PurchaseCalculationTest {
    @Test void unitAndTotalAliasesKeepCanonicalWireModes() throws Exception {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        assertThat(mapper.readValue("\"UNIT\"",PurchaseDtos.CalculationMode.class)).isEqualTo(PurchaseDtos.CalculationMode.UNIT_COST);
        assertThat(mapper.readValue("\"TOTAL\"",PurchaseDtos.CalculationMode.class)).isEqualTo(PurchaseDtos.CalculationMode.TOTAL_PRICE);
        assertThat(mapper.writeValueAsString(PurchaseDtos.CalculationMode.TOTAL_PRICE)).isEqualTo("\"TOTAL_PRICE\"");
        assertThatThrownBy(()->mapper.readValue("\"UNKNOWN\"",PurchaseDtos.CalculationMode.class)).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
    static BigDecimal n(String s) { return new BigDecimal(s); }
    @Test void weightedAverageAndZeroStock() {
        assertThat(average(n("10"),n("2000"),n("20"),n("60000"))).isEqualByComparingTo("2666.66666667");
        assertThat(average(n("0"),null,n("20"),n("60000"))).isEqualByComparingTo("3000");
        assertThatThrownBy(()->average(n("10"),null,n("20"),n("60000")))
                .isInstanceOfSatisfying(PurchaseException.class,e->assertThat(e.getCode()).isEqualTo("INVENTORY_COST_UNKNOWN"));
        assertThatThrownBy(()->average(n("-1"),n("1"),n("1"),n("1"))).isInstanceOf(PurchaseException.class);
    }
    @Test void myanmarAndConfiguredUnits() {
        assertThat(stockQuantity(n("75"),conversion("ပိဿာ","ကျပ်သား",null),"ပိဿာ")).isEqualByComparingTo("0.75");
        assertThat(stockQuantity(n("2.5"),conversion("ပိသာ","viss",null),"ပိသာ")).isEqualByComparingTo("2.5");
        assertThat(stockQuantity(n("2"),conversion("ပုလင်း","carton",n("24")),"ပုလင်း")).isEqualByComparingTo("48");
        assertThatThrownBy(()->conversion("kg","ပြည်",null)).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->conversion("bottle","carton",null)).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->stockQuantity(n("0.5"),BigDecimal.ONE,"ခု")).isInstanceOf(PurchaseException.class);
    }
    @Test void deterministicResidualsAndZeroValueFallback() {
        assertThat(allocate(n("0.01"),List.of(n("1"),n("1"),n("1")))).containsExactly(n("0.00"),n("0.01"),n("0.00"));
        assertThat(allocate(n("0.02"),List.of(n("0"),n("0"),n("0")))).containsExactly(n("0.01"),n("0.00"),n("0.01"));
        Random random=new Random(7);
        for(int trial=0;trial<200;trial++) {
            var values=new ArrayList<BigDecimal>(); for(int i=0;i<20;i++) values.add(BigDecimal.valueOf(random.nextInt(10000),2));
            BigDecimal amount=BigDecimal.valueOf(random.nextInt(100000),2);
            assertThat(allocate(amount,values).stream().reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo(amount);
        }
    }
    @ParameterizedTest @ValueSource(strings={"-1","0.001","10000000000000","1E+1000"})
    void invalidMoney(String value) { assertThatThrownBy(()->money(n(value))).isInstanceOf(PurchaseException.class); }
    @ParameterizedTest @ValueSource(strings={"0","-1","0.001","10000000000"})
    void invalidQuantity(String value) { assertThatThrownBy(()->quantity(n(value))).isInstanceOf(PurchaseException.class); }
}
