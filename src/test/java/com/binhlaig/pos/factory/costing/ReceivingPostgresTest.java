package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.receiving.*;
import com.binhlaig.pos.factory.receiving.ReceivingDtos.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.user.*;
import com.fasterxml.jackson.databind.JsonNode;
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
@SpringBootTest(classes=ReceivingPostgresTest.Config.class,properties={"spring.jpa.hibernate.ddl-auto=validate","spring.jpa.open-in-view=false","spring.flyway.baseline-on-migrate=true","spring.flyway.baseline-version=35"})
class ReceivingPostgresTest {
 @Configuration(proxyBeanMethods=false)
 @EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
 @EntityScan(basePackageClasses=CostingSheet.class) @EnableJpaRepositories(basePackageClasses=CostingRepository.class)
 @Import({CostingService.class,CostingCalculator.class,ReceivingService.class}) static class Config {}
 static final String SCHEMA="receiving_"+UUID.randomUUID().toString().replace("-","");
 static Connection connect() throws SQLException {return DriverManager.getConnection(CostingPostgresTest.url(),"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));}
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
  try(var c=connect();var s=c.createStatement()) {s.execute("CREATE SCHEMA "+SCHEMA);s.execute("SET search_path TO "+SCHEMA);s.execute("CREATE TABLE products(id bigint PRIMARY KEY); CREATE TABLE shops(id bigint PRIMARY KEY,business_type text NOT NULL DEFAULT 'FACTORY'); CREATE TABLE users(id bigint PRIMARY KEY,shop_id bigint NOT NULL DEFAULT 10 REFERENCES shops(id),roles text NOT NULL DEFAULT 'ADMIN'); INSERT INTO shops VALUES(10),(20); INSERT INTO users VALUES(7),(8)");}
  r.add("spring.datasource.url",CostingPostgresTest::url);r.add("spring.datasource.username",()->"postgres");r.add("spring.datasource.password",()->System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  r.add("spring.datasource.hikari.connection-init-sql",()->"SET search_path TO "+SCHEMA);r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);r.add("spring.jpa.properties.hibernate.default_schema",()->SCHEMA);
 }
 @AfterAll static void cleanup() throws Exception {try(var c=connect();var s=c.createStatement()){s.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}}
 @Autowired ReceivingService receiving; @Autowired CostingService costing; @Autowired JdbcTemplate db; @Autowired PlatformTransactionManager transactions;
 @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;
 @MockitoBean UserRepository users; @MockitoBean ShopRepository shops; @MockitoBean PhotoStorage photos;
 Authentication auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
 Authentication other=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
 CostingDtos.Sheet source; long warehouse,location;
 @BeforeEach void setup() {
  db.execute("TRUNCATE factory_costing_sheets,factory_warehouses,factory_receiving_idempotency CASCADE");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.MYANMAR).build()));
  var draft=costing.create(auth,new CostingDtos.Save("Rice",null,List.of(CostingCalculatorTest.input())));
  source=costing.finalizeSheet(auth,draft.id(),draft.version());
  warehouse=((Number)receiving.warehouse(auth,null,new Place("Main",true)).get("id")).longValue();
  location=((Number)receiving.location(auth,warehouse,null,new Place("Shelf A",true)).get("id")).longValue();
 }
 Save request(String batch,BigDecimal actual,String reason,Long version) {return new Save(source.id(),source.items().getFirst().id(),source.version(),version,actual,reason,batch,warehouse,location,LocalDate.of(2026,10,21),null,"Test");}
 Save standard(String batch) {return request(batch,new BigDecimal("18"),null,null);}
 long count(String table) {return db.queryForObject("select count(*) from "+table,Long.class);}
 JsonNode create(String key,String batch) {return receiving.create(auth,key,standard(batch));}
 @Test void finalizedLookupAndDraftSnapshotWithoutStockMutation() throws Exception {
  var s=receiving.lookup(auth,"FC-"+source.id()+"-"+source.items().getFirst().id());
  assertThat(s.path("expectedQuantity").decimalValue()).isEqualByComparingTo("18");
  var draft=create("create-001"," batch-a ");
  java.nio.file.Files.writeString(java.nio.file.Path.of("target/receiving-response-example.json"),new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(draft));
  assertThat(draft.path("status").asText()).isEqualTo("DRAFT");assertThat(draft.path("snapshot").path("productName").asText()).isEqualTo("Rice");
  assertThat(draft.path("referenceValue").decimalValue()).isEqualByComparingTo(source.items().getFirst().calculation().values().get("costPerUnit").multiply(new BigDecimal("18")));
  assertThat(count("factory_finished_balances")).isZero();assertThat(count("factory_finished_movements")).isZero();
 }
 @Test void sourceEligibilityAndVersion() {
  var draft=costing.copy(auth,source.id(),source.version());
  var r=new Save(draft.id(),draft.items().getFirst().id(),draft.version(),null,new BigDecimal("18"),null,"a",warehouse,location,LocalDate.now(),null,null);
  assertThatThrownBy(()->receiving.create(auth,"draft-source",r)).hasMessageContaining("Finalized");
  db.update("update factory_costing_items set snapshot=null where id=?",draft.items().getFirst().id());
  db.update("update factory_costing_sheets set status='FINALIZED',finalized_at=now(),version=version+1 where id=?",draft.id());
  var incomplete=new Save(draft.id(),draft.items().getFirst().id(),draft.version()+1,null,new BigDecimal("18"),null,"a",warehouse,location,LocalDate.now(),null,null);
  assertThatThrownBy(()->receiving.create(auth,"incomplete-source",incomplete)).hasMessageContaining("Complete costing");
  var stale=new Save(source.id(),source.items().getFirst().id(),source.version()+1,null,new BigDecimal("18"),null,"a",warehouse,location,LocalDate.now(),null,null);
  assertThatThrownBy(()->receiving.create(auth,"stale-source",stale)).hasMessageContaining("source changed");
 }
 @Test void validationAndInactiveLocation() {
  assertThatThrownBy(()->receiving.create(auth,"variance-test",request("a",new BigDecimal("17"),"  ",null))).hasMessageContaining("Variance");
  assertThatThrownBy(()->receiving.create(auth,"fraction-test",request("a",new BigDecimal("1.5"),"Reason",null))).hasMessageContaining("whole");
  var r=standard("a");var expired=new Save(r.costingSheetId(),r.costingItemId(),r.sourceVersion(),null,r.actualQuantity(),null,r.batch(),warehouse,location,r.receivedDate(),r.receivedDate().minusDays(1),null);
  assertThatThrownBy(()->receiving.create(auth,"expiry-test",expired)).hasMessageContaining("date");
  receiving.location(auth,warehouse,location,new Place("Shelf A",false));
  assertThatThrownBy(()->create("inactive-test","a")).hasMessageContaining("Active");
  receiving.location(auth,warehouse,location,new Place("Shelf A",true));
  var bad=new Save(r.costingSheetId(),r.costingItemId(),r.sourceVersion(),null,r.actualQuantity(),null,r.batch(),warehouse,99999L,r.receivedDate(),null,null);
  assertThatThrownBy(()->receiving.create(auth,"invalid-location",bad)).hasMessageContaining("Active");
 }
 @Test void createAndConfirmRetriesAndPayloadConflicts() {
  var draft=create("create-retry","a");assertThat(create("create-retry","a")).isEqualTo(draft);
  assertThatThrownBy(()->create("create-retry","b")).hasMessageContaining("different payload");
  long id=draft.path("id").asLong();var done=receiving.confirm(auth,id,"confirm-retry",new Version(0L));
  assertThat(receiving.confirm(auth,id,"confirm-retry",new Version(0L))).isEqualTo(done);
  assertThatThrownBy(()->receiving.confirm(auth,id,"confirm-retry",new Version(1L))).hasMessageContaining("different payload");
  assertThat(count("factory_finished_movements")).isEqualTo(1);
  assertThat(db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("18");
  assertThat(done.path("confirmedBy").asLong()).isEqualTo(7);assertThat(done.path("confirmedAt").isNull()).isFalse();
  assertThatThrownBy(()->receiving.update(auth,id,request("a",new BigDecimal("18"),null,1L))).hasMessageContaining("Only draft");
  assertThatThrownBy(()->receiving.cancel(auth,id,new Version(1L))).hasMessageContaining("Only draft");
 }
 @Test void normalizedBatchAndExplicitDifferentBatch() {
  create("batch-first","batch a");assertThatThrownBy(()->create("batch-second"," BATCH A ")).hasMessageContaining("active receipt");
  var second=create("batch-third","batch b");receiving.confirm(auth,second.path("id").asLong(),"confirm-batch",new Version(0L));
  var lookup=receiving.lookup(auth,"FC-"+source.id()+"-"+source.items().getFirst().id());assertThat(lookup.path("previousConfirmedQuantity").decimalValue()).isEqualByComparingTo("18");
 }
 @Test void optimisticUpdatesAndCancellation() {
  var draft=create("draft-update","a");long id=draft.path("id").asLong();
  var saved=receiving.update(auth,id,request("a",new BigDecimal("17"),"Damaged one",0L));assertThat(saved.path("version").asLong()).isEqualTo(1);
  assertThat(saved.path("difference").decimalValue()).isEqualByComparingTo("-1");
  assertThatThrownBy(()->receiving.update(auth,id,request("a",new BigDecimal("18"),null,0L))).hasMessageContaining("changed");
  assertThatThrownBy(()->receiving.confirm(auth,id,"stale-confirm",new Version(0L))).hasMessageContaining("changed");
  receiving.cancel(auth,id,new Version(1L));assertThat(count("factory_finished_movements")).isZero();create("replacement-key","A");
 }
 @Test void sourceVersionRecheckedAtConfirmation() {
  create("source-version","a");
  // Removing an unreferenced sibling legitimately increments the finalized sheet version.
  // Use a separate two-item sheet to exercise this supported API.
  var two=costing.create(auth,new CostingDtos.Save("Two",null,List.of(CostingCalculatorTest.input(),CostingCalculatorTest.input("clientItemId","two"))));
  source=costing.finalizeSheet(auth,two.id(),two.version());var receipt=create("source-two","a");
  costing.deleteItem(auth,source.id(),source.items().get(1).id(),source.version());
  assertThatThrownBy(()->receiving.confirm(auth,receipt.path("id").asLong(),"source-stale",new Version(0L))).hasMessageContaining("source changed");
  assertThat(count("factory_finished_movements")).isZero();
 }
 @Test void sourceDeletionIsProtectedIncludingCancelledHistory() {
  var draft=create("delete-protection","a");receiving.cancel(auth,draft.path("id").asLong(),new Version(0L));
  assertThatThrownBy(()->costing.deleteItem(auth,source.id(),source.items().getFirst().id(),source.version())).isInstanceOf(CostingReferencedException.class);
  assertThatThrownBy(()->costing.delete(auth,source.id(),source.version())).isInstanceOf(CostingReferencedException.class);
  assertThat(costing.get(auth,source.id()).items()).hasSize(1);
 }
 @Test void crossShopIdsBarcodeLocationsAndKeysNeverLeak() {
  var draft=create("shared-key","a");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));
  when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").region(ShopRegion.MYANMAR).build()));
  assertThatThrownBy(()->receiving.get(other,draft.path("id").asLong())).hasMessageContaining("404");
  assertThatThrownBy(()->receiving.lookup(other,"FC-"+source.id()+"-"+source.items().getFirst().id())).hasMessageContaining("404");
  assertThatThrownBy(()->receiving.create(other,"shared-key",standard("a"))).hasMessageContaining("404");
  assertThat(receiving.history(other,0,20,null,null,null,null,null,null).getTotalElements()).isZero();
  assertThat(receiving.balances(other)).isEmpty();assertThat(receiving.locations(other,warehouse)).isEmpty();
 }
 @Test void simultaneousConfirmationExactlyOneMovement() throws Exception {
  var draft=create("concurrent-create","a");long id=draft.path("id").asLong();var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {
   Callable<JsonNode> task=()->{gate.await();return receiving.confirm(auth,id,"concurrent-confirm",new Version(0L));};
   var one=pool.submit(task);var two=pool.submit(task);gate.countDown();
   assertThat(one.get(20,TimeUnit.SECONDS)).isEqualTo(two.get(20,TimeUnit.SECONDS));
   assertThat(count("factory_finished_movements")).isEqualTo(1);assertThat(db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("18");
  } finally {pool.shutdownNow();}
 }
 @Test void rollbackAfterMovementInsertionLeavesNoPartialStock() {
  var draft=create("rollback-create","a");long id=draft.path("id").asLong();
  db.execute("CREATE FUNCTION fail_receiving_confirmation() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.status='CONFIRMED' THEN RAISE EXCEPTION 'injected failure'; END IF; RETURN NEW; END $$");
  db.execute("CREATE TRIGGER test_failure BEFORE UPDATE ON factory_receivings FOR EACH ROW EXECUTE FUNCTION fail_receiving_confirmation()");
  try {assertThatThrownBy(()->receiving.confirm(auth,id,"rollback-confirm",new Version(0L))).isInstanceOf(org.springframework.dao.DataAccessException.class);}
  finally {db.execute("DROP TRIGGER test_failure ON factory_receivings");db.execute("DROP FUNCTION fail_receiving_confirmation()");}
  assertThat(count("factory_finished_movements")).isZero();assertThat(count("factory_finished_balances")).isZero();
  assertThat(receiving.get(auth,id).path("status").asText()).isEqualTo("DRAFT");
  receiving.confirm(auth,id,"rollback-confirm",new Version(0L));assertThat(count("factory_finished_movements")).isEqualTo(1);
 }
 @Test void databaseConstraintsAndHistoricalImmutability() {
  var draft=create("constraints-key","a");long id=draft.path("id").asLong();
  assertThatThrownBy(()->db.update("update factory_receivings set actual_quantity=0 where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
  assertThatThrownBy(()->db.update("update factory_receivings set shop_id=20 where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
  receiving.confirm(auth,id,"constraint-confirm",new Version(0L));
  assertThatThrownBy(()->db.update("insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(10,?,18,7)",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
  assertThatThrownBy(()->db.update("delete from factory_receivings where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
  assertThatThrownBy(()->db.update("update factory_finished_movements set quantity=19 where receiving_id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
 }
 @Test void historyFiltersAreShopScopedAndPaginated() {
  var first=create("history-one","a");create("history-two","b");
  receiving.confirm(auth,first.path("id").asLong(),"history-confirm",new Version(0L));
  assertThat(receiving.history(auth,0,1,null,null,null,null,null,null).getTotalElements()).isEqualTo(2);
  assertThat(receiving.history(auth,0,20,Status.CONFIRMED,LocalDate.of(2026,10,21),LocalDate.of(2026,10,21),first.path("receivingNumber").asText(),first.path("barcode").asText(),"A").getTotalElements()).isEqualTo(1);
  assertThat(receiving.history(auth,0,20,null,LocalDate.of(2026,10,22),null,null,null,null).isEmpty()).isTrue();
 }
 @Test void concurrentCreateWithChangedBatchCannotBypassIdempotency() throws Exception {
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {
   Callable<Boolean> first=()->{gate.await();try {create("same-create-key","a");return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}};
   Callable<Boolean> second=()->{gate.await();try {create("same-create-key","b");return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}};
   var one=pool.submit(first);var two=pool.submit(second);gate.countDown();
   assertThat(List.of(one.get(20,TimeUnit.SECONDS),two.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
   assertThat(count("factory_receivings")).isEqualTo(1);
  } finally {pool.shutdownNow();}
 }
 @Test void concurrentDifferentConfirmKeysCannotDuplicateStock() throws Exception {
  var receipt=create("different-create","a");long id=receipt.path("id").asLong();var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {
   List<Future<Boolean>> results=new ArrayList<>();
   for(String key:List.of("different-confirm-1","different-confirm-2")) results.add(pool.submit(()->{gate.await();try {receiving.confirm(auth,id,key,new Version(0L));return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}}));
   gate.countDown();assertThat(List.of(results.get(0).get(20,TimeUnit.SECONDS),results.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
   assertThat(count("factory_finished_movements")).isEqualTo(1);
   assertThat(db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("18");
  } finally {pool.shutdownNow();}
 }
 @Test void apiValidationErrorsAndDeletionConflictAreStructured() throws Exception {
  var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new ReceivingController(receiving),new CostingController(costing))
   .setControllerAdvice(new ReceivingExceptionHandler(),new CostingExceptionHandler(),new com.binhlaig.pos.common.GlobalExceptionHandler()).build();
  mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/factory/receivings").principal(auth).contentType("application/json").content("{}"))
   .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error").exists());
  var receipt=create("http-constraint","a");
  mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/factory/costings/"+source.id()+"?version="+source.version()).principal(auth))
   .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("COSTING_REFERENCED"));
 }
 Save bulk(String batch,String count,Long version) {
  return new Save(source.id(),source.items().getFirst().id(),source.version(),version,null,null,batch,warehouse,location,LocalDate.of(2026,10,23),null,"",StockKind.BULK,new BigDecimal(count));
 }
 void bulkSource(Object... changes) {
  var draft=costing.create(auth,new CostingDtos.Save("Bulk",null,List.of(CostingCalculatorTest.input(changes))));
  source=costing.finalizeSheet(auth,draft.id(),draft.version());
 }
 @Test void bulkLookupDraftReopenUpdateAndConfirmUsePurchaseBasisOnly() {
  bulkSource("purchase",30000,"unitName","finished pack");
  var lookup=receiving.lookup(auth,"FC-"+source.id()+"-"+source.items().getFirst().id());
  assertThat(lookup.path("bulk").path("quantityPerPackage").asText()).isEqualTo("10");
  assertThat(lookup.path("bulk").path("purchaseCostPerPackage").asText()).isEqualTo("30000");
  assertThat(lookup.has("bulkPreview")).isFalse();
  var draft=receiving.create(auth,"bulk-create",bulk("ONION-01","5",null));long id=draft.path("id").asLong();
  assertThat(receiving.get(auth,id)).isEqualTo(draft);
  assertThat(draft.path("actualQuantity").decimalValue()).isEqualByComparingTo("50");
  assertThat(draft.path("referenceValue").decimalValue()).isEqualByComparingTo("150000");
  assertThat(draft.path("expectedQuantity").decimalValue()).isEqualByComparingTo("18");
  assertThat(draft.path("snapshot").path("saleUnit").asText()).isEqualTo("finished pack");
  assertThat(draft.path("saleUnit").asText()).isEqualTo("kg");
  assertThat(count("factory_bulk_movements")).isZero();assertThat(receiving.bulkBalances(auth)).isEmpty();
  var updated=receiving.update(auth,id,bulk("ONION-01","6",0L));
  assertThat(updated.path("bulkPackageCount").asText()).isEqualTo("6");
  assertThat(updated.path("snapshot")).isEqualTo(draft.path("snapshot"));
  assertThatThrownBy(()->receiving.update(auth,id,bulk("ONION-01","7",0L))).hasMessageContaining("changed");
  receiving.update(auth,id,bulk("ONION-01","5",1L));
  var done=receiving.confirm(auth,id,"bulk-confirm",new Version(2L,StockKind.BULK));
  assertThat(receiving.confirm(auth,id,"bulk-confirm",new Version(2L,StockKind.BULK))).isEqualTo(done);
  assertThatThrownBy(()->receiving.confirm(auth,id,"bulk-confirm",new Version(3L,StockKind.BULK))).hasMessageContaining("different payload");
  assertThat(db.queryForObject("select quantity from factory_bulk_balances",BigDecimal.class)).isEqualByComparingTo("50");
  assertThat(count("factory_bulk_movements")).isEqualTo(1);
  assertThat(count("factory_finished_movements")).isZero();assertThat(count("factory_finished_balances")).isZero();
  assertThat(db.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isPositive();
  assertThatThrownBy(()->db.update("insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(10,?,5,7)",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
  assertThatThrownBy(()->db.update("insert into factory_pos_mappings(shop_id,product_id,receiving_id,stock_units_per_sale,pos_unit) values(10,999,?,1,'pack')",id)).hasMessageContaining("stock kind mismatch");
 }
 @Test void bulkDecimalBasisAndBatchRulesCancellationAndShopIsolation() {
  bulkSource("weightKg",new BigDecimal("1.25"),"lossKg",0,"packGrams",100,"purchase",30000,"containers",2);
  var draft=receiving.create(auth,"bulk-decimal",bulk(" delivery-a ","5",null));long id=draft.path("id").asLong();
  assertThat(draft.path("bulkBaseQuantity").asText()).isEqualTo("3.125");
  assertThat(draft.path("referenceValue").decimalValue()).isEqualByComparingTo("75000");
  assertThatThrownBy(()->receiving.create(auth,"bulk-duplicate",bulk("DELIVERY-A","1",null))).hasMessageContaining("active receipt");
  var next=receiving.create(auth,"bulk-next-batch",bulk("delivery-b","1",null));
  receiving.cancel(auth,next.path("id").asLong(),new Version(0L,StockKind.BULK));assertThat(receiving.bulkBalances(auth)).isEmpty();
  assertThatThrownBy(()->receiving.confirm(auth,id,"bulk-wrong-kind",new Version(0L))).hasMessageContaining("stock kind mismatch");
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));
  when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->receiving.get(other,id)).hasMessageContaining("404");
  assertThatThrownBy(()->receiving.confirm(other,id,"bulk-other-shop",new Version(0L,StockKind.BULK))).hasMessageContaining("404");
  assertThatThrownBy(()->receiving.create(other,"bulk-other-source",bulk("other","1",null))).hasMessageContaining("404");
  assertThat(receiving.bulkBalances(other)).isEmpty();
 }
 @Test void bulkConcurrentConfirmAndRollbackAreAtomic() throws Exception {
  bulkSource("purchase",30000);
  var draft=receiving.create(auth,"bulk-atomic-create",bulk("a","5",null));long id=draft.path("id").asLong();
  long revision=db.queryForObject("select coalesce((select version from factory_stock_revisions where shop_id=10),0)",Long.class);
  db.execute("CREATE FUNCTION bulk_test_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.status='CONFIRMED' THEN RAISE EXCEPTION 'injected failure'; END IF; RETURN NEW; END $$");
  db.execute("CREATE TRIGGER bulk_test_failure BEFORE UPDATE ON factory_receivings FOR EACH ROW EXECUTE FUNCTION bulk_test_failure()");
  try {assertThatThrownBy(()->receiving.confirm(auth,id,"bulk-atomic-confirm",new Version(0L,StockKind.BULK))).isInstanceOf(org.springframework.dao.DataAccessException.class);}
  finally {db.execute("DROP TRIGGER bulk_test_failure ON factory_receivings");db.execute("DROP FUNCTION bulk_test_failure()");}
  assertThat(count("factory_bulk_movements")).isZero();assertThat(count("factory_bulk_balances")).isZero();
  assertThat(receiving.get(auth,id).path("status").asText()).isEqualTo("DRAFT");
  assertThat(db.queryForObject("select coalesce((select version from factory_stock_revisions where shop_id=10),0)",Long.class)).isEqualTo(revision);
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {
   Callable<JsonNode> task=()->{gate.await();return receiving.confirm(auth,id,"bulk-atomic-confirm",new Version(0L,StockKind.BULK));};
   var one=pool.submit(task);var two=pool.submit(task);gate.countDown();
   assertThat(one.get(20,TimeUnit.SECONDS)).isEqualTo(two.get(20,TimeUnit.SECONDS));
  } finally {pool.shutdownNow();}
  assertThat(count("factory_bulk_movements")).isEqualTo(1);
  assertThat(db.queryForObject("select quantity from factory_bulk_balances",BigDecimal.class)).isEqualByComparingTo("50");
 }
 @Test void bulkDifferentConcurrentKeysCannotDoubleConfirmAndDraftIdentityCannotChange() throws Exception {
  var draft=receiving.create(auth,"bulk-keys-create",bulk("a","5",null));long id=draft.path("id").asLong();
  assertThatThrownBy(()->receiving.update(auth,id,request("a",new BigDecimal("18"),null,0L))).hasMessageContaining("stock kind mismatch");
  var r=bulk("a","5",0L);
  var changed=new Save(r.costingSheetId(),r.costingItemId()+1,r.sourceVersion(),0L,null,null,"a",warehouse,location,r.receivedDate(),null,"",StockKind.BULK,r.bulkPackageCount());
  assertThatThrownBy(()->receiving.update(auth,id,changed)).hasMessageContaining("source cannot change");
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try {
   List<Future<Boolean>> results=new ArrayList<>();
   for(String key:List.of("bulk-key-confirm-one","bulk-key-confirm-two")) results.add(pool.submit(()->{gate.await();try {receiving.confirm(auth,id,key,new Version(0L,StockKind.BULK));return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}}));
   gate.countDown();assertThat(List.of(results.get(0).get(20,TimeUnit.SECONDS),results.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
  } finally {pool.shutdownNow();}
  assertThat(count("factory_bulk_movements")).isEqualTo(1);
 }
 @Test void legacyStoredIdempotencyPayloadAndResponseStillReplay() throws Exception {
  var draft=create("legacy-original","a");long id=draft.path("id").asLong();
  var payload=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(standard("a"));payload.remove(List.of("stockKind","bulkPackageCount"));
  var oldResponse=draft.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)oldResponse).remove("stockKind");
  db.update("insert into factory_receiving_idempotency(shop_id,operation,key,payload,response) values(10,'CREATE','legacy-stored',?::jsonb,?::jsonb)",mapper.writeValueAsString(payload),mapper.writeValueAsString(oldResponse));
  assertThat(receiving.create(auth,"legacy-stored",standard("a"))).isEqualTo(oldResponse);
  var confirmed=receiving.confirm(auth,id,"legacy-confirm-new",new Version(0L));
  assertThat(receiving.confirm(auth,id,"legacy-confirm-new",new Version(0L,StockKind.FINISHED))).isEqualTo(confirmed);
  assertThat(count("factory_finished_movements")).isEqualTo(1);assertThat(count("factory_bulk_movements")).isZero();
 }
 @Test void bulkRejectsForeignWarehouseAndKeepsUnrepresentableFinishedSourceAvailable() {
  db.update("insert into factory_warehouses(id,shop_id,name) values(900001,20,'Other warehouse')");
  db.update("insert into factory_locations(id,shop_id,warehouse_id,name) values(900001,20,900001,'Other location')");
  var r=bulk("a","5",null);
  var foreign=new Save(r.costingSheetId(),r.costingItemId(),r.sourceVersion(),null,null,null,"a",900001L,900001L,r.receivedDate(),null,"",StockKind.BULK,r.bulkPackageCount());
  assertThatThrownBy(()->receiving.create(auth,"bulk-foreign-place",foreign)).hasMessageContaining("Active warehouse");
  assertThat(count("factory_receivings")).isZero();
  bulkSource("containers",3);
  var lookup=receiving.lookup(auth,"FC-"+source.id()+"-"+source.items().getFirst().id());
  assertThat(lookup.path("expectedQuantity").decimalValue()).isEqualByComparingTo("18");
  assertThat(lookup.has("bulk")).isFalse();assertThat(lookup.path("bulkUnavailableReason").asText()).contains("exact within 6 decimals");
  assertThatThrownBy(()->receiving.create(auth,"bulk-inexact-basis",bulk("a","5",null))).hasMessageContaining("exact within 6 decimals");
  create("finished-inexact","a");assertThat(count("factory_receivings")).isEqualTo(1);
 }
 @Test void ownerFactoryAndValidatedAccountRequired() {
  assertThatThrownBy(()->receiving.warehouses(null)).hasMessageContaining("401");
  for(var denied:List.of(CostingServiceTest.auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"),CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER")))
   assertThatThrownBy(()->receiving.warehouses(denied)).hasMessageContaining("403");
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("RESTAURANT").build()));
  assertThatThrownBy(()->receiving.warehouses(auth)).hasMessageContaining("403");
 }

 @Test void referencedFinalizedItemArchiveKeepsHistoryStockPhotosAndSibling() throws Exception {
  var draft=costing.create(auth,new CostingDtos.Save("Archive",null,List.of(CostingCalculatorTest.input(),CostingCalculatorTest.input("clientItemId","sibling"))));
  var file=new org.springframework.mock.web.MockMultipartFile("file",new byte[]{1});
  var metadata=new PhotoStorage.Metadata("image/jpeg",1,1,1);
  when(photos.write(file)).thenReturn(new PhotoStorage.Stored("historical.jpg",metadata));
  when(photos.read("historical.jpg")).thenReturn(new byte[]{42});
  draft=costing.upload(auth,draft.id(),draft.items().getFirst().id(),CostingDtos.Slot.PACKAGED,draft.version(),file);
  source=costing.finalizeSheet(auth,draft.id(),draft.version());
  long item=source.items().getFirst().id();
  var receipt=create("archive-item-receipt","archive");
  receipt=receiving.confirm(auth,receipt.path("id").asLong(),"archive-item-confirm",new Version(0L));
  var history=receiving.get(auth,receipt.path("id").asLong());String before=archiveHistorySnapshot();
  assertThatThrownBy(()->costing.deleteItem(auth,source.id(),item,source.version())).isInstanceOf(CostingReferencedException.class);
  var archived=costing.archiveItem(auth,source.id(),item,source.version());
  assertThat(archived.items()).hasSize(1);assertThat(archived.version()).isGreaterThan(source.version());
  assertThat(costing.get(auth,source.id(),true).items()).hasSize(2);
  assertThat(db.queryForObject("select archived_by_account_id from factory_costing_items where id=?",Long.class,item)).isEqualTo(7L);
  assertThatThrownBy(()->receiving.lookup(auth,"FC-"+source.id()+"-"+item)).hasMessageContaining("archived");
  assertThatThrownBy(()->receiving.create(auth,"archive-item-new",standard("new-batch"))).hasMessageContaining("archived");
  assertThat(receiving.get(auth,receipt.path("id").asLong())).isEqualTo(history);
  assertThat(archiveHistorySnapshot()).isEqualTo(before);
  assertThat(costing.image(auth,source.id(),item,CostingDtos.Slot.PACKAGED).bytes()).containsExactly((byte)42);
  verify(photos,never()).delete("historical.jpg");
  assertThatThrownBy(()->costing.archiveItem(auth,source.id(),item,source.version())).hasMessageContaining("409");
 }
 @Test void sheetArchiveHidesSelectionButExistingDraftStillConfirmsAcrossOnlyArchiveRevisions() {
  var receipt=create("archive-sheet-draft","archive-sheet");long item=source.items().getFirst().id();
  var archived=costing.archive(auth,source.id(),source.version());
  assertThat(archived.archived()).isTrue();assertThat(archived.archivedAt()).isNotNull();assertThat(archived.archivedByAccountId()).isEqualTo(7L);
  assertThat(costing.list(auth,0,20,"",null).getContent()).noneMatch(s->s.id().equals(source.id()));
  assertThatThrownBy(()->receiving.lookup(auth,"FC-"+source.id()+"-"+item)).hasMessageContaining("archived");
  assertThat(receiving.get(auth,receipt.path("id").asLong()).path("snapshot")).isEqualTo(receipt.path("snapshot"));
  var confirmed=receiving.confirm(auth,receipt.path("id").asLong(),"archive-sheet-confirm",new Version(0L));
  assertThat(confirmed.path("status").asText()).isEqualTo("CONFIRMED");
  assertThatThrownBy(()->costing.delete(auth,source.id(),archived.version())).isInstanceOf(CostingReferencedException.class);
  assertThatThrownBy(()->db.update("update factory_costing_sheets set title='changed' where id=?",source.id())).hasMessageContaining("read-only");
  assertThatThrownBy(()->db.update("update factory_costing_items set inputs=jsonb_set(inputs,'{product}','\"changed\"') where id=?",item)).hasMessageContaining("read-only");
 }
 @Test void existingBulkDraftCanConfirmAfterItemArchiveWithoutChangingItsSnapshot() {
  var receipt=receiving.create(auth,"archive-bulk-draft",bulk("archive-bulk","2",null));
  long item=source.items().getFirst().id();
  var archived=costing.archiveItem(auth,source.id(),item,source.version());
  assertThat(archived.items()).isEmpty();
  var confirmed=receiving.confirm(auth,receipt.path("id").asLong(),"archive-bulk-confirm",new Version(0L,StockKind.BULK));
  assertThat(confirmed.path("status").asText()).isEqualTo("CONFIRMED");
  assertThat(confirmed.path("snapshot")).isEqualTo(receipt.path("snapshot"));
  assertThat(count("factory_bulk_movements")).isEqualTo(1);
 }
 @Test void receivingCreationWinsRaceAndDeleteReturnsReferencedWithoutAbortedTransactionReuse() throws Exception {
  var created=new CountDownLatch(1);var release=new CountDownLatch(1);var attempted=new CountDownLatch(1);
  var pool=Executors.newFixedThreadPool(2);
  try {
   var insert=pool.submit(()->new TransactionTemplate(transactions).execute(tx->{
    var r=create("race-receiving-first","race");created.countDown();
    try {if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Timeout");}catch(InterruptedException e){throw new RuntimeException(e);}return r;
   }));
   assertThat(created.await(10,TimeUnit.SECONDS)).isTrue();
   var deletion=pool.submit(()->{attempted.countDown();costing.deleteItem(auth,source.id(),source.items().getFirst().id(),source.version());});
   assertThat(attempted.await(10,TimeUnit.SECONDS)).isTrue();assertThat(deletion.isDone()).isFalse();release.countDown();
   insert.get(10,TimeUnit.SECONDS);
   assertThatThrownBy(()->deletion.get(10,TimeUnit.SECONDS)).hasCauseInstanceOf(CostingReferencedException.class);
   assertThat(costing.get(auth,source.id()).items()).hasSize(1);
  } finally {release.countDown();pool.shutdownNow();}
 }
 @Test void deletionWinsRaceAndNewReceivingCannotReferenceDeletedItem() throws Exception {
  var deleted=new CountDownLatch(1);var release=new CountDownLatch(1);var attempted=new CountDownLatch(1);
  var pool=Executors.newFixedThreadPool(2);
  try {
   var deletion=pool.submit(()->new TransactionTemplate(transactions).execute(tx->{
    var result=costing.deleteItem(auth,source.id(),source.items().getFirst().id(),source.version());deleted.countDown();
    try {if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Timeout");}catch(InterruptedException e){throw new RuntimeException(e);}return result;
   }));
   assertThat(deleted.await(10,TimeUnit.SECONDS)).isTrue();
   var creation=pool.submit(()->{attempted.countDown();return create("race-delete-first","race");});
   assertThat(attempted.await(10,TimeUnit.SECONDS)).isTrue();assertThat(creation.isDone()).isFalse();release.countDown();
   deletion.get(10,TimeUnit.SECONDS);assertThatThrownBy(()->creation.get(10,TimeUnit.SECONDS)).hasMessageContaining("Costing source not found");
   assertThat(count("factory_receivings")).isZero();
  } finally {release.countDown();pool.shutdownNow();}
 }
 String archiveHistorySnapshot() {
  var text=new StringBuilder();
  for(String table:db.queryForList("select tablename from pg_tables where schemaname=current_schema() and tablename like 'factory_%' and tablename not in ('factory_costing_sheets','factory_costing_items','factory_costing_archive_versions') order by tablename",String.class))
   text.append(db.queryForObject("select coalesce(jsonb_agg(to_jsonb(t) order by to_jsonb(t)::text),'[]')::text from "+table+" t",String.class));
  return text.toString();
 }
}
