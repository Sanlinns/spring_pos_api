package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FactoryStockController.class)
@Import({SecurityConfig.class,JwtAuthFilter.class})
class FactoryStockSecurityTest {
 @Autowired MockMvc mvc;
 @MockitoBean JdbcTemplate db;@MockitoBean SessionStore liveSessions;
 @MockitoBean JwtService jwt;@MockitoBean UserRepository users;@MockitoBean StaffRepository staff;
 @MockitoBean ShopRepository shops;@MockitoBean AdminUserRepository admins;@MockitoBean SessionService accessSessions;
 @Test void anonymousAndQueryStringTokensCannotAuthenticateStockOrEvents() throws Exception {
  mvc.perform(get("/api/factory/stock/events")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/factory/stock/events").param("access_token","fake")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/factory/stock/balances")).andExpect(status().isUnauthorized());verifyNoInteractions(db,liveSessions);
 }
 @Test void bearerSessionSurvivesSseAsyncCompletionWithoutExposingTokens() throws Exception {
  UUID id=UUID.randomUUID();User owner=User.builder().id(7L).shopId(10L).role(Role.ADMIN).build();
  when(jwt.extractUsername("header-only-test-token")).thenReturn("7");when(jwt.extractTokenType("header-only-test-token")).thenReturn("USER");when(jwt.extractSessionId("header-only-test-token")).thenReturn(id.toString());
  when(users.findById(7L)).thenReturn(Optional.of(owner));when(jwt.isTokenValid("header-only-test-token",owner)).thenReturn(true);
  when(accessSessions.validAccess("header-only-test-token","USER",7L,10L)).thenReturn(true);
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).status(ShopStatus.ACTIVE).businessType("FACTORY").build()));
  when(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",Boolean.class,10L)).thenReturn(true);
  when(db.queryForObject("select coalesce((select version from factory_stock_revisions where shop_id=?),0)",Long.class,10L)).thenReturn(4L);
  var session=new SessionStore.Session(id,"USER",7L,10L,null,null,"never-expose-refresh-hash",OffsetDateTime.now().plusMinutes(30),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);
  when(liveSessions.find(id)).thenReturn(Optional.of(session),Optional.empty());
  var request=mvc.perform(get("/api/factory/stock/events").header("Authorization","Bearer header-only-test-token").accept("text/event-stream"))
    .andExpect(request().asyncStarted()).andReturn();request.getAsyncResult(3000);
  var result=mvc.perform(asyncDispatch(request)).andExpect(status().isOk()).andReturn();
  assertThat(result.getResponse().getContentAsString()).contains("event:refresh","fullRefresh").doesNotContain("header-only-test-token","never-expose-refresh-hash");
 }
}
