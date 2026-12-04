package com.binhlaig.pos.modules.product;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "STOCK_TEST_URL", matches = "jdbc:postgresql://.*")
class StockMigrationTest {
    private Connection database() throws SQLException {
        String url = System.getenv("STOCK_TEST_URL");
        if (!url.endsWith("/stock_test")) throw new IllegalArgumentException("Disposable stock_test DB required");
        Connection c = DriverManager.getConnection(url, "postgres", "");
        c.setAutoCommit(false);
        try (Statement s = c.createStatement()) {
            String schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
            s.execute("CREATE SCHEMA " + schema);
            s.execute("SET LOCAL search_path TO " + schema);
            s.execute("""
                CREATE TABLE products(id bigint PRIMARY KEY, shop_id bigint, stock integer,
                    product_quantity_amount numeric(12,2));
                CREATE TABLE pos_receipts(id bigint PRIMARY KEY, shop_id bigint, status varchar(30));
                CREATE TABLE pos_receipt_items(receipt_id bigint, product_id varchar(255), qty integer);
                CREATE TABLE restaurant_orders(id bigint PRIMARY KEY, shop_id bigint, status varchar(30));
                CREATE TABLE restaurant_order_items(order_id bigint, product_id bigint, quantity integer);
                CREATE TABLE restaurant_payments(order_id bigint, shop_id bigint, status varchar(30));
                INSERT INTO products VALUES (1,10,999,28), (2,10,777,0);
                INSERT INTO pos_receipts VALUES (1,10,'COMPLETED'),(2,10,'CANCELLED'),(3,10,'REFUNDED'),(4,11,'COMPLETED');
                INSERT INTO pos_receipt_items VALUES (1,'1',52),(2,'1',4),(3,'1',5),(4,'1',7),(1,'999',3);
                INSERT INTO restaurant_orders VALUES (1,10,'PAID'),(2,10,'OPEN'),(3,10,'REFUNDED'),(4,10,'PAID');
                INSERT INTO restaurant_order_items VALUES (1,1,8),(2,1,10),(3,1,2),(4,1,11);
                INSERT INTO restaurant_payments VALUES (1,10,'PAID'),(3,10,'REFUNDED'),(4,10,'CANCELLED');
                """);
        }
        return c;
    }

    private void migrate(Connection c) throws Exception {
        try (Statement s = c.createStatement()) {
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V26__stock_tracking.sql")));
        }
    }

