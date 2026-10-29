package com.binhlaig.pos.factory.costing;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Only the explicitly disposable costing_test database; never the .env datasource. */
@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class ReceivingMigrationPostgresTest {
    String schema="receiving_migration_"+UUID.randomUUID().toString().replace("-","");
    String password=System.getenv().getOrDefault("COSTING_TEST_PASSWORD","");
    Connection connect() throws SQLException {
        var c=DriverManager.getConnection(CostingPostgresTest.url(),"postgres",password);
        try(var s=c.createStatement()){s.execute("SET search_path TO "+schema);}
        return c;
    }
    Flyway flyway(String target) {
        return Flyway.configure().dataSource(CostingPostgresTest.url(),"postgres",password)
                .schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35")
                .target(target).load();
    }
    @BeforeEach void setup() throws Exception {
        try(var c=connect();var s=c.createStatement()) {
            s.execute("CREATE SCHEMA "+schema);
            s.execute("CREATE TABLE products(id bigint PRIMARY KEY); CREATE TABLE shops(id bigint PRIMARY KEY); CREATE TABLE users(id bigint PRIMARY KEY); INSERT INTO shops VALUES(10); INSERT INTO users VALUES(7)");
        }
    }
    @AfterEach void cleanup() throws Exception {
        try(var c=connect();var s=c.createStatement()){s.execute("DROP SCHEMA "+schema+" CASCADE");}
    }
    void execute(String sql) throws SQLException {try(var c=connect();var s=c.createStatement()){s.execute(sql);}}
    String scalar(String sql) throws SQLException {try(var c=connect();var s=c.createStatement();var r=s.executeQuery(sql)){r.next();return r.getString(1);}}
    void seed() throws SQLException {
        execute("""
            INSERT INTO factory_costing_sheets(id,shop_id,created_by_account_id,title,currency_code,status,calculation_version,version,created_at,updated_at)
              VALUES(1,10,7,'Preserve history','MMK','DRAFT',1,0,now(),now());
            INSERT INTO factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs) VALUES(1,1,'one',0,'{}');
            INSERT INTO factory_warehouses(id,shop_id,name) VALUES(1,10,'Real warehouse');
            INSERT INTO factory_locations(id,shop_id,warehouse_id,name) VALUES(1,10,1,'Real shelf');
            """);
        execute(receipt(1,"1.1234567890123456789012345678901234"));
        execute("""
            INSERT INTO factory_finished_movements(shop_id,receiving_id,quantity,created_by) VALUES(10,1,18,7);
            INSERT INTO factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity)
              VALUES(10,1,1,0,1,1,'BATCH-1','MMK','pack',18);
            UPDATE factory_receivings SET status='CONFIRMED',confirmed_at=now(),confirmed_by=7 WHERE id=1;
            """);
    }
    String receipt(int id,String cost) {
        return "INSERT INTO factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by) VALUES("
                +id+",10,1,1,0,'{}','FC-1-1',18,18,"+cost+",'MMK','pack','batch-"+id+"',1,1,'2026-10-21',7,7)";
    }
    String snapshot() throws SQLException {
        StringBuilder result=new StringBuilder();
        for(String table:List.of("factory_receivings","factory_finished_movements","factory_finished_balances","factory_warehouses","factory_locations")) {
            String addedVersion=List.of("factory_warehouses","factory_locations").contains(table)?"-'version'":"";
            result.append(scalar("select coalesce(jsonb_agg((to_jsonb(t)"+addedVersion+"-'stock_kind'-'reserved_quantity') order by (to_jsonb(t)"+addedVersion+"-'stock_kind'-'reserved_quantity')::text),'[]')::text from "+table+" t"));
        }
        return result.toString();
    }
    void assertLatest() throws SQLException {
        assertThat(scalar("select checksum from flyway_schema_history where version='38' and success")).isEqualTo("-1055534761");
        assertThat(scalar("select max(version::integer) from flyway_schema_history where success")).isEqualTo("55");
        assertThat(scalar("select count(*) from pg_indexes where schemaname=current_schema() and indexname='factory_receiving_sheet_reference'")).isEqualTo("1");
        assertThat(scalar("select pg_get_constraintdef(oid) from pg_constraint where conrelid='factory_receivings'::regclass and conname='factory_receivings_cost_per_unit_check'")).contains("<= 64");
        flyway("latest").validate();
    }
    @Test void upgradeFromOriginalAppliedV38PreservesAllReceivingAndStockData() throws Exception {
        flyway("38").migrate();
        assertThat(scalar("select checksum from flyway_schema_history where version='38'")).isEqualTo("-1055534761");
        seed();String before=snapshot();
        assertThatThrownBy(()->execute(receipt(2,"0.0000000000000000000000000000000000000001"))).isInstanceOf(SQLException.class);
        assertThat(flyway("latest").migrate().migrationsExecuted).isEqualTo(17);
        assertLatest();assertThat(snapshot()).isEqualTo(before);
        execute(receipt(2,"0.0000000000000000000000000000000000000001"));
        assertThat(scalar("select reference_value from factory_receivings where id=2")).isEqualTo("0.0000000000000000000000000000000000000018");
        assertThat(flyway("latest").migrate().migrationsExecuted).isZero();
    }
    @Test void freshReceivingSchemaAppliesOriginalV38ThenV39AndValidates() throws Exception {
        assertThat(flyway("latest").migrate().migrationsExecuted).isEqualTo(20);
        assertLatest();seed();
        execute(receipt(2,"0.0000000000000000000000000000000000000001"));
        assertThat(scalar("select quantity from factory_finished_balances")).isEqualTo("18");
    }
}
