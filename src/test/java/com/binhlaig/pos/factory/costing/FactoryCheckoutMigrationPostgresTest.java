package com.binhlaig.pos.factory.costing;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class FactoryCheckoutMigrationPostgresTest {
 String snapshot(JdbcTemplate db) {
  var result=new StringBuilder();
  for(var table:List.of("factory_receivings","factory_finished_movements","factory_finished_balances","factory_sale_movements","factory_pos_mappings"))
   result.append(db.queryForObject("select coalesce(jsonb_agg(to_jsonb(t)-'inventory_scope'-'stock_kind'-'production_id'-'reserved_quantity' order by (to_jsonb(t)-'stock_kind'-'production_id'-'reserved_quantity')::text),'[]')::text from "+table+" t",String.class));
  return result.toString();
 }
 @Test void v43UpgradePreservesExistingReceiptMappingSaleAndBalanceAndSeedsSharedRevision() {
  String schema="factory_checkout_upgrade_"+UUID.randomUUID().toString().replace("-","");
  var ds=new DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));var db=new JdbcTemplate(ds);db.execute("create schema "+schema);
  try {
   db.execute("create table shops(id bigint primary key,business_type text);create table users(id bigint primary key);create table products(id bigint primary key,shop_id bigint);insert into shops values(10,'FACTORY');insert into users values(7);insert into products values(1,10)");
   Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("43").load().migrate();
   db.execute("insert into factory_costing_sheets(id,shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(1,10,'Rice','MMK',1,7,now(),now());insert into factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs) values(1,1,'one',0,'{}');update factory_costing_sheets set status='FINALIZED',finalized_at=now() where id=1");
   db.execute("insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'A-01')");
   db.execute("insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by) values(1,10,1,1,0,'{}','FC-1-1',10,10,1,'MMK','pack','A',1,1,'2026-10-22',7,7)");
   db.execute("update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=1;insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(10,1,10,7);insert into factory_finished_balances values(10,1,1,0,1,1,'A','MMK','pack',10);insert into factory_pos_mappings values(10,1,1,2,'box');update factory_finished_balances set quantity=8;insert into factory_sale_movements(shop_id,product_id,receiving_id,quantity,reference) values(10,1,1,2,'POS:existing:0')");
   String before=snapshot(db);long latest=db.queryForObject("select max(id) from factory_stock_events where shop_id=10",Long.class);
   var flyway=Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load();int pending=flyway.info().pending().length;assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);flyway.validate();
   assertThat(snapshot(db)).isEqualTo(before);assertThat(db.queryForObject("select inventory_scope from factory_pos_mappings",String.class)).isEqualTo("WAREHOUSE");
   assertThat(db.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(latest);
   db.execute("update factory_finished_balances set quantity=7");assertThat(db.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(latest+1);
   assertThat(db.queryForObject("select count(*) from factory_sale_movements",Long.class)).isEqualTo(1);
  }finally{db.execute("drop schema "+schema+" cascade");}
 }
}
