package com.binhlaig.pos.factory.costing;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class DispatchMigrationPostgresTest {
    @Test void v47UpgradePreservesReservationsPhysicalBalancesFrozenOrdersAndChecksums() {
        String schema="dispatch_upgrade_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
        var db=new JdbcTemplate(ds);db.execute("create schema "+schema);
        try {
            db.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key);insert into shops values(10);insert into users values(7)");
            Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("47").load().migrate();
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
                insert into factory_customers(id,shop_id,type,code,name) values('00000000-0000-0000-0000-000000000001',10,'SHOP','CU-OLD','Old buyer');
                insert into factory_orders(id,shop_id,buyer_id,import_payload,document,created_by)
                 values('00000000-0000-0000-0000-000000000010',10,'00000000-0000-0000-0000-000000000001','{}','{}',7),
                 ('00000000-0000-0000-0000-000000000020',10,'00000000-0000-0000-0000-000000000001','{}','{}',7);
                update factory_orders set status='CONFIRMED',version=1;
                insert into factory_order_reservations(shop_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity)
                 values(10,'00000000-0000-0000-0000-000000000010',1,0,1,1,'A',3),
                 (10,'00000000-0000-0000-0000-000000000020',1,0,1,1,'A',4);
                update factory_order_reservations set released_at=now() where quantity=3;
                """);
            String before=snapshot(db);
            var checksums=db.queryForList("select version,checksum from flyway_schema_history where version is not null order by installed_rank");
            long revision=db.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class);
            var flyway=Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("48").load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);flyway.validate();
            assertThat(snapshot(db)).isEqualTo(before);
            assertThat(db.queryForList("select version,checksum from flyway_schema_history where version<>'48' and version is not null order by installed_rank")).isEqualTo(checksums);
            assertThat(db.queryForObject("select version from factory_stock_revisions where shop_id=10",Long.class)).isEqualTo(revision);
            assertThat(db.queryForObject("select count(*) from factory_order_fulfillments where revision=0",Long.class)).isEqualTo(2);
            assertThat(db.queryForObject("select sum(consumed_quantity) from factory_order_reservations",java.math.BigDecimal.class)).isZero();
            db.execute("update factory_order_reservations set released_at=now() where released_at is null");
            assertThat(db.queryForObject("select reserved_quantity from factory_finished_balances",java.math.BigDecimal.class)).isZero();
            assertThat(db.queryForObject("select quantity from factory_finished_balances",java.math.BigDecimal.class)).isEqualByComparingTo("10");
            assertThatThrownBy(()->db.execute("update factory_order_reservations set consumed_quantity=1 where quantity=3")).hasMessageContaining("immutable");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally { db.execute("drop schema "+schema+" cascade"); }
    }
    @Test void v48UpgradeReplacesOnlyTheAmbiguousGuardAliasAndPreservesChecksums() {
        String schema="dispatch_alias_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(CostingPostgresTest.url()+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
        var db=new JdbcTemplate(ds);db.execute("create schema "+schema);
        try {
            db.execute("create table shops(id bigint primary key);create table users(id bigint primary key);create table products(id bigint primary key)");
            Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").target("48").load().migrate();
            var checksums=db.queryForList("select version,checksum from flyway_schema_history where version is not null order by installed_rank");
            String before=db.queryForObject("select pg_get_functiondef('factory_dispatch_guard()'::regprocedure)",String.class).replace("\r\n","\n");
            String oldQuery="SELECT 1 FROM factory_orders o WHERE o.shop_id=NEW.shop_id AND o.id=NEW.order_id AND o.status='CONFIRMED' AND o.version=NEW.order_version";
            String newQuery="SELECT 1 FROM factory_orders fo WHERE fo.shop_id=NEW.shop_id AND fo.id=NEW.order_id AND fo.status='CONFIRMED' AND fo.version=NEW.order_version";
            assertThat(before).contains(oldQuery);
            var flyway=Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("49").load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);flyway.validate();
            String after=db.queryForObject("select pg_get_functiondef('factory_dispatch_guard()'::regprocedure)",String.class).replace("\r\n","\n");
            assertThat(after).isEqualTo(before.replace(oldQuery,newQuery));
            assertThat(db.queryForList("select version,checksum from flyway_schema_history where version<>'49' and version is not null order by installed_rank")).isEqualTo(checksums);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally { db.execute("drop schema "+schema+" cascade"); }
    }
    String snapshot(JdbcTemplate db) {
        var result=new StringBuilder();
        for(String table:new String[]{"factory_orders","factory_order_reservations","factory_finished_balances","factory_finished_movements","factory_receivings"})
            result.append(db.queryForObject("select coalesce(jsonb_agg(to_jsonb(t)-'consumed_quantity' order by (to_jsonb(t)-'consumed_quantity')::text),'[]')::text from "+table+" t",String.class));
        return result.toString();
    }
}
