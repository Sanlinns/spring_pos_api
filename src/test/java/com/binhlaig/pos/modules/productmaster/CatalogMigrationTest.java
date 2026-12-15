package com.binhlaig.pos.modules.productmaster;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CATALOG_TEST_URL",matches="jdbc:postgresql://.*")
class CatalogMigrationTest {
    @Test void additiveMigrationPreservesLegacyInventoryAndEnforcesShopForeignKeys() throws Exception {
        String url=System.getenv("CATALOG_TEST_URL");
        if(!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/catalog_test")) throw new IllegalArgumentException("Dedicated local catalog_test database required");
        try(Connection c=DriverManager.getConnection(url,"postgres",System.getenv().getOrDefault("CATALOG_TEST_PASSWORD",""));Statement s=c.createStatement()) {
            String schema="catalog_migration_"+UUID.randomUUID().toString().replace("-","");
            s.execute("create schema "+schema); s.execute("set search_path to "+schema);
            try {
            s.execute("""
                create table shops(id bigint primary key); create table users(id bigint primary key);
                create table products(id bigint primary key,shop_id bigint,name varchar(255) not null,product_name varchar(255),
                    sku varchar(64),barcode varchar(64),product_quantity_amount numeric(12,2),average_inventory_cost numeric(24,8));
                insert into shops values(10),(20); insert into users values(1);
                insert into products values(42,10,'ကြက်သွန်နီ','ကြက်သွန်နီ','ONION','BC-42',10,16500);
                """);
            // Migrate a committed existing schema using the actual Flyway resolver/parser/history.
            org.flywaydb.core.Flyway.configure().dataSource(url,"postgres",System.getenv().getOrDefault("CATALOG_TEST_PASSWORD",""))
                    .schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("71").target("72").load().migrate();
            c.setAutoCommit(false);
            try(var history=s.executeQuery("select version from flyway_schema_history where success and version='72'")) {
                assertThat(history.next()).isTrue();
            }
            try(var r=s.executeQuery("select id,name,sku,barcode,product_quantity_amount,average_inventory_cost,product_master_id from products")) {
                assertThat(r.next()).isTrue(); assertThat(r.getLong(1)).isEqualTo(42); assertThat(r.getString(2)).isEqualTo("ကြက်သွန်နီ");
                assertThat(r.getString(3)).isEqualTo("ONION"); assertThat(r.getString(4)).isEqualTo("BC-42");
                assertThat(r.getBigDecimal(5)).isEqualByComparingTo("10"); assertThat(r.getBigDecimal(6)).isEqualByComparingTo("16500"); assertThat(r.getObject(7)).isNull();
            }
            s.execute("insert into product_categories(id,shop_id,code,name) values(1,10,'VEGETABLE','Vegetables'),(2,20,'VEGETABLE','Vegetables')");
            rejected(c,s,"insert into product_categories(shop_id,code,name) values(10,'VEGETABLE','Another')");
            rejected(c,s,"insert into product_categories(shop_id,code,name) values(10,'OTHER',' vegetables ')");
            rejected(c,s,"insert into product_categories(shop_id,code,name) values(10,' lower ','Blank')");
            rejected(c,s,"insert into product_categories(shop_id,code,name) values(10,'BLANK',' ')");
            rejected(c,s,"insert into product_masters(shop_id,category_id,product_name,unit) values(10,2,'Onion','viss')");
            s.execute("insert into product_masters(id,shop_id,category_id,product_name,unit) values(1,10,1,'Onion','viss'),(2,20,2,'Onion','viss')");
            rejected(c,s,"insert into product_masters(shop_id,category_id,product_name,unit) values(10,1,' onion ',' VISS ')");
            rejected(c,s,"update products set product_master_id=2 where id=42");
            rejected(c,s,"update products set product_master_id=999 where id=42");
            s.execute("update products set product_master_id=1 where id=42");
            rejected(c,s,"delete from product_masters where id=1");
            rejected(c,s,"delete from product_categories where id=1");
            assertThat(s.executeQuery("select count(*) from products").next()).isTrue();
            } finally {
                if(!c.getAutoCommit()) c.rollback();
                c.setAutoCommit(true); s.execute("drop schema "+schema+" cascade");
            }
        }
    }
    private void rejected(Connection c,Statement s,String sql) throws Exception {
        Savepoint mark=c.setSavepoint(); assertThatThrownBy(()->s.execute(sql)).isInstanceOf(SQLException.class); c.rollback(mark);
    }
}
