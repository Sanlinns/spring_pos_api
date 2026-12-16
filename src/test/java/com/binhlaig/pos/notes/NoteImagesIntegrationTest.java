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
class NoteImagesIntegrationTest {
    static final java.nio.file.Path FILES = temporaryFiles();
    private static java.nio.file.Path temporaryFiles() {
        try { return java.nio.file.Files.createTempDirectory("notes-application-test-"); }
        catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }
    private static final String SCHEMA = "notes_images_" + UUID.randomUUID().toString().replace("-", "");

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
        properties.add("spring.datasource.url", NoteImagesIntegrationTest::url);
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



    @Autowired NoteService notes;
    @Autowired NoteImageService images;
    @Autowired NoteAttachmentRepository attachments;
    @Autowired NoteImageCleanup cleanupQueue;
    @Autowired NoteImageJanitor janitor;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean NoteImageStorage storage;
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    @org.junit.jupiter.api.BeforeEach
    void resetImages() throws Exception {
        jdbc.update("DELETE FROM shop_account_notes");
        jdbc.update("DELETE FROM note_image_deletions");
        jdbc.update("INSERT INTO shops(id) VALUES (1),(2) ON CONFLICT DO NOTHING");
        try (var files = java.nio.file.Files.walk(FILES.resolve("private"))) {
            for (var path : files.filter(java.nio.file.Files::isRegularFile).toList()) java.nio.file.Files.deleteIfExists(path);
        }
    }

    com.binhlaig.pos.notes.dto.NoteResponse note() {
        return notes.create(NoteApiTest.OWNER, new com.binhlaig.pos.notes.dto.CreateNoteRequest(JSON.valueToTree(Map.of("title", "Image note", "content", ""))));
    }
    com.binhlaig.pos.notes.dto.UpdateNoteRequest patch(String content, long revision) {
        return new com.binhlaig.pos.notes.dto.UpdateNoteRequest(JSON.valueToTree(Map.of("content", content, "revision", revision)));
    }
    org.springframework.mock.web.MockMultipartFile png() throws Exception {
        return new org.springframework.mock.web.MockMultipartFile("file", "photo.png", "image/png", NoteImageStorageTest.picture("png"));
    }
    com.binhlaig.pos.notes.dto.NoteImageResponse upload(UUID noteId) throws Exception { return images.upload(NoteApiTest.OWNER, noteId, png()); }
    long fileCount() throws Exception {
        try (var files = java.nio.file.Files.walk(FILES.resolve("private"))) { return files.filter(java.nio.file.Files::isRegularFile).count(); }
    }
    String endpoint(UUID noteId) { return "/api/notes/"+noteId+"/images"; }

    @Test
    void realJpegPngAndWebpUploadsDownloadBinaryAndDoNotChangeNoteRevision() throws Exception {
        var note = note();
        mvc.perform(get(endpoint(note.id())).with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        for (String format : java.util.List.of("jpeg", "png", "webp")) {
            byte[] bytes = format.equals("webp") ? NoteImageStorageTest.webp() : NoteImageStorageTest.picture(format);
            var file = new org.springframework.mock.web.MockMultipartFile("file", "image."+format, "image/"+format, bytes);
            String body = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id()))
                    .file(file).with(authentication(NoteApiTest.OWNER)))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.noteId").value(note.id().toString()))
                    .andExpect(jsonPath("$.fileSize").value(bytes.length)).andExpect(jsonPath("$.createdAt").isNumber())
                    .andReturn().getResponse().getContentAsString();
            var result = JSON.readTree(body);
            mvc.perform(get(result.get("url").asText()).with(authentication(NoteApiTest.OWNER)))
                    .andExpect(status().isOk()).andExpect(content().contentType("image/"+format)).andExpect(content().bytes(bytes))
                    .andExpect(header().string("Content-Disposition", "inline"))
                    .andExpect(header().string("Cache-Control", "private, no-store"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        }
        assertThat(images.list(NoteApiTest.OWNER, note.id())).hasSize(3);
        assertThat(notes.get(NoteApiTest.OWNER, note.id())).isEqualTo(note);
        assertThat(fileCount()).isEqualTo(3);
    }

