package com.binhlaig.pos.modules.purchase;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="PURCHASE_TEST_URL",matches="jdbc:postgresql://.*")
class PurchaseMigrationTest {
    @Test void realStockMigrationChainPreservesLegacyHistoryAndEnforcesShopForeignKeys() throws Exception {
        String url=System.getenv("PURCHASE_TEST_URL");
        if(!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/purchase_test")) throw new IllegalArgumentException("Dedicated local purchase_test database required");
        try(Connection c=DriverManager.getConnection(url,"postgres",System.getenv().getOrDefault("PURCHASE_TEST_PASSWORD",""));Statement s=c.createStatement()) {
            c.setAutoCommit(false);
            String schema="purchase_migration_"+UUID.randomUUID().toString().replace("-","");
            s.execute("create schema "+schema); s.execute("set local search_path to "+schema);
            s.execute("""
                create table shops(id bigint primary key);
                create table users(id bigint primary key);
                create table products(id bigint primary key,shop_id bigint,product_quantity_amount numeric(12,2));
                create table pos_receipts(id bigint primary key,shop_id bigint,status varchar(30),grand_total numeric(15,2));
                create table pos_receipt_items(receipt_id bigint,product_id text,qty numeric(12,2),line_total numeric(15,2));
                create table restaurant_orders(id bigint,shop_id bigint,status text);
                create table restaurant_order_items(order_id bigint,product_id bigint,quantity integer);
                create table restaurant_payments(order_id bigint,shop_id bigint,status text);
                insert into shops values(10),(20); insert into users values(1);
                insert into products values(1,10,15),(2,20,3);
                insert into pos_receipts values(128,10,'COMPLETED',5000);
                insert into pos_receipt_items values(128,'1',5,5000);
                """);
            for(String file:new String[]{"V26__stock_tracking.sql","V69__pos_receipt_void.sql","V70__shop_purchases.sql"})
                s.execute(Files.readString(Path.of("src/main/resources/db/migration",file)));
            try(var r=s.executeQuery("select p.product_quantity_amount,p.average_inventory_cost,i.unit_cost_at_sale,i.gross_profit,r.grand_total,i.line_total from products p join pos_receipt_items i on i.product_id=p.id::text join pos_receipts r on r.id=i.receipt_id where p.id=1")) {
                assertThat(r.next()).isTrue(); assertThat(r.getBigDecimal(1)).isEqualByComparingTo("15");
                assertThat(r.getBigDecimal(2)).isNull(); assertThat(r.getBigDecimal(3)).isNull(); assertThat(r.getBigDecimal(4)).isNull();
                assertThat(r.getBigDecimal(5)).isEqualByComparingTo("5000"); assertThat(r.getBigDecimal(6)).isEqualByComparingTo("5000");
            }
            s.execute("insert into suppliers(shop_id,supplier_code,name,status) values(10,'SUP','Supplier','ACTIVE')");
            Savepoint mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("insert into suppliers(shop_id,supplier_code,name,status) values(10,'SUP','Duplicate','ACTIVE')")).isInstanceOf(SQLException.class);
            c.rollback(mark); mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("insert into purchase_unit_conversions(shop_id,product_id,purchase_unit,stock_unit,factor,created_by) values(10,2,'carton','bottle',24,1)")).isInstanceOf(SQLException.class);
            c.rollback(mark); mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("insert into stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) values(1,'PURCHASE_IN',-1,15,14,'BAD')")).isInstanceOf(SQLException.class);
            c.rollback(mark);
            s.execute("insert into stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) values(1,'ADD_STOCK',1,15,16,'LEGACY-ADD')");
            c.rollback(); // The entire synthetic schema and fixtures disappear.
        }
    }
}
