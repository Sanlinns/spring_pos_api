package com.binhlaig.pos.factory.costing;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class RawReceivingBatchMigrationPostgresTest {
 @Test void upgradeFromV41PreservesRawInventoryAndLegacyQuantityConstraints() {
  String schema="raw_batch_upgrade_"+UUID.randomUUID().toString().replace("-","");
  var ds=new DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));var db=new JdbcTemplate(ds);
  db.execute("create schema "+schema);
  try {
   db.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10);insert into users values(7)");
   Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("41").load().migrate();
   db.execute("insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'A-01');insert into factory_raw_materials(id,shop_id,name,unit) values(1,10,'Onions','KG')");
   db.execute("insert into factory_raw_receivings(id,shop_id,material_id,unit,supplier,expected_quantity,actual_quantity,purchase_cost_per_unit,currency,batch,warehouse_id,location_id,received_date,created_by,updated_by) values(1,10,1,'KG','Aung',60,60,1,'MMK','A',1,1,'2026-10-22',7,7)");
   db.execute("insert into factory_raw_lots(id,shop_id,receiving_id,material_id,warehouse_id,location_id) values(1,10,1,1,1,1);insert into factory_raw_balances values(10,1,60);insert into factory_raw_movements(shop_id,lot_id,receiving_id,quantity,created_by) values(10,1,1,60,7);update factory_raw_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=1");
   String projection="select jsonb_build_object('id',id,'status',status,'quantity',actual_quantity,'version',version,'cost',purchase_cost_per_unit)::text from factory_raw_receivings where id=1";
   String before=db.queryForObject(projection,String.class);
   var latest=Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load();int pending=latest.info().pending().length;assertThat(latest.migrate().migrationsExecuted).isEqualTo(pending);latest.validate();
   assertThat(db.queryForObject(projection,String.class)).isEqualTo(before);
   assertThat(db.queryForObject("select quantity::text from factory_raw_balances",String.class)).isEqualTo("60");assertThat(db.queryForObject("select count(*) from factory_raw_movements",Long.class)).isEqualTo(1);
   assertThatThrownBy(()->db.execute("insert into factory_raw_receivings(id,shop_id,material_id,unit,supplier,expected_quantity,actual_quantity,purchase_cost_per_unit,currency,batch,warehouse_id,location_id,received_date,created_by,updated_by) values(2,10,1,'KG','Aung',60,null,1,'MMK','B',1,1,'2026-10-22',7,7)")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
   assertThatThrownBy(()->db.update("update factory_raw_receivings set actual_purchase_cost=5 where id=1")).hasMessageContaining("immutable");
  }finally{db.execute("drop schema "+schema+" cascade");}
 }
}
