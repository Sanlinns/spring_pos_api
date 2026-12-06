package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.receipt.entity.PosReceipt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="STOCK_TEST_URL",matches="jdbc:postgresql://.*")
class ReceiptVoidMigrationTest {
    Connection database() throws Exception {
        String url=System.getenv("STOCK_TEST_URL");
        if (!url.endsWith("/stock_test")) throw new IllegalArgumentException("Disposable stock_test database required");
        Connection c=DriverManager.getConnection(url,"postgres",System.getenv().getOrDefault("STOCK_TEST_PASSWORD",""));
        c.setAutoCommit(false);
        try(Statement s=c.createStatement()) {
            String schema="void_"+UUID.randomUUID().toString().replace("-","");
            s.execute("CREATE SCHEMA "+schema);
            s.execute("SET LOCAL search_path TO "+schema);
            s.execute("""
                CREATE TABLE products(id bigint PRIMARY KEY, shop_id bigint, product_quantity_amount numeric(12,2));
                CREATE TABLE pos_receipts(id bigint PRIMARY KEY, shop_id bigint,status varchar(30));
                CREATE TABLE pos_receipt_items(receipt_id bigint,product_id text,qty numeric(12,2));
                CREATE TABLE restaurant_orders(id bigint,shop_id bigint,status text);
                CREATE TABLE restaurant_order_items(order_id bigint,product_id bigint,quantity integer);
                CREATE TABLE restaurant_payments(order_id bigint,shop_id bigint,status text);
                INSERT INTO products VALUES(1,10,15);
                INSERT INTO pos_receipts VALUES(128,10,'COMPLETED');
                INSERT INTO pos_receipt_items VALUES(128,'1',5);
                """);
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V26__stock_tracking.sql")));
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V69__pos_receipt_void.sql")));
        }
        return c;
    }
    @Test void migrationPreservesHistoryAllowsReversalAndRetainsAllStockConstraints() throws Exception {
        try(Connection c=database(); Statement s=c.createStatement()) {
            s.execute("INSERT INTO stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) VALUES(1,'SALE_REVERSAL',0.50,15,15.50,'VOID:POS-00128')");
            try(ResultSet r=s.executeQuery("select historical_sold_quantity,opening_balance from products where id=1")) {
                r.next(); assertThat(r.getBigDecimal(1)).isEqualByComparingTo("5"); assertThat(r.getBigDecimal(2)).isEqualByComparingTo("15");
            }
            Savepoint mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("INSERT INTO stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) VALUES(1,'SALE_REVERSAL',-1,15,14,'bad')")).isInstanceOf(SQLException.class);
            c.rollback(mark);mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("INSERT INTO stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) VALUES(1,'SALE',1,15,16,'bad')")).isInstanceOf(SQLException.class);
            c.rollback(mark);mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("INSERT INTO stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) VALUES(1,'SALE_REVERSAL',0.50,15,15.50,'VOID:POS-00128')")).isInstanceOf(SQLException.class);
            c.rollback(mark);mark=c.setSavepoint();
            assertThatThrownBy(()->s.execute("UPDATE pos_receipts SET voided_at=now() WHERE id=128")).isInstanceOf(SQLException.class);
            c.rollback(mark);
            s.execute("UPDATE pos_receipts SET status='VOIDED',voided_at=now(),voided_by_user_id=7,void_reason='Receipt cancelled' WHERE id=128");
            try(ResultSet r=s.executeQuery("select count(*) from pos_receipt_items where receipt_id=128 and qty=5")) {
                r.next();assertThat(r.getInt(1)).isEqualTo(1);
            }
            c.rollback();
        }
    }
    @Test void realPolicyProtectsClosedDateUsingStoredTimezoneAndBlocksFactoryShops() throws Exception {
        try(Connection c=database();Statement s=c.createStatement()) {
            s.execute("""
                CREATE TABLE shops(id bigint,business_type text);
                INSERT INTO shops VALUES(10,'SUPERMARKET');
                CREATE TABLE factory_finance_closes(shop_id bigint,period_type text,period_start date,timezone text);
                INSERT INTO factory_finance_closes VALUES(10,'DAY','2026-12-07','Asia/Yangon');
                """);
            var factory=new FactoryStockService(new JdbcTemplate(new SingleConnectionDataSource(c,true)));
            var receipt=PosReceipt.builder().shopId(10L).createdAtUtc(Instant.parse("2026-12-06T20:00:00Z")).build();
            assertThatThrownBy(()->factory.assertReceiptVoidAllowed(receipt)).isInstanceOfSatisfying(ReceiptVoidException.class,
                    e->assertThat(e.getCode()).isEqualTo("ACCOUNTING_PERIOD_CLOSED"));
            receipt.setCreatedAtUtc(Instant.parse("2026-12-06T01:00:00Z"));
            factory.assertReceiptVoidAllowed(receipt);
            s.execute("UPDATE shops SET business_type='FACTORY'");
            assertThatThrownBy(()->factory.assertReceiptVoidAllowed(receipt)).isInstanceOfSatisfying(ReceiptVoidException.class,
                    e->assertThat(e.getCode()).isEqualTo("FACTORY_REVERSAL_NOT_SUPPORTED"));
            c.rollback();
        }
    }
}
