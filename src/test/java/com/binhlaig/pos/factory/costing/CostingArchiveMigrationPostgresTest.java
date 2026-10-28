package com.binhlaig.pos.factory.costing;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class CostingArchiveMigrationPostgresTest {
 @Test void v50UpgradePreservesHistoryForeignKeysAndAppliedChecksums() {
  String schema="costing_archive_upgrade_"+UUID.randomUUID().toString().replace("-","");
  var ds=new DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
  var db=new JdbcTemplate(ds);db.execute("create schema "+schema);
  try {
   db.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10);insert into users values(7)");
   Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("50").load().migrate();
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
   String before=snapshot(db);
   var constraints=db.queryForList("select c.conname,pg_get_constraintdef(c.oid) as definition from pg_constraint c join pg_namespace n on n.oid=c.connamespace where n.nspname=? and c.contype='f' order by c.conname",schema);
   var checksums=db.queryForList("select version,checksum from flyway_schema_history where version is not null order by installed_rank");
   var upgrade=Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("51").load();
   assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);upgrade.validate();
   assertThat(snapshot(db)).isEqualTo(before);
   assertThat(db.queryForList("select version,checksum from flyway_schema_history where version<>'51' and version is not null order by installed_rank")).isEqualTo(checksums);
   assertThat(db.queryForList("select c.conname,pg_get_constraintdef(c.oid) as definition from pg_constraint c join pg_namespace n on n.oid=c.connamespace where n.nspname=? and c.contype='f' and c.conname not like '%archived_by_account_id%' order by c.conname",schema)).isEqualTo(constraints);
   db.update("update factory_costing_items set archived=true,archived_at=now(),archived_by_account_id=7 where id=1");
   assertThat(snapshot(db)).isEqualTo(before);
   assertThatThrownBy(()->db.update("update factory_costing_items set inputs=jsonb_set(inputs,'{product}','\"Changed\"') where id=1")).hasMessageContaining("read-only");
   assertThat(upgrade.migrate().migrationsExecuted).isZero();
  } finally {db.execute("drop schema "+schema+" cascade");}
 }
 String snapshot(JdbcTemplate db) {
  var text=new StringBuilder();
  for(String table:new String[]{"factory_costing_sheets","factory_costing_items","factory_receivings","factory_finished_balances","factory_finished_movements"})
   text.append(db.queryForObject("select coalesce(jsonb_agg(to_jsonb(t)-'archived'-'archived_at'-'archived_by_account_id' order by (to_jsonb(t)-'archived'-'archived_at'-'archived_by_account_id')::text),'[]')::text from "+table+" t",String.class));
  return text.toString();
 }
}
