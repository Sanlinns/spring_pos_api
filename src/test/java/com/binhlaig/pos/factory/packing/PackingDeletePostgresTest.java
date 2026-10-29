package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.user.UserRepository;
import com.binhlaig.pos.admin.ShopRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class PackingDeletePostgresTest {
 String schema; JdbcTemplate db; TransactionTemplate tx; PackingService service; ObjectMapper json=new ObjectMapper();
 UUID buyer=UUID.randomUUID(),id=UUID.randomUUID();
 @BeforeEach void setup(){
  schema="packing_delete_"+UUID.randomUUID().toString().replace("-","");
  String url=System.getenv("COSTING_TEST_URL");
  if(!url.matches("jdbc:postgresql://[^/]+/costing_test(?:\\?.*)?"))throw new IllegalArgumentException("Explicit disposable costing_test database required");
  var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  db=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));db.execute("create schema "+schema);
  db.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10),(20);insert into users values(7)");
  Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("52").load().migrate();
  db.update("insert into factory_customers(id,shop_id,type,code,name) values(?,10,'SHOP','CU-TEST','Buyer')",buyer);
  db.update("insert into factory_orders(id,shop_id,buyer_id,client_draft_id,import_payload,document,created_by) values(?,10,?,?,'{}','{}',7)",id,buyer,id);
  service=spy(new PackingService(db,json,mock(UserRepository.class),mock(ShopRepository.class)));
  doReturn(new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID())).when(service).owner(null);
 }
 @AfterEach void cleanup(){if(db!=null)db.execute("drop schema "+schema+" cascade");}
 Object delete(long version){return tx.execute(s->service.delete(null,id,json.createObjectNode().put("version",version)));}
 @Test void deletionRetainsIdentityFiltersListsAndPreventsRestoration(){
  assertThat(delete(0).toString()).contains("\"deleted\":true");
  assertThat(delete(0).toString()).contains("\"version\":1");
  assertThatThrownBy(()->delete(1)).hasMessage("STALE_VERSION");
  assertThat(db.queryForObject("select count(*) from factory_orders where id=? and deleted_by=7 and deleted_at is not null",Long.class,id)).isEqualTo(1);
  assertThat(((Map<?,?>)service.orders(null,null,0,50)).get("totalElements")).isEqualTo(0L);
  assertThatThrownBy(()->service.getOrder(null,id)).hasMessageContaining("404");
  assertThatThrownBy(()->tx.execute(s->service.update(null,id,json.createObjectNode().put("version",1)))).hasMessageContaining("404");
  for(String op:List.of("confirm","reprice","cancel"))assertThatThrownBy(()->tx.execute(s->service.transition(null,id,op,"retry-key",json.createObjectNode().put("version",1)))).hasMessageContaining("404");
  assertThatThrownBy(()->tx.execute(s->service.create(null,"create-retry",json.createObjectNode().put("clientDraftId",id.toString())))).isInstanceOf(PackingService.Conflict.class);
  assertThatThrownBy(()->db.update("update factory_orders set deleted_at=null,deleted_by=null where id=?",id)).hasMessageContaining("immutable");
  assertThatThrownBy(()->db.update("delete from factory_orders where id=?",id)).hasMessageContaining("immutable");
  assertThatThrownBy(()->db.update("insert into factory_order_fulfillments(shop_id,order_id) values(10,?)",id)).hasMessageContaining("Live order");
 }
 @Test void confirmedCancelledAndReferencedOrdersArePreserved(){
  db.update("insert into factory_order_fulfillments(shop_id,order_id) values(10,?)",id);
  assertThatThrownBy(()->delete(0)).hasMessage("ORDER_REFERENCED");
  assertThatThrownBy(()->db.update("update factory_orders set deleted_at=now(),deleted_by=7,version=version+1 where id=?",id)).hasMessageContaining("unreferenced");
  db.update("update factory_orders set status='CONFIRMED',version=1 where id=?",id);
  assertThatThrownBy(()->delete(1)).hasMessage("INVALID_STATUS");
  db.update("update factory_orders set status='CANCELLED',version=2 where id=?",id);
  assertThatThrownBy(()->delete(2)).hasMessage("INVALID_STATUS");
  assertThat(db.queryForObject("select status from factory_orders where id=?",String.class,id)).isEqualTo("CANCELLED");
 }
 @Test void reservationHistoryBlocksDeleteWithoutChangingBalances(){
  db.execute("""
                insert into factory_costing_sheets(id,shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at)
                 values(1,10,'History','MMK',1,7,now(),now());
                insert into factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs) values(1,1,'one',0,'{}');
                update factory_costing_sheets set status='FINALIZED',finalized_at=now() where id=1;
                insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');
                insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'Shelf');
                insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by)
                 values(1,10,1,1,0,'{}','FC-1-1',10,10,1,'MMK','pack','A',1,1,'2026-10-27',7,7);
                update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=1;
                insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(10,1,10,7);
                insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity)
                 values(10,1,1,0,1,1,'A','MMK','pack',10);

  """);
  db.update("insert into factory_order_reservations(shop_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity) values(10,?,1,0,1,1,'A',3)",id);
  assertThatThrownBy(()->delete(0)).hasMessage("ORDER_REFERENCED");
  assertThat(db.queryForObject("select quantity from factory_finished_balances",java.math.BigDecimal.class)).isEqualByComparingTo("10");
  assertThat(db.queryForObject("select reserved_quantity from factory_finished_balances",java.math.BigDecimal.class)).isEqualByComparingTo("3");
  db.update("update factory_order_reservations set released_at=now() where order_id=?",id);
  assertThatThrownBy(()->delete(0)).hasMessage("ORDER_REFERENCED");
  assertThat(db.queryForObject("select reserved_quantity from factory_finished_balances",java.math.BigDecimal.class)).isZero();
 }
 @Test void dispatchHistorySurvivesDeletionRejection(){
  db.update("update factory_orders set status='CONFIRMED',version=1 where id=?",id);
  db.update("insert into factory_dispatches(id,shop_id,order_id,order_version,fulfillment_revision,dispatch_date,responsible_name,order_snapshot,import_payload,created_by,updated_by) select ?,shop_id,id,version,0,current_date,'Driver',(document-'lines')||jsonb_build_object('id',id,'orderNumber',order_number),'{}',7,7 from factory_orders where id=?",UUID.randomUUID(),id);
  assertThatThrownBy(()->delete(1)).hasMessage("INVALID_STATUS");
  assertThat(db.queryForObject("select count(*) from factory_dispatches where order_id=?",Long.class,id)).isEqualTo(1);
 }
 @Test void cachedCreateDoesNotReopenDeletedDraft(){
  var response=service.getOrder(null,id);
  db.update("insert into factory_order_idempotency(shop_id,operation,key,payload,response) values(10,'CREATE','create-key','{}',?::jsonb)",response.toString());
  delete(0);
  assertThatThrownBy(()->tx.execute(t->service.create(null,"create-key",json.createObjectNode()))).hasMessageContaining("404");
  assertThatThrownBy(()->tx.execute(t->service.create(null,"other-key",json.createObjectNode().put("clientDraftId",id.toString())))).hasMessage("CLIENT_DRAFT_CONFLICT");
 }
 @Test void crossShopAndStaleRequestsCannotMutate(){
  assertThatThrownBy(()->delete(4)).hasMessage("STALE_VERSION");
  doReturn(new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,20L,UUID.randomUUID())).when(service).owner(null);
  assertThatThrownBy(()->delete(0)).hasMessageContaining("404");
  assertThat(db.queryForObject("select version from factory_orders where id=?",Long.class,id)).isZero();
 }
 @Test void concurrentExactDeletesAreSafe() throws Exception {
  var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
  try {var tasks=new ArrayList<Future<Object>>();for(int i=0;i<2;i++)tasks.add(pool.submit(()->{start.await();return delete(0);}));start.countDown();
   for(var f:tasks)assertThat(f.get(10,TimeUnit.SECONDS).toString()).contains("\"deleted\":true");
   assertThat(db.queryForObject("select version from factory_orders where id=?",Long.class,id)).isEqualTo(1L);
  }finally{pool.shutdownNow();}
 }
 @Test void deleteAndUpdateSerializeAtTheSameBoundary() throws Exception {
  var pool=Executors.newFixedThreadPool(2);var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
  try {
   var update=pool.submit(()->tx.execute(s->{service.lock(10);db.update("update factory_orders set version=version+1 where id=?",id);locked.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}return true;}));
   assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();var deletion=pool.submit(()->delete(0));release.countDown();update.get(10,TimeUnit.SECONDS);
   assertThatThrownBy(()->deletion.get(10,TimeUnit.SECONDS)).hasCauseInstanceOf(PackingService.Conflict.class);
   assertThat(db.queryForObject("select deleted_at is null from factory_orders where id=?",Boolean.class,id)).isTrue();
  }finally{release.countDown();pool.shutdownNow();}
 }
}
