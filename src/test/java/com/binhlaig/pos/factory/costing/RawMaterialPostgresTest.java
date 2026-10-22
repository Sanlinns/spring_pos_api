package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.rawmaterial.*;
import com.binhlaig.pos.factory.rawmaterial.RawMaterialDtos.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.fasterxml.jackson.databind.*;
import jakarta.validation.Validation;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class RawMaterialPostgresTest {
 JdbcTemplate db;TransactionTemplate tx;RawMaterialService service;long material;
 UserRepository users=mock(UserRepository.class);ShopRepository shops=mock(ShopRepository.class);
 String schema="raw_"+UUID.randomUUID().toString().replace("-","");
 Authentication auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
 <T> T run(Supplier<T> work){return tx.execute(t->work.get());}
 @BeforeEach void setup() {
  var ds=new DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  db=new JdbcTemplate(ds);db.execute("create schema "+schema);
  db.execute("create table products(id bigint primary key);create table shops(id bigint primary key);create table users(id bigint primary key);insert into shops values(10),(20);insert into users values(7)");
  Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").load().migrate();
  tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  var mapper=new ObjectMapper().findAndRegisterModules();
  service=new RawMaterialService(db,mapper,users,shops,Validation.buildDefaultValidatorFactory().getValidator(),new RawCostingSourceService(db,mapper,new CostingCalculator()));
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
  db.execute("insert into factory_warehouses(id,shop_id,name) values(1,10,'Main Warehouse'),(2,20,'Other');insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'A-01'),(2,20,2,'Other')");
  material=((Number)run(()->service.saveMaterial(auth,null,new Material("Red Onion Bulk",Unit.KG,true,null))).get("id")).longValue();
 }
 @AfterEach void cleanup(){if(db!=null)db.execute("drop schema "+schema+" cascade");}
 Save request(String actual,String batch,Long version) {return new Save(material,"Aung Trading",new BigDecimal("60.000"),new BigDecimal(actual),new BigDecimal("1200.123456"),"MMK",batch,1L,1L,LocalDate.of(2026,10,22),null,actual.equals("60.000")?null:"Short weight","Two 30 kg bags",version);}
 JsonNode create(String key,String actual,String batch){return run(()->service.create(auth,key,request(actual,batch,null)));}
 JsonNode confirm(long id,String key){return run(()->service.confirm(auth,id,key,new Version(0L)));}
 BigDecimal balance(){return db.queryForObject("select coalesce(sum(quantity),0) from factory_raw_balances",BigDecimal.class);}
 long movements(){return db.queryForObject("select count(*) from factory_raw_movements",Long.class);}
 @Test void acceptanceAndReconciliationAndRetries() {
  var draft=create("create-onions","60.000","ON-20261022-001");long id=draft.path("id").asLong();
  assertThat(balance()).isEqualByComparingTo("0");assertThat(movements()).isZero();
  var done=confirm(id,"confirm-onions");assertThat(balance()).isEqualByComparingTo("60");assertThat(movements()).isEqualTo(1);
  assertThat(confirm(id,"confirm-onions")).isEqualTo(done);
  assertThat(service.get(auth,id)).isEqualTo(done);assertThat(done.path("status").asText()).isEqualTo("CONFIRMED");
  assertThatThrownBy(()->confirm(id,"different-key")).hasMessageContaining("Only draft");
  assertThat(db.queryForObject("select count(*) from factory_finished_balances",Long.class)).isZero();
  assertThat(db.queryForObject("select count(*) from factory_finished_movements",Long.class)).isZero();
 }
 @Test void concurrentConfirmationPostsOnce() throws Exception {
  long id=create("create-concurrent","60.000","A").path("id").asLong();var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
  try {var tasks=new ArrayList<Future<Boolean>>();for(String key:List.of("confirm-first","confirm-second"))tasks.add(pool.submit(()->{gate.await();try{confirm(id,key);return true;}catch(Exception e){return false;}}));gate.countDown();
   assertThat(tasks.get(0).get(15,TimeUnit.SECONDS)^tasks.get(1).get(15,TimeUnit.SECONDS)).isTrue();assertThat(balance()).isEqualByComparingTo("60");assertThat(movements()).isEqualTo(1);
  }finally{pool.shutdownNow();}
 }
 @Test void concurrentSameKeyReturnsSameResult() throws Exception {
  long id=create("create-same-key","60.000","A").path("id").asLong();var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
  try {Callable<JsonNode> task=()->{gate.await();return confirm(id,"confirm-same-key");};var first=pool.submit(task);var second=pool.submit(task);gate.countDown();
   assertThat(first.get(15,TimeUnit.SECONDS)).isEqualTo(second.get(15,TimeUnit.SECONDS));assertThat(balance()).isEqualByComparingTo("60");assertThat(movements()).isEqualTo(1);
  }finally{pool.shutdownNow();}
 }
 @Test void varianceMultiLotAndCancelledDraft() {
  long first=create("create-variance","59.500","A").path("id").asLong();confirm(first,"confirm-variance");
  long second=create("create-otherlot","60.000","B").path("id").asLong();confirm(second,"confirm-otherlot");
  long cancelled=create("create-cancelled","60.000","C").path("id").asLong();run(()->service.cancel(auth,cancelled,new Version(0L)));
  assertThat(balance()).isEqualByComparingTo("119.500");assertThat(movements()).isEqualTo(2);
  assertThat(service.list(auth,"stock",0,20,material,null,null,null,null,null,null).getTotalElements()).isEqualTo(2);
  assertThatThrownBy(()->confirm(cancelled,"confirm-cancelled")).hasMessageContaining("Only draft");
 }
 @Test void staleVersionsAndPayloadMismatchAndImmutability() {
  long id=create("create-stale","60.000","A").path("id").asLong();
  assertThatThrownBy(()->create("create-stale","59.500","A")).hasMessageContaining("different payload");
  run(()->service.update(auth,id,request("59.500","A",0L)));
  assertThatThrownBy(()->confirm(id,"confirm-stale")).hasMessageContaining("changed");
  run(()->service.confirm(auth,id,"confirm-current",new Version(1L)));
  assertThatThrownBy(()->run(()->service.confirm(auth,id,"confirm-current",new Version(2L)))).hasMessageContaining("different payload");
  assertThatThrownBy(()->run(()->service.update(auth,id,request("60.000","A",2L)))).hasMessageContaining("Only draft");
  assertThatThrownBy(()->db.update("delete from factory_raw_movements")).hasMessageContaining("immutable");
 }
 @Test void rollbackLeavesNoStockOrStatusChange() {
  long id=create("create-rollback","60.000","A").path("id").asLong();
  assertThatThrownBy(()->run(()->{service.confirm(auth,id,"confirm-rollback",new Version(0L));throw new IllegalStateException("simulate failure");})).hasMessage("simulate failure");
  assertThat(balance()).isEqualByComparingTo("0");assertThat(movements()).isZero();assertThat(service.get(auth,id).path("status").asText()).isEqualTo("DRAFT");confirm(id,"confirm-rollback");
 }
 @Test void inactivePlacesAndCrossShopMaterialAndHistory() {
  long id=create("create-inactive","60.000","A").path("id").asLong();db.update("update factory_warehouses set active=false where id=1");
  assertThatThrownBy(()->confirm(id,"confirm-inactive")).hasMessageContaining("Active warehouse");
  db.update("update factory_warehouses set active=true where id=1");
  material=db.queryForObject("insert into factory_raw_materials(shop_id,name,unit) values(20,'Other','KG') returning id",Long.class);
  assertThatThrownBy(()->create("create-crossshop","60.000","B")).hasMessageContaining("not found");
  var other=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->service.get(other,id)).hasMessageContaining("not found");
 }
 @Test void invalidQuantitiesDatesAndAuthorization() {
  for(String value:List.of("0","-1","59.1234","1000000000000000000000"))assertThatThrownBy(()->create("invalid-quantity",value,"A")).isInstanceOf(IllegalArgumentException.class);
  var r=request("60.000","A",null);
  var bad=new Save(r.materialId(),r.supplier(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),r.currency(),r.batch(),r.warehouseId(),r.locationId(),r.receivedDate(),r.receivedDate().minusDays(1),null,null,null);
  assertThatThrownBy(()->run(()->service.create(auth,"invalid-date",bad))).hasMessageContaining("date");
  var pcs=run(()->service.saveMaterial(auth,null,new Material("Pieces",Unit.PCS,true,null)));material=((Number)pcs.get("id")).longValue();
  assertThatThrownBy(()->create("invalid-pcs","59.500","A")).hasMessageContaining("PCS");
  assertThatThrownBy(()->service.get(null,1)).hasMessageContaining("Validated account");
  var staff=CostingServiceTest.auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN");assertThatThrownBy(()->service.get(staff,1)).hasMessageContaining("USER account");
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("RETAIL").build()));assertThatThrownBy(()->service.get(auth,1)).hasMessageContaining("Factory owner");
 }
 @Test void litreAndIntegerPiecesAndMaterialVersions() {
  var litre=run(()->service.saveMaterial(auth,null,new Material("Oil",Unit.L,true,null)));material=((Number)litre.get("id")).longValue();
  long id=create("create-litres","59.500","OIL").path("id").asLong();confirm(id,"confirm-litres");
  assertThat(balance()).isEqualByComparingTo("59.500");
  long oil=material;run(()->service.saveMaterial(auth,oil,new Material("Oil renamed",Unit.L,false,0L)));
  assertThatThrownBy(()->run(()->service.saveMaterial(auth,oil,new Material("Oil",Unit.L,true,0L)))).hasMessageContaining("changed");
  assertThatThrownBy(()->create("create-disabled","60.000","B")).hasMessageContaining("Active raw material");
  var pieces=run(()->service.saveMaterial(auth,null,new Material("Bags",Unit.PCS,true,null)));material=((Number)pieces.get("id")).longValue();
  confirm(create("create-pieces","60.000","BAGS").path("id").asLong(),"confirm-pieces");
  assertThat(movements()).isEqualTo(2);
 }
 @Test void crossShopLocationsMissingVarianceAndInvalidKey() {
  var r=request("59.500","A",null);
  var bad=new Save(r.materialId(),r.supplier(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),r.currency(),r.batch(),1L,2L,r.receivedDate(),null,r.varianceReason(),null,null);
  assertThatThrownBy(()->run(()->service.create(auth,"cross-location",bad))).hasMessageContaining("Active warehouse");
  var missing=new Save(r.materialId(),r.supplier(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),r.currency(),r.batch(),1L,1L,r.receivedDate(),null,null,null,null);
  assertThatThrownBy(()->run(()->service.create(auth,"missing-variance",missing))).hasMessageContaining("Variance reason");
  assertThatThrownBy(()->create("short","60.000","A")).hasMessageContaining("Idempotency-Key");
  db.update("update factory_locations set active=false where id=1");assertThatThrownBy(()->create("inactive-location","60.000","A")).hasMessageContaining("Active warehouse");
 }
}
