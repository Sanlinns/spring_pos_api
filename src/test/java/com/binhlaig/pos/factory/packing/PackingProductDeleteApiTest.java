package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PackingProductDeleteApiTest {
 @Test void invalidIdentityAndMissingVersionsNeverReachService() throws Exception {
  var service=mock(PackingService.class);
  var mvc=MockMvcBuilders.standaloneSetup(new PackingController(service)).setControllerAdvice(new PackingExceptionHandler()).build();
  mvc.perform(delete("/api/factory/packing/products").contentType("application/json").content("{}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  verifyNoInteractions(service);
 }
 @Test void endpointReturnsSuccessAndStructuredConflicts() throws Exception {
  var service=mock(PackingService.class);
  var mvc=MockMvcBuilders.standaloneSetup(new PackingController(service)).setControllerAdvice(new PackingExceptionHandler()).build();
  String body="""
   {"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","productions":[{"id":101,"version":1}]}
  """;
  when(service.deletePackingProduct(any(),any())).thenReturn(new ObjectMapper().readTree("{\"deleted\":true,\"costingItemId\":31}"));
  mvc.perform(delete("/api/factory/packing/products").contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true));
  when(service.deletePackingProduct(any(),any())).thenThrow(new PackingService.Conflict("STALE_VERSION",Map.of("message","Reload product")));
  mvc.perform(delete("/api/factory/packing/products").contentType("application/json").content(body)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
 }
 @Test void authenticationAndFactoryOwnerAuthorizationPrecedeDatabaseAccess(){
  var db=mock(JdbcTemplate.class);var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);
  var service=new PackingService(db,new ObjectMapper(),users,shops);
  assertThatThrownBy(()->service.deletePackingProduct(null,null)).hasMessageContaining("401");
  var principal=new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID());
  var auth=new UsernamePasswordAuthenticationToken(principal,null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
  var user=User.builder().id(7L).shopId(10L).role(Role.CASHIER).build();when(users.findById(7L)).thenReturn(Optional.of(user));
  assertThatThrownBy(()->service.deletePackingProduct(auth,null)).hasMessageContaining("403");
  user.setRole(Role.ADMIN);when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("RETAIL").build()));
  assertThatThrownBy(()->service.deletePackingProduct(auth,null)).hasMessageContaining("403");
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
  var noAuthority=new UsernamePasswordAuthenticationToken(principal,null,List.of());
  assertThatThrownBy(()->service.deletePackingProduct(noAuthority,null)).hasMessageContaining("403");
  verifyNoInteractions(db);
 }
}
