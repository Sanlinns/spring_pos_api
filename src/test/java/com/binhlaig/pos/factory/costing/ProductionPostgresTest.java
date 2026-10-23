package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.production.*;
import com.binhlaig.pos.factory.production.ProductionDtos.*;
import com.binhlaig.pos.factory.receiving.*;
import com.binhlaig.pos.factory.stock.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.modules.product.Product;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.core.Authentication;
import java.sql.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
@SpringBootTest(classes=ProductionPostgresTest.Config.class,properties={"spring.jpa.hibernate.ddl-auto=validate","spring.jpa.open-in-view=false","spring.flyway.baseline-on-migrate=true","spring.flyway.baseline-version=35"})
class ProductionPostgresTest {
 @Configuration(proxyBeanMethods=false) @EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
 @EntityScan(basePackageClasses=CostingSheet.class) @EnableJpaRepositories(basePackageClasses=CostingRepository.class)
 @Import({CostingService.class,CostingCalculator.class,ReceivingService.class,ProductionService.class,FactoryStockService.class}) static class Config {}
 static final String SCHEMA="production_"+UUID.randomUUID().toString().replace("-","");
 static Connection connect() throws SQLException{return DriverManager.getConnection(CostingPostgresTest.url(),"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));}
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
  try(var c=connect();var s=c.createStatement()) {s.execute("CREATE SCHEMA "+SCHEMA);s.execute("SET search_path TO "+SCHEMA);s.execute("CREATE TABLE products(id bigint PRIMARY KEY,shop_id bigint,product_name text,barcode text,deleted_at timestamptz,available_for_sale boolean default true);CREATE TABLE shops(id bigint PRIMARY KEY,business_type text);CREATE TABLE users(id bigint PRIMARY KEY);INSERT INTO shops VALUES(10,'FACTORY'),(20,'FACTORY');INSERT INTO users VALUES(7)");}
  r.add("spring.datasource.url",CostingPostgresTest::url);r.add("spring.datasource.username",()->"postgres");r.add("spring.datasource.password",()->System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  r.add("spring.datasource.hikari.connection-init-sql",()->"SET search_path TO "+SCHEMA);r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);r.add("spring.jpa.properties.hibernate.default_schema",()->SCHEMA);
 }
 @AfterAll static void cleanup() throws Exception{try(var c=connect();var s=c.createStatement()){s.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}}
 @Autowired ProductionService production;@Autowired ReceivingService receiving;@Autowired CostingService costing;@Autowired FactoryStockService stock;@Autowired JdbcTemplate db;@Autowired PlatformTransactionManager transactions;@Autowired ObjectMapper json;
 @MockitoBean UserRepository users;@MockitoBean ShopRepository shops;@MockitoBean PhotoStorage photos;
 Authentication auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN"),other=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
 CostingDtos.Sheet source;long warehouse,location,receivingId;
 @BeforeEach void setup(){
  db.execute("TRUNCATE factory_costing_sheets,factory_warehouses,factory_receiving_idempotency,factory_production_idempotency,products CASCADE");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.MYANMAR).build()));
  warehouse=((Number)receiving.warehouse(auth,null,new ReceivingDtos.Place("Main",true)).get("id")).longValue();
  location=((Number)receiving.location(auth,warehouse,null,new ReceivingDtos.Place("Shelf",true)).get("id")).longValue();
  seed();
 }
 void seed(Object... changes){
  var draft=costing.create(auth,new CostingDtos.Save("Rice",null,List.of(CostingCalculatorTest.input(changes))));source=costing.finalizeSheet(auth,draft.id(),draft.version());
  var receipt=receiving.create(auth,"production-bulk-"+source.id(),new ReceivingDtos.Save(source.id(),source.items().getFirst().id(),source.version(),null,null,null,"BULK-A",warehouse,location,LocalDate.of(2026,10,23),null,"",ReceivingDtos.StockKind.BULK,new BigDecimal("5")));
  receivingId=receipt.path("id").asLong();receiving.confirm(auth,receivingId,"production-receive-"+source.id(),new ReceivingDtos.Version(0L,ReceivingDtos.StockKind.BULK));
 }
 Save request(String count,String output,String waste,String reason,Long version,String batch){return new Save(source.id(),source.items().getFirst().id(),source.version(),warehouse,location,"BULK-A",new BigDecimal(count),output==null?null:new BigDecimal(output),waste==null?null:new BigDecimal(waste),reason,batch,LocalDate.of(2026,10,23),"U Hlaing","",version);}
 Save standard(){return request("1","17","1.5","Sorting loss",null,"FG-A");}
 JsonNode create(){return production.create(auth,"production-create",standard());}
 BigDecimal bulk(){return db.queryForObject("select quantity from factory_bulk_balances where item_id=?",BigDecimal.class,source.items().getFirst().id());}
 BigDecimal finished(){return db.queryForObject("select coalesce(sum(quantity),0) from factory_finished_balances",BigDecimal.class);}
 long count(String table){return db.queryForObject("select count(*) from "+table,Long.class);}
 long revision(){return db.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class);}
 @Test void draftCreateReopenUpdateCancelPreserveStockAndSourceIdentity(){
  long before=revision();var draft=production.create(auth,"production-empty",request("1",null,null,null,null,"FG-A"));long id=draft.path("id").asLong();
  assertThat(production.get(auth,id)).isEqualTo(draft);assertThat(draft.path("actualOutputQuantity").isNull()).isTrue();assertThat(draft.path("expectedOutputQuantity").asText()).isEqualTo("18");
  assertThatThrownBy(()->production.confirm(auth,id,"production-empty-confirm",new Version(0L))).hasMessageContaining("Actual output and waste");
  var saved=production.update(auth,id,request("1","17","1.5","Sorting loss",0L,"FG-B"));assertThat(saved.path("version").asLong()).isEqualTo(1);
  assertThat(saved.path("snapshot")).isEqualTo(draft.path("snapshot"));
  assertThatThrownBy(()->production.update(auth,id,request("1","17","1.5","Sorting loss",0L,"FG-B"))).hasMessageContaining("changed");
  var changed=new Save(source.id(),source.items().getFirst().id(),source.version(),warehouse,location,"OTHER",BigDecimal.ONE,null,null,null,"FG",LocalDate.now(),"",null,1L);
  assertThatThrownBy(()->production.update(auth,id,changed)).hasMessageContaining("identity cannot change");
  production.cancel(auth,id,new Version(1L));assertThatThrownBy(()->production.update(auth,id,request("1",null,null,null,2L,"FG"))).hasMessageContaining("Only draft");
  assertThat(bulk()).isEqualByComparingTo("50");assertThat(finished()).isZero();assertThat(count("factory_production_consumptions")).isZero();assertThat(revision()).isEqualTo(before);
 }
 @Test void confirmConsumesTenProducesSeventeenAndRetriesExactlyOnce() throws Exception {
  var draft=create();long id=draft.path("id").asLong();assertThat(production.create(auth,"production-create",standard())).isEqualTo(draft);
  assertThatThrownBy(()->production.create(auth,"production-create",request("2","34","3","Sorting loss",null,"FG-A"))).hasMessageContaining("different payload");
  var done=production.confirm(auth,id,"production-confirm",new Version(0L));
  assertThat(bulk()).isEqualByComparingTo("40");assertThat(finished()).isEqualByComparingTo("17");
  assertThat(done.path("actualWasteQuantity").asText()).isEqualTo("1.5");assertThat(done.path("variance").asText()).isEqualTo("-1");
  assertThat(production.confirm(auth,id,"production-confirm",new Version(0L))).isEqualTo(done);
  assertThatThrownBy(()->production.confirm(auth,id,"production-confirm",new Version(1L))).hasMessageContaining("different payload");
  assertThatThrownBy(()->production.confirm(auth,id,"production-other-key",new Version(1L))).hasMessageContaining("Only draft");
  assertThatThrownBy(()->production.cancel(auth,id,new Version(1L))).hasMessageContaining("Only draft");
  assertThat(count("factory_production_consumptions")).isEqualTo(1);assertThat(count("factory_production_outputs")).isEqualTo(1);assertThat(count("factory_receivings")).isEqualTo(1);
  var balances=receiving.bulkBalances(auth).getFirst();assertThat(balances.get("received_quantity")).isEqualTo("50");assertThat(balances.get("production_consumed_quantity")).isEqualTo("10");assertThat(balances.get("remaining_quantity")).isEqualTo("40");
  assertThat(receiving.bulkMovements(auth,0,50).getContent()).extracting(x->x.get("type")).containsExactlyInAnyOrder("BULK_IN","PRODUCTION_CONSUMPTION");
  assertThat(production.history(auth,0,20,Status.CONFIRMED,LocalDate.of(2026,10,23),LocalDate.of(2026,10,23),done.path("barcode").asText(),"FG-A").getTotalElements()).isEqualTo(1);
  java.nio.file.Files.writeString(java.nio.file.Path.of("target/production-response.example.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(done));
 }
 @Test void missingReasonInvalidMassBalanceAndInsufficientStockRejectWithoutMutation(){
  assertThatThrownBy(()->production.create(auth,"production-no-reason",request("1","17","1.5",null,null,"FG"))).hasMessageContaining("Variance reason");
  assertThatThrownBy(()->production.create(auth,"production-invalid-mass",request("1","17","1","loss",null,"FG"))).hasMessageContaining("must equal");
  assertThatThrownBy(()->production.create(auth,"production-fractional",request("1","17.5","1.25","loss",null,"FG"))).hasMessageContaining("whole number");
  var draft=production.create(auth,"production-too-much",request("6","108","6",null,null,"FG"));
  assertThatThrownBy(()->production.confirm(auth,draft.path("id").asLong(),"production-insufficient",new Version(0L))).hasMessageContaining("Insufficient Bulk");
  assertThat(bulk()).isEqualByComparingTo("50");assertThat(finished()).isZero();
 }
 @Test void countCartonBasisAndDecimalMeasuredConversions(){
  seed("productType","COUNT","containers",2,"unitsPerContainer",24,"containerName","carton","unitName","bottle","packGrams",1,"lossKg",0,"purchase",48000);
  var draft=production.create(auth,"production-count",request("1","24","0",null,null,"COUNT-FG"));
  assertThat(draft.path("expectedOutputQuantity").asText()).isEqualTo("24");production.confirm(auth,draft.path("id").asLong(),"production-count-confirm",new Version(0L));
  assertThat(bulk()).isEqualByComparingTo("96");
  seed("productType","VOLUME","weightKg",new BigDecimal("1.25"),"containers",2,"lossKg",0,"packGrams",125);
  draft=production.create(auth,"production-volume",request("1","5","0",null,null,"VOLUME-FG"));
  assertThat(draft.path("consumedBaseQuantity").asText()).isEqualTo("0.625");assertThat(draft.path("outputPackageBaseQuantity").asText()).isEqualTo("0.125");
  production.confirm(auth,draft.path("id").asLong(),"production-volume-confirm",new Version(0L));assertThat(bulk()).isEqualByComparingTo("2.5");
 }
 @Test void concurrentSameKeyAndDifferentKeysCannotDoubleConfirm() throws Exception {
  var draft=create();long id=draft.path("id").asLong();var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {Callable<JsonNode> task=()->{gate.await();return production.confirm(auth,id,"production-concurrent",new Version(0L));};var a=pool.submit(task);var b=pool.submit(task);gate.countDown();assertThat(a.get(20,TimeUnit.SECONDS)).isEqualTo(b.get(20,TimeUnit.SECONDS));}finally{pool.shutdownNow();}
  assertThat(bulk()).isEqualByComparingTo("40");assertThat(count("factory_production_outputs")).isEqualTo(1);
  assertThatThrownBy(()->production.confirm(auth,id,"production-concurrent-other",new Version(0L))).hasMessageContaining("Only draft");
 }
 @Test void simultaneousDifferentConfirmKeysForOneJobHaveOneWinner() throws Exception {
  var draft=create();long id=draft.path("id").asLong();var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {List<Future<Boolean>> futures=new ArrayList<>();for(String key:List.of("production-key-one","production-key-two"))futures.add(pool.submit(()->{gate.await();try{production.confirm(auth,id,key,new Version(0L));return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}}));gate.countDown();assertThat(List.of(futures.get(0).get(20,TimeUnit.SECONDS),futures.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);}finally{pool.shutdownNow();}
  assertThat(bulk()).isEqualByComparingTo("40");assertThat(finished()).isEqualByComparingTo("17");assertThat(count("factory_production_outputs")).isEqualTo(1);
 }
 @Test void concurrentJobsCannotOverspendTheSameBalance() throws Exception {
  var one=production.create(auth,"production-job-one",request("3","54","3",null,null,"FG-ONE"));var two=production.create(auth,"production-job-two",request("3","54","3",null,null,"FG-TWO"));
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {List<Future<Boolean>> futures=new ArrayList<>();for(var job:List.of(one,two))futures.add(pool.submit(()->{gate.await();try{production.confirm(auth,job.path("id").asLong(),"production-job-confirm-"+job.path("id").asLong(),new Version(0L));return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}}));gate.countDown();assertThat(List.of(futures.get(0).get(20,TimeUnit.SECONDS),futures.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);}finally{pool.shutdownNow();}
  assertThat(bulk()).isEqualByComparingTo("20");assertThat(finished()).isEqualByComparingTo("54");
 }
 @Test void failureAfterBothBalanceUpdatesRollsBackEverythingIncludingEvents(){
  var draft=create();long id=draft.path("id").asLong();long before=revision(),events=count("factory_stock_events");
  db.execute("create function production_test_failure() returns trigger language plpgsql as $$ begin if NEW.status='CONFIRMED' then raise exception 'injected failure'; end if; return NEW; end $$");db.execute("create trigger production_test_failure before update on factory_productions for each row execute function production_test_failure()");
  try{assertThatThrownBy(()->production.confirm(auth,id,"production-rollback",new Version(0L))).hasMessageContaining("injected failure");}finally{db.execute("drop trigger production_test_failure on factory_productions");db.execute("drop function production_test_failure()");}
  assertThat(bulk()).isEqualByComparingTo("50");assertThat(finished()).isZero();assertThat(count("factory_production_consumptions")).isZero();assertThat(count("factory_production_outputs")).isZero();assertThat(revision()).isEqualTo(before);assertThat(count("factory_stock_events")).isEqualTo(events);
  assertThat(production.get(auth,id).path("status").asText()).isEqualTo("DRAFT");production.confirm(auth,id,"production-rollback",new Version(0L));assertThat(revision()).isEqualTo(before+2);
 }
 @Test void eventRevisionIsVisibleToAnotherConnectionOnlyAfterProductionCommit(){
  var draft=create();long id=draft.path("id").asLong(),before=revision();
  var observer=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+SCHEMA,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD","")));
  new TransactionTemplate(transactions).executeWithoutResult(t->{production.confirm(auth,id,"production-observer",new Version(0L));assertThat(observer.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(before);assertThat(observer.queryForObject("select quantity from factory_bulk_balances",BigDecimal.class)).isEqualByComparingTo("50");});
  assertThat(observer.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(before+2);
  assertThat(observer.queryForObject("select quantity from factory_bulk_balances",BigDecimal.class)).isEqualByComparingTo("40");
 }
 @Test void onlyConfirmedBulkInventoryAndOwnerSessionsAreAccepted(){
  var standard=standard();var unknown=new Save(standard.costingSheetId(),standard.costingItemId(),standard.sourceVersion(),warehouse,location,"NOT-CONFIRMED",BigDecimal.ONE,null,null,null,"FG",LocalDate.now(),"",null,null);
  assertThatThrownBy(()->production.create(auth,"production-missing-bulk",unknown)).hasMessageContaining("Confirmed same-shop Bulk");
  for(var denied:List.of(CostingServiceTest.auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"),CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER")))assertThatThrownBy(()->production.create(denied,"production-denied-role",standard)).hasMessageContaining("403");
 }
 @Test void sourceWarehouseAndProductionCannotCrossShops(){
  var draft=create();long id=draft.path("id").asLong();assertThatThrownBy(()->production.get(null,id)).hasMessageContaining("401");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->production.get(other,id)).hasMessageContaining("404");assertThatThrownBy(()->production.confirm(other,id,"production-cross-shop",new Version(0L))).hasMessageContaining("404");assertThatThrownBy(()->production.create(other,"production-foreign-source",standard())).hasMessageContaining("same-shop");assertThat(production.history(other,0,20,null,null,null,null,null).getTotalElements()).isZero();
  db.update("insert into factory_warehouses(id,shop_id,name) values(900001,20,'Other')");db.update("insert into factory_locations(id,shop_id,warehouse_id,name) values(900001,20,900001,'Other shelf')");
  var foreign=new Save(source.id(),source.items().getFirst().id(),source.version(),900001L,900001L,"BULK-A",BigDecimal.ONE,null,null,null,"FG",LocalDate.now(),"",null,null);
  assertThatThrownBy(()->production.create(other,"production-foreign-basis",foreign)).hasMessageContaining("Confirmed same-shop Bulk");
 }
 @Test void producedGoodsUseExistingPosMappingAndCheckoutDeduction(){
  var draft=create();long id=draft.path("id").asLong();production.confirm(auth,id,"production-pos-confirm",new Version(0L));
  db.update("insert into products(id,shop_id,product_name,barcode) values(1,10,'Rice','POS-RICE')");
  var controller=new FactoryStockController(db,mock(com.binhlaig.pos.auth.session.SessionStore.class));
  new TransactionTemplate(transactions).executeWithoutResult(t->controller.map(auth,1,new FactoryStockController.Mapping(null,BigDecimal.ONE,"pack","WAREHOUSE",id)));
  var product=Product.builder().id(1L).shopId(10L).build();
  new TransactionTemplate(transactions).executeWithoutResult(t->{stock.lockForProducts(10,List.of(1L));assertThat(stock.sell(product,new BigDecimal("3"),"POS:production:0")).isTrue();});
  assertThat(finished()).isEqualByComparingTo("14");assertThat(bulk()).isEqualByComparingTo("40");
  var sale=db.queryForMap("select receiving_id,production_id,quantity from factory_sale_movements");assertThat(sale.get("receiving_id")).isNull();assertThat(sale.get("production_id")).isEqualTo(id);
  var req=new org.springframework.mock.web.MockHttpServletRequest("GET","/api/factory/stock/balances");
  var balances=(List<Map<String,Object>>)controller.stock(auth,req,null,null,null,"",0,50,null).get("content");assertThat(balances).hasSize(1);assertThat(balances.getFirst().get("produced_quantity")).isEqualTo("17");assertThat(balances.getFirst().get("sold_quantity")).isEqualTo("3");assertThat(balances.getFirst().get("remaining_quantity")).isEqualTo("14");assertThat(balances.getFirst().get("received_quantity")).isEqualTo("0");
  req=new org.springframework.mock.web.MockHttpServletRequest("GET","/api/factory/stock/history");var history=(List<Map<String,Object>>)controller.stock(auth,req,null,null,null,"",0,50,null).get("content");assertThat(history).extracting(x->x.get("type")).containsExactlyInAnyOrder("PRODUCTION_IN","SALE_OUT");
  assertThat(((List<?>)controller.mappings(auth,0,50).get("content"))).hasSize(1);
  assertThatThrownBy(()->db.update("update factory_productions set actual_output_quantity=18 where id=?",id)).hasMessageContaining("immutable");
 }
}
