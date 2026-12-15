package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.modules.product.Product;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.flywaydb.core.Flyway;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class FactoryCheckoutPostgresTest {
 JdbcTemplate db; TransactionTemplate tx; FactoryStockService stock;
 String schema="checkout_"+UUID.randomUUID().toString().replace("-","");
 @BeforeEach void setup() {
  var ds=new DriverManagerDataSource(CostingPostgresTest.url()+ (CostingPostgresTest.url().contains("?")?"&":"?")+"currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  db=new JdbcTemplate(ds); db.execute("create schema "+schema);
  db.execute("create table products(id bigint primary key,shop_id bigint); create table shops(id bigint primary key,business_type text); create table users(id bigint primary key); insert into shops values(10,'FACTORY'),(20,'FACTORY'); insert into users values(7); insert into products values(1,10)");
  // This factory-only fixture has no authentication/commerce schema. Keep its migration range
  // aligned with the supplied V35 baseline; full catalog/commerce migration tests run separately.
  Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("55").load().migrate();
  tx=new TransactionTemplate(new DataSourceTransactionManager(ds)); stock=new FactoryStockService(db);
  db.execute("insert into factory_costing_sheets(id,shop_id,title,currency_code,status,calculation_version,created_by_account_id,created_at,updated_at) values(1,10,'Rice','MMK','DRAFT',1,7,now(),now())");
  db.execute("insert into factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs) values(1,1,'one',0,'{}')");
  db.execute("update factory_costing_sheets set status='FINALIZED',finalized_at=now() where id=1");
  db.execute("insert into factory_warehouses(id,shop_id,name) values(1,10,'Warehouse'); insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'Shelf')");
  db.execute("insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by) values(1,10,1,1,0,'{}','FC-1-1',10,10,1,'MMK','pack','A',1,1,current_date,7,7)");
  db.execute("update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=1; insert into factory_finished_balances values(10,1,1,0,1,1,'A','MMK','pack',10); insert into factory_pos_mappings(shop_id,product_id,receiving_id,stock_units_per_sale,pos_unit) values(10,1,1,2,'box')");
 }
 @AfterEach void cleanup(){if(db!=null) db.execute("drop schema "+schema+" cascade");}
 Product product(long shop){return Product.builder().id(1L).shopId(shop).build();}
 BigDecimal balance(){return db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class);}
 void sale(String ref,int qty){tx.executeWithoutResult(t->stock.sell(product(10),BigDecimal.valueOf(qty),ref));}
 @Test void conversionAndInsufficientStock(){sale("a",3);assertThat(balance()).isEqualByComparingTo("4");assertThatThrownBy(()->sale("b",3)).hasMessageContaining("Insufficient");assertThat(balance()).isEqualByComparingTo("4");}
 @Test void rollbackAndDuplicateCannotDeductTwice(){sale("same",1);assertThatThrownBy(()->sale("same",1)).isInstanceOf(Exception.class);assertThat(balance()).isEqualByComparingTo("8");assertThatThrownBy(()->tx.executeWithoutResult(t->{stock.sell(product(10),BigDecimal.ONE,"rollback");throw new IllegalStateException("rollback");})).hasMessage("rollback");assertThat(balance()).isEqualByComparingTo("8");}
 @Test void concurrentSalesCannotOversell() throws Exception {
  var pool=Executors.newFixedThreadPool(2);
  try { var tasks=pool.<Boolean>invokeAll(List.of(()->{try{sale("a",4);return true;}catch(Exception e){return false;}},()->{try{sale("b",4);return true;}catch(Exception e){return false;}}));assertThat(tasks.get(0).get() ^ tasks.get(1).get()).isTrue();assertThat(balance()).isEqualByComparingTo("2");}finally{pool.shutdownNow();}
 }
 @Test void rollbackDoesNotPublishEventsAndLedgerIsImmutable(){
  long before=db.queryForObject("select count(*) from factory_stock_events",Long.class);
  assertThatThrownBy(()->tx.executeWithoutResult(t->{stock.sell(product(10),BigDecimal.ONE,"event-rollback");throw new IllegalStateException("rollback");})).hasMessage("rollback");
  assertThat(db.queryForObject("select count(*) from factory_stock_events",Long.class)).isEqualTo(before);
  sale("committed",1);
  assertThat(db.queryForObject("select count(*) from factory_stock_events",Long.class)).isEqualTo(before+1);
  assertThatThrownBy(()->db.update("delete from factory_sale_movements")).hasMessageContaining("immutable");
 }
 @Test void crossShopRejected(){assertThatThrownBy(()->tx.executeWithoutResult(t->stock.sell(product(20),BigDecimal.ONE,"other"))).hasMessageContaining("mapping");assertThat(balance()).isEqualByComparingTo("10");}
}
