package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.factory.rawmaterial.*;
import com.binhlaig.pos.factory.rawmaterial.RawReceivingBatchDtos.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Verifies the actual Spring transaction proxies and existing copy/edit/finalize costing API. */
@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
@SpringBootTest(classes=RawReceivingBatchSpringPostgresTest.Config.class,properties={"spring.jpa.hibernate.ddl-auto=validate","spring.jpa.open-in-view=false","spring.flyway.baseline-on-migrate=true","spring.flyway.baseline-version=35"})
class RawReceivingBatchSpringPostgresTest {
 @Configuration(proxyBeanMethods=false)
 @Import({ReceivingPostgresTest.Config.class,RawMaterialService.class,RawCostingSourceService.class,RawReceivingBatchService.class}) static class Config {}
 static final String SCHEMA="raw_batch_spring_"+UUID.randomUUID().toString().replace("-","");
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
  try(var c=CostingPostgresTest.connect();var s=c.createStatement()){s.execute("create schema "+SCHEMA);s.execute("set search_path to "+SCHEMA);s.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10);insert into users values(7)");}
  r.add("spring.datasource.url",CostingPostgresTest::url);r.add("spring.datasource.username",()->"postgres");r.add("spring.datasource.password",()->System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  r.add("spring.datasource.hikari.connection-init-sql",()->"set search_path to "+SCHEMA);r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);r.add("spring.jpa.properties.hibernate.default_schema",()->SCHEMA);
 }
 @AfterAll static void cleanup() throws Exception {try(var c=CostingPostgresTest.connect();var s=c.createStatement()){s.execute("drop schema "+SCHEMA+" cascade");}}
 @MockitoBean UserRepository users;@MockitoBean ShopRepository shops;@MockitoBean PhotoStorage photos;
 @Autowired CostingService costing;@Autowired RawMaterialService raw;@Autowired RawReceivingBatchService batches;@Autowired JdbcTemplate db;
 @Test void realCostingCopyAndEditLeavesConfirmedReceiptImmutableAndReusable() {
  var auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.MYANMAR).build()));
  db.execute("insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'A-01')");
  var input=CostingCalculatorTest.input("containers",2,"weightKg",20,"lossKg",2);
  var draft=costing.create(auth,new CostingDtos.Save("Onions",null,List.of(input)));var source=costing.finalizeSheet(auth,draft.id(),draft.version());
  long material=((Number)raw.saveMaterial(auth,null,new RawMaterialDtos.Material("Onion Bulk",RawMaterialDtos.Unit.KG,true,null)).get("id")).longValue();
  var mapping=batches.map(auth,"map-original-onions",new Mapping(source.id(),source.items().getFirst().id(),material,source.version()));
  var line=new Line(mapping.path("id").asLong(),new BigDecimal("50"),new BigDecimal("5"),new BigDecimal("50"),new BigDecimal("100"),"Aung Trading","ONION-1",1L,1L,LocalDate.of(2026,10,22),null,null,null);
  var receiving=batches.create(auth,"create-real-batch",new Create(source.id(),source.version(),"REAL-TRIP",new BigDecimal("10"),null,List.of(line)));
  long receipt=receiving.path("items").get(0).path("id").asLong();
  var done=batches.transition(auth,receiving.path("id").asLong(),"confirm-real-batch",new Selection(0L,List.of(new ItemVersion(receipt,0L))),true);
  var before=raw.get(auth,receipt);
  var copy=costing.copy(auth,source.id(),source.version());
  var changed=costing.update(auth,copy.id(),new CostingDtos.Save("New reference",copy.version(),List.of(CostingCalculatorTest.input("containers",5,"weightKg",50,"purchase",200000,"lossKg",3))));
  var finalized=costing.finalizeSheet(auth,copy.id(),changed.version());
  var newMapping=batches.map(auth,"map-new-onions",new Mapping(finalized.id(),finalized.items().getFirst().id(),material,finalized.version()));
  assertThat(newMapping.path("id").asLong()).isNotEqualTo(mapping.path("id").asLong());assertThat(raw.get(auth,receipt)).isEqualTo(before);
  assertThat(done.path("confirmed_actual_cost").decimalValue()).isEqualByComparingTo("110");
  assertThat(db.queryForObject("select quantity from factory_raw_balances",BigDecimal.class)).isEqualByComparingTo("50");
  assertThat(db.queryForObject("select count(*) from factory_finished_balances",Long.class)).isZero();
  assertThat(before.path("costing_snapshot").path("referenceQuantity").decimalValue()).isEqualByComparingTo("20");
  assertThat(batches.selectable(auth,finalized.id(),0,20).getContent().getFirst().path("referenceQuantity").decimalValue()).isEqualByComparingTo("50");
 }
}
