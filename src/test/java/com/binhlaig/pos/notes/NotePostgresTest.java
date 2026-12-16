package com.binhlaig.pos.notes;

import com.binhlaig.pos.auth.AccountPrincipal;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Opt-in disposable PostgreSQL only. V75 is executed as SQL, and Hibernate validates it. */
@EnabledIfEnvironmentVariable(named = "NOTES_TEST_URL", matches = "jdbc:postgresql://.*")
@SpringBootTest(classes = NotePostgresTest.Config.class, properties = {
        "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.open-in-view=false"})
class NotePostgresTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @EntityScan(basePackageClasses = Note.class)
    @EnableJpaRepositories(basePackageClasses = NoteRepository.class)
    @Import(NoteService.class)
    static class Config {}

    static final String SCHEMA = "notes_" + UUID.randomUUID().toString().replace("-", "");
    static String url() {
        String url = System.getenv("NOTES_TEST_URL");
        if (url == null || !url.endsWith("/notes_test")) {
            throw new IllegalArgumentException("Explicit disposable notes_test database required");
        }
        return url;
    }
    static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), "postgres",
                System.getenv().getOrDefault("NOTES_TEST_PASSWORD", ""));
    }
    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + SCHEMA);
            s.execute("SET search_path TO " + SCHEMA);
            s.execute("""
                    CREATE TABLE shops(id bigint PRIMARY KEY);
                    INSERT INTO shops VALUES (1),(2);
                    """);
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V75__create_shop_account_notes.sql")));
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V76__private_note_attachments.sql")));
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V77__public_note_share_links.sql")));
        }
        registry.add("spring.datasource.url", NotePostgresTest::url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("NOTES_TEST_PASSWORD", ""));
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }
    @AfterAll static void cleanup() throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }
    @org.springframework.test.context.bean.override.mockito.MockitoBean NoteImageService images;
    @Autowired NoteService service;
    @Autowired NoteRepository notes;
    @Autowired PlatformTransactionManager transactions;
    static final Authentication OWNER=NoteApiTest.OWNER;
    static final com.fasterxml.jackson.databind.ObjectMapper JSON=new com.fasterxml.jackson.databind.ObjectMapper();
    com.binhlaig.pos.notes.dto.CreateNoteRequest create(String title,String content) {
        return new com.binhlaig.pos.notes.dto.CreateNoteRequest(JSON.valueToTree(Map.of("title",title,"content",content)));
    }
    com.binhlaig.pos.notes.dto.UpdateNoteRequest patch(String field,String value,long revision) {
        return new com.binhlaig.pos.notes.dto.UpdateNoteRequest(JSON.valueToTree(Map.of(field,value,"revision",revision)));
    }
    @BeforeEach void clear() { notes.deleteAllInBatch(); }
    @Test void persistedCrudUnicodeIsolationAndVersionedDelete() {
        String text="\u1019\u103c\u1014\u103a\u1019\u102c \u65e5\u672c\u8a9e \ud83d\ude03\n```java\nint n=1;\n```\n";
        var first=service.create(OWNER,create("Title",text));
        assertThat(first.revision()).isZero();
        assertThat(service.get(OWNER,first.id()).content()).isEqualTo(text);
        for(Authentication other:List.of(NoteApiTest.account(2,AccountPrincipal.AccountType.USER,1),
                NoteApiTest.account(1,AccountPrincipal.AccountType.USER,2),NoteApiTest.account(1,AccountPrincipal.AccountType.STAFF,1))) {
            assertThat(service.list(other)).isEmpty();
            assertThatThrownBy(()->service.get(other,first.id())).hasMessageContaining("404");
            assertThatThrownBy(()->service.update(other,first.id(),patch("title","bad",0))).hasMessageContaining("404");
            assertThatThrownBy(()->service.delete(other,first.id(),0)).hasMessageContaining("404");
            service.create(other,create("Private",""));
        }
        var renamed=service.update(OWNER,first.id(),patch("title","Renamed",0));
        assertThat(renamed.content()).isEqualTo(text);
        assertThat(renamed.revision()).isEqualTo(1);
        assertThat(renamed.createdAt()).isEqualTo(first.createdAt());
        assertThat(renamed.updatedAt()).isGreaterThan(first.updatedAt());
        assertThatThrownBy(()->service.update(OWNER,first.id(),patch("content","stale",0))).hasMessageContaining("409");
        assertThatThrownBy(()->service.delete(OWNER,first.id(),0)).hasMessageContaining("409");
        var empty=service.update(OWNER,first.id(),patch("content","",1));
        assertThat(empty.title()).isEqualTo("Renamed");assertThat(empty.content()).isEmpty();
        assertThat(empty.revision()).isEqualTo(2);
        var second=service.create(OWNER,create("Renamed","duplicate title"));
        var latest=service.update(OWNER,first.id(),patch("content","latest",2));
        assertThat(service.list(OWNER)).extracting(com.binhlaig.pos.notes.dto.NoteResponse::id).containsExactly(first.id(),second.id());
        service.delete(OWNER,second.id(),0);service.delete(OWNER,first.id(),latest.revision());
        assertThat(service.list(OWNER)).isEmpty();
    }
    @Test void identicalAutosaveStillAdvancesRevision() {
        var original=service.create(OWNER,create("T","same"));
        var saved=service.update(OWNER,original.id(),patch("content","same",0));
        assertThat(saved.revision()).isEqualTo(1);
        assertThat(saved.updatedAt()).isGreaterThan(original.updatedAt());
        assertThat(service.get(OWNER,original.id()).revision()).isEqualTo(1);
    }
    @Test void flywayUpgradesV74ToV75WithoutChangingExistingData() throws Exception {
        String schema="notes_migration_"+UUID.randomUUID().toString().replace("-","");
        try {
            try(Connection c=connect();Statement statement=c.createStatement()) {
                statement.execute("CREATE SCHEMA "+schema);
                statement.execute("SET search_path TO "+schema);
                statement.execute("CREATE TABLE shops(id bigint PRIMARY KEY); INSERT INTO shops VALUES(1)");
            }
            var flyway=org.flywaydb.core.Flyway.configure().dataSource(url(),"postgres",System.getenv().getOrDefault("NOTES_TEST_PASSWORD",""))
                .schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("74").target("75")
                .locations("classpath:db/migration").load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("75");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            try(Connection c=connect();Statement statement=c.createStatement()) {
                var result=statement.executeQuery("SELECT count(*) FROM "+schema+".shops");
                result.next();assertThat(result.getInt(1)).isEqualTo(1);
            }
        } finally {
            try(Connection c=connect();Statement statement=c.createStatement()) { statement.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE"); }
        }
    }
    @Test void simultaneousUpdatesAndDeletesUseDatabaseVersionPredicate() throws Exception {
        for(boolean delete:List.of(false,true)) {
            var original=service.create(OWNER,create("T","original"));
            CountDownLatch loaded=new CountDownLatch(1),changed=new CountDownLatch(1);
            ExecutorService executor=Executors.newSingleThreadExecutor();
            try {
                Future<?> stale=executor.submit(()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
                    Note n=notes.findByIdAndShopIdAndAccountTypeAndAccountId(original.id(),1L,AccountPrincipal.AccountType.USER,1L).orElseThrow();
                    loaded.countDown();
                    try { if(!changed.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Writer timed out"); }
                    catch(InterruptedException ex) { Thread.currentThread().interrupt();throw new RuntimeException(ex); }
                    if(delete) notes.delete(n);else { n.content="stale";n.updatedAt=Instant.now(); }
                    notes.flush();
                }));
                assertThat(loaded.await(10,TimeUnit.SECONDS)).isTrue();
                var updated=service.update(OWNER,original.id(),patch("content","new",0));
                changed.countDown();
                assertThatThrownBy(()->stale.get(10,TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
                assertThat(service.get(OWNER,original.id()).content()).isEqualTo("new");
                assertThat(service.get(OWNER,original.id()).revision()).isEqualTo(updated.revision());
            } finally { changed.countDown();executor.shutdownNow(); }
        }
    }
}
