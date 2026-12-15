package com.binhlaig.pos.modules.product;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="STOCK_TEST_URL",matches="jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/stock_test")
class RiceQuantityMigrationTest {
 @Test void existingHistoryMoneyMasterLinksAndCapacitySurvive() throws Exception {
  try(Connection c=DriverManager.getConnection(System.getenv("STOCK_TEST_URL"),"postgres",System.getenv().getOrDefault("STOCK_TEST_PASSWORD",""))) {
   c.setAutoCommit(false);
   try(Statement s=c.createStatement()) {
    String schema="rice_"+UUID.randomUUID().toString().replace("-","");
    s.execute("create schema "+schema);
    s.execute("set local search_path to "+schema);
    s.execute("""
      create table shops(id bigint primary key); insert into shops values(10);
      create table users(id bigint primary key); insert into users values(7);
      create table products(id bigint primary key,shop_id bigint,unit varchar(30),sku text,barcode text,
        product_quantity_amount numeric(12,2),product_price numeric(12,2),
        opening_balance numeric(19,2),total_stock numeric(19,2),sold_quantity numeric(19,2),
        stock_correction numeric(19,2),historical_sold_quantity numeric(19,2),
        check(product_quantity_amount=total_stock-sold_quantity+stock_correction));
      create table stock_movements(id bigint primary key,quantity_delta numeric(19,2),balance_before numeric(19,2),balance_after numeric(19,2),
        check(balance_after=balance_before+quantity_delta));
      create table pos_receipt_items(id bigint primary key,product_id text,qty numeric(12,2),sale_quantity numeric(14,2),line_total numeric(15,2));
      create table purchase_items(id bigint primary key,purchase_quantity numeric(12,2),stock_quantity numeric(12,2),conversion_factor numeric(24,8),line_subtotal numeric(15,2),check(stock_quantity=purchase_quantity*conversion_factor));
      create table purchase_return_items(id bigint primary key,stock_quantity numeric(12,2));
      create table purchase_cost_initializations(id bigint primary key,stock_quantity numeric(12,2));
      insert into products values(23,10,'pyi','RICE','12345',25.50,6000,26,26,0.50,0,2.25);
      insert into stock_movements values(31,-0.50,26,25.50);
      insert into pos_receipt_items values(128,'23',0.50,0.50,3000);
      insert into purchase_items values(41,10.25,10.25,1,51250);
      insert into purchase_return_items values(42,0.25);
      insert into purchase_cost_initializations values(43,25.50);
      """);
    s.execute(Files.readString(Path.of("src/main/resources/db/migration/V72__product_category_and_master.sql")));
    s.execute("insert into product_categories(id,shop_id,code,name) values(4,10,'RICE','Rice'); insert into product_masters(id,shop_id,category_id,product_name,unit) values(5,10,4,'Rice','pyi'); update products set product_master_id=5");
    s.execute(Files.readString(Path.of("src/main/resources/db/migration/V73__support_pyi_fractional_inventory_quantity.sql")));
    try(ResultSet r=s.executeQuery("select p.id,p.product_quantity_amount,p.product_price,p.product_master_id,i.qty,i.line_total from products p join pos_receipt_items i on i.product_id=p.id::text")) {
     assertThat(r.next()).isTrue();assertThat(r.getLong(1)).isEqualTo(23);assertThat(r.getBigDecimal(2)).isEqualByComparingTo("25.50");
     assertThat(r.getBigDecimal(3)).isEqualByComparingTo("6000");assertThat(r.getLong(4)).isEqualTo(5);
     assertThat(r.getBigDecimal(5)).isEqualByComparingTo("0.50");assertThat(r.getBigDecimal(6)).isEqualByComparingTo("3000");assertThat(r.next()).isFalse();
    }

    for(String table : new String[]{"products","stock_movements","pos_receipt_items","purchase_items","purchase_return_items","purchase_cost_initializations"}) {
     try(ResultSet r=s.executeQuery("select count(*) from "+table)) {r.next();assertThat(r.getInt(1)).isEqualTo(1);}
    }
    try(ResultSet r=s.executeQuery("select purchase_quantity,stock_quantity,line_subtotal from purchase_items where id=41")) {
     r.next();assertThat(r.getBigDecimal(1)).isEqualByComparingTo("10.25");assertThat(r.getBigDecimal(2)).isEqualByComparingTo("10.25");assertThat(r.getBigDecimal(3)).isEqualByComparingTo("51250");
    }
    try(ResultSet r=s.executeQuery("select quantity_delta,balance_before,balance_after from stock_movements where id=31")) {
     r.next();assertThat(r.getBigDecimal(1)).isEqualByComparingTo("-0.50");assertThat(r.getBigDecimal(2)).isEqualByComparingTo("26");assertThat(r.getBigDecimal(3)).isEqualByComparingTo("25.50");
    }
    for(String[] spec : new String[][]{
      {"products","product_quantity_amount","13"},{"products","opening_balance","20"},{"products","total_stock","20"},
      {"products","sold_quantity","20"},{"products","stock_correction","20"},{"products","historical_sold_quantity","20"},
      {"stock_movements","quantity_delta","20"},{"stock_movements","balance_before","20"},{"stock_movements","balance_after","20"},
      {"pos_receipt_items","qty","13"},{"pos_receipt_items","sale_quantity","15"},
      {"purchase_items","purchase_quantity","13"},{"purchase_items","stock_quantity","13"},
      {"purchase_return_items","stock_quantity","13"},{"purchase_cost_initializations","stock_quantity","13"}}) {
      try(PreparedStatement q=c.prepareStatement("select numeric_precision,numeric_scale from information_schema.columns where table_schema=current_schema() and table_name=? and column_name=?")) {
       q.setString(1,spec[0]);q.setString(2,spec[1]);try(ResultSet r=q.executeQuery()) {assertThat(r.next()).isTrue();assertThat(r.getInt(1)).isEqualTo(Integer.parseInt(spec[2]));assertThat(r.getInt(2)).isEqualTo(3);}
      }
    }
    s.execute("update products set product_quantity_amount=25.375,sold_quantity=0.625,pyi_cup_enabled=true");
    s.execute("insert into stock_movements values(32,-0.125,25.50,25.375); insert into pos_receipt_items(id,product_id,qty,sale_quantity,line_total) values(129,'23',0.125,1,750)");
    s.execute("insert into purchase_items values(44,10.125,10.125,1,50625)");
    try(ResultSet r=s.executeQuery("select product_quantity_amount from products where id=23")) { r.next();assertThat(r.getBigDecimal(1)).isEqualByComparingTo("25.375"); }
    try(ResultSet r=s.executeQuery("select count(*) from information_schema.columns where table_schema=current_schema() and ((table_name='products' and column_name='product_quantity_amount' and numeric_precision=13 and numeric_scale=3) or (table_name='stock_movements' and column_name='quantity_delta' and numeric_precision=20 and numeric_scale=3))")) {r.next();assertThat(r.getInt(1)).isEqualTo(2);}
    try(ResultSet r=s.executeQuery("select count(*) from products p join product_masters m on m.id=p.product_master_id and m.shop_id=p.shop_id")) {r.next();assertThat(r.getInt(1)).isEqualTo(1);}
   } finally { c.rollback(); }
  }
 }
}
