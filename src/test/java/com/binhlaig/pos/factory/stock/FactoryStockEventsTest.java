package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.auth.session.SessionStore;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FactoryStockEventsTest {
 JdbcTemplate db=mock(JdbcTemplate.class);SessionStore sessions=mock(SessionStore.class);
 AccountPrincipal p=new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID());
 SessionStore.Session session(long account,long shop,boolean active) {
  return new SessionStore.Session(p.sessionId(),"USER",account,shop,null,null,"never-exposed",OffsetDateTime.now().plusMinutes(active?30:-1),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);
 }
 @Test void accountShopAndExpiryMustAllMatch() {
  assertThat(FactoryStockEvents.matches(p,session(7,10,true))).isTrue();
  assertThat(FactoryStockEvents.matches(p,session(8,10,true))).isFalse();
  assertThat(FactoryStockEvents.matches(p,session(7,20,true))).isFalse();
  assertThat(FactoryStockEvents.matches(p,session(7,10,false))).isFalse();
  assertThat(FactoryStockEvents.matches(new AccountPrincipal(AccountPrincipal.AccountType.STAFF,7L,10L,p.sessionId()),session(7,10,true))).isFalse();
  when(sessions.find(p.sessionId())).thenReturn(Optional.of(session(8,10,true)));
  assertThatThrownBy(()->new FactoryStockEvents(db,sessions).open(p)).hasMessageContaining("Active matching account session");
 }
 @Test void committedRevisionChangeSignalsRefetchWithoutSendingInventoryData() throws Exception {
  when(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",Boolean.class,10L)).thenReturn(true);
  when(db.queryForObject("select coalesce((select version from factory_stock_revisions where shop_id=?),0)",Long.class,10L)).thenReturn(12L,13L);
  when(sessions.find(p.sessionId())).thenReturn(Optional.of(session(7,10,true)),Optional.of(session(7,10,true)),Optional.empty());
  var mvc=MockMvcBuilders.standaloneSetup(new FactoryStockController(db,sessions)).build();
  var result=mvc.perform(get("/api/factory/stock/events").principal(new UsernamePasswordAuthenticationToken(p,null,List.of())).accept("text/event-stream")).andExpect(request().asyncStarted()).andReturn();
  result.getAsyncResult(3000);String body=mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertThat(body).contains("event:stock-change","id:13","refetch").doesNotContain("quantity","never-exposed");
 }
 @Test void everyReconnectRequestsAuthoritativeFullRefreshAndRechecksSession() throws Exception {
  when(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",Boolean.class,10L)).thenReturn(true);
  when(db.queryForObject("select coalesce((select version from factory_stock_revisions where shop_id=?),0)",Long.class,10L)).thenReturn(12L);
  when(sessions.find(p.sessionId())).thenReturn(Optional.of(session(7,10,true)),Optional.empty());
  var auth=new UsernamePasswordAuthenticationToken(p,null,List.of());
  var mvc=MockMvcBuilders.standaloneSetup(new FactoryStockController(db,sessions)).build();
  var result=mvc.perform(get("/api/factory/stock/events").principal(auth).header("Last-Event-ID","999999").accept("text/event-stream"))
    .andExpect(request().asyncStarted()).andReturn();
  result.getAsyncResult(3000);
  String body=mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertThat(body).contains("event:refresh","id:12","fullRefresh").doesNotContain("never-exposed","access_token","quantity");
  verify(sessions,atLeast(2)).find(p.sessionId());
 }
}
