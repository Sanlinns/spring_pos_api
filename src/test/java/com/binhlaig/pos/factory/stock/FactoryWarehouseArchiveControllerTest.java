package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FactoryWarehouseArchiveControllerTest {
 JdbcTemplate db=mock(JdbcTemplate.class); UserRepository users=mock(UserRepository.class); ShopRepository shops=mock(ShopRepository.class);
 FactoryWarehouseArchiveController controller=new FactoryWarehouseArchiveController(db,users,shops);
 MockMvc mvc=MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
 UsernamePasswordAuthenticationToken auth=auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
 static UsernamePasswordAuthenticationToken auth(AccountPrincipal.AccountType type,long shop,String role) {
  return new UsernamePasswordAuthenticationToken(new AccountPrincipal(type,7L,shop,UUID.randomUUID()),null,List.of(new SimpleGrantedAuthority(role)));
 }
 static final String KEY="{\"stockKind\":\"BULK\",\"itemId\":3,\"sourceVersion\":4,\"warehouseId\":1,\"locationId\":2,\"batch\":\" fg:a \"}";
 @BeforeEach void setup() {
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
  when(db.queryForObject("select upper(trim(?))",String.class," fg:a ")).thenReturn("FG:A");
 }
 @Test void ownerAuthorization() throws Exception {
  mvc.perform(get("/api/factory/warehouse/archives")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/factory/warehouse/archives").principal(auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"))).andExpect(status().isForbidden());
  mvc.perform(get("/api/factory/warehouse/archives").principal(auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER"))).andExpect(status().isForbidden());
  mvc.perform(get("/api/factory/warehouse/archives").principal(auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN"))).andExpect(status().isUnauthorized());
  verifyNoInteractions(db);
 }
 @Test void rejectsForeignOrMissingSourceWithoutWriting() throws Exception {
  mvc.perform(post("/api/factory/warehouse/archives").principal(auth).contentType("application/json")
   .content("{\"key\":"+KEY+",\"name\":\"Rice\",\"reason\":\"Old\"}" )).andExpect(status().isNotFound());
  verify(db).queryForObject(contains("stock_kind='BULK'"),eq(Boolean.class),eq(10L),eq(3L),eq(4L),eq(1L),eq(2L),eq("FG:A"));
  verify(db,never()).update(anyString(),any(Object[].class));
 }
 @Test void validationAndIdempotentRestoreContract() throws Exception {
  mvc.perform(post("/api/factory/warehouse/archives").principal(auth).contentType("application/json").content("{\"key\":"+KEY+",\"name\":\"Rice\",\"reason\":\" \"}")).andExpect(status().isBadRequest());
  for(int i=0;i<2;i++) mvc.perform(delete("/api/factory/warehouse/archives").principal(auth).contentType("application/json").content(KEY)).andExpect(status().isOk()).andExpect(content().json("{\"archived\":false}"));
  verify(db,times(2)).update(startsWith("delete from factory_warehouse_archives"),eq(10L),eq("BULK"),eq(3L),eq(4L),eq(1L),eq(2L),eq("FG:A"));
 }
 @Test void databaseErrorsAreSanitized() throws Exception {
  when(db.query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),eq(10L))).thenThrow(new org.springframework.dao.DataIntegrityViolationException("secret SQL"));
  mvc.perform(get("/api/factory/warehouse/archives").principal(auth)).andExpect(status().isInternalServerError()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret SQL"))));
 }
 @Test void canonicalPostAndArrayContract() throws Exception {
  when(db.queryForObject(startsWith("select exists(select 1 from factory_receivings"),eq(Boolean.class),any(Object[].class))).thenReturn(true);
  var row=new FactoryWarehouseArchiveController.ArchivedRow(new FactoryWarehouseArchiveController.Key("BULK",3L,4L,1L,2L,"FG:A"),"Rice","Old",java.time.Instant.parse("2026-10-28T10:00:00Z"));
  when(db.query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),any(Object[].class))).thenReturn(List.of(row));
  mvc.perform(post("/api/factory/warehouse/archives").principal(auth).contentType("application/json").content("{\"key\":"+KEY+",\"name\":\"Rice\",\"reason\":\"Old\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.key.batch").value("FG:A")).andExpect(jsonPath("$.archivedAt").value("2026-10-28T10:00:00Z")).andExpect(jsonPath("$.reason").value("Old"));
  mvc.perform(get("/api/factory/warehouse/archives").principal(auth)).andExpect(status().isOk()).andExpect(jsonPath("$[0].key.sourceVersion").value(4));
 }
 @Test void invalidIdentitiesAreRejected() throws Exception {
  for(String bad:List.of(KEY.replace("BULK","RAW"),KEY.replace("\"itemId\":3","\"itemId\":0"),KEY.replace("\"sourceVersion\":4","\"sourceVersion\":-1"),KEY.replace("\"locationId\":2","\"locationId\":0"),KEY.replace(" fg:a ","x".repeat(101))))
   mvc.perform(delete("/api/factory/warehouse/archives").principal(auth).contentType("application/json").content(bad)).andExpect(status().isBadRequest());
  verifyNoInteractions(db);
 }}
