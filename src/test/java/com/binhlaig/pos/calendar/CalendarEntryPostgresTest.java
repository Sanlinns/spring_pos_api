package com.binhlaig.pos.calendar;

import com.binhlaig.pos.auth.AccountPrincipal;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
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

/** Opt-in disposable PostgreSQL only. V34 is executed as SQL, and Hibernate validates it. */
@EnabledIfEnvironmentVariable(named = "CALENDAR_TEST_URL", matches = "jdbc:postgresql://.*")
@SpringBootTest(classes = CalendarEntryPostgresTest.Config.class, properties = {
        "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.open-in-view=false"})
class CalendarEntryPostgresTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @EntityScan(basePackageClasses = CalendarEntry.class)
    @EnableJpaRepositories(basePackageClasses = CalendarEntryRepository.class)
    @Import(CalendarEntryService.class)
    static class Config {}

    static final String SCHEMA = "calendar_" + UUID.randomUUID().toString().replace("-", "");
    static String url() {
        String url = System.getenv("CALENDAR_TEST_URL");
        if (url == null || !url.endsWith("/calendar_test")) {
            throw new IllegalArgumentException("Explicit disposable calendar_test database required");
        }
        return url;
    }
    static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), "postgres",
                System.getenv().getOrDefault("CALENDAR_TEST_PASSWORD", ""));
    }
    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + SCHEMA);
            s.execute("SET search_path TO " + SCHEMA);
            s.execute("""
                    CREATE TABLE shops(id bigint PRIMARY KEY);
                    CREATE TABLE users(id bigint PRIMARY KEY, shop_id bigint REFERENCES shops(id));
                    INSERT INTO shops VALUES (10),(20);
                    INSERT INTO users VALUES (7,10),(8,20);
                    """);
            s.execute(Files.readString(Path.of("src/main/resources/db/migration/V34__create_calendar_entries.sql")));
        }
        registry.add("spring.datasource.url", CalendarEntryPostgresTest::url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("CALENDAR_TEST_PASSWORD", ""));
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }
    @AfterAll static void cleanup() throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }
    @Autowired CalendarEntryService service;
    @Autowired CalendarEntryRepository entries;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    Authentication owner = CalendarEntryApiTest.account(AccountPrincipal.AccountType.USER, 10L, "ROLE_ADMIN");
    Authentication other = CalendarEntryApiTest.account(AccountPrincipal.AccountType.USER, 20L, "ROLE_ADMIN");
    CalendarEntryRequest request(LocalDate from, LocalDate to, LocalTime time, LocalTime endTime, Long version) {
        return new CalendarEntryRequest("Shift", "Note", CalendarEntryKind.SHIFT, CalendarEntryPriority.HIGH,
                from, to, time, endTime, "Someone", false, version);
    }
    CalendarEntryRequest request(Long version) {
        return request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,11),
                LocalTime.of(22,0), LocalTime.of(6,0), version);
    }
    @BeforeEach void clear() { entries.deleteAllInBatch(); }

    @Test void flywayUpgradeFromV33AppliesV34() throws Exception {
        String historySchema = "calendar_history_" + UUID.randomUUID().toString().replace("-", "");
        try {
            try (Connection c = connect(); Statement s = c.createStatement()) {
                s.execute("CREATE SCHEMA " + historySchema);
                s.execute("SET search_path TO " + historySchema);
                s.execute("CREATE TABLE shops(id bigint PRIMARY KEY); CREATE TABLE users(id bigint PRIMARY KEY)");
            }
            var flyway = org.flywaydb.core.Flyway.configure()
                    .dataSource(url(), "postgres", System.getenv().getOrDefault("CALENDAR_TEST_PASSWORD", ""))
                    .schemas(historySchema).defaultSchema(historySchema)
                    .baselineOnMigrate(true).baselineVersion("33")
                    .locations("classpath:db/migration").load();
            flyway.migrate();
            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("34");
            try (Connection c = connect(); PreparedStatement p = c.prepareStatement("""
                    SELECT count(*) FROM information_schema.tables
                    WHERE table_schema=? AND table_name='calendar_entries'
                    """)) {
                p.setString(1, historySchema);
                try (ResultSet result = p.executeQuery()) { result.next(); assertThat(result.getInt(1)).isEqualTo(1); }
            }
        } finally {
            try (Connection c = connect(); Statement s = c.createStatement()) {
                s.execute("DROP SCHEMA IF EXISTS " + historySchema + " CASCADE");
            }
        }
    }

    @Test void persistedCrudAndInclusiveOverlapsAndShopIsolation() {
        CalendarEntryResponse first = service.create(owner, request(null));
        CalendarEntryResponse second = service.create(owner, request(LocalDate.of(2026,10,11),
                LocalDate.of(2026,10,11), null, null, null));
        service.create(other, request(null));
        assertThat(service.get(owner, first.id()).createdAt()).isNotNull();
        assertThat(service.get(owner, first.id()).time()).isEqualTo(LocalTime.of(22,0));
        assertThat(service.get(owner, first.id()).endTime()).isEqualTo(LocalTime.of(6,0));
        assertThat(service.list(owner, LocalDate.of(2026,10,11), LocalDate.of(2026,10,11)))
                .extracting(CalendarEntryResponse::id).containsExactly(first.id(), second.id());
        assertThat(service.list(owner, LocalDate.of(2026,10,12), LocalDate.of(2026,10,12))).isEmpty();
        assertThat(service.list(owner, LocalDate.of(2026,10,9), LocalDate.of(2026,10,10)))
                .extracting(CalendarEntryResponse::id).containsExactly(first.id());
        for (Runnable denied : List.<Runnable>of(() -> service.get(other, first.id()),
                () -> service.update(other, first.id(), request(first.version())),
                () -> service.delete(other, first.id(), first.version()))) {
            assertThatThrownBy(denied::run).isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                    .hasMessageContaining("404");
        }
        CalendarEntryResponse updated = service.update(owner, first.id(), new CalendarEntryRequest(
                "Done", null, CalendarEntryKind.NOTE, CalendarEntryPriority.NORMAL,
                first.date(), first.endDate(), null, null, null, true, first.version()));
        assertThat(updated.version()).isEqualTo(first.version() + 1);
        assertThat(updated.completed()).isTrue();
        assertThat(updated.createdAt()).isEqualTo(first.createdAt());
        assertThatThrownBy(() -> service.update(owner, first.id(), request(first.version()))).hasMessageContaining("409");
        assertThatThrownBy(() -> service.delete(owner, first.id(), first.version())).hasMessageContaining("409");
        CalendarEntry entry = entries.findByIdAndShopId(first.id(), 10L).orElseThrow();
        assertThat(entry.getCreatorAccountId()).isEqualTo(7L);
        assertThat(entry.getCreatorAccountType()).isEqualTo(AccountPrincipal.AccountType.USER);
        service.delete(owner, first.id(), updated.version());
        assertThat(entries.findByIdAndShopId(first.id(), 10L)).isEmpty();
    }
    @Test void deterministicOrderingAllDayBeforeTimedThenId() {
        LocalDate day = LocalDate.of(2026,10,10);
        var late = service.create(owner, request(day,day,LocalTime.NOON,null,null));
        var allDay = service.create(owner, request(day,day,null,null,null));
        var early1 = service.create(owner, request(day,day,LocalTime.of(8,0),null,null));
        var early2 = service.create(owner, request(day,day,LocalTime.of(8,0),null,null));
        assertThat(service.list(owner,day,day)).extracting(CalendarEntryResponse::id)
                .containsExactly(allDay.id(),early1.id(),early2.id(),late.id());
    }
    @Test void databaseConstraintsAndImmutableCreator() {
        var e = service.create(owner, request(null));
        for (String mutation : List.of("creator_account_id=8", "shop_id=20", "creator_account_type='STAFF'",
                "created_at=now()", "title='  '", "kind='UNKNOWN'", "priority='UNKNOWN'",
                "end_date=entry_date-1", "entry_time=NULL", "entry_time='22:00:01'", "version=-1")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE calendar_entries SET " + mutation + " WHERE id=?", e.id()))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO calendar_entries(shop_id,creator_account_type,creator_account_id,title,kind,priority,entry_date,end_date)
                VALUES(999,'USER',7,'Bad','NOTE','NORMAL',current_date,current_date)
                """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("""
                SELECT data_type FROM information_schema.columns
                WHERE table_schema=? AND table_name='calendar_entries' AND column_name='created_at'
                """, String.class, SCHEMA)).isEqualTo("timestamp with time zone");
    }
    @Test void concurrentUpdatesAndVersionedDeleteCannotOverwriteOrDeleteNewVersion() throws Exception {
        for (boolean delete : List.of(false, true)) {
            var original = service.create(owner, request(null));
            CountDownLatch loaded = new CountDownLatch(1);
            CountDownLatch changed = new CountDownLatch(1);
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<?> stale = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                    CalendarEntry entry = entries.findByIdAndShopId(original.id(),10L).orElseThrow();
                    loaded.countDown();
                    try {
                        if (!changed.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Writer timed out");
                    } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new RuntimeException(ex); }
                    if (delete) entries.delete(entry);
                    else { entry.edit(request(original.version())); entries.save(entry); }
                    entries.flush();
                }));
                assertThat(loaded.await(10,TimeUnit.SECONDS)).isTrue();
                var updated = service.update(owner, original.id(), request(original.version()));
                changed.countDown();
                assertThatThrownBy(() -> stale.get(10,TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
                assertThat(service.get(owner,original.id()).version()).isEqualTo(updated.version());
            } finally { changed.countDown(); executor.shutdownNow(); }
        }
    }
}
