package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.production.*;
import com.binhlaig.pos.factory.production.ProductionDtos.*;
import com.binhlaig.pos.factory.receiving.*;
import com.binhlaig.pos.factory.stock.*;
import com.binhlaig.pos.factory.packing.PackingService;
import com.binhlaig.pos.factory.dispatch.DispatchService;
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
 @Import({CostingService.class,CostingCalculator.class,ReceivingService.class,ProductionService.class,FactoryStockService.class,PackingService.class,DispatchService.class}) static class Config {}
 static final String SCHEMA="production_"+UUID.randomUUID().toString().replace("-","");
 static Connection connect() throws SQLException{return DriverManager.getConnection(CostingPostgresTest.url(),"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));}
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
  try(var c=connect();var s=c.createStatement()) {s.execute("CREATE SCHEMA "+SCHEMA);s.execute("SET search_path TO "+SCHEMA);s.execute("CREATE TABLE products(id bigint PRIMARY KEY,shop_id bigint,product_name text,barcode text,deleted_at timestamptz,available_for_sale boolean default true);CREATE TABLE shops(id bigint PRIMARY KEY,business_type text);CREATE TABLE users(id bigint PRIMARY KEY);INSERT INTO shops VALUES(10,'FACTORY'),(20,'FACTORY');INSERT INTO users VALUES(7)");}
  r.add("spring.datasource.url",CostingPostgresTest::url);r.add("spring.datasource.username",()->"postgres");r.add("spring.datasource.password",()->System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  r.add("spring.datasource.hikari.connection-init-sql",()->"SET search_path TO "+SCHEMA);r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);r.add("spring.jpa.properties.hibernate.default_schema",()->SCHEMA);
 }
 @AfterAll static void cleanup() throws Exception{try(var c=connect();var s=c.createStatement()){s.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}}
 @Autowired ProductionService production;@Autowired ReceivingService receiving;@Autowired CostingService costing;@Autowired FactoryStockService stock;@Autowired JdbcTemplate db;@Autowired PlatformTransactionManager transactions;@Autowired ObjectMapper json;
 @Autowired PackingService packing;
 @Autowired DispatchService dispatch;
 @MockitoBean UserRepository users;@MockitoBean ShopRepository shops;@MockitoBean PhotoStorage photos;
 Authentication auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN"),other=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
 CostingDtos.Sheet source;long warehouse,location,receivingId;
 @BeforeEach void setup(){
  db.execute("TRUNCATE factory_dispatch_idempotency,factory_orders,factory_customers,factory_order_idempotency,factory_costing_sheets,factory_warehouses,factory_receiving_idempotency,factory_production_idempotency,products CASCADE");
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

 // Packing exercises real confirmed Production, Flyway, Spring transactions and PostgreSQL locks.
 JsonNode packed(String batch){
  var d=production.create(auth,"packing-production-"+UUID.randomUUID(),request("1","17","1.5","loss",null,batch));
  return production.confirm(auth,d.path("id").asLong(),"packing-production-confirm-"+d.path("id").asLong(),new Version(0L));
 }
 com.fasterxml.jackson.databind.node.ObjectNode version(long value){return json.createObjectNode().put("version",value);}
 JsonNode customer(String code){return packing.saveCustomer(auth,null,new PackingService.Customer("SHOP",code,"Destination","09123","Yangon",true,null));}
 List<JsonNode> packingProducts(){return (List<JsonNode>)((Map<?,?>)packing.products(auth,"",null,null,null,null,0,100)).get("content");}
 com.fasterxml.jackson.databind.node.ObjectNode orderRequest(String quantity){
  var c=customer(null);var r=json.createObjectNode();r.put("buyerId",c.path("id").asText());r.put("deliveryDate","2026-11-01");r.put("phone","09123");r.put("address","Yangon");r.put("note","Delivery");
  var line=packingProducts().getFirst().deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)line).put("quantity",quantity);r.putArray("lines").add(line);return r;
 }
 UUID orderId(JsonNode n){return UUID.fromString(n.path("id").asText());}
 BigDecimal reserved(){return db.queryForObject("select coalesce(sum(reserved_quantity),0) from factory_finished_balances",BigDecimal.class);}
 @Test void packingCustomerNormalizationDuplicatesCodesAndIsolation(){
  var c=customer(" shop-123 ");assertThat(c.path("code").asText()).isEqualTo("SHOP-123");
  assertThatThrownBy(()->customer("SHOP-123")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  var generated=customer(null);assertThat(generated.path("code").asText()).matches("CU-[A-F0-9]{32}");assertThat(customer(null).path("code")).isNotEqualTo(generated.path("code"));
  assertThatThrownBy(()->customer("FC-1-1")).isInstanceOf(IllegalArgumentException.class);
  assertThat(((Map<?,?>)packing.customers(auth,"09123",true,0,20)).get("totalElements")).isEqualTo(3L);
  var updated=packing.saveCustomer(auth,orderId(c),new PackingService.Customer("CUSTOMER","shop-123","Renamed","09","Mandalay",false,0L));assertThat(updated.path("version").asLong()).isEqualTo(1);
  assertThatThrownBy(()->packing.saveCustomer(auth,orderId(c),new PackingService.Customer("SHOP","SHOP-123","Old",null,null,true,0L))).hasMessageContaining("STALE_VERSION");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->packing.getCustomer(other,orderId(c))).hasMessageContaining("404");assertThat(((Map<?,?>)packing.lookup(other,"SHOP-123")).get("results")).isEqualTo(List.of());
  var sameCode=packing.saveCustomer(other,null,new PackingService.Customer("SHOP","SHOP-123","Other",null,null,true,null));assertThat(sameCode.path("id")).isNotEqualTo(c.path("id"));
 }
 @Test void packingProductsDeduplicateStockAndLookupMultipleBatches(){
  packed("FG-A");packed("FG-A");packed("FG-B");
  production.create(auth,"packing-unconfirmed",request("1","17","1.5","loss",null,"DRAFT"));
  assertThat(packingProducts()).hasSize(2);var first=packingProducts().getFirst();assertThat(first.path("onHandQuantity").asText()).isEqualTo("34");assertThat(first.path("productionIds")).hasSize(2);
  var lookup=(Map<?,?>)packing.lookup(auth,first.path("barcode").asText());var results=(List<Map<String,Object>>)lookup.get("results");assertThat(results).hasSize(1);assertThat(results.getFirst().get("type")).isEqualTo("PRODUCT");assertThat((List<?>)((Map<?,?>)results.getFirst().get("products")).get("content")).hasSize(2);
  var c=customer("CU-SCAN");assertThat(((List<?>)((Map<?,?>)packing.lookup(auth," cu-scan ")).get("results"))).hasSize(1);
  assertThat(((Map<?,?>)packing.products(auth,"",null,warehouse,location,"fg-b",0,20)).get("totalElements")).isEqualTo(1L);
 }
 @Test void packingDraftTotalsAreExactAuthoritativeAndStockFree(){
  packed("FG-A");var request=orderRequest("3");long before=revision();
  var line=(com.fasterxml.jackson.databind.node.ObjectNode)request.path("lines").get(0);line.put("productName","Forged");line.put("availableQuantity","9999");line.putArray("productionIds").add(9999);
  var price=new BigDecimal(line.path("unitPrice").asText());var draft=packing.create(auth,"packing-create-exact",request);
  assertThat(draft.path("total").asText()).isEqualTo(price.multiply(new BigDecimal("3")).toPlainString());assertThat(draft.path("lines").get(0).path("productName").asText()).isNotEqualTo("Forged");assertThat(draft.path("lines").get(0).path("productionIds").get(0).asLong()).isNotEqualTo(9999);
  assertThat(reserved()).isZero();assertThat(finished()).isEqualByComparingTo("17");assertThat(revision()).isEqualTo(before);
  request.put("version",0);line.put("quantity","4");line.put("unitPrice","0.01");var edit=packing.update(auth,orderId(draft),request);assertThat(edit.path("lines").get(0).path("unitPrice").asText()).isEqualTo(price.toPlainString());assertThat(reserved()).isZero();
  assertThatThrownBy(()->packing.update(auth,orderId(draft),request)).hasMessageContaining("STALE_VERSION");
  assertThatThrownBy(()->packing.create(auth,"packing-price-forged",request)).hasMessageContaining("PRICE_CHANGED");
 }
 @Test void packingConfirmCancelRetriesAndRevisions(){
  packed("FG-A");var request=orderRequest("10");request.put("clientDraftId",UUID.randomUUID().toString());var draft=packing.create(auth,"packing-order-create",request);var id=orderId(draft);long before=revision();
  assertThat(packing.create(auth,"packing-order-create",request)).isEqualTo(draft);assertThat(packing.create(auth,"packing-import-again",request)).isEqualTo(draft);
  var changed=request.deepCopy().put("note","changed");assertThatThrownBy(()->packing.create(auth,"packing-order-create",changed)).hasMessageContaining("IDEMPOTENCY_CONFLICT");assertThatThrownBy(()->packing.create(auth,"packing-import-changed",changed)).hasMessageContaining("CLIENT_DRAFT_CONFLICT");
  var confirmed=packing.transition(auth,id,"confirm","packing-order-confirm",version(0));assertThat(confirmed.path("status").asText()).isEqualTo("CONFIRMED");assertThat(reserved()).isEqualByComparingTo("10");assertThat(finished()).isEqualByComparingTo("17");assertThat(revision()).isEqualTo(before+1);assertThat(packingProducts().getFirst().path("availableQuantity").asText()).isEqualTo("7");
  assertThat(packing.transition(auth,id,"confirm","packing-order-confirm",version(0))).isEqualTo(confirmed);assertThat(revision()).isEqualTo(before+1);
  assertThatThrownBy(()->packing.transition(auth,id,"confirm","packing-order-confirm",version(1))).hasMessageContaining("IDEMPOTENCY_CONFLICT");assertThatThrownBy(()->packing.transition(auth,id,"cancel","packing-stale-cancel",version(0))).hasMessageContaining("STALE_VERSION");
  assertThatThrownBy(()->packing.update(auth,id,request.put("version",1))).hasMessageContaining("INVALID_STATUS");
  var cancelled=packing.transition(auth,id,"cancel","packing-order-cancel",version(1));assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");assertThat(reserved()).isZero();assertThat(revision()).isEqualTo(before+2);assertThat(packing.transition(auth,id,"cancel","packing-order-cancel",version(1))).isEqualTo(cancelled);assertThat(revision()).isEqualTo(before+2);
  assertThat(count("factory_sale_movements")).isZero();assertThat(count("factory_receivings")).isEqualTo(1);
  assertThatThrownBy(()->db.update("delete from factory_customers where id=?",uuidFrom(request,"buyerId"))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
 }
 UUID uuidFrom(JsonNode n,String f){return UUID.fromString(n.path(f).asText());}
 @Test void packingPricingVersionChangesRequireExplicitReprice(){
  packed("FG-A");var request=orderRequest("2");var draft=packing.create(auth,"packing-before-price",request);var id=orderId(draft);
  // Finalized Costing prices are immutable today; deleting an unrelated item/touch can advance its pricing version.
  db.update("update factory_costing_sheets set version=version+1 where id=?",source.id());
  assertThatThrownBy(()->packing.transition(auth,id,"confirm","packing-price-change",version(0))).hasMessageContaining("PRICE_CHANGED");assertThat(reserved()).isZero();
  var reprice=version(0);reprice.putArray("lines").add(packingProducts().getFirst());var repriced=packing.transition(auth,id,"reprice","packing-reprice",reprice);
  assertThat(repriced.path("version").asLong()).isEqualTo(1);assertThat(repriced.path("lines").get(0).path("sourceVersion")).isEqualTo(draft.path("lines").get(0).path("sourceVersion"));assertThat(repriced.path("lines").get(0).path("pricingVersion")).isNotEqualTo(draft.path("lines").get(0).path("pricingVersion"));
  assertThat(packing.transition(auth,id,"reprice","packing-reprice",reprice)).isEqualTo(repriced);packing.transition(auth,id,"confirm","packing-confirm-repriced",version(1));
  assertThatThrownBy(()->packing.transition(auth,id,"reprice","packing-confirmed-reprice",version(2))).hasMessageContaining("INVALID_STATUS");
 }
 @Test void packingConcurrentOrdersCompeteForSameStock() throws Exception {
  packed("FG-A");var a=packing.create(auth,"packing-compete-a",orderRequest("12"));var b=packing.create(auth,"packing-compete-b",orderRequest("12"));
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try{var tasks=new ArrayList<Future<Boolean>>();for(var order:List.of(a,b))tasks.add(pool.submit(()->{gate.await();try{packing.transition(auth,orderId(order),"confirm","packing-compete-confirm",version(0));return true;}catch(PackingService.Conflict e){assertThat(e.code).isEqualTo("STOCK_SHORTAGE");return false;}}));gate.countDown();assertThat(List.of(tasks.get(0).get(20,TimeUnit.SECONDS),tasks.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);}finally{pool.shutdownNow();}
  assertThat(reserved()).isEqualByComparingTo("12");assertThat(finished()).isEqualByComparingTo("17");
 }
 @Test void packingOneLineShortageRollsBackEarlierReservationsAndEvents(){
  packed("FG-A");packed("FG-B");var request=orderRequest("5");var second=(com.fasterxml.jackson.databind.node.ObjectNode)packingProducts().get(1).deepCopy();second.put("quantity","18");((com.fasterxml.jackson.databind.node.ArrayNode)request.path("lines")).add(second);
  var draft=packing.create(auth,"packing-atomic-create",request);long before=revision(),events=count("factory_stock_events");
  assertThatThrownBy(()->packing.transition(auth,orderId(draft),"confirm","packing-atomic-confirm",version(0))).hasMessageContaining("STOCK_SHORTAGE");assertThat(reserved()).isZero();assertThat(count("factory_order_reservations")).isZero();assertThat(revision()).isEqualTo(before);assertThat(count("factory_stock_events")).isEqualTo(events);assertThat(packing.getOrder(auth,orderId(draft))).isEqualTo(draft);
 }
 @Test void packingPosCheckoutAndConversionRespectReservations(){
  var production=packed("FG-A");var draft=packing.create(auth,"packing-pos-order",orderRequest("15"));packing.transition(auth,orderId(draft),"confirm","packing-pos-reserve",version(0));
  db.update("insert into products(id,shop_id,product_name,barcode) values(1,10,'Rice','POS-RICE')");var controller=new FactoryStockController(db,mock(com.binhlaig.pos.auth.session.SessionStore.class));
  new TransactionTemplate(transactions).executeWithoutResult(t->controller.map(auth,1,new FactoryStockController.Mapping(null,BigDecimal.ONE,"pack","WAREHOUSE",production.path("id").asLong())));
  var mapping=((List<Map<String,Object>>)controller.mappings(auth,0,10).get("content")).getFirst();assertThat(mapping.get("available_pos_quantity")).isEqualTo("2");
  var product=Product.builder().id(1L).shopId(10L).build();
  assertThatThrownBy(()->new TransactionTemplate(transactions).executeWithoutResult(t->{stock.lockForProducts(10,List.of(1L));stock.sell(product,new BigDecimal("3"),"POS:reserved");})).hasMessageContaining("Insufficient");
  new TransactionTemplate(transactions).executeWithoutResult(t->{stock.lockForProducts(10,List.of(1L));stock.sell(product,new BigDecimal("2"),"POS:available");});assertThat(finished()).isEqualByComparingTo("15");assertThat(reserved()).isEqualByComparingTo("15");
 }
 JsonNode confirmedPackingOrder(String qty){
  var d=packing.create(auth,"dispatch-packing-"+UUID.randomUUID(),orderRequest(qty));
  return packing.transition(auth,orderId(d),"confirm","dispatch-reserve-"+UUID.randomUUID(),version(0));
 }
 DispatchService.Save shipment(JsonNode order,String qty,long revision,Long version){
  return new DispatchService.Save(orderId(order),order.path("version").asLong(),revision,LocalDate.of(2026,10,27),"Driver","09123","TRUCK-01","Handle carefully",version,null,List.of(new DispatchService.Line(order.path("lines").get(0).path("stockReference").asText(),new BigDecimal(qty))));
 }
 JsonNode ship(JsonNode draft,long revision){return dispatch.transition(auth,orderId(draft),"confirm","dispatch-confirm-"+draft.path("id").asText(),new DispatchService.Version(draft.path("version").asLong(),1L,revision));}
 @Test void dispatchPartialThenFullConsumesReservationAndKeepsOrderFrozen(){
  packed("FG-A");var order=confirmedPackingOrder("10");long before=revision();var req=shipment(order,"4",0,null);var draft=dispatch.create(auth,"dispatch-partial-create",req);
  assertThat(finished()).isEqualByComparingTo("17");assertThat(reserved()).isEqualByComparingTo("10");assertThat(revision()).isEqualTo(before);
  var done=ship(draft,0);assertThat(done.path("status").asText()).isEqualTo("CONFIRMED");assertThat(finished()).isEqualByComparingTo("13");assertThat(reserved()).isEqualByComparingTo("6");assertThat(revision()).isEqualTo(before+1);
  var progress=dispatch.source(auth,orderId(order));assertThat(progress.path("fulfillmentStatus").asText()).isEqualTo("PARTIALLY_DISPATCHED");assertThat(progress.path("fulfillmentRevision").asLong()).isEqualTo(1);var line=progress.path("lines").get(0);assertThat(line.path("orderedQuantity").asText()).isEqualTo("10");assertThat(line.path("dispatchedQuantity").asText()).isEqualTo("4");assertThat(line.path("remainingToDispatchQuantity").asText()).isEqualTo("6");assertThat(line.path("outstandingReservedQuantity").asText()).isEqualTo("6");assertThat(packingProducts().getFirst().path("availableQuantity").asText()).isEqualTo("7");
  var remaining=dispatch.create(auth,"dispatch-full-create",shipment(order,"6",1,null));ship(remaining,1);
  assertThat(dispatch.source(auth,orderId(order)).path("fulfillmentStatus").asText()).isEqualTo("DISPATCHED");assertThat(finished()).isEqualByComparingTo("7");assertThat(reserved()).isZero();assertThat(packing.getOrder(auth,orderId(order))).isEqualTo(order);
  assertThat(count("factory_sale_movements")).isZero();assertThat(count("factory_dispatch_movements")).isEqualTo(2);assertThat(db.queryForObject("select quantity from factory_order_reservations",BigDecimal.class)).isEqualByComparingTo("10");assertThat(db.queryForObject("select consumed_quantity from factory_order_reservations",BigDecimal.class)).isEqualByComparingTo("10");
  var stockController=new FactoryStockController(db,mock(com.binhlaig.pos.auth.session.SessionStore.class));
  var history=stockController.stock(auth,new org.springframework.mock.web.MockHttpServletRequest("GET","/api/factory/stock/history"),null,null,null,"",0,50,"DISPATCH_OUT");assertThat(history.get("totalElements")).isEqualTo(2L);
 }
 @Test void dispatchDraftEditCancellationAndIdempotencyHaveNoStockEffect(){
  packed("FG-A");var order=confirmedPackingOrder("10");var original=shipment(order,"4",0,null);
  var request=new DispatchService.Save(original.orderId(),original.orderVersion(),0L,original.dispatchDate(),original.responsibleName(),original.phone(),original.vehicle(),original.note(),null,UUID.randomUUID(),original.lines());
  long before=revision();var draft=dispatch.create(auth,"dispatch-retry-create",request);assertThat(dispatch.create(auth,"dispatch-retry-create",request)).isEqualTo(draft);assertThat(dispatch.create(auth,"dispatch-import-repeat",request)).isEqualTo(draft);
  assertThatThrownBy(()->dispatch.create(auth,"dispatch-retry-create",shipment(order,"5",0,null))).hasMessageContaining("IDEMPOTENCY_CONFLICT");
  var changed=new DispatchService.Save(request.orderId(),1L,0L,request.dispatchDate(),"Other",null,null,null,null,request.clientDraftId(),request.lines());assertThatThrownBy(()->dispatch.create(auth,"dispatch-import-changed",changed)).hasMessageContaining("CLIENT_DRAFT_CONFLICT");
  var edited=dispatch.update(auth,orderId(draft),shipment(order,"5",0,0L));assertThat(edited.path("version").asLong()).isEqualTo(1);
  assertThatThrownBy(()->dispatch.update(auth,orderId(draft),shipment(order,"6",0,0L))).hasMessageContaining("STALE_VERSION");
  var cancel=new DispatchService.Version(1L,null,null);var cancelled=dispatch.transition(auth,orderId(draft),"cancel","dispatch-draft-cancel",cancel);assertThat(dispatch.transition(auth,orderId(draft),"cancel","dispatch-draft-cancel",cancel)).isEqualTo(cancelled);
  assertThat(reserved()).isEqualByComparingTo("10");assertThat(finished()).isEqualByComparingTo("17");assertThat(revision()).isEqualTo(before);assertThat(count("factory_dispatch_movements")).isZero();
 }
 @Test void dispatchCannotOverShipOrUseForeignDuplicateOrFractionalLines(){
  packed("FG-A");var order=confirmedPackingOrder("10");
  assertThatThrownBy(()->dispatch.create(auth,"dispatch-over-create",shipment(order,"11",0,null))).hasMessageContaining("OVER_DISPATCH");
  assertThatThrownBy(()->dispatch.create(auth,"dispatch-fractional",shipment(order,"1.5",0,null))).hasMessageContaining("whole packages");
  var r=shipment(order,"1",0,null);var foreign=new DispatchService.Save(r.orderId(),1L,0L,r.dispatchDate(),"Driver",null,null,null,null,null,List.of(new DispatchService.Line("999:1:1:1:FOREIGN",BigDecimal.ONE)));
  assertThatThrownBy(()->dispatch.create(auth,"dispatch-foreign-line",foreign)).hasMessageContaining("FOREIGN_ORDER_LINE");
  var duplicates=new DispatchService.Save(r.orderId(),1L,0L,r.dispatchDate(),"Driver",null,null,null,null,null,List.of(r.lines().getFirst(),r.lines().getFirst()));assertThatThrownBy(()->dispatch.create(auth,"dispatch-duplicates",duplicates)).hasMessageContaining("Duplicate stock key");
  var unconfirmed=packing.create(auth,"dispatch-order-draft",orderRequest("1"));assertThatThrownBy(()->dispatch.create(auth,"dispatch-unconfirmed",shipment(unconfirmed,"1",0,null))).hasMessageContaining("ORDER_NOT_CONFIRMED");
 }
 @Test void dispatchCompetingConfirmationsUseFulfillmentRevision() throws Exception {
  packed("FG-A");var order=confirmedPackingOrder("10");var a=dispatch.create(auth,"dispatch-race-a",shipment(order,"7",0,null));var b=dispatch.create(auth,"dispatch-race-b",shipment(order,"7",0,null));
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try{var results=new ArrayList<Future<Boolean>>();for(var d:List.of(a,b))results.add(pool.submit(()->{gate.await();try{ship(d,0);return true;}catch(DispatchService.Conflict e){assertThat(e.code).isEqualTo("STALE_FULFILLMENT_REVISION");return false;}}));gate.countDown();assertThat(List.of(results.get(0).get(20,TimeUnit.SECONDS),results.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);}finally{pool.shutdownNow();}
  assertThat(finished()).isEqualByComparingTo("10");assertThat(reserved()).isEqualByComparingTo("3");assertThat(count("factory_dispatch_movements")).isEqualTo(1);
  var loser=dispatch.get(auth,orderId(a)).path("status").asText().equals("DRAFT")?a:b;
  assertThatThrownBy(()->dispatch.update(auth,orderId(loser),shipment(order,"7",1,0L))).hasMessageContaining("OVER_DISPATCH");
  var refreshed=dispatch.update(auth,orderId(loser),shipment(order,"3",1,0L));ship(refreshed,1);assertThat(reserved()).isZero();
 }
 @Test void dispatchV49GuardConfirmsOnceAndRollsBackRejectedConfirmation(){
  assertThat(db.queryForObject("select count(*) from flyway_schema_history where version='49' and success",Long.class)).isEqualTo(1);
  packed("FG-A");var order=confirmedPackingOrder("10");UUID parent=orderId(order);
  var draft=dispatch.create(auth,"dispatch-alias-first",shipment(order,"4",0,null));long stockRevision=revision();
  var confirmed=ship(draft,0);
  assertThat(confirmed.path("status").asText()).isEqualTo("CONFIRMED");
  assertThat(finished()).isEqualByComparingTo("13");assertThat(reserved()).isEqualByComparingTo("6");
  assertThat(db.queryForObject("select revision from factory_order_fulfillments where order_id=?",Long.class,parent)).isEqualTo(1);
  assertThat(db.queryForObject("select consumed_quantity from factory_order_reservations where order_id=?",BigDecimal.class,parent)).isEqualByComparingTo("4");
  assertThat(revision()).isEqualTo(stockRevision+1);assertThat(count("factory_dispatch_movements")).isEqualTo(1);
  assertThat(ship(draft,0)).isEqualTo(confirmed);
  assertThat(finished()).isEqualByComparingTo("13");assertThat(reserved()).isEqualByComparingTo("6");
  assertThat(db.queryForObject("select revision from factory_order_fulfillments where order_id=?",Long.class,parent)).isEqualTo(1);
  assertThat(revision()).isEqualTo(stockRevision+1);assertThat(count("factory_dispatch_movements")).isEqualTo(1);
  assertThatThrownBy(()->dispatch.update(auth,orderId(draft),shipment(order,"2",1,1L))).hasMessageContaining("INVALID_STATUS");
  assertThatThrownBy(()->db.update("update factory_dispatches set note='edit' where shop_id=10 and id=?",orderId(draft))).hasMessageContaining("immutable");
  assertThatThrownBy(()->db.update("delete from factory_dispatches where shop_id=10 and id=?",orderId(draft))).hasMessageContaining("cannot be deleted");

  var next=dispatch.create(auth,"dispatch-alias-next",shipment(order,"2",1,null));UUID nextId=orderId(next);
  long beforeFailure=revision(),events=count("factory_stock_events");
  // Exercise the real final UPDATE after consumption. A deliberately stale
  // fulfillment revision makes the existing guard reject the confirmation.
  // No triggers or business guards are disabled, and all fixture changes roll back.
  var failure=catchThrowable(()->new TransactionTemplate(transactions).executeWithoutResult(t->{
   db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,10L);
   db.queryForList("select id from factory_orders where shop_id=10 and id=? for update",parent);
   db.queryForList("select id from factory_dispatches where shop_id=10 and id=? for update",nextId);
   db.queryForList("select item_id from factory_finished_balances where shop_id=10 order by item_id,source_version,warehouse_id,location_id,batch for update");
   db.update("update factory_order_fulfillments set revision=2 where shop_id=10 and order_id=?",parent);
   db.update("""
    insert into factory_dispatch_movements(shop_id,dispatch_id,order_id,item_id,source_version,warehouse_id,location_id,batch,production_id,quantity,created_by)
    select l.shop_id,l.dispatch_id,l.order_id,l.item_id,l.source_version,l.warehouse_id,l.location_id,l.batch,p.id,l.quantity,7
    from factory_dispatch_lines l join lateral (
     select fp.id from factory_productions fp where fp.shop_id=l.shop_id and fp.item_id=l.item_id and fp.source_version=l.source_version
     and fp.warehouse_id=l.warehouse_id and fp.location_id=l.location_id and fp.normalized_batch=l.batch and fp.status='CONFIRMED' order by fp.id limit 1
    ) p on true where l.shop_id=10 and l.dispatch_id=?
    """,nextId);
   assertThat(finished()).isEqualByComparingTo("11");assertThat(reserved()).isEqualByComparingTo("4");
   db.update("update factory_dispatches set status='CONFIRMED',confirmed_at=now(),confirmed_by=?,version=version+1,updated_by=?,updated_at=now() where shop_id=? and id=?",7L,7L,10L,nextId);
  }));
  assertThat(failure).isNotNull().hasMessageContaining("Stale fulfillment revision");
  Throwable root=failure;while(root.getCause()!=null)root=root.getCause();
  assertThat(root).isInstanceOf(SQLException.class);
  assertThat(((SQLException)root).getSQLState()).isEqualTo("P0001");
  assertThat(finished()).isEqualByComparingTo("13");assertThat(reserved()).isEqualByComparingTo("6");
  assertThat(db.queryForObject("select revision from factory_order_fulfillments where order_id=?",Long.class,parent)).isEqualTo(1);
  assertThat(db.queryForObject("select consumed_quantity from factory_order_reservations where order_id=?",BigDecimal.class,parent)).isEqualByComparingTo("4");
  assertThat(count("factory_dispatch_movements")).isEqualTo(1);assertThat(revision()).isEqualTo(beforeFailure);assertThat(count("factory_stock_events")).isEqualTo(events);
  assertThat(dispatch.get(auth,nextId)).isEqualTo(next);assertThat(packing.getOrder(auth,parent)).isEqualTo(order);
  assertThat(ship(next,1).path("status").asText()).isEqualTo("CONFIRMED");
  assertThat(finished()).isEqualByComparingTo("11");assertThat(reserved()).isEqualByComparingTo("4");
  assertThat(db.queryForObject("select revision from factory_order_fulfillments where order_id=?",Long.class,parent)).isEqualTo(2);
 }
 @Test void dispatchConfirmRetryDoesNotConsumeTwiceAndHistoryIsImmutable(){
  packed("FG-A");var order=confirmedPackingOrder("10");var d=dispatch.create(auth,"dispatch-once",shipment(order,"4",0,null));var done=ship(d,0);long before=revision();assertThat(ship(d,0)).isEqualTo(done);assertThat(revision()).isEqualTo(before);
  assertThatThrownBy(()->dispatch.transition(auth,orderId(d),"confirm","dispatch-confirm-"+d.path("id").asText(),new DispatchService.Version(1L,1L,0L))).hasMessageContaining("IDEMPOTENCY_CONFLICT");
  assertThatThrownBy(()->dispatch.transition(auth,orderId(d),"cancel","dispatch-no-reversal",new DispatchService.Version(1L,null,null))).hasMessageContaining("INVALID_STATUS");assertThatThrownBy(()->dispatch.update(auth,orderId(d),shipment(order,"1",1,1L))).hasMessageContaining("INVALID_STATUS");
  assertThatThrownBy(()->db.update("update factory_dispatch_movements set quantity=1")).hasMessageContaining("immutable");assertThatThrownBy(()->db.update("delete from factory_dispatches where id=?",orderId(d))).hasMessageContaining("cannot be deleted");assertThatThrownBy(()->db.update("update factory_dispatches set note='changed' where id=?",orderId(d))).hasMessageContaining("immutable");
 }
 @Test void dispatchPreventsWholeOrderCancellationAndReleaseUsesOnlyRemainder(){
  packed("FG-A");var order=confirmedPackingOrder("10");ship(dispatch.create(auth,"dispatch-before-cancel",shipment(order,"4",0,null)),0);
  assertThatThrownBy(()->packing.transition(auth,orderId(order),"cancel","dispatch-parent-cancel",version(1))).hasMessageContaining("ORDER_ALREADY_DISPATCHED");assertThat(reserved()).isEqualByComparingTo("6");
  assertThatThrownBy(()->db.update("update factory_orders set status='CANCELLED',version=version+1 where id=?",orderId(order))).hasMessageContaining("ORDER_ALREADY_DISPATCHED");
  // Direct fixture release exercises compatibility independently of the unsupported API flow.
  db.update("update factory_order_reservations set released_at=now() where order_id=?",orderId(order));assertThat(reserved()).isZero();assertThat(finished()).isEqualByComparingTo("13");assertThat(db.queryForObject("select consumed_quantity from factory_order_reservations",BigDecimal.class)).isEqualByComparingTo("4");
  assertThatThrownBy(()->db.update("update factory_order_reservations set released_at=now() where order_id=?",orderId(order))).hasMessageContaining("immutable");
 }
 @Test void dispatchUnshippedOrderCanCancelAndItsDraftCannotConfirm(){
  packed("FG-A");var order=confirmedPackingOrder("10");var draft=dispatch.create(auth,"dispatch-unshipped",shipment(order,"4",0,null));packing.transition(auth,orderId(order),"cancel","dispatch-cancel-unshipped",version(1));assertThat(reserved()).isZero();
  assertThatThrownBy(()->ship(draft,0)).hasMessageContaining("ORDER_NOT_CONFIRMED");dispatch.transition(auth,orderId(draft),"cancel","dispatch-cancel-abandoned",new DispatchService.Version(0L,null,null));assertThat(finished()).isEqualByComparingTo("17");
 }
 @Test void dispatchAllLinesRollBackIfLaterMovementFails(){
  packed("FG-A");packed("FG-B");var req=orderRequest("5");var second=(com.fasterxml.jackson.databind.node.ObjectNode)packingProducts().get(1).deepCopy();second.put("quantity","5");((com.fasterxml.jackson.databind.node.ArrayNode)req.path("lines")).add(second);
  var order=packing.create(auth,"dispatch-atomic-order",req);order=packing.transition(auth,orderId(order),"confirm","dispatch-atomic-reserve",version(0));
  var r=shipment(order,"3",0,null);var save=new DispatchService.Save(r.orderId(),1L,0L,r.dispatchDate(),"Driver",null,null,null,null,null,List.of(r.lines().getFirst(),new DispatchService.Line(order.path("lines").get(1).path("stockReference").asText(),new BigDecimal("3"))));var d=dispatch.create(auth,"dispatch-atomic-draft",save);long before=revision(),events=count("factory_stock_events");
  db.execute("create function dispatch_test_fail() returns trigger language plpgsql as $$ begin if NEW.batch='FG-B' then raise exception 'injected Dispatch failure'; end if; return NEW; end $$");db.execute("create trigger dispatch_test_fail before insert on factory_dispatch_movements for each row execute function dispatch_test_fail()");
  try{assertThatThrownBy(()->ship(d,0)).hasMessageContaining("injected Dispatch failure");}finally{db.execute("drop trigger dispatch_test_fail on factory_dispatch_movements");db.execute("drop function dispatch_test_fail()");}
  assertThat(finished()).isEqualByComparingTo("34");assertThat(reserved()).isEqualByComparingTo("10");assertThat(count("factory_dispatch_movements")).isZero();assertThat(revision()).isEqualTo(before);assertThat(count("factory_stock_events")).isEqualTo(events);assertThat(dispatch.source(auth,r.orderId()).path("fulfillmentRevision").asLong()).isZero();assertThat(dispatch.get(auth,orderId(d))).isEqualTo(d);ship(d,0);
 }
 @Test void dispatchUsesAcceptedForeignPriceAndCustomerSnapshots(){
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.JAPAN).build()));seed("sellingPrice",new BigDecimal("123.456789"));packed("FG-A");var order=confirmedPackingOrder("10");
  db.update("update factory_costing_sheets set version=version+1 where id=?",source.id());db.update("update factory_customers set name='Changed name',active=false where id=?",uuidFrom(order,"buyerId"));
  var draft=dispatch.create(auth,"dispatch-snapshots",shipment(order,"3",0,null));var done=ship(draft,0);assertThat(done.path("currency").asText()).isEqualTo("JPY");assertThat(done.path("total").asText()).isEqualTo("370.370367");assertThat(done.path("orderSnapshot").path("customer")).isEqualTo(order.path("customer"));assertThat(done.path("lines").get(0).path("pricingVersion")).isEqualTo(order.path("lines").get(0).path("pricingVersion"));
 }
 @Test void dispatchReservationEventsBecomeVisibleOnlyAfterCommit(){
  packed("FG-A");var order=confirmedPackingOrder("10");var d=dispatch.create(auth,"dispatch-observer-draft",shipment(order,"4",0,null));long before=revision();
  var observer=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+SCHEMA,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD","")));
  new TransactionTemplate(transactions).executeWithoutResult(t->{ship(d,0);assertThat(observer.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(before);assertThat(observer.queryForObject("select consumed_quantity from factory_order_reservations",BigDecimal.class)).isZero();});
  assertThat(observer.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(before+1);assertThat(observer.queryForObject("select consumed_quantity from factory_order_reservations",BigDecimal.class)).isEqualByComparingTo("4");
 }
 @Test void dispatchTenantPermissionsAndFilters(){
  packed("FG-A");var order=confirmedPackingOrder("10");var d=dispatch.create(auth,"dispatch-tenant",shipment(order,"4",0,null));
  var filters=new DispatchService.Filters(orderId(order),uuidFrom(order,"buyerId"),"Destination",order.path("lines").get(0).path("barcode").asText(),LocalDate.of(2026,10,27),LocalDate.of(2026,10,27),"DRAFT",0,10);assertThat(((Map<?,?>)dispatch.list(auth,filters,false)).get("totalElements")).isEqualTo(1L);
  assertThatThrownBy(()->dispatch.source(null,orderId(order))).hasMessageContaining("401");for(var denied:List.of(CostingServiceTest.auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"),CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER")))assertThatThrownBy(()->dispatch.source(denied,orderId(order))).hasMessageContaining("403");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->dispatch.get(other,orderId(d))).hasMessageContaining("404");assertThatThrownBy(()->dispatch.source(other,orderId(order))).hasMessageContaining("404");assertThatThrownBy(()->dispatch.create(other,"dispatch-foreign-order",shipment(order,"1",0,null))).hasMessageContaining("404");assertThatThrownBy(()->dispatch.transition(other,orderId(d),"confirm","dispatch-cross-confirm",new DispatchService.Version(0L,1L,0L))).hasMessageContaining("404");assertThat(((Map<?,?>)dispatch.list(other,filters,false)).get("totalElements")).isEqualTo(0L);
 }
 @Test void dispatchAndPosConsumeDifferentPortionsOfOneBalance(){
  var production=packed("FG-A");var order=confirmedPackingOrder("10");var d=dispatch.create(auth,"dispatch-pos-share",shipment(order,"4",0,null));
  db.update("insert into products(id,shop_id,product_name,barcode) values(1,10,'Rice','POS-RICE')");var controller=new FactoryStockController(db,mock(com.binhlaig.pos.auth.session.SessionStore.class));new TransactionTemplate(transactions).executeWithoutResult(t->controller.map(auth,1,new FactoryStockController.Mapping(null,BigDecimal.ONE,"pack","WAREHOUSE",production.path("id").asLong())));
  var product=Product.builder().id(1L).shopId(10L).build();ship(d,0);assertThatThrownBy(()->new TransactionTemplate(transactions).executeWithoutResult(t->{stock.lockForProducts(10,List.of(1L));stock.sell(product,new BigDecimal("8"),"POS:dispatch-protected");})).hasMessageContaining("Insufficient");
  new TransactionTemplate(transactions).executeWithoutResult(t->{stock.lockForProducts(10,List.of(1L));stock.sell(product,new BigDecimal("7"),"POS:dispatch-coexist");});assertThat(finished()).isEqualByComparingTo("6");assertThat(reserved()).isEqualByComparingTo("6");assertThat(dispatch.source(auth,orderId(order)).path("lines").get(0).path("dispatchedQuantity").asText()).isEqualTo("4");
  ship(dispatch.create(auth,"dispatch-pos-last",shipment(order,"6",1,null)),1);assertThat(finished()).isZero();assertThat(reserved()).isZero();assertThat(count("factory_sale_movements")).isEqualTo(1);
 }
 @Test void packingExactForeignCurrencyAndLargeQuantityRemainStrings(){
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.JAPAN).build()));
  seed("sellingPrice",new BigDecimal("123.456789"));packed("JPY-FG");var request=orderRequest("9007199254740993");var draft=packing.create(auth,"packing-jpy-exact",request);
  assertThat(draft.path("currency").asText()).isEqualTo("JPY");assertThat(draft.path("total").isTextual()).isTrue();assertThat(draft.path("total").asText()).isEqualTo(new BigDecimal("123.456789").multiply(new BigDecimal("9007199254740993")).toPlainString());assertThat(draft.path("lines").get(0).path("quantity").asText()).isEqualTo("9007199254740993");
  var wrong=request.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)wrong.path("lines").get(0)).put("currency","MMK");assertThatThrownBy(()->packing.create(auth,"packing-false-mmk",wrong)).hasMessageContaining("PRICE_CHANGED");
 }
 @Test void packingValidationInactiveDestinationsAndPermissions(){
  packed("FG-A");var request=orderRequest("1");var line=(com.fasterxml.jackson.databind.node.ObjectNode)request.path("lines").get(0);
  line.put("quantity","1.5");assertThatThrownBy(()->packing.create(auth,"packing-fractional",request)).hasMessageContaining("whole packages");line.put("quantity","0");assertThatThrownBy(()->packing.create(auth,"packing-zero-count",request)).hasMessageContaining("whole packages");line.put("quantity","1");
  ((com.fasterxml.jackson.databind.node.ArrayNode)request.path("lines")).add(line.deepCopy());assertThatThrownBy(()->packing.create(auth,"packing-duplicate-key",request)).hasMessageContaining("Duplicate stock key");((com.fasterxml.jackson.databind.node.ArrayNode)request.path("lines")).remove(1);
  var draft=packing.create(auth,"packing-inactive-draft",request);db.update("update factory_locations set active=false where id=?",location);assertThat(packingProducts().getFirst().path("orderable").asBoolean()).isFalse();assertThatThrownBy(()->packing.transition(auth,orderId(draft),"confirm","packing-inactive-place",version(0))).hasMessageContaining("PRICE_UNAVAILABLE");db.update("update factory_locations set active=true where id=?",location);
  db.update("update factory_customers set active=false where id=?",uuidFrom(request,"buyerId"));assertThatThrownBy(()->packing.transition(auth,orderId(draft),"confirm","packing-inactive-buyer",version(0))).hasMessageContaining("404");
  for(var denied:List.of(CostingServiceTest.auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"),CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER")))assertThatThrownBy(()->packing.products(denied,"",null,null,null,null,0,10)).hasMessageContaining("403");
  assertThatThrownBy(()->packing.lookup(null,"FC-1-1")).hasMessageContaining("401");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->packing.getOrder(other,orderId(draft))).hasMessageContaining("404");assertThatThrownBy(()->packing.transition(other,orderId(draft),"cancel","packing-tenant-cancel",version(0))).hasMessageContaining("404");assertThatThrownBy(()->packing.create(other,"packing-tenant-buyer",request)).hasMessageContaining("404");assertThat(((Map<?,?>)packing.products(other,"",null,null,null,null,0,10)).get("totalElements")).isEqualTo(0L);
 }
}
