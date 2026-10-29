package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.user.UserRepository;
import com.binhlaig.pos.admin.ShopRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class PackingProductDeletePostgresTest {
 String schema; JdbcTemplate db; TransactionTemplate tx; PackingService service;
 @BeforeEach void setup(){
  String url=System.getenv("COSTING_TEST_URL");
  if(!url.matches("jdbc:postgresql://[^/]+/costing_test(?:\\?.*)?"))throw new IllegalArgumentException("Disposable costing_test database required");
  schema="packing_product_"+UUID.randomUUID().toString().replace("-","");
  var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  db=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  db.execute("create schema "+schema);
  db.execute("create table shops(id bigint primary key,shop_code text,shop_name text,business_type text);create table users(id bigint primary key,username text,password_hash text,shop_id bigint,roles text);create table products(id bigint primary key,shop_id bigint)");
  // Legacy pre-Factory tables were Hibernate-managed; V26 cannot bootstrap an empty DB.
  Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").load().migrate();
  db.execute("""
   insert into shops(id,shop_code,shop_name,business_type) values(10,'TEST10','Factory','FACTORY'),(20,'TEST20','Other','FACTORY');
   insert into users(id,username,password_hash,shop_id,roles) values(7,'test-owner','unused',10,'ADMIN'),(8,'other-owner','unused',20,'ADMIN');
   insert into factory_costing_sheets(id,shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(1,10,'Product','MMK',1,7,now(),now());
   insert into factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs,snapshot) values(1,1,'one',0,'{}','{"ready":true,"values":{"price":10}}');
   update factory_costing_sheets set status='FINALIZED',finalized_at=now() where id=1;
   insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');
   insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'Shelf');
   insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by,stock_kind)
    values(1,10,1,1,0,'{"productName":"Test Product","bulk":{"baseUnit":"KG","packageUnit":"bag","quantityPerPackage":"10"}}','FC-1-1',10,10,1,'MMK','pack','BULK',1,1,current_date,7,7,'BULK');
   insert into factory_bulk_receipt_details values(10,1,10,100);
   update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=1;
   insert into factory_bulk_movements(shop_id,receiving_id,quantity,created_by) values(10,1,100,7);
   insert into factory_bulk_balances values(10,1,1,0,1,1,'BULK','MMK','bag',10,'KG',90);
   insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity) values(10,1,1,0,1,1,'FG','MMK','pack',10);
  """);
  production(1,"FG");
  service=spy(new PackingService(db,new ObjectMapper(),mock(UserRepository.class),mock(ShopRepository.class)));
  doReturn(new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID())).when(service).owner(null);
 }
 void production(long id,String batch){production(id,batch,false);}
 void production(long id,String batch,boolean waste){
  db.update("""
   insert into factory_productions(id,shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,source_batch,source_receiving_id,snapshot,barcode,bulk_package_count,consumed_base_quantity,expected_output_quantity,output_package_base_quantity,actual_output_quantity,actual_waste_quantity,variance_reason,output_batch,production_date,currency,sale_unit,created_by,updated_by)
   values(?,10,1,1,0,1,1,'BULK',1,'{"productName":"Test Product","bulk":{"baseUnit":"KG","packageUnit":"bag","quantityPerPackage":"10"}}','FC-1-1',1,10,10,1,?,?, 'loss',?,current_date,'MMK','pack',7,7)
  """,id,waste?9:10,waste?1:0,batch);
  db.update("insert into factory_production_consumptions values(10,?,10,now(),7)",id);
  db.update("insert into factory_production_outputs values(10,?,?,now(),7)",id,waste?9:10);
  db.update("update factory_productions set status='CONFIRMED',confirmed_at=now(),confirmed_by=7,version=1 where id=?",id);
 }
 boolean runtimeRole;
 @AfterEach void cleanup(){if(db!=null){db.execute("drop schema if exists "+schema+" cascade");if(runtimeRole)db.execute("drop role "+schema+"_runtime");}}
 DeletePackingProductRequest request(){return new DeletePackingProductRequest(1L,1L,0L,1L,1L,"FG",List.of(new DeletePackingProductRequest.ProductionVersion(1L,1L)),"Unused run reversed");}
 Object delete(){return tx.execute(t->service.deletePackingProduct(null,request()));}
 long count(String table){return db.queryForObject("select count(*) from "+table,Long.class);}
 void intact(){assertThat(count("factory_productions")).isEqualTo(1);assertThat(count("factory_packing_product_deletions")).isZero();assertThat(db.queryForObject("select quantity from factory_bulk_balances",java.math.BigDecimal.class)).isEqualByComparingTo("90");}
 void order(String status){
  db.execute("insert into factory_customers(id,shop_id,type,code,name) values('00000000-0000-0000-0000-000000000001',10,'SHOP','BUYER','Buyer')");
  db.execute("""
   insert into factory_orders(id,shop_id,buyer_id,import_payload,document,created_by) values('00000000-0000-0000-0000-000000000002',10,'00000000-0000-0000-0000-000000000001','{}','{"lines":[{"costingItemId":1,"sourceVersion":0,"warehouseId":1,"locationId":1,"batch":"FG"}]}',7)
  """);
  if(!status.equals("DRAFT"))db.update("update factory_orders set status=?",status);
 }
 @Test void eligibleDeletesRowsRestoresBulkAndRemovesListAndLookup(){
  assertThat(delete().toString()).contains("\"deleted\":true");
  for(String table:List.of("factory_productions","factory_production_outputs","factory_production_consumptions","factory_finished_balances","factory_packing_stock","factory_packing_delete_scope"))assertThat(count(table)).isZero();
  assertThat(count("factory_receivings")).isEqualTo(1);assertThat(count("factory_costing_items")).isEqualTo(1);
  assertThat(db.queryForObject("select quantity from factory_bulk_balances",java.math.BigDecimal.class)).isEqualByComparingTo("100");
  assertThat(((Map<?,?>)service.products(null,"",null,null,null,null,0,50)).get("totalElements")).isEqualTo(0L);
  assertThat(service.lookup(null,"FC-1-1").toString()).doesNotContain("PRODUCT");
  assertThat(db.queryForObject("select productions->0->>'id' from factory_packing_product_deletions",String.class)).isEqualTo("1");
  assertThatThrownBy(()->db.update("delete from factory_packing_product_deletions")).hasMessageContaining("immutable");
  assertThatThrownBy(this::delete).hasMessageContaining("404");
 }
 @Test void anotherTenantCannotFindProduct(){doReturn(new AccountPrincipal(AccountPrincipal.AccountType.USER,8L,20L,UUID.randomUUID())).when(service).owner(null);assertThatThrownBy(this::delete).hasMessageContaining("404");intact();}
 @Test void staleProductionVersion(){assertThatThrownBy(()->tx.execute(t->service.deletePackingProduct(null,new DeletePackingProductRequest(1L,1L,0L,1L,1L,"FG",List.of(new DeletePackingProductRequest.ProductionVersion(1L,0L)),null)))).hasMessage("STALE_VERSION");intact();}
 @Test void activeReservation(){order("DRAFT");db.execute("insert into factory_order_reservations(shop_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity) values(10,'00000000-0000-0000-0000-000000000002',1,0,1,1,'FG',2)");assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_REFERENCED");intact();}
 @Test void cancelledOrderRetained(){order("CANCELLED");assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_REFERENCED");intact();}
 @Test void originalOrderImportReferenceIsRetainedAfterDraftEdit(){order("DRAFT");db.execute("update factory_orders set document='{\"lines\":[]}'");
  // import_payload is immutable, so seed a separate original order with that reference.
  db.execute("insert into factory_orders(id,shop_id,buyer_id,import_payload,document,created_by) select '00000000-0000-0000-0000-000000000004',shop_id,buyer_id,'{\"lines\":[{\"costingItemId\":1,\"sourceVersion\":0,\"warehouseId\":1,\"locationId\":1,\"batch\":\"FG\"}]}','{\"lines\":[]}',created_by from factory_orders limit 1");
  assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_REFERENCED");intact();
 }
 @Test void warehouseArchiveIsRetained(){db.execute("insert into factory_warehouse_archives(shop_id,stock_kind,item_id,source_version,warehouse_id,location_id,batch,name,reason) values(10,'FINISHED',1,0,1,1,'FG','Test Product','Historical stock')");assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_IMMUTABLE_DEPENDENCY");intact();}
 @Test void changedBulkConversionIsNotRestored(){db.execute("update factory_bulk_balances set quantity_per_package=11");assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_STOCK_CONFLICT");intact();}
 @Test void recordedWasteCannotBeCreditedBackToUsableBulk(){
  production(2,"WASTE",true);db.execute("update factory_bulk_balances set quantity=80;insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity) values(10,1,1,0,1,1,'WASTE','MMK','pack',9)");
  var r=new DeletePackingProductRequest(1L,1L,0L,1L,1L,"WASTE",List.of(new DeletePackingProductRequest.ProductionVersion(2L,1L)),null);
  assertThatThrownBy(()->tx.execute(t->service.deletePackingProduct(null,r))).hasMessage("PACKING_PRODUCT_IMMUTABLE_DEPENDENCY");
  assertThat(count("factory_productions")).isEqualTo(2);assertThat(count("factory_packing_product_deletions")).isZero();assertThat(db.queryForObject("select quantity from factory_bulk_balances",java.math.BigDecimal.class)).isEqualByComparingTo("80");
 }
 @Test void stockMismatch(){db.execute("update factory_finished_balances set quantity=9");assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_STOCK_CONFLICT");intact();}
 @Test void inconsistentBulkLedger(){db.execute("update factory_bulk_balances set quantity=89");assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_STOCK_CONFLICT");assertThat(count("factory_productions")).isEqualTo(1);}
 @Test void sharedStockRequiresAllProductionVersionsAndPreservesOtherBatch(){
  production(2,"FG");production(3,"OTHER");db.execute("update factory_bulk_balances set quantity=70;update factory_finished_balances set quantity=20");
  assertThatThrownBy(this::delete).hasMessage("STALE_VERSION");
  var r=new DeletePackingProductRequest(1L,1L,0L,1L,1L,"FG",List.of(new DeletePackingProductRequest.ProductionVersion(1L,1L),new DeletePackingProductRequest.ProductionVersion(2L,1L)),null);
  tx.execute(t->service.deletePackingProduct(null,r));assertThat(count("factory_productions")).isEqualTo(1);
  assertThat(db.queryForObject("select quantity from factory_bulk_balances",java.math.BigDecimal.class)).isEqualByComparingTo("90");
 }
 @Test void simulatedFailureRollsBackAuditScopeBalancesAndDeletes(){
  db.execute("create function fail_delete_test() returns trigger language plpgsql as $$ begin raise exception 'simulated failure'; end $$;create trigger fail_delete_test before delete on factory_finished_balances for each row execute function fail_delete_test()");
  assertThatThrownBy(this::delete).hasMessageContaining("simulated failure");intact();assertThat(count("factory_packing_delete_scope")).isZero();
 }
 @Test void deferredCommitFailureCannotReportSuccess(){
  db.execute("create function fail_commit_test() returns trigger language plpgsql as $$ begin raise exception 'simulated commit failure'; end $$;create constraint trigger fail_commit_test after insert on factory_packing_product_deletions deferrable initially deferred for each row execute function fail_commit_test()");
  assertThatThrownBy(this::delete).rootCause().hasMessageContaining("simulated commit failure");intact();assertThat(count("factory_packing_delete_scope")).isZero();
 }
 @Test void successfulOperationDoesNotLeaveBypassForUnrelatedProductionInSameTransaction(){
  production(2,"OTHER");db.execute("update factory_bulk_balances set quantity=80");
  assertThatThrownBy(()->tx.execute(t->{service.deletePackingProduct(null,request());db.execute("delete from factory_productions where id=2");return true;})).hasMessageContaining("immutable");
  assertThat(count("factory_productions")).isEqualTo(2);assertThat(count("factory_packing_product_deletions")).isZero();assertThat(count("factory_packing_delete_scope")).isZero();
 }
 @Test void ordinaryImmutableOperationsRemainBlocked(){
  for(String table:List.of("factory_productions","factory_production_outputs","factory_production_consumptions","factory_bulk_movements"))assertThatThrownBy(()->db.update("delete from "+table)).hasMessageContaining("immutable");
  assertThatThrownBy(()->db.update("update factory_production_outputs set quantity=9")).hasMessageContaining("immutable");intact();
 }
 @Test void runtimeRoleCannotForgeScopeAndTemporaryTablesCannotShadowTrustedTables(){
  String role=schema+"_runtime";db.execute("create role "+role+" nologin");runtimeRole=true;
  db.execute("grant usage on schema "+schema+" to "+role);
  db.execute("grant execute on function factory_delete_packing_product(bigint,bigint,bigint,bigint,bigint,bigint,bigint,jsonb,text) to "+role);
  assertThatThrownBy(()->tx.execute(t->{db.execute("set local role "+role);db.execute("insert into factory_packing_delete_scope values(pg_backend_pid(),txid_current(),10,1)");return true;})).rootCause().hasMessageContaining("permission denied");
  assertThatThrownBy(()->tx.execute(t->{db.execute("set local role "+role);db.execute("insert into factory_packing_product_deletions default values");return true;})).rootCause().hasMessageContaining("permission denied");
  tx.execute(t->{db.execute("set local role "+role);db.execute("create temp table factory_productions(fake text);create temp table factory_packing_delete_scope(fake text)");return service.deletePackingProduct(null,request());});
  assertThat(count("factory_packing_product_deletions")).isEqualTo(1);
 }
 void mapping(){db.execute("insert into products values(1,10);insert into factory_pos_mappings(shop_id,product_id,production_id,stock_units_per_sale,pos_unit) values(10,1,1,1,'pack')");}
 @Test void posMappingIsRetainedEvenWithoutSales(){mapping();assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_IMMUTABLE_DEPENDENCY");intact();}
 @Test void posSaleHistoryIsRetained(){
  mapping();var stock=new com.binhlaig.pos.factory.stock.FactoryStockService(db);
  tx.execute(t->stock.sell(com.binhlaig.pos.modules.product.Product.builder().id(1L).shopId(10L).build(),java.math.BigDecimal.ONE,"test-sale"));
  assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_SOLD");intact();assertThat(count("factory_sale_movements")).isEqualTo(1);
 }
 @Test void confirmedDispatchHistoryIsRetained(){
  order("CONFIRMED");
  tx.execute(t->{db.execute("""
   insert into factory_order_reservations(shop_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity) values(10,'00000000-0000-0000-0000-000000000002',1,0,1,1,'FG',2);
   insert into factory_dispatches(id,shop_id,order_id,order_version,fulfillment_revision,dispatch_date,responsible_name,order_snapshot,import_payload,created_by,updated_by)
    select '00000000-0000-0000-0000-000000000003',10,id,version,0,current_date,'Driver',(document-'lines')||jsonb_build_object('id',id,'orderNumber',order_number),'{}',7,7 from factory_orders;
   insert into factory_dispatch_lines(shop_id,dispatch_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity,snapshot)
    select 10,'00000000-0000-0000-0000-000000000003',id,1,0,1,1,'FG',2,document->'lines'->0 from factory_orders;
   insert into factory_dispatch_movements(shop_id,dispatch_id,order_id,item_id,source_version,warehouse_id,location_id,batch,production_id,quantity,created_by)
    values(10,'00000000-0000-0000-0000-000000000003','00000000-0000-0000-0000-000000000002',1,0,1,1,'FG',1,2,7);
   update factory_dispatches set status='CONFIRMED',confirmed_at=now(),confirmed_by=7;
  """);return true;});
  assertThatThrownBy(this::delete).hasMessage("PACKING_PRODUCT_DISPATCHED");intact();assertThat(count("factory_dispatch_movements")).isEqualTo(1);
 }
 @Test void checkoutAndDeleteSerializeWithoutLosingSale() throws Exception {
  mapping();var pool=Executors.newFixedThreadPool(2);var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
  try{
   var checkout=pool.submit(()->tx.execute(t->{service.lock(10);locked.countDown();try{if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException("timeout");}catch(InterruptedException e){throw new RuntimeException(e);}
    return new com.binhlaig.pos.factory.stock.FactoryStockService(db).sell(com.binhlaig.pos.modules.product.Product.builder().id(1L).shopId(10L).build(),java.math.BigDecimal.ONE,"concurrent-sale");}));
   assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();var deletion=pool.submit(this::delete);release.countDown();assertThat(checkout.get(10,TimeUnit.SECONDS)).isTrue();
   assertThatThrownBy(()->deletion.get(10,TimeUnit.SECONDS)).hasCauseInstanceOf(PackingService.Conflict.class);intact();assertThat(count("factory_sale_movements")).isEqualTo(1);
  }finally{release.countDown();pool.shutdownNow();}
 }
 @Test void concurrentDeleteHasExactlyOneWinner() throws Exception {
  var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try{Callable<Boolean> task=()->{gate.await();try{delete();return true;}catch(org.springframework.web.server.ResponseStatusException e){return false;}};var a=pool.submit(task);var b=pool.submit(task);gate.countDown();assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);assertThat(count("factory_packing_product_deletions")).isEqualTo(1);}finally{pool.shutdownNow();}
 }
}





