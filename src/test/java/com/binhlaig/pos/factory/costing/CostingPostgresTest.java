package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static com.binhlaig.pos.factory.costing.CostingDtos.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Explicit opt-in disposable database, same approach as CalendarEntryPostgresTest. */
@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
@SpringBootTest(classes=CostingPostgresTest.Config.class,properties={
        "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.open-in-view=false",
        "spring.flyway.baseline-on-migrate=true", "spring.flyway.baseline-version=35"})
class CostingPostgresTest {
    @Configuration(proxyBeanMethods=false)
    @EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @EntityScan(basePackageClasses=CostingSheet.class)
    @EnableJpaRepositories(basePackageClasses=CostingRepository.class)
    @Import({CostingService.class,CostingCalculator.class,FilesystemPhotoStorage.class})
    static class Config {}
    static final String SCHEMA="costing_"+UUID.randomUUID().toString().replace("-","");
    static Path photoDir;
    static String url() {
        String url=System.getenv("COSTING_TEST_URL");
        if(url==null || !url.endsWith("/costing_test"))throw new IllegalArgumentException("Explicit disposable costing_test database required");
        return url;
    }
    static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(),"postgres",System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
    }
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) throws Exception {
        photoDir=Files.createTempDirectory("costing-photos-");
        try(Connection c=connect();Statement s=c.createStatement()) {
            s.execute("CREATE SCHEMA "+SCHEMA);s.execute("SET search_path TO "+SCHEMA);
            s.execute("CREATE TABLE products(id bigint PRIMARY KEY); CREATE TABLE shops(id bigint PRIMARY KEY,business_type text NOT NULL DEFAULT 'FACTORY'); CREATE TABLE users(id bigint PRIMARY KEY,shop_id bigint NOT NULL DEFAULT 10 REFERENCES shops(id),roles text NOT NULL DEFAULT 'ADMIN'); INSERT INTO shops VALUES(10),(20); INSERT INTO users VALUES(7)");
        }
        r.add("spring.datasource.url",CostingPostgresTest::url);
        r.add("spring.datasource.username",()->"postgres");
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("COSTING_TEST_PASSWORD",""));
        r.add("spring.datasource.hikari.connection-init-sql",()->"SET search_path TO "+SCHEMA);
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
        r.add("spring.jpa.properties.hibernate.default_schema",()->SCHEMA);
        r.add("app.factory.costing.photo-dir",()->photoDir.toString());
    }
    @Autowired CostingService service;
    @Autowired CostingRepository sheets;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PhotoStorage storage;
    @MockitoBean UserRepository users;
    @MockitoBean ShopRepository shops;
    Authentication auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
    @BeforeEach void setup() {
        jdbc.execute("TRUNCATE factory_costing_sheets CASCADE");
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
        when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.MYANMAR).build()));
    }
    Save request(Long v) { return new Save("Costing",v,List.of(CostingCalculatorTest.input())); }
    @AfterAll static void cleanup() throws Exception {
        try(Connection c=connect();Statement s=c.createStatement()){s.execute("DROP SCHEMA IF EXISTS "+SCHEMA+" CASCADE");}
        if(photoDir!=null)try(var paths=Files.walk(photoDir)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
    }
    @Test void flywayMigrationNumericColumnsSnapshotsCurrencyAndVersions() {
        assertThat(jdbc.queryForObject("select version from flyway_schema_history where success and type='SQL' order by installed_rank desc limit 1",String.class)).isEqualTo("55");
        var created=service.create(auth,request(null));
        assertThat(created.version()).isZero();
        assertThat(jdbc.queryForObject("select purchase from factory_costing_items where costing_sheet_id=?",java.math.BigDecimal.class,created.id())).isEqualByComparingTo("100000");
        var updated=service.update(auth,created.id(),request(created.version()));
        assertThat(updated.version()).isGreaterThan(created.version());
        assertThatThrownBy(()->service.update(auth,created.id(),request(created.version()))).hasMessageContaining("409");
        var finalized=service.finalizeSheet(auth,created.id(),updated.version());
        assertThat(finalized.status()).isEqualTo(CostingSheet.Status.FINALIZED);
        assertThat(service.get(auth,created.id()).items().getFirst().calculation().values().get("profit")).isEqualByComparingTo("39400");
        assertThat(service.finalizeSheet(auth,created.id(),finalized.version()).version()).isEqualTo(finalized.version());
        var copy=service.copy(auth,created.id(),finalized.version());assertThat(copy.currencyCode()).isEqualTo("MMK");
        assertThat(copy.items().getFirst().id()).isNotEqualTo(finalized.items().getFirst().id());
        assertThatThrownBy(()->jdbc.update("update factory_costing_items set display_order=2 where costing_sheet_id=?",created.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void photoMutationsIncrementSheetVersionAndRollbackRetainsOldFile() throws Exception {
        var created=service.create(auth,request(null));Long id=created.id(),item=created.items().getFirst().id();
        var uploaded=service.upload(auth,id,item,Slot.ORIGINAL,created.version(),FilesystemPhotoStorageTest.photo(10,10));
        assertThat(uploaded.version()).isGreaterThan(created.version());
        String key=new TransactionTemplate(transactions).execute(tx->sheets.findById(id).orElseThrow().getItems().getFirst().getOriginalImageStorageKey());
        assertThatThrownBy(()->service.deleteImage(auth,id,item,Slot.ORIGINAL,created.version())).hasMessageContaining("409");
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            try { service.upload(auth,id,item,Slot.ORIGINAL,uploaded.version(),FilesystemPhotoStorageTest.photo(20,20)); }
            catch(Exception ex){throw new RuntimeException(ex);}tx.setRollbackOnly();
        });
        assertThat(storage.read(key)).isNotEmpty();
        assertThat(service.image(auth,id,item,Slot.ORIGINAL).metadata().width()).isEqualTo(10);
        var deleted=service.deleteImage(auth,id,item,Slot.ORIGINAL,uploaded.version());
        assertThat(deleted.version()).isGreaterThan(uploaded.version());
        assertThatThrownBy(()->storage.read(key)).isInstanceOf(java.io.IOException.class);
    }
    @Test void concurrentSheetUpdateAndImageWriteCannotOverwrite() throws Exception {
        var original=service.create(auth,request(null));
        CountDownLatch loaded=new CountDownLatch(1),changed=new CountDownLatch(1);
        ExecutorService executor=Executors.newSingleThreadExecutor();
        try {
            Future<?> stale=executor.submit(()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
                var s=sheets.findById(original.id()).orElseThrow();loaded.countDown();
                try { if(!changed.await(15,TimeUnit.SECONDS))throw new IllegalStateException("Timeout"); }
                catch(InterruptedException ex){throw new RuntimeException(ex);}
                s.setTitle("stale");sheets.flush();
            }));
            assertThat(loaded.await(15,TimeUnit.SECONDS)).isTrue();
            var uploaded=service.upload(auth,original.id(),original.items().getFirst().id(),Slot.PACKAGED,original.version(),FilesystemPhotoStorageTest.photo(10,10));
            changed.countDown();
            assertThatThrownBy(()->stale.get(15,TimeUnit.SECONDS)).hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
            assertThat(service.get(auth,original.id()).version()).isEqualTo(uploaded.version());
        } finally { changed.countDown();executor.shutdownNow(); }
    }
    @Test void replacingAllHundredItemsAndDeletingDraftCleansPhotos() throws Exception {
        List<CostingInput> initial=new ArrayList<>(),replacement=new ArrayList<>();
        for(int n=0;n<100;n++) {initial.add(CostingCalculatorTest.input("clientItemId","a"+n));replacement.add(CostingCalculatorTest.input("clientItemId","b"+n));}
        var original=service.create(auth,new Save("100",null,initial));
        var uploaded=service.upload(auth,original.id(),original.items().getFirst().id(),Slot.ORIGINAL,original.version(),FilesystemPhotoStorageTest.photo(10,10));
        var updated=service.update(auth,original.id(),new Save("replaced",uploaded.version(),replacement));
        assertThat(updated.items()).hasSize(100);
        service.delete(auth,original.id(),updated.version());
        assertThat(sheets.findById(original.id())).isEmpty();
    }
    @Test void nullDraftFieldsDatabaseConstraintsAndPagination() {
        var incomplete=service.create(auth,new Save("Incomplete",null,List.of(CostingCalculatorTest.input("purchase",null))));
        assertThat(service.get(auth,incomplete.id()).items().getFirst().inputs().purchase()).isNull();
        assertThat(service.get(auth,incomplete.id()).totals().includedItems()).isZero();
        assertThatThrownBy(()->service.finalizeSheet(auth,incomplete.id(),incomplete.version())).hasMessageContaining("Incomplete");
        assertThat(service.list(auth,0,1,"Incomplete",CostingSheet.Status.DRAFT).getTotalElements()).isEqualTo(1);
        assertThat(service.list(auth,0,1,"Incomplete",CostingSheet.Status.FINALIZED).getTotalElements()).isZero();
        for(String mutation:List.of("shop_id=20","currency_code='JPY'","created_by_account_id=999","version=-1"))
            assertThatThrownBy(()->jdbc.update("update factory_costing_sheets set "+mutation+" where id=?",incomplete.id()))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        Long item=incomplete.items().getFirst().id();
        assertThatThrownBy(()->jdbc.update("update factory_costing_items set inputs=jsonb_set(inputs,'{discount}','100') where id=?",item))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("update factory_costing_items set costing_sheet_id=999999 where id=?",item))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    private Sheet photographedSheet(CostingSheet.Status status) throws Exception {
        Sheet s=service.create(auth,new Save("Deletion",null,List.of(CostingCalculatorTest.input(),
                CostingCalculatorTest.input("clientItemId","sibling","sellingPrice",9000))));
        for(Item item:s.items())for(Slot slot:Slot.values())
            s=service.upload(auth,s.id(),item.id(),slot,s.version(),FilesystemPhotoStorageTest.photo(10,10));
        if(status==CostingSheet.Status.FINALIZED)service.finalizeSheet(auth,s.id(),s.version());
        return service.get(auth,s.id());
    }
    private List<String> keys(Long sheetId) {
        return new TransactionTemplate(transactions).execute(tx->sheets.findById(sheetId).orElseThrow().getItems().stream()
                .flatMap(i->java.util.stream.Stream.of(i.getOriginalImageStorageKey(),i.getPackagedImageStorageKey()))
                .filter(Objects::nonNull).toList());
    }
    @ParameterizedTest @EnumSource(CostingSheet.Status.class)
    void deleteSheetRemovesItemsAndPhotosOnlyAfterCommit(CostingSheet.Status status) throws Exception {
        Sheet s=photographedSheet(status);List<String> keys=keys(s.id());
        assertThatThrownBy(()->service.delete(auth,s.id(),s.version()-1)).hasMessageContaining("409");
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            service.delete(auth,s.id(),s.version());
            for(String key:keys)assertThatCode(()->storage.read(key)).doesNotThrowAnyException();
            tx.setRollbackOnly();
        });
        assertThat(service.get(auth,s.id()).items()).isEqualTo(s.items());
        for(String key:keys)assertThat(storage.read(key)).isNotEmpty();
        service.delete(auth,s.id(),s.version());
        assertThat(sheets.findById(s.id())).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from factory_costing_items where costing_sheet_id=?",Integer.class,s.id())).isZero();
        for(String key:keys)assertThatThrownBy(()->storage.read(key)).isInstanceOf(java.io.IOException.class);
    }
    @ParameterizedTest @EnumSource(CostingSheet.Status.class)
    void deleteItemPreservesSiblingAndSheetFieldsAndCanRetainEmptySheet(CostingSheet.Status status) throws Exception {
        Sheet original=photographedSheet(status);Long itemId=original.items().getFirst().id();
        Item sibling=original.items().get(1);List<String> keys=keys(original.id());
        assertThatThrownBy(()->service.deleteItem(auth,original.id(),itemId,original.version()-1)).hasMessageContaining("409");
        assertThatThrownBy(()->service.deleteItem(auth,original.id(),999999L,original.version())).hasMessageContaining("404");
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            service.deleteItem(auth,original.id(),itemId,original.version());
            for(String key:keys)assertThatCode(()->storage.read(key)).doesNotThrowAnyException();
            tx.setRollbackOnly();
        });
        assertThat(service.get(auth,original.id())).isEqualTo(original);
        for(String key:keys)assertThat(storage.read(key)).isNotEmpty();
        Sheet updated=service.deleteItem(auth,original.id(),itemId,original.version());
        assertThatThrownBy(()->service.deleteItem(auth,original.id(),sibling.id(),original.version())).hasMessageContaining("409");
        assertThatThrownBy(()->service.delete(auth,original.id(),original.version())).hasMessageContaining("409");
        assertThatThrownBy(()->service.deleteItem(auth,original.id(),itemId,updated.version())).hasMessageContaining("404");
        assertThat(updated.items()).containsExactly(sibling);
        assertThat(updated.version()).isGreaterThan(original.version());
        assertThat(updated.updatedAt()).isAfter(original.updatedAt());
        assertThat(updated.status()).isEqualTo(original.status());assertThat(updated.currencyCode()).isEqualTo(original.currencyCode());
        assertThat(updated.title()).isEqualTo(original.title());assertThat(updated.finalizedAt()).isEqualTo(original.finalizedAt());
        assertThat(updated.calculationVersion()).isEqualTo(original.calculationVersion());
        assertThat(updated.totals().profit()).isEqualByComparingTo(sibling.calculation().values().get("profit"));
        List<String> remaining=keys(original.id());assertThat(remaining).hasSize(2);
        for(String key:keys) {
            if(remaining.contains(key))assertThat(storage.read(key)).isNotEmpty();
            else assertThatThrownBy(()->storage.read(key)).isInstanceOf(java.io.IOException.class);
        }
        if(status==CostingSheet.Status.FINALIZED) {
            assertThatThrownBy(()->service.update(auth,updated.id(),request(updated.version()))).hasMessageContaining("409");
            assertThatThrownBy(()->service.deleteImage(auth,updated.id(),sibling.id(),Slot.ORIGINAL,updated.version())).hasMessageContaining("409");
            assertThatThrownBy(()->service.upload(auth,updated.id(),sibling.id(),Slot.ORIGINAL,updated.version(),FilesystemPhotoStorageTest.photo(10,10))).hasMessageContaining("409");
            assertThatThrownBy(()->jdbc.update("update factory_costing_sheets set title='changed' where id=?",updated.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(()->jdbc.update("update factory_costing_items set snapshot='{}' where id=?",sibling.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
        Sheet empty=service.deleteItem(auth,updated.id(),sibling.id(),updated.version());
        assertThat(empty.items()).isEmpty();assertThat(empty.totals().totalItems()).isZero();assertThat(empty.totals().profit()).isNull();
        assertThat(empty.status()).isEqualTo(original.status());assertThat(empty.finalizedAt()).isEqualTo(original.finalizedAt());
        // PostgreSQL stores microseconds; the immediate response can have finer Instant precision.
        assertThat(service.get(auth,empty.id())).usingRecursiveComparison().ignoringFields("updatedAt").isEqualTo(empty);
        for(String key:remaining)assertThatThrownBy(()->storage.read(key)).isInstanceOf(java.io.IOException.class);
    }
}
