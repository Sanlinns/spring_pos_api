package com.binhlaig.pos.market;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.market.config.*;
import com.binhlaig.pos.market.shop.*;
import com.binhlaig.pos.market.shop.dto.*;
import com.binhlaig.pos.market.catalog.*;
import com.binhlaig.pos.market.customer.*;
import com.binhlaig.pos.market.merchant.*;
import com.binhlaig.pos.market.security.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@EnabledIfEnvironmentVariable(named="MARKET_TEST_URL",matches="jdbc:postgresql://.*")
class MarketPostgresTest {
    JdbcTemplate db; TransactionTemplate tx; String schema;
    MarketMerchantService merchant; MarketShopService stores; MarketCatalogService catalog;
    MarketCustomerRepository customers; UserRepository users; PlanLimitService plans; ShopFeatureService features;
    Authentication owner(long id,long shop) {
        return new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,id,shop,UUID.randomUUID()),null,List.of());
    }
    <T> T transaction(Supplier<T> action) { return tx.execute(s->action.get()); }
    MarketStoreRequest request(String slug,String currency) { return new MarketStoreRequest("Store "+slug,slug,null,null,null,currency,true,true); }
    @BeforeEach void setup() {
        String url=System.getenv("MARKET_TEST_URL");
        if(!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1)(:[0-9]+)?/market_test(?:\\?.*)?"))
            throw new IllegalArgumentException("Disposable localhost market_test database required");
        schema="market_test_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,
            "postgres",System.getenv().getOrDefault("MARKET_TEST_PASSWORD",""));
        db=new JdbcTemplate(ds); tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE SCHEMA "+schema);
        // V1-V80 depend on historical Hibernate tables. Model the authoritative pre-V81 contract.
        db.execute("""
            CREATE TABLE shops(id bigint PRIMARY KEY,shop_code text,shop_name text,status text,region text,timezone text,subscription_end_date date);
            CREATE TABLE users(id bigint PRIMARY KEY,shop_id bigint REFERENCES shops(id));
            CREATE TABLE shop_features(shop_id bigint UNIQUE REFERENCES shops(id),products_enabled boolean);
            CREATE TABLE shop_settings(shop_id bigint UNIQUE REFERENCES shops(id),currency_code text);
            CREATE TABLE products(id bigint PRIMARY KEY,shop_id bigint REFERENCES shops(id),product_name text,product_price numeric(12,2),
                unit text,category text,image_path text,deleted_at timestamptz,available_for_sale boolean,product_quantity_amount numeric(13,3));
            INSERT INTO shops VALUES(10,'A','Shop A','ACTIVE','MYANMAR','Asia/Yangon',current_date+30),
                (20,'B','Shop B','TRIAL','JAPAN','Asia/Tokyo',current_date+30),(30,'C','Shop C','ACTIVE','THAILAND','Asia/Bangkok',current_date+30);
            INSERT INTO users VALUES(1,10),(2,20),(3,30);
            INSERT INTO shop_features VALUES(10,true),(20,true),(30,true);
            INSERT INTO shop_settings VALUES(10,'MMK'),(20,'JPY'),(30,'THB');
            INSERT INTO products VALUES(101,10,'Rice',6000,'bag','FOOD',null,null,true,10.5),
                (102,10,'Beans',2000,'kg','FOOD',null,null,true,4),(201,20,'Tea',500,'pack','DRINK',null,null,true,8);
            """);
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("80").load().migrate();
        var jdbc=new NamedParameterJdbcTemplate(ds);
        var config=new MarketSettings(true,Base64.getEncoder().encodeToString(new byte[32]),"","");
        var repo=new MarketShopRepository(jdbc); var products=new MarketCatalogRepository(jdbc);
        stores=new MarketShopService(config,repo); catalog=new MarketCatalogService(stores,products); customers=new MarketCustomerRepository(jdbc);
        users=mock(UserRepository.class); var shops=mock(ShopRepository.class); plans=mock(PlanLimitService.class); features=mock(ShopFeatureService.class);
        for(long i=1;i<=3;i++) {
            long shop=i*10;
            when(users.findById(i)).thenReturn(Optional.of(User.builder().id(i).shopId(shop).role(Role.ADMIN).build()));
            when(shops.findById(shop)).thenReturn(Optional.of(Shop.builder().id(shop).region(i==1?ShopRegion.MYANMAR:i==2?ShopRegion.JAPAN:ShopRegion.THAILAND).build()));
        }
        merchant=new MarketMerchantService(config,users,repo,shops,plans,features,products,jdbc);
    }
    @AfterEach void cleanup() {
        if(db!=null && schema!=null && schema.matches("market_test_[0-9a-f]{32}")) db.execute("DROP SCHEMA "+schema+" CASCADE");
    }
    void register() {
        transaction(()->merchant.create(owner(1,10),request("shop-a","MMK")));
        transaction(()->merchant.create(owner(2,20),request("shop-b","JPY")));
        transaction(()->merchant.publication(owner(1,10),true));
        transaction(()->merchant.publication(owner(2,20),true));
        transaction(()->merchant.productPublication(owner(1,10),101,true));
        transaction(()->merchant.productPublication(owner(2,20),201,true));
    }
    @Test void independentCurrenciesCatalogsSearchPaginationAndPrivateFields() {
        register();
        assertThat(stores.list("",0,24).totalElements()).isEqualTo(2);
        assertThat(catalog.products("shop-a","Rice","FOOD",0,24).products()).extracting(p->p.id()).containsExactly("101");
        assertThat(catalog.products("shop-b","","",0,24).currency()).isEqualTo("JPY");
        assertThat(catalog.products("shop-a","absent","",0,24).totalElements()).isZero();
        assertThat(stores.list("shop-a",0,1).totalElements()).isEqualTo(1);
        assertThat(stores.list("",1,1).items()).hasSize(1);
        assertThat(catalog.categories("shop-a",0,24).items()).containsExactly("FOOD");
        assertThatThrownBy(()->catalog.product("shop-a",201)).hasMessageContaining("404");
        assertThatThrownBy(()->stores.list("",-1,24)).hasMessageContaining("400");
        assertThatThrownBy(()->catalog.products("shop-a","","",0,101)).hasMessageContaining("400");
        assertThatThrownBy(()->stores.get("INVALID")).hasMessageContaining("400");
        assertThat(db.queryForObject("SELECT product_quantity_amount FROM products WHERE id=101",java.math.BigDecimal.class)).isEqualByComparingTo("10.5");
        assertThat(db.queryForObject("SELECT count(*) FROM market_audit_events",Long.class)).isEqualTo(6);
    }
    @Test void unpublishedSuspendedExpiredCancelledDisabledAndMismatchedCurrencyExcluded() {
        register();
        for(String update:List.of("UPDATE market_shops SET published=false WHERE shop_id=10",
                "UPDATE market_shops SET status='SUSPENDED' WHERE shop_id=10",
                "UPDATE shops SET status='SUSPENDED' WHERE id=10","UPDATE shops SET status='CANCELLED' WHERE id=10",
                "UPDATE shops SET status='EXPIRED' WHERE id=10","UPDATE shops SET subscription_end_date=current_date-1 WHERE id=10",
                "UPDATE shop_features SET products_enabled=false WHERE shop_id=10","UPDATE shop_settings SET currency_code='JPY' WHERE shop_id=10")) {
            transaction(()->{ db.execute(update); assertThat(stores.list("shop-a",0,24).items()).isEmpty();
                assertThatThrownBy(()->catalog.product("shop-a",101)).hasMessageContaining("404");
                return null; });
            db.execute("UPDATE market_shops SET published=true,status='ACTIVE'; UPDATE shops SET status='ACTIVE',subscription_end_date=current_date+30; UPDATE shop_features SET products_enabled=true; UPDATE shop_settings SET currency_code='MMK' WHERE shop_id=10");
        }
    }
    @Test void productVisibilityRequiresPublicationStockUnitPriceAvailabilityAndNoDeletion() {
        register();
        for(String update:List.of("UPDATE market_publications SET published=false WHERE product_id=101",
                "UPDATE products SET product_quantity_amount=0 WHERE id=101","UPDATE products SET deleted_at=now() WHERE id=101",
                "UPDATE products SET available_for_sale=false WHERE id=101","UPDATE products SET product_price=0 WHERE id=101",
                "UPDATE products SET unit=' ' WHERE id=101")) {
            db.execute(update);
            assertThat(catalog.products("shop-a","","",0,24).products()).isEmpty();
            assertThat(catalog.categories("shop-a",0,24).items()).isEmpty();
            assertThatThrownBy(()->catalog.product("shop-a",101)).hasMessageContaining("404");
            db.execute("UPDATE market_publications SET published=true WHERE product_id=101; UPDATE products SET product_quantity_amount=10,deleted_at=null,available_for_sale=true,product_price=6000,unit='bag' WHERE id=101");
        }
    }
    @Test void tenantBindingStaffAndForeignProductAreRejectedAtServiceAndDatabase() {
        register();
        assertThatThrownBy(()->transaction(()->merchant.productPublication(owner(1,10),201,true))).hasMessageContaining("404");
        assertThatThrownBy(()->merchant.get(owner(1,20))).hasMessageContaining("401");
        var staff=new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.STAFF,1L,10L,UUID.randomUUID()),null,List.of());
        assertThatThrownBy(()->merchant.get(staff)).hasMessageContaining("403");
        assertThatThrownBy(()->merchant.get(new UsernamePasswordAuthenticationToken(new MarketIdentity("customer","customer","a@example.com","A"),null,List.of()))).hasMessageContaining("401");
        assertThatThrownBy(()->db.execute("INSERT INTO market_publications(market_shop_id,shop_id,product_id) SELECT id,shop_id,201 FROM market_shops WHERE shop_id=10"))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(merchant.get(owner(2,20)).slug()).isEqualTo("shop-b");
    }
    @Test void defaultUnpublishedCurrencyValidationDuplicateSlugAndUnpublication() {
        transaction(()->merchant.create(owner(1,10),request("shop-a","MMK")));
        assertThat(merchant.get(owner(1,10)).published()).isFalse(); assertThat(stores.list("",0,24).items()).isEmpty();
        assertThatThrownBy(()->transaction(()->merchant.create(owner(2,20),request("shop-a","JPY"))))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->transaction(()->merchant.create(owner(2,20),request("shop-b","MMK")))).hasMessageContaining("409");
        transaction(()->merchant.productPublication(owner(1,10),101,true));
        transaction(()->merchant.publication(owner(1,10),true));
        transaction(()->merchant.productPublication(owner(1,10),101,false));
        assertThat(catalog.products("shop-a","","",0,24).products()).isEmpty();
        assertThat(db.queryForObject("SELECT count(*) FROM products WHERE id=101",Long.class)).isEqualTo(1);
    }
    @Test void entitlementsBlockPublicationAndStoreChanges() {
        transaction(()->merchant.create(owner(1,10),request("shop-a","MMK")));
        doThrow(new IllegalArgumentException("expired")).when(plans).assertShopCanUsePos(10L);
        assertThatThrownBy(()->transaction(()->merchant.publication(owner(1,10),true))).hasMessageContaining("403");
        assertThatThrownBy(()->transaction(()->merchant.productPublication(owner(1,10),101,true))).hasMessageContaining("403");
        transaction(()->merchant.publication(owner(1,10),false));
        assertThat(merchant.get(owner(1,10)).published()).isFalse();
    }
    @Test void customerUpsertIsStableAcrossStoresAndNeverLinksByEmail() throws Exception {
        register();
        MarketIdentity identity=new MarketIdentity("better-auth-id","customer","same@example.com","Customer");
        var first=transaction(()->customers.sync(identity));
        assertThat(transaction(()->customers.sync(identity)).id()).isEqualTo(first.id());
        assertThat(transaction(()->customers.sync(new MarketIdentity("another-id","customer","same@example.com","Other"))).id()).isNotEqualTo(first.id());
        var executor=Executors.newFixedThreadPool(4);
        try {
            List<Callable<String>> jobs=new ArrayList<>();
            for(int i=0;i<8;i++) jobs.add(()->transaction(()->customers.sync(identity)).id());
            for(var result:executor.invokeAll(jobs)) assertThat(result.get()).isEqualTo(first.id());
        } finally { executor.shutdownNow(); }
        assertThat(db.queryForObject("SELECT count(*) FROM users",Long.class)).isEqualTo(3);
    }
    @Test void concurrentSlugRegistrationHasExactlyOneWinner() throws Exception {
        var executor=Executors.newFixedThreadPool(2);
        var start=new CountDownLatch(1);
        try {
            var a=executor.submit(()->{start.await();try {transaction(()->merchant.create(owner(1,10),request("same","MMK"))); return true;} catch(org.springframework.dao.DataIntegrityViolationException ex){return false;}});
            var b=executor.submit(()->{start.await();try {transaction(()->merchant.create(owner(2,20),request("same","JPY"))); return true;} catch(org.springframework.dao.DataIntegrityViolationException ex){return false;}});
            start.countDown(); assertThat(List.of(a.get(),b.get())).containsExactlyInAnyOrder(true,false);
            assertThat(db.queryForObject("SELECT count(*) FROM market_shops",Long.class)).isEqualTo(1);
        } finally {executor.shutdownNow();}
    }
    @Test void storefrontUpdatesAndThailandCurrencyStayWithinTenantAndSuspensionBlocksPublishing() {
        register();
        transaction(()->merchant.create(owner(3,30),request("shop-c","THB")));
        transaction(()->merchant.publication(owner(3,30),true));
        assertThat(stores.get("shop-c").currency()).isEqualTo("THB");
        var patch=new MarketStoreRequest("Renamed","new-shop-a","Changed","https://example.com/logo.webp","","MMK",false,true);
        transaction(()->merchant.update(owner(1,10),patch));
        assertThat(stores.get("new-shop-a").name()).isEqualTo("Renamed");
        assertThat(merchant.get(owner(2,20)).name()).isEqualTo("Store shop-b");
        assertThatThrownBy(()->stores.get("shop-a")).hasMessageContaining("404");
        db.execute("UPDATE market_shops SET status='SUSPENDED' WHERE shop_id=10");
        assertThatThrownBy(()->transaction(()->merchant.productPublication(owner(1,10),102,true))).hasMessageContaining("403");
        assertThatThrownBy(()->transaction(()->merchant.publication(owner(1,10),true))).hasMessageContaining("403");
        assertThat(db.queryForObject("SELECT count(*) FROM market_publications WHERE product_id=102",Long.class)).isZero();
    }
}
