package com.binhlaig.pos.auth;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="MINI_SHOP_TEST_URL",matches="jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/mini_shop_test")
class MiniShopMigrationTest {
 @Test void flywayAllowsNewTypeWithoutConvertingDataOrChangingDefaultsAndOtherConstraints() throws Exception {
  String url=System.getenv("MINI_SHOP_TEST_URL"),password=System.getenv().getOrDefault("MINI_SHOP_TEST_PASSWORD","");
  String schema="mini_"+UUID.randomUUID().toString().replace("-","");
  try(Connection c=DriverManager.getConnection(url,"postgres",password);Statement s=c.createStatement()) {
   s.execute("create schema "+schema);s.execute("set search_path to "+schema);
   try {
    s.execute("create table shops(id bigint primary key,shop_code varchar(50) unique not null,business_type varchar(50) not null,check(shop_code<>'')); create table users(id bigint primary key,shop_id bigint references shops(id),business_type varchar(30) not null default 'SUPERMARKET')");
    s.execute(Files.readString(Path.of("src/main/resources/db/migration/V35__add_factory_business_type.sql")));
    int id=0;for(String type:List.of("SUPERMARKET","RESTAURANT","FASHION","FRUIT","BOTH","FACTORY")) {
     id++;s.execute("insert into shops values("+id+",'SHOP"+id+"','"+type+"'); insert into users values("+id+","+id+",'"+type+"')");
    }
    List<String> before=new ArrayList<>();try(ResultSet r=s.executeQuery("select s.id,s.business_type,u.business_type from shops s join users u on u.shop_id=s.id order by s.id")) {while(r.next())before.add(r.getLong(1)+":"+r.getString(2)+":"+r.getString(3));}
    Flyway.configure().dataSource(url+"?currentSchema="+schema,"postgres",password).defaultSchema(schema).schemas(schema)
      .locations("classpath:db/migration").baselineOnMigrate(true).baselineVersion("73").target("74").load().migrate();
    List<String> after=new ArrayList<>();try(ResultSet r=s.executeQuery("select s.id,s.business_type,u.business_type from shops s join users u on u.shop_id=s.id order by s.id")) {while(r.next())after.add(r.getLong(1)+":"+r.getString(2)+":"+r.getString(3));}
    assertThat(after).isEqualTo(before);
    s.execute("insert into shops values(7,'MINI','MINI_SHOP');insert into users values(7,7,'MINI_SHOP');insert into users(id,shop_id) values(8,1)");
    try(ResultSet r=s.executeQuery("select business_type from users where id=8")) {r.next();assertThat(r.getString(1)).isEqualTo("SUPERMARKET");}
    assertThatThrownBy(()->s.execute("insert into users values(9,7,'UNKNOWN')")).isInstanceOf(SQLException.class);
    assertThatThrownBy(()->s.execute("insert into shops values(8,'','MINI_SHOP')")).isInstanceOf(SQLException.class);
    assertThatThrownBy(()->s.execute("insert into users values(10,999,'MINI_SHOP')")).isInstanceOf(SQLException.class);
    try(ResultSet r=s.executeQuery("select count(*) from flyway_schema_history where version='74' and success")) {r.next();assertThat(r.getInt(1)).isEqualTo(1);}
    s.execute("alter table shops add column updated_at timestamptz;alter table users add column shop_code varchar(50);update users u set shop_code=s.shop_code from shops s where s.id=u.shop_id");
    String script=Files.readString(Path.of("scripts/convert-one-shop-to-mini-shop.sql"));
    assertThat(script).contains("\\set apply false");
    String block=script.substring(script.indexOf("DO "),script.indexOf("SELECT id,shop_code,business_type FROM shops"));
    c.setAutoCommit(false);
    try {
     s.execute("select set_config('binhlaig.convert_shop_code','SHOP1',true)");s.execute(block);
     try(ResultSet r=s.executeQuery("select count(*) from users where shop_id=1 and business_type='MINI_SHOP'")) {r.next();assertThat(r.getInt(1)).isEqualTo(2);}
     try(ResultSet r=s.executeQuery("select business_type from shops where id=2")) {r.next();assertThat(r.getString(1)).isEqualTo("RESTAURANT");}
    } finally {c.rollback();}
    try(ResultSet r=s.executeQuery("select business_type from shops where id=1")) {r.next();assertThat(r.getString(1)).isEqualTo("SUPERMARKET");}
    c.rollback();
    s.execute("select set_config('binhlaig.convert_shop_code','SHOP1',true)");s.execute("update users set business_type='FACTORY' where id=1");
    assertThatThrownBy(()->s.execute(block)).isInstanceOf(SQLException.class).hasMessageContaining("mismatch");c.rollback();
    s.execute("select set_config('binhlaig.convert_shop_code','MISSING',true)");
    assertThatThrownBy(()->s.execute(block)).isInstanceOf(SQLException.class);c.rollback();c.setAutoCommit(true);

   } finally {if(!c.getAutoCommit()) {c.rollback();c.setAutoCommit(true);} s.execute("set search_path to public");s.execute("drop schema "+schema+" cascade");}
  }
 }
}
