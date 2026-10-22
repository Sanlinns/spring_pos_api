package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.factory.rawmaterial.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
@SpringBootTest(classes=RawReceivingBatchSpringPostgresTest.Config.class,properties={"spring.jpa.hibernate.ddl-auto=validate","spring.jpa.open-in-view=false","spring.flyway.baseline-on-migrate=true","spring.flyway.baseline-version=35"})
class RawReceivingCostingReferenceSpringPostgresTest {
 static final String SCHEMA="raw_reference_spring_"+UUID.randomUUID().toString().replace("-","");
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
  try(var c=CostingPostgresTest.connect();var s=c.createStatement()){s.execute("create schema "+SCHEMA);s.execute("set search_path to "+SCHEMA);s.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10);insert into users values(7)");}
  r.add("spring.datasource.url",CostingPostgresTest::url);r.add("spring.datasource.username",()->"postgres");r.add("spring.datasource.password",()->System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  r.add("spring.datasource.hikari.connection-init-sql",()->"set search_path to "+SCHEMA);r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);r.add("spring.jpa.properties.hibernate.default_schema",()->SCHEMA);
 }
 @AfterAll static void cleanup() throws Exception {try(var c=CostingPostgresTest.connect();var s=c.createStatement()){s.execute("drop schema "+SCHEMA+" cascade");}}
 @MockitoBean UserRepository users;@MockitoBean ShopRepository shops;@MockitoBean PhotoStorage photos;
 @Autowired CostingService costing;@Autowired RawMaterialService raw;@Autowired JdbcTemplate db;
 @Test void existingHttpEndpointPersistsAuthenticatedSnapshotAndLaterCostingEditsCannotChangeIt() throws Exception {
  var auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.MYANMAR).build()));
  db.execute("insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'A-01')");
  var input=CostingCalculatorTest.input("containers",2,"weightKg",20,"lossKg",2);
  var draft=costing.create(auth,new CostingDtos.Save("Onions",null,List.of(input)));var source=costing.finalizeSheet(auth,draft.id(),draft.version());
  long material=((Number)raw.saveMaterial(auth,null,new RawMaterialDtos.Material("Raw Material with another name",RawMaterialDtos.Unit.KG,true,null)).get("id")).longValue();
  var save=new RawMaterialDtos.Save(material,"Aung",new BigDecimal("50"),new BigDecimal("50"),new BigDecimal("100"),"MMK","ON-1",1L,1L,LocalDate.of(2026,10,22),null,null,null,null,source.id(),source.items().getFirst().id(),source.version());
  var json=new ObjectMapper().findAndRegisterModules();var request=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(save);request.put("shopId",20);request.putObject("costingSnapshot").put("productName","Forged product");
  var mvc=MockMvcBuilders.standaloneSetup(new RawMaterialController(raw)).setControllerAdvice(new RawMaterialExceptionHandler(),new GlobalExceptionHandler()).build();
  var created=mvc.perform(post("/api/factory/raw-receivings").principal(auth).header("Idempotency-Key","http-costing-reference-create").contentType("application/json").content(json.writeValueAsString(request)))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.shop_id").value(10)).andExpect(jsonPath("$.costingReference.costingSheetId").value(source.id()))
   .andExpect(jsonPath("$.costingReference.snapshot.productName").value("Rice")).andReturn();
  long receiving=json.readTree(created.getResponse().getContentAsString()).path("id").asLong();
  mvc.perform(post("/api/factory/raw-receivings/"+receiving+"/confirm").principal(auth).header("Idempotency-Key","http-costing-reference-confirm").contentType("application/json").content("{\"version\":0}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
  var before=raw.get(auth,receiving);var copy=costing.copy(auth,source.id(),source.version());
  var edited=costing.update(auth,copy.id(),new CostingDtos.Save("Edited reference",copy.version(),List.of(CostingCalculatorTest.input("weightKg",50,"lossKg",3,"purchase",200000))));
  costing.finalizeSheet(auth,edited.id(),edited.version());
  assertThat(raw.get(auth,receiving)).isEqualTo(before);
  assertThat(db.queryForObject("select quantity from factory_raw_balances",BigDecimal.class)).isEqualByComparingTo("50");
  assertThat(db.queryForObject("select count(*) from factory_raw_movements",Long.class)).isEqualTo(1);
  assertThat(db.queryForObject("select count(*) from factory_finished_balances",Long.class)).isZero();
 }
}
