package com.binhlaig.pos.modules.product;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class RiceStockTest {
 @Test void eightCansAndReversalPreserveLedgerExactly() {
  var movements=mock(StockMovementRepository.class);
  var stock=new StockService(movements,mock(com.binhlaig.pos.factory.stock.FactoryStockService.class));
  var p=Product.builder().id(1L).unit("pyi").productQuantityAmount(new BigDecimal("25.000")).build();stock.initialize(p);
  for(int i=0;i<8;i++) { stock.sell(p,new BigDecimal("0.125"),"sale"+i);
    if(i==0) assertThat(p.getProductQuantityAmount()).isEqualByComparingTo("24.875"); }
  assertThat(p.getProductQuantityAmount()).isEqualByComparingTo("24.000");
  stock.reverseSale(p,new BigDecimal("0.125"),"reverse","test reversal");
  assertThat(p.getProductQuantityAmount()).isEqualByComparingTo("24.125");
  assertThat(p.getTotalStock().subtract(p.getSoldQuantity()).add(p.getStockCorrection())).isEqualByComparingTo(p.getProductQuantityAmount());
  assertThatThrownBy(()->stock.sell(p,new BigDecimal("25"),"excess")).hasMessageContaining("Insufficient");
 }
 @Test void precisionIsUnitSpecificAndNeverRounded() {
  assertThat(QuantityPolicy.quantity(new BigDecimal("0.125"),"\u1015\u103c\u100a\u103a")).isEqualByComparingTo("0.125");
  assertThatThrownBy(()->QuantityPolicy.quantity(new BigDecimal("0.001"),"viss")).isInstanceOf(IllegalArgumentException.class);
  assertThatThrownBy(()->QuantityPolicy.quantity(new BigDecimal("0.1234"),"pyi")).isInstanceOf(IllegalArgumentException.class);
 }
}
