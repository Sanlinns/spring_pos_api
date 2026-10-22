package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.modules.product.Product;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class FactoryStockServiceTest {
 JdbcTemplate db=mock(JdbcTemplate.class);
 FactoryStockService service=new FactoryStockService(db);
 Product product=Product.builder().id(5L).shopId(10L).productQuantityAmount(BigDecimal.ZERO).build();
 void mapping(String conversion,String available) {
  when(db.queryForList(startsWith("select * from factory_pos_mappings"),eq(10L),eq(5L)))
   .thenReturn(List.of(Map.of("receiving_id",90L,"stock_units_per_sale",new BigDecimal(conversion))));
  when(db.queryForList(startsWith("select b.quantity"),eq(10L),eq(90L)))
   .thenReturn(List.of(Map.of("quantity",new BigDecimal(available))));
 }
 @Test void warehouseBalanceUsesExplicitMappingAndConversionWithoutProductDeduction(){
  mapping("2","10");assertThat(service.sell(product,new BigDecimal("3"),"POS:test:0")).isTrue();
  verify(db).update(startsWith("update factory_finished_balances"),eq(new BigDecimal("6")),eq(10L),eq(90L));
  verify(db).update(startsWith("insert into factory_sale_movements"),eq(10L),eq(5L),eq(90L),eq(new BigDecimal("6")),eq("POS:test:0"));
  assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("0");
 }
 @Test void insufficientStockDoesNotWrite(){mapping("2","1");assertThatThrownBy(()->service.sell(product,BigDecimal.ONE,"a")).hasMessageContaining("Insufficient");verify(db,never()).update(anyString(),any(Object[].class));}
 @Test void fractionalStockConversionIsRejected(){mapping("0.5","10");assertThatThrownBy(()->service.sell(product,BigDecimal.ONE,"a")).hasMessageContaining("whole stock");}
 @Test void factoryProductsCannotFallBackToUnrelatedProductQuantity(){when(db.queryForObject(startsWith("select exists(select 1 from shops"),eq(Boolean.class),eq(10L))).thenReturn(true);assertThatThrownBy(()->service.sell(product,BigDecimal.ONE,"a")).hasMessageContaining("mapping");}
 @Test void missingSessionIsRejected(){assertThatThrownBy(()->com.binhlaig.pos.auth.AccountPrincipal.require(null)).hasMessageContaining("Validated account session");}
}
