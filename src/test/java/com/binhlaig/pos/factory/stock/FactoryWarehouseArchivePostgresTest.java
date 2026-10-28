package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.binhlaig.pos.factory.stock.FactoryWarehouseArchiveController.*;

/** Opt-in: only a database explicitly named as disposable can be used. No Docker. */
@EnabledIfEnvironmentVariable(named="WAREHOUSE_ARCHIVE_TEST_URL",matches="jdbc:postgresql://.*/warehouse_archive_test(?:\\?.*)?")
class FactoryWarehouseArchivePostgresTest {
 @Test void migrationArchiveRestorePreserveAllFactoryData() {
  String schema="archive_"+UUID.randomUUID().toString().replace("-","");
  String url=System.getenv("WAREHOUSE_ARCHIVE_TEST_URL");
  var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,
   System.getenv().getOrDefault("WAREHOUSE_ARCHIVE_TEST_USER","postgres"),System.getenv().getOrDefault("WAREHOUSE_ARCHIVE_TEST_PASSWORD",""));
  var db=new JdbcTemplate(ds); db.execute("create schema "+schema);
  try {
   db.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10),(20);insert into users values(7)");
   var flyway=Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").load();
   flyway.migrate();flyway.validate();assertThat(flyway.migrate().migrationsExecuted).isZero();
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
   db.execute("""
    insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by,stock_kind)
     values(2,10,1,1,0,'{}','FC-1-1',10,10,1,'MMK','pack','B',1,1,'2026-10-27',7,7,'BULK');
    update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=2;
   """);
   db.execute("insert into factory_locations(id,shop_id,warehouse_id,name) values(2,10,1,'Other shelf')");
   db.execute("""
    insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by)
     select v.id,10,1,1,v.version,'{}','FC-1-1',10,10,1,'MMK','pack',v.batch,1,v.location,'2026-10-27',7,7
     from (values (3,1,1,'A'),(4,0,2,'A'),(5,0,1,'C')) v(id,version,location,batch);
    update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id in (3,4,5);
   """);
   var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);
   when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
   when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
   var api=new FactoryWarehouseArchiveController(db,users,shops);
   var auth=FactoryWarehouseArchiveControllerTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
   var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
   String before=snapshot(db,schema);
   Key finished=new Key("FINISHED",1L,0L,1L,1L," a ");Key bulk=new Key("BULK",1L,0L,1L,1L,"b");
   var archived=tx.execute(s->api.archive(auth,new ArchiveRequest(finished," Rice "," Old ")));
   assertThat(archived.key().batch()).isEqualTo("A");assertThat(archived.name()).isEqualTo("Rice");assertThat(archived.reason()).isEqualTo("Old");assertThat(archived.archivedAt()).isNotNull();
   assertThat(tx.<ArchivedRow>execute(s->api.archive(auth,new ArchiveRequest(finished,"Changed","Changed")))).isEqualTo(archived);
   tx.execute(s->api.archive(auth,new ArchiveRequest(bulk,"Bulk","Hidden")));
   assertThat(api.list(auth)).hasSize(2);
   for(Key invalid:List.of(new Key("FINISHED",1L,9L,1L,1L,"A"),new Key("FINISHED",1L,0L,1L,9L,"A"),new Key("FINISHED",1L,0L,1L,1L,"B"),new Key("FINISHED",99L,0L,1L,1L,"A")))
    assertThatThrownBy(()->tx.execute(s->api.archive(auth,new ArchiveRequest(invalid,"Rice","Old")))).hasMessageContaining("not found");
   for(Key independent:List.of(new Key("FINISHED",1L,1L,1L,1L,"A"),new Key("FINISHED",1L,0L,1L,2L,"A"),new Key("FINISHED",1L,0L,1L,1L,"C"))) {
    tx.execute(s->api.archive(auth,new ArchiveRequest(independent,"Independent","Hidden")));
    assertThat(api.list(auth)).hasSize(3);
    tx.execute(s->api.restore(auth,independent));assertThat(api.list(auth)).hasSize(2);
   }
   assertThat(snapshot(db,schema)).isEqualTo(before);
   db.update("update factory_finished_balances set quantity=0 where shop_id=10");
   String zero=snapshot(db,schema);assertThat(api.list(auth)).hasSize(2);
   for(int i=0;i<2;i++) assertThat(tx.<Map<String,Boolean>>execute(s->api.restore(auth,finished))).isEqualTo(Map.of("archived",false));
   assertThat(api.list(auth)).extracting(r->r.key().stockKind()).containsExactly("BULK");
   tx.execute(s->api.restore(auth,bulk));assertThat(api.list(auth)).isEmpty();assertThat(snapshot(db,schema)).isEqualTo(zero);
  } finally {db.execute("drop schema "+schema+" cascade");}
 }
 private String snapshot(JdbcTemplate db,String schema) {
  var text=new StringBuilder();
  for(String table:db.queryForList("select tablename from pg_tables where schemaname=? and tablename like 'factory_%' and tablename<>'factory_warehouse_archives' order by tablename",String.class,schema))
   text.append(db.queryForObject("select coalesce(jsonb_agg(to_jsonb(t) order by to_jsonb(t)::text),'[]')::text from "+table+" t",String.class));
  return text.toString();
 }
}


