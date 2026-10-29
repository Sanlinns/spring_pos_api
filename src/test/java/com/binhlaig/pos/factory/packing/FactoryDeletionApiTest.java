package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.factory.deletion.*;
import com.binhlaig.pos.factory.costing.PhotoStorage;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FactoryDeletionApiTest {
 @Test void malformedDeletionCannotReachService() throws Exception {
  var s=mock(FactoryDeletionService.class);var mvc=MockMvcBuilders.standaloneSetup(new FactoryDeletionController(s)).setControllerAdvice(new FactoryDeletionExceptionHandler()).build();
  mvc.perform(delete("/api/factory/deletions/warehouses/1").contentType("application/json").content("{}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));verifyNoInteractions(s);
 }
 @Test void previewAndDeleteExposeStructuredResponses() throws Exception {
  var s=mock(FactoryDeletionService.class);var mvc=MockMvcBuilders.standaloneSetup(new FactoryDeletionController(s)).setControllerAdvice(new FactoryDeletionExceptionHandler()).build();
  when(s.preview(any(),eq("warehouses"),eq(1L),any())).thenReturn(new ObjectMapper().readTree("{\"allowed\":false,\"code\":\"WAREHOUSE_REFERENCED\"}"));
  mvc.perform(get("/api/factory/deletions/warehouses/1/eligibility")).andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(false));
  when(s.delete(any(),eq("warehouses"),eq(1L),any())).thenThrow(new FactoryDeletionService.Failure(HttpStatus.CONFLICT,"WAREHOUSE_REFERENCED","History retained"));
  mvc.perform(delete("/api/factory/deletions/warehouses/1").contentType("application/json").content("{\"version\":0,\"requestId\":\"00000000-0000-0000-0000-000000000001\"}")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WAREHOUSE_REFERENCED"));
 }
 @Test void everyOperationRequiresFactoryAdminBeforeDatabaseAccess(){
  var db=mock(JdbcTemplate.class);var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);var s=new FactoryDeletionService(db,new ObjectMapper(),users,shops,mock(PhotoStorage.class));
  assertThatThrownBy(()->s.preview(null,"warehouses",1,Map.of())).hasMessageContaining("401");
  assertThatThrownBy(()->s.delete(null,"receivings",1,null)).hasMessageContaining("401");
  assertThatThrownBy(()->s.archive(null,1,null,true)).hasMessageContaining("401");
  assertThatThrownBy(()->s.archives(null)).hasMessageContaining("401");
  var p=new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID());var a=new UsernamePasswordAuthenticationToken(p,null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
  var user=User.builder().id(7L).shopId(10L).role(Role.CASHIER).build();when(users.findById(7L)).thenReturn(Optional.of(user));
  assertThatThrownBy(()->s.preview(a,"warehouses",1,Map.of())).hasMessageContaining("FORBIDDEN");user.setRole(Role.ADMIN);
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("RETAIL").build()));
  assertThatThrownBy(()->s.preview(a,"warehouses",1,Map.of())).hasMessageContaining("FORBIDDEN");
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
  var noAuthority=new UsernamePasswordAuthenticationToken(p,null,List.of());assertThatThrownBy(()->s.preview(noAuthority,"warehouses",1,Map.of())).hasMessageContaining("FORBIDDEN");verifyNoInteractions(db);
 }
}