    @Test
    void uploadRejectsBadDataUnsafeNamesFakeMimeDuplicatePartsAndOversize() throws Exception {
        var note = note();
        for (var file : java.util.List.of(
                new org.springframework.mock.web.MockMultipartFile("file", "fake.jpg", "image/jpeg", "bad image".getBytes()),
                new org.springframework.mock.web.MockMultipartFile("file", "fake.jpg", "image/jpeg", NoteImageStorageTest.picture("png")),
                new org.springframework.mock.web.MockMultipartFile("file", "../../unsafe.png", "image/png", NoteImageStorageTest.picture("png")),
                new org.springframework.mock.web.MockMultipartFile("file", "empty.png", "image/png", new byte[0]))) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id())).file(file)
                    .with(authentication(NoteApiTest.OWNER))).andExpect(status().isBadRequest());
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id()))
                .file(new org.springframework.mock.web.MockMultipartFile("file", "large.png", "image/png", new byte[10485761]))
                .with(authentication(NoteApiTest.OWNER))).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("IMAGE_TOO_LARGE"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id())).file(png()).file(png())
                .with(authentication(NoteApiTest.OWNER))).andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id()))
                .with(authentication(NoteApiTest.OWNER))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        assertThat(attachments.count()).isZero(); assertThat(fileCount()).isZero();
    }

    @Test
    void imagesArePrivateAcrossShopsAccountsTypesAndParentNotes() throws Exception {
        var note = note(); var image = upload(note.id());
        for (var other : java.util.List.of(NoteApiTest.account(2, AccountPrincipal.AccountType.USER, 1),
                NoteApiTest.account(1, AccountPrincipal.AccountType.USER, 2), NoteApiTest.account(1, AccountPrincipal.AccountType.STAFF, 1))) {
            mvc.perform(get(image.url()).with(authentication(other))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOTE_NOT_FOUND"));
            mvc.perform(get(endpoint(note.id())).with(authentication(other))).andExpect(status().isNotFound());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(image.url()).with(authentication(other))).andExpect(status().isNotFound());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id())).file(png()).with(authentication(other))).andExpect(status().isNotFound());
        }
        var another = note();
        mvc.perform(get(endpoint(another.id())+"/"+image.id()).with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("IMAGE_NOT_FOUND"));
        for (var request : java.util.List.of(get(image.url()), get(endpoint(note.id())),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(image.url()),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(endpoint(note.id())).file(png()))) {
            mvc.perform(request).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        assertThat(attachments.count()).isEqualTo(1); assertThat(fileCount()).isEqualTo(1);
    }

    @Test
    void staffCanUploadAndReadOnlyTheirOwnImages() throws Exception {
        var staff = NoteApiTest.account(1, AccountPrincipal.AccountType.STAFF, 1);
        var note = notes.create(staff, new com.binhlaig.pos.notes.dto.CreateNoteRequest(JSON.valueToTree(Map.of("title", "Staff note"))));
        var image = images.upload(staff, note.id(), png());
        mvc.perform(get(image.url()).with(authentication(staff))).andExpect(status().isOk());
        mvc.perform(get(image.url()).with(authentication(NoteApiTest.OWNER))).andExpect(status().isNotFound());
    }

    @Test
    void imageReferencesMustBeRemovedByRevisionProtectedPatchBeforeDeleting() throws Exception {
        var note = note(); var image = upload(note.id());
        String markdown = "![Photo]("+image.url()+")";
        notes.update(NoteApiTest.OWNER, note.id(), patch(markdown, 0));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(image.url()).with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IMAGE_STILL_REFERENCED"));
        assertThatThrownConflict(() -> notes.update(NoteApiTest.OWNER, note.id(), patch("", 0)));
        notes.update(NoteApiTest.OWNER, note.id(), patch("", 1));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(image.url()).with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        assertThat(attachments.count()).isZero(); assertThat(fileCount()).isZero();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> notes.update(NoteApiTest.OWNER, note.id(), patch(markdown, 2)))
                .isInstanceOf(NoteImageException.class).hasFieldOrPropertyWithValue("code", "IMAGE_NOT_FOUND");
        assertThat(notes.get(NoteApiTest.OWNER, note.id()).revision()).isEqualTo(2);
    }

    private void assertThatThrownConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        org.assertj.core.api.Assertions.assertThatThrownBy(action).hasMessageContaining("409");
    }

    @Test
    void deletingWholeNoteRemovesFilesAndMetadataButStaleDeleteDoesNot() throws Exception {
        var note = note(); upload(note.id()); upload(note.id());
        assertThatThrownConflict(() -> notes.delete(NoteApiTest.OWNER, note.id(), 1));
        assertThat(fileCount()).isEqualTo(2);
        notes.delete(NoteApiTest.OWNER, note.id(), 0);
        assertThat(attachments.count()).isZero(); assertThat(fileCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_image_deletions", Long.class)).isZero();
    }

    @Test
    void databaseRollbackKeepsCommittedFilesAndRemovesRolledBackUploads() throws Exception {
        var note = note(); var image = upload(note.id());
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> { notes.delete(NoteApiTest.OWNER, note.id(), 0); status.setRollbackOnly(); });
        assertThat(images.list(NoteApiTest.OWNER, note.id())).hasSize(1);
        assertThat(fileCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_image_deletions", Long.class)).isZero();
        tx.executeWithoutResult(status -> {
            try { images.upload(NoteApiTest.OWNER, note.id(), png()); }
            catch (Exception ex) { throw new RuntimeException(ex); }
            status.setRollbackOnly();
        });
        assertThat(images.list(NoteApiTest.OWNER, note.id())).hasSize(1);
        assertThat(fileCount()).isEqualTo(1);
        assertThat(images.list(NoteApiTest.OWNER, note.id()).getFirst().id()).isEqualTo(image.id());
    }

    @Test
    void failedFilesystemDeletionIsDurablyRetried() throws Exception {
        var note = note(); var image = upload(note.id());
        String key = attachments.findAll().getFirst().storageKey;
        org.mockito.Mockito.doThrow(NoteImageException.storage()).when(storage).delete(key);
        images.delete(NoteApiTest.OWNER, note.id(), image.id());
        assertThat(attachments.count()).isZero(); assertThat(fileCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_image_deletions", Long.class)).isEqualTo(1);
        org.mockito.Mockito.doCallRealMethod().when(storage).delete(key);
        cleanupQueue.drain();
        assertThat(fileCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_image_deletions", Long.class)).isZero();
    }

    @Test
    void orphanCleanupPreservesRecentAndReferencedImagesAndRemovesAgedUntrackedFiles() throws Exception {
        var note = note(); var orphan = upload(note.id()); var referenced = upload(note.id()); var recent = upload(note.id());
        notes.update(NoteApiTest.OWNER, note.id(), patch("![Photo]("+referenced.url()+")", 0));
        jdbc.update("UPDATE note_attachments SET created_at=now()-interval '2 days' WHERE id IN (?,?)", orphan.id(), referenced.id());
        Note persisted = new Note((AccountPrincipal)NoteApiTest.OWNER.getPrincipal(), "Untracked", "");
        var untracked = storage.write(persisted, UUID.randomUUID(), png());
        var untrackedFile = FILES.resolve("private").resolve(untracked.key());
        java.nio.file.Files.setLastModifiedTime(untrackedFile, java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(172800)));
        janitor.runCleanup();
        assertThat(images.list(NoteApiTest.OWNER, note.id())).extracting(com.binhlaig.pos.notes.dto.NoteImageResponse::id)
                .containsExactlyInAnyOrder(referenced.id(), recent.id());
        assertThat(java.nio.file.Files.exists(untrackedFile)).isFalse(); assertThat(fileCount()).isEqualTo(2);
    }

    @Test
    void concurrentUploadsCannotExceedThirtyImagesOrChangeRevision() throws Exception {
        var note = note();
        for (int i = 0; i < 29; i++) upload(note.id());
        var gate = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> attempt = () -> {
                gate.await();
                try { upload(note.id()); return 201; }
                catch (NoteImageException ex) { return ex.getStatusCode().value(); }
            };
            var first = executor.submit(attempt); var second = executor.submit(attempt); gate.countDown();
            assertThat(java.util.List.of(first.get(10, java.util.concurrent.TimeUnit.SECONDS), second.get(10, java.util.concurrent.TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        } finally { gate.countDown(); executor.shutdownNow(); }
        assertThat(images.list(NoteApiTest.OWNER, note.id())).hasSize(30);
        assertThat(notes.get(NoteApiTest.OWNER, note.id()).revision()).isZero();
    }
    @Test
    void attachmentDeletionAndAutosaveCannotRaceIntoDanglingReferences() throws Exception {
        var note = note(); var image = upload(note.id());
        var deleted = new java.util.concurrent.CountDownLatch(1);
        var allowCommit = new java.util.concurrent.CountDownLatch(1);
        var startedSave = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var deletion = executor.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
                images.delete(NoteApiTest.OWNER, note.id(), image.id());
                deleted.countDown();
                try { if (!allowCommit.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Timed out"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new RuntimeException(ex); }
            }));
            assertThat(deleted.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var save = executor.submit(() -> {
                startedSave.countDown();
                return notes.update(NoteApiTest.OWNER, note.id(), patch("![Photo]("+image.url()+")", 0));
            });
            assertThat(startedSave.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            allowCommit.countDown(); deletion.get(10, java.util.concurrent.TimeUnit.SECONDS);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> save.get(10, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class).hasCauseInstanceOf(NoteImageException.class);
            assertThat(notes.get(NoteApiTest.OWNER, note.id()).content()).isEmpty();
            assertThat(attachments.count()).isZero(); assertThat(fileCount()).isZero();
        } finally { allowCommit.countDown(); executor.shutdownNow(); }
    }

}