    @Test void decimalReceiptMigrationPreservesHistoricalRowsAndSupportsFractionalAggregation() throws Exception {
        try (Connection c = database(); Statement s = c.createStatement()) {
            s.execute("ALTER TABLE pos_receipt_items ADD COLUMN id bigserial PRIMARY KEY");
            s.execute("ALTER TABLE pos_receipt_items ADD CONSTRAINT receipt_fk FOREIGN KEY(receipt_id) REFERENCES pos_receipts(id)");
            s.execute("CREATE INDEX receipt_item_product ON pos_receipt_items(product_id)");
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V65__pos_receipt_decimal_quantity.sql")));
            try (ResultSet r = s.executeQuery("SELECT count(*),sum(qty),min(id),max(id) FROM pos_receipt_items")) {
                r.next(); assertThat(r.getInt(1)).isEqualTo(5); assertThat(r.getBigDecimal(2)).isEqualByComparingTo("71");
                assertThat(r.getLong(3)).isEqualTo(1); assertThat(r.getLong(4)).isEqualTo(5);
            }
            s.execute("INSERT INTO pos_receipt_items(receipt_id,product_id,qty) VALUES(1,'1',0.25)");
            try (ResultSet r = s.executeQuery("SELECT sum(qty) FROM pos_receipt_items WHERE receipt_id=1 AND product_id='1'")) {
                r.next(); assertThat(r.getBigDecimal(1)).isEqualByComparingTo("52.25");
            }
            try (ResultSet r = s.executeQuery("SELECT count(*) FROM pg_indexes WHERE schemaname=current_schema() AND indexname='receipt_item_product'")) {
                r.next(); assertThat(r.getInt(1)).isEqualTo(1);
            }
            Savepoint point = c.setSavepoint();
            assertThatThrownBy(() -> s.execute("INSERT INTO pos_receipt_items(receipt_id,product_id,qty) VALUES(999,'1',1)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("receipt_fk");
            c.rollback(point); c.rollback();
        }
    }

    @Test void priceOverrideMigrationPreservesLegacyRowsAndEnforcesAuditConsistency() throws Exception {
        try (Connection c = database(); Statement s = c.createStatement()) {
            s.execute("ALTER TABLE pos_receipt_items ADD COLUMN price NUMERIC(15,2) NOT NULL DEFAULT 8000");
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V66__pos_receipt_price_override_audit.sql")));
            try (ResultSet r = s.executeQuery("SELECT count(*),sum(qty),sum(price) FROM pos_receipt_items WHERE original_unit_price IS NULL AND price_overridden IS NULL")) {
                r.next(); assertThat(r.getInt(1)).isEqualTo(5); assertThat(r.getBigDecimal(2)).isEqualByComparingTo("71");
                assertThat(r.getBigDecimal(3)).isEqualByComparingTo("40000");
            }
            s.execute("UPDATE pos_receipt_items SET original_unit_price=8000,price=7500,price_overridden=true,price_override_user_id=7,price_overridden_at=now() WHERE receipt_id=1 AND product_id='1'");
            Savepoint point = c.setSavepoint();
            assertThatThrownBy(() -> s.execute("UPDATE pos_receipt_items SET price_override_user_id=NULL WHERE price_overridden=true"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("receipt_price_override_audit_check");
            c.rollback(point);
            assertThatThrownBy(() -> s.execute("UPDATE pos_receipt_items SET price_override_staff_id=7 WHERE price_overridden=true"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("receipt_price_override_audit_check");
            c.rollback();
        }
    }
    @Test void totalPriceMigrationPreservesLegacyAuditsAndValidatesNewSnapshots() throws Exception {
        try (Connection c=database(); Statement s=c.createStatement()) {
            s.execute("CREATE TABLE shops(id BIGINT PRIMARY KEY); INSERT INTO shops VALUES(10)");
            s.execute("ALTER TABLE pos_receipt_items ADD COLUMN price NUMERIC(15,2) NOT NULL DEFAULT 8000, ADD COLUMN line_total NUMERIC(15,2) NOT NULL DEFAULT 100, ADD COLUMN discount_percent NUMERIC(5,2) NOT NULL DEFAULT 0");
            for (String file : java.util.List.of("V65__pos_receipt_decimal_quantity.sql","V66__pos_receipt_price_override_audit.sql"))
                s.execute(Files.readString(Path.of("src/main/resources/db/migration",file)));
            s.execute("UPDATE pos_receipt_items SET original_unit_price=8000,price=7500,price_overridden=true,price_override_user_id=7,price_overridden_at=now() WHERE receipt_id=1 AND product_id='1'");
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V67__pos_custom_line_totals_and_permissions.sql")));
            try(ResultSet r=s.executeQuery("SELECT count(*),sum(qty),sum(line_total) FROM pos_receipt_items")) {
                r.next(); assertThat(r.getInt(1)).isEqualTo(5); assertThat(r.getBigDecimal(2)).isEqualByComparingTo("71"); assertThat(r.getBigDecimal(3)).isEqualByComparingTo("500");
            }
            try(ResultSet r=s.executeQuery("SELECT price,original_unit_price,price_overridden FROM pos_receipt_items WHERE receipt_id=1 AND product_id='1'")) {
                r.next(); assertThat(r.getBigDecimal(1)).isEqualByComparingTo("7500"); assertThat(r.getBigDecimal(2)).isEqualByComparingTo("8000"); assertThat(r.getBoolean(3)).isTrue();
            }
            s.execute("INSERT INTO pos_receipt_items(receipt_id,product_id,qty,price,line_total,original_unit_price,price_overridden,price_override_user_id,price_overridden_at,custom_line_total,normal_line_total,effective_unit_price,price_difference,sale_unit,sale_quantity) VALUES(1,'23',0.50,10000,5000,4500,true,7,now(),5000,2250,10000,2750,'kyattha',50)");
            Savepoint point=c.setSavepoint();
            assertThatThrownBy(() -> s.execute("UPDATE pos_receipt_items SET price_difference=1 WHERE product_id='23'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("receipt_price_difference_check"); c.rollback(point);
            assertThatThrownBy(() -> s.execute("UPDATE pos_receipt_items SET price_overridden=false,price_override_user_id=NULL,price_overridden_at=NULL WHERE product_id='23'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("receipt_price_override_audit_check"); c.rollback(point);
            s.execute("INSERT INTO pos_price_override_permissions(shop_id,staff_id,allowed,granted_by_user_id) VALUES(10,17,false,7)");
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V68__pos_price_override_user_accounts.sql")));
            try(ResultSet r=s.executeQuery("SELECT allowed FROM pos_price_override_permissions WHERE shop_id=10 AND staff_id=17 AND user_id IS NULL")) {
                r.next(); assertThat(r.getBoolean(1)).isFalse();
            }
            s.execute("INSERT INTO pos_price_override_permissions(shop_id,user_id,allowed,granted_by_user_id) VALUES(10,17,true,7)");
            try(ResultSet r=s.executeQuery("SELECT count(*) FROM pos_price_override_permissions WHERE shop_id=10")) {
                r.next(); assertThat(r.getInt(1)).isEqualTo(2);
            }
            point=c.setSavepoint();
            assertThatThrownBy(()->s.execute("INSERT INTO pos_price_override_permissions(shop_id,staff_id,user_id,allowed,granted_by_user_id) VALUES(10,99,99,true,7)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("pos_price_override_account_check"); c.rollback(point);
            c.rollback();
        }
    }

    @Test void migrationPreservesOpeningAndSeparatesHistoricalSalesWithoutFabricatingTotal() throws Exception {
        try (Connection c = database()) {
            migrate(c);
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT * FROM products WHERE id=1")) {
                assertThat(r.next()).isTrue();
                assertThat(r.getBigDecimal("product_quantity_amount")).isEqualByComparingTo("28");
                assertThat(r.getInt("stock")).isEqualTo(999);
                assertThat(r.getBigDecimal("opening_balance")).isEqualByComparingTo("28");
                assertThat(r.getBigDecimal("total_stock")).isEqualByComparingTo("28");
                assertThat(r.getBigDecimal("sold_quantity")).isZero();
                assertThat(r.getBigDecimal("historical_sold_quantity")).isEqualByComparingTo("60");
                assertThat(r.getString("stock_tracking_basis")).isEqualTo("OPENING_BALANCE");
                assertThat(r.getTimestamp("stock_tracking_started_at")).isNotNull();
            }
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT count(*) FROM stock_movements WHERE operation='OPENING_BALANCE'")) {
                r.next(); assertThat(r.getInt(1)).isEqualTo(2);
            }
            c.rollback(); // Includes the disposable schema and all fixture DDL.
        }
    }

    @Test void migrationRejectsUnknownOpeningInsteadOfInventingZero() throws Exception {
        try (Connection c = database(); Statement s = c.createStatement()) {
            s.executeUpdate("UPDATE products SET product_quantity_amount=NULL WHERE id=1");
            assertThatThrownBy(() -> migrate(c)).isInstanceOf(SQLException.class).hasMessageContaining("reviewed nonnegative");
            c.rollback();
        }
    }

    @Test void databaseRejectsBalanceDriftAndDuplicateMovements() throws Exception {
        try (Connection c = database(); Statement s = c.createStatement()) {
            migrate(c);
            Savepoint point = c.setSavepoint();
            assertThatThrownBy(() -> s.executeUpdate("UPDATE products SET product_quantity_amount=99 WHERE id=1"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("chk_product_stock_balance");
            c.rollback(point);
            assertThatThrownBy(() -> s.executeUpdate("INSERT INTO stock_movements(product_id,operation,quantity_delta,balance_before,balance_after,reference) VALUES (1,'OPENING_BALANCE',28,0,28,'OPENING')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("unique");
            c.rollback();
        }
    }
}
