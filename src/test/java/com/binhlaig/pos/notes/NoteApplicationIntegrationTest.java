package com.binhlaig.pos.notes;

import com.binhlaig.pos.PosApplication;
import com.binhlaig.pos.auth.AccountPrincipal;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real application scan/security/repository with V75 applied to a minimal V74 baseline.
 * Legacy business migrations depend on tables outside Flyway; do not replay or modify them here.
 */
@EnabledIfEnvironmentVariable(named = "NOTES_TEST_URL", matches = "jdbc:postgresql://[^/]+/notes_test")
@SpringBootTest(classes = PosApplication.class, properties = {
        "spring.config.import=", "spring.profiles.active=notes-test",
        "spring.flyway.enabled=true", "spring.flyway.baseline-on-migrate=true",
        "spring.flyway.baseline-version=74", "spring.jpa.hibernate.ddl-auto=none",
        "app.admin.bootstrap-enabled=false", "app.mail.resend-api-key=",
        "app.jwt.secret=bm90ZXMtaW50ZWdyYXRpb24tdGVzdC1rZXktMzItYnl0ZXM=",
        "office.jwt.secret-base64=", "sheet.share-encryption-key-base64=",
        "sheet.share-token-key-base64=", "app.notes.cleanup-enabled=false"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NoteApplicationIntegrationTest {
    static final java.nio.file.Path FILES = temporaryFiles();
    private static java.nio.file.Path temporaryFiles() {
        try { return java.nio.file.Files.createTempDirectory("notes-application-test-"); }
        catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }
    private static final String SCHEMA = "notes_app_" + UUID.randomUUID().toString().replace("-", "");

    private static String url() {
        String value = System.getenv("NOTES_TEST_URL");
        if (value == null || !value.matches("jdbc:postgresql://[^/]+/notes_test")) {
            throw new IllegalArgumentException("Explicit disposable notes_test database required");
        }
        return value;
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(url(), "postgres", System.getenv().getOrDefault("NOTES_TEST_PASSWORD", ""));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws Exception {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            statement.execute("CREATE TABLE " + SCHEMA + ".shops(id bigint PRIMARY KEY)");
        }
        properties.add("app.notes.storage-path", () -> FILES.resolve("private").toString());
        properties.add("app.upload.dir", () -> FILES.resolve("public").toString());
        properties.add("spring.datasource.url", NoteApplicationIntegrationTest::url);
        properties.add("spring.datasource.username", () -> "postgres");
        properties.add("spring.datasource.password", () -> System.getenv().getOrDefault("NOTES_TEST_PASSWORD", ""));
        properties.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void cleanup() throws Exception {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
        try (var files = java.nio.file.Files.walk(FILES)) {
            for (var path : files.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.deleteIfExists(path);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void realApplicationScanRegistersAllFiveNotesMappings() {
        Map<String, Set<RequestMethod>> registered = mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().equals(NoteController.class))
                .collect(Collectors.toMap(entry -> entry.getValue().getMethod().getName(),
                        entry -> entry.getKey().getMethodsCondition().getMethods()));
        assertThat(registered).containsExactlyInAnyOrderEntriesOf(Map.of(
                "list", Set.of(RequestMethod.GET), "get", Set.of(RequestMethod.GET),
                "create", Set.of(RequestMethod.POST), "update", Set.of(RequestMethod.PATCH),
                "delete", Set.of(RequestMethod.DELETE)));
        assertThat(mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().equals(NoteController.class))
                .flatMap(entry -> entry.getKey().getPatternValues().stream()).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("/api/notes", "/api/notes" + NoteController.NOTE_ID_PATH);
    }

    @Test
    void authenticatedUserAndStaffWithNoNotesReceive200AndEmptyArray() throws Exception {
        for (var type : AccountPrincipal.AccountType.values()) {
            mvc.perform(get("/api/notes").with(authentication(NoteApiTest.account(1, type, 1))))
                    .andExpect(status().isOk()).andExpect(content().json("[]"))
                    .andExpect(handler().handlerType(NoteController.class))
                    .andExpect(handler().methodName("list"))
                    .andExpect(header().string("Cache-Control", "no-store, private"));
        }
    }

    @Test
    void unknownNoteUsesNotes404AndAnonymousListRemainsProtected() throws Exception {
        mvc.perform(get("/api/notes/" + UUID.randomUUID()).with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOTE_NOT_FOUND"));
        mvc.perform(get("/api/notes")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void flywayActuallyCreatesNotesTableAndRegistersV75() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shop_account_notes", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='75' AND success", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT data_type FROM information_schema.columns WHERE table_schema=? AND table_name='shop_account_notes' AND column_name='created_at'", String.class, SCHEMA))
                .isEqualTo("timestamp with time zone");
    }
}
