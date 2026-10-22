package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.auth.session.SessionStore;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.mock.web.MockHttpServletRequest;
import java.math.BigDecimal;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class FactoryStockControllerTest {
 JdbcTemplate db=mock(JdbcTemplate.class);
 FactoryStockController controller=new FactoryStockController(db,mock(SessionStore.class));
 UsernamePasswordAuthenticationToken auth=new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID()),null,List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")));
 @org.junit.jupiter.api.BeforeEach void factoryShop(){when(db.queryForObject(startsWith("select exists(select 1 from shops"),eq(Boolean.class),eq(10L))).thenReturn(true);}
 @Test void crossShopMappingCannotBeInserted(){
  assertThatThrownBy(()->controller.map(auth,51,new FactoryStockController.Mapping(90,BigDecimal.ONE,"pack"))).hasMessageContaining("Same-shop");
  verify(db).update(contains("p.shop_id=? and p.id=? and r.id=?"),eq(10L),eq(BigDecimal.ONE),eq("pack"),eq(10L),eq(51L),eq(90L));
 }
 @Test void stockSearchAlwaysUsesAuthenticatedShop(){
  when(db.queryForObject(startsWith("select count(*)"),eq(Long.class),any(Object[].class))).thenReturn(0L);
  var req=new MockHttpServletRequest("GET","/api/factory/stock/balances");
  var response=controller.stock(auth,req,1L,2L,"A","rice",0,25,null);
  assertThat(response.get("totalElements")).isEqualTo(0L);
  verify(db).queryForList(contains("where r.shop_id=?"),eq(10L),eq(1L),eq(2L),eq("A"),eq("rice"),eq("rice"),eq("rice"),eq("rice"),eq(25),eq(0L));
 }
 @Test void unauthenticatedStreamIsRejected(){assertThatThrownBy(()->controller.events(null)).hasMessageContaining("Validated account session");}
}
