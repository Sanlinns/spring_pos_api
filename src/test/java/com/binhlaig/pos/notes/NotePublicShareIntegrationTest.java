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
        "sheet.share-token-key-base64=", "app.notes.cleanup-enabled=false", "app.cors.allowed-origins=http://localhost:3000",
        "app.notes.public-share.ip-submissions-per-window=4", "app.notes.public-share.link-submissions-per-window=6",
        "app.notes.public-share.info-per-window=8", "app.notes.public-share.rate-window-seconds=3600"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotePublicShareIntegrationTest {
    static final java.nio.file.Path FILES = temporaryFiles();
    private static java.nio.file.Path temporaryFiles() {
        try { return java.nio.file.Files.createTempDirectory("notes-application-test-"); }
        catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }
    private static final String SCHEMA = "notes_public_" + UUID.randomUUID().toString().replace("-", "");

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
        properties.add("spring.datasource.url", NotePublicShareIntegrationTest::url);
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




    @Autowired com.binhlaig.pos.notes.share.NoteShareService shares;
    @Autowired com.binhlaig.pos.notes.share.PublicNoteService submissions;
    @Autowired NoteService notes;
    @Autowired NoteRepository noteRepository;
    @Autowired NoteAttachmentRepository attachments;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.binhlaig.pos.user.UserRepository users;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.binhlaig.pos.admin.ShopRepository shops;
    private final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
    private com.binhlaig.pos.user.User owner;
    private com.binhlaig.pos.admin.Shop shop;
    private static final String ORIGIN = "http://localhost:3000";
    private static final String SUBMIT = "/api/public/notes/submit";

    @org.junit.jupiter.api.BeforeEach
    void beforeEach() throws Exception {
        jdbc.update("DELETE FROM note_share_submissions");
        jdbc.update("DELETE FROM shop_account_notes");
        jdbc.update("DELETE FROM note_share_links");
        jdbc.update("DELETE FROM note_share_rate_limits");
        jdbc.update("DELETE FROM note_image_deletions");
        jdbc.update("INSERT INTO shops(id) VALUES (1),(2) ON CONFLICT DO NOTHING");
        owner=com.binhlaig.pos.user.User.builder().id(1L).username("owner").role(com.binhlaig.pos.auth.Role.ADMIN).shopId(1L).build();
        var other=com.binhlaig.pos.user.User.builder().id(2L).username("other").role(com.binhlaig.pos.auth.Role.ADMIN).shopId(1L).build();
        var otherShop=com.binhlaig.pos.user.User.builder().id(3L).username("other-shop").role(com.binhlaig.pos.auth.Role.ADMIN).shopId(2L).build();
        var cashier=com.binhlaig.pos.user.User.builder().id(4L).username("cashier").role(com.binhlaig.pos.auth.Role.CASHIER).shopId(1L).build();
        shop=com.binhlaig.pos.admin.Shop.builder().id(1L).status(com.binhlaig.pos.admin.ShopStatus.ACTIVE).subscriptionEndDate(java.time.LocalDate.now().plusDays(10)).build();
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(owner));
        org.mockito.Mockito.when(users.findById(2L)).thenReturn(java.util.Optional.of(other));
        org.mockito.Mockito.when(users.findById(3L)).thenReturn(java.util.Optional.of(otherShop));
        org.mockito.Mockito.when(users.findById(4L)).thenReturn(java.util.Optional.of(cashier));
        org.mockito.Mockito.when(shops.findById(1L)).thenReturn(java.util.Optional.of(shop));
        org.mockito.Mockito.when(shops.findById(2L)).thenReturn(java.util.Optional.of(com.binhlaig.pos.admin.Shop.builder().id(2L).status(com.binhlaig.pos.admin.ShopStatus.ACTIVE).build()));
        try(var files=java.nio.file.Files.walk(FILES.resolve("private"))) {
            for(var path:files.filter(java.nio.file.Files::isRegularFile).toList()) java.nio.file.Files.deleteIfExists(path);
        }
    }
    com.binhlaig.pos.notes.share.dto.NoteShareResponse share(int max,boolean images,int imageCount) {
        return shares.create(NoteApiTest.OWNER,new com.binhlaig.pos.notes.share.dto.CreateNoteShareRequest(
                json.valueToTree(Map.of("linkName","Daily receipts","maxSubmissions",max,"allowImages",images,"maxImages",imageCount,"expiresInDays",7))));
    }
    com.binhlaig.pos.notes.share.dto.NoteShareResponse share() {return share(100,true,5);}
    org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder form(String token,UUID requestId,String title,String content) {
        var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(SUBMIT);
        request.param("requestId",requestId.toString()).param("title",title).param("content",content);
        request.header("X-Note-Share-Token",token).header("Origin",ORIGIN);return request;
    }
    org.springframework.mock.web.MockMultipartFile image(String name) throws Exception {
        return new org.springframework.mock.web.MockMultipartFile("images",name,"image/png",NoteImageStorageTest.picture("png"));
    }
    long fileCount() throws Exception {
        try(var files=java.nio.file.Files.walk(FILES.resolve("private"))) {return files.filter(java.nio.file.Files::isRegularFile).count();}
    }
    org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder info(String token) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/public/notes/info").header("Origin",ORIGIN).header("X-Note-Share-Token",token);
    }
    @Test void ownerCreatesListsAndOnlyReceivesRawTokenAtCreationOrRotation() throws Exception {
        String result=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares")
                .with(authentication(NoteApiTest.OWNER)).contentType("application/json").content("{\"linkName\":\"Daily receipts\"}"))
                .andExpect(handler().handlerType(com.binhlaig.pos.notes.share.NoteShareController.class)).andExpect(handler().methodName("create"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.submissionCount").value(0)).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.expiresAt").isNumber()).andReturn().getResponse().getContentAsString();
        var created=json.readTree(result);String token=created.get("token").asText();
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        String hash=jdbc.queryForObject("SELECT token_hash FROM note_share_links",String.class);
        assertThat(hash).hasSize(64).isNotEqualTo(token);
        mvc.perform(get("/api/notes/shares").with(authentication(NoteApiTest.OWNER)))
                .andExpect(handler().handlerType(com.binhlaig.pos.notes.share.NoteShareController.class)).andExpect(handler().methodName("list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].token").doesNotExist()).andExpect(jsonPath("$[0].tokenHash").doesNotExist())
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));
    }
    @Test void otherOwnersAndStaffCannotManageThisOwnersLinks() throws Exception {
        var link=share();
        for(var other:java.util.List.of(NoteApiTest.account(1,AccountPrincipal.AccountType.USER,2),NoteApiTest.account(2,AccountPrincipal.AccountType.USER,3))) {
            mvc.perform(get("/api/notes/shares").with(authentication(other))).andExpect(status().isOk()).andExpect(content().json("[]"));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/notes/shares/"+link.id()+"/revoke").with(authentication(other))).andExpect(status().isNotFound());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares/"+link.id()+"/rotate").with(authentication(other))).andExpect(status().isNotFound());
        }
        for(var denied:java.util.List.of(NoteApiTest.account(1,AccountPrincipal.AccountType.STAFF,1),NoteApiTest.account(1,AccountPrincipal.AccountType.USER,4)))
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares").with(authentication(denied))
                    .contentType("application/json").content("{\"linkName\":\"Forbidden\"}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
    @Test void anonymousInfoIsMinimalAndDoesNotUseBearerAuthentication() throws Exception {
        var link=share();
        String body=mvc.perform(info(link.token()).header("Authorization","Bearer invalid-is-not-used"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.linkName").value("Daily receipts"))
                .andExpect(header().string("Cache-Control","private, no-store")).andReturn().getResponse().getContentAsString();
        var fields=new java.util.HashSet<String>();json.readTree(body).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("linkName","allowImages","maxImages","expiresAt");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/public/notes/info").header("Origin",ORIGIN)
                .header("Authorization","Bearer "+link.token())).andExpect(status().isNotFound());
    }
    @Test void anonymousUnicodeTextCreatesOnePrivateNoteWithProvenanceAndNoPrivateResponseFields() throws Exception {
        var link=share();String text="# \u1019\u103c\u1014\u103a\u1019\u102c \u65e5\u672c\u8a9e \ud83d\ude03\n\n**Markdown**\n```java\nint n=1;\n```";
        // Java's Unicode escapes above are actual Unicode characters in the compiled string.
        String body=mvc.perform(form(link.token(),UUID.randomUUID(),"  New note  ",text).param("submittedBy"," Tablet visitor "))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.ok").value(true)).andExpect(jsonPath("$.submittedAt").isNumber())
                .andReturn().getResponse().getContentAsString();
        var fields=new java.util.HashSet<String>();json.readTree(body).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("ok","message","submittedAt");
        var note=notes.list(NoteApiTest.OWNER).getFirst();
        assertThat(note.title()).isEqualTo("New note");assertThat(note.content()).isEqualTo(text);
        assertThat(note.source()).isEqualTo("PUBLIC_SHARE");assertThat(note.submittedBy()).isEqualTo("Tablet visitor");
        assertThat(note.shareLinkId()).isEqualTo(link.id());assertThat(note.submittedAt()).isNotNull();assertThat(note.revision()).isZero();
        assertThat(notes.list(NoteApiTest.account(1,AccountPrincipal.AccountType.USER,2))).isEmpty();
        assertThat(notes.list(NoteApiTest.account(1,AccountPrincipal.AccountType.STAFF,1))).isEmpty();
        assertThat(notes.list(NoteApiTest.account(2,AccountPrincipal.AccountType.USER,3))).isEmpty();
    }
    @Test void imageOnlyAndMultipleImageSubmissionsUseExistingPrivateImageSystem() throws Exception {
        var link=share();
        var webp=new org.springframework.mock.web.MockMultipartFile("images","camera.webp","image/webp",NoteImageStorageTest.webp());
        mvc.perform(form(link.token(),UUID.randomUUID(),"Camera photos","").file(image("one.png")).file(webp)).andExpect(status().isCreated());
        var note=notes.list(NoteApiTest.OWNER).getFirst();
        assertThat(note.revision()).isZero();assertThat(note.content()).contains("![Image](/api/notes/"+note.id()+"/images/");
        assertThat(attachments.count()).isEqualTo(2);assertThat(fileCount()).isEqualTo(2);
        var urls=java.util.regex.Pattern.compile("/api/notes/[0-9a-f-]+/images/[0-9a-f-]+").matcher(note.content());
        assertThat(urls.find()).isTrue();String url=urls.group();
        mvc.perform(get(url).with(authentication(NoteApiTest.OWNER))).andExpect(status().isOk())
                .andExpect(handler().handlerType(NoteImageController.class));
        mvc.perform(get(url).header("X-Note-Share-Token",link.token())).andExpect(status().isUnauthorized());
    }
    @Test void anonymousVisitorsCannotReadOrMutatePrivateNotesOrManageLinks() throws Exception {
        var link=share();
        for(var request:java.util.List.of(get("/api/notes"),get("/api/notes/"+UUID.randomUUID()),get("/api/notes/shares"),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes"),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/notes/"+UUID.randomUUID()),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/notes/"+UUID.randomUUID()+"?revision=0"),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares"),get("/api/public/notes/info"),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/public/notes/anything")))
            mvc.perform(request.header("X-Note-Share-Token",link.token())).andExpect(status().isUnauthorized());
    }
    @Test void invalidExpiredAndRevokedTokensFailAndSubmittedNotesSurviveRevocation() throws Exception {
        mvc.perform(info("x".repeat(43))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SHARE_LINK_INVALID"));
        var expired=share();jdbc.update("UPDATE note_share_links SET expires_at=now()-interval '1 second' WHERE id=?",expired.id());
        mvc.perform(info(expired.token())).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SHARE_LINK_EXPIRED"));
        mvc.perform(form(expired.token(),UUID.randomUUID(),"Title","Text")).andExpect(status().isGone());
        var revoked=share();mvc.perform(form(revoked.token(),UUID.randomUUID(),"Keep this","Text")).andExpect(status().isCreated());
        shares.revoke(NoteApiTest.OWNER,revoked.id());
        mvc.perform(info(revoked.token())).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SHARE_LINK_REVOKED"));
        assertThat(notes.list(NoteApiTest.OWNER)).hasSize(1);
    }
    @Test void rotationInvalidatesOldTokenAndCannotReactivateExpiredOrRevokedLinks() throws Exception {
        var original=share();var rotated=shares.rotate(NoteApiTest.OWNER,original.id());
        assertThat(rotated.token()).isNotEqualTo(original.token());
        mvc.perform(info(original.token())).andExpect(status().isNotFound());mvc.perform(info(rotated.token())).andExpect(status().isOk());
        shares.revoke(NoteApiTest.OWNER,rotated.id());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares/"+rotated.id()+"/rotate").with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SHARE_LINK_REVOKED"));
        var expired=share();jdbc.update("UPDATE note_share_links SET expires_at=now()-interval '1 second' WHERE id=?",expired.id());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares/"+expired.id()+"/rotate").with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SHARE_LINK_EXPIRED"));
    }
    @Test void duplicateRetriesRemainSuccessfulAtQuotaAndDifferentPayloadConflicts() throws Exception {
        var link=share(1,true,5);UUID request=UUID.randomUUID();
        String first=mvc.perform(form(link.token(),request,"Title","Text")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        mvc.perform(form(link.token(),request,"Title","Text")).andExpect(status().isCreated()).andExpect(content().json(first));
        mvc.perform(form(link.token(),request,"Changed","Text")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SUBMISSION_LIMIT_REACHED"));
        assertThat(noteRepository.count()).isEqualTo(1);assertThat(jdbc.queryForObject("SELECT submission_count FROM note_share_links",Integer.class)).isEqualTo(1);
    }
    @Test void imagePayloadIdempotencyIncludesBytesAndMetadata() throws Exception {
        var link=share();UUID request=UUID.randomUUID();
        String first=mvc.perform(form(link.token(),request,"Photo","").file(image("camera.png"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        mvc.perform(form(link.token(),request,"Photo","").file(image("camera.png"))).andExpect(status().isCreated()).andExpect(content().json(first));
        mvc.perform(form(link.token(),request,"Photo","").file(image("different-name.png"))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(noteRepository.count()).isEqualTo(1);assertThat(fileCount()).isEqualTo(1);
    }
    @Test void invalidImageRollsBackEarlierImagesNoteMetadataQuotaAndIdempotency() throws Exception {
        var link=share();UUID request=UUID.randomUUID();
        var bad=new org.springframework.mock.web.MockMultipartFile("images","fake.png","image/png","invalid".getBytes());
        mvc.perform(form(link.token(),request,"Photos","").file(image("good.png")).file(bad))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        assertThat(noteRepository.count()).isZero();assertThat(attachments.count()).isZero();assertThat(fileCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT submission_count FROM note_share_links",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_share_submissions",Integer.class)).isZero();
        mvc.perform(form(link.token(),request,"Photos","").file(image("good.png"))).andExpect(status().isCreated());
    }
    @Test void excessiveFinalMarkdownLengthRollsBackPreparedImages() throws Exception {
        var link=share();
        mvc.perform(form(link.token(),UUID.randomUUID(),"Long note","a".repeat(100000)).file(image("image.png")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NOTE_CONTENT"));
        assertThat(fileCount()).isZero();assertThat(noteRepository.count()).isZero();assertThat(attachments.count()).isZero();
    }
    @Test void imagePolicyAndSizeLimitsAreEnforced() throws Exception {
        var disabled=share(100,false,5);
        mvc.perform(form(disabled.token(),UUID.randomUUID(),"Title","").file(image("p.png"))).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("IMAGE_UPLOAD_DISABLED"));
        var limited=share(100,true,1);
        mvc.perform(form(limited.token(),UUID.randomUUID(),"Title","").file(image("1.png")).file(image("2.png")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("IMAGE_LIMIT_EXCEEDED"));
        mvc.perform(form(limited.token(),UUID.randomUUID(),"Title","").file(new org.springframework.mock.web.MockMultipartFile("images","big.png","image/png",new byte[10485761])))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("IMAGE_TOO_LARGE"));
        assertThat(noteRepository.count()).isZero();assertThat(fileCount()).isZero();
    }
    @Test void contentValidationRejectsRemoteImagesHtmlAndOtherPrivateReferences() throws Exception {
        var link=share();
        for(String content:java.util.List.of("![remote](https://evil.example/p.png)","<img src='https://evil.example/p.png'>","[other](/api/notes/other/images/private)","!&#91;remote](https://evil.example/p.png)")) {
            mvc.perform(form(link.token(),UUID.randomUUID(),"Title",content)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NOTE_CONTENT"));
        }
        assertThat(noteRepository.count()).isZero();
    }
    @Test void validationRejectsMissingIdBlankTitleEmptyBodyAndOwnershipInputs() throws Exception {
        var link=share();
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").param("requestId","bad"))
                .andExpect(status().isBadRequest());
        mvc.perform(form(link.token(),UUID.randomUUID()," ","Text")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NOTE_TITLE"));
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NOTE_CONTENT"));
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").param("shopId","999")).andExpect(status().isBadRequest());
    }
    @Test void inactiveShopExpiredSubscriptionDemotedOrMissingOwnerInvalidatesPublicLink() throws Exception {
        var link=share();shop.setStatus(com.binhlaig.pos.admin.ShopStatus.SUSPENDED);
        mvc.perform(info(link.token())).andExpect(status().isNotFound());
        shop.setStatus(com.binhlaig.pos.admin.ShopStatus.ACTIVE);shop.setSubscriptionEndDate(java.time.LocalDate.now().minusDays(2));
        mvc.perform(info(link.token())).andExpect(status().isNotFound());
        shop.setSubscriptionEndDate(java.time.LocalDate.now().plusDays(10));owner.setRole(com.binhlaig.pos.auth.Role.CASHIER);
        mvc.perform(info(link.token())).andExpect(status().isNotFound());
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.empty());
        mvc.perform(info(link.token())).andExpect(status().isNotFound());
    }
    @Test void ipRateLimitIgnoresArbitraryForwardedHeaders() throws Exception {
        var link=share();
        for(int i=0;i<4;i++) mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").header("X-Forwarded-For","203.0.113."+i)).andExpect(status().isCreated());
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").header("X-Forwarded-For","198.51.100.1"))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));
        assertThat(noteRepository.count()).isEqualTo(4);
    }
    @Test void perLinkRateLimitAppliesAcrossDifferentSocketPeers() throws Exception {
        var link=share();
        for(int i=1;i<=6;i++) {String peer="10.0.0."+i;
            mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").with(req->{req.setRemoteAddr(peer);return req;})).andExpect(status().isCreated());
        }
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").with(req->{req.setRemoteAddr("10.0.0.7");return req;}))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));
    }
    @Test void originValidationAndHeaderOnlyTokensAreMandatory() throws Exception {
        var link=share();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/public/notes/info").header("X-Note-Share-Token",link.token())).andExpect(status().isForbidden());
        mvc.perform(info(link.token()).with(req->{req.removeHeader("Origin");req.addHeader("Origin","https://evil.example");return req;})).andExpect(status().isForbidden());
        mvc.perform(info(link.token()).queryParam("token",link.token())).andExpect(status().isNotFound());
    }
    @Test void concurrentDuplicateRequestsCreateExactlyOneNote() throws Exception {
        var link=share(1,true,5);UUID request=UUID.randomUUID();
        var gate=new java.util.concurrent.CountDownLatch(1);var executor=java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            var tasks=new java.util.ArrayList<java.util.concurrent.Future<com.binhlaig.pos.notes.share.dto.PublicNoteSubmissionResponse>>();
            for(int i=0;i<4;i++) tasks.add(executor.submit(()->{gate.await();return submissions.submit(link.token(),request.toString(),"Title","Text",null,java.util.List.of());}));
            gate.countDown();var results=new java.util.ArrayList<Long>();
            for(var task:tasks) results.add(task.get(20,java.util.concurrent.TimeUnit.SECONDS).submittedAt());
            assertThat(new java.util.HashSet<>(results)).hasSize(1);
        } finally {gate.countDown();executor.shutdownNow();}
        assertThat(noteRepository.count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT submission_count FROM note_share_links",Integer.class)).isEqualTo(1);
    }
    @Test void concurrentIndependentSubmissionsCannotExceedDatabaseQuota() throws Exception {
        var link=share(2,true,5);var gate=new java.util.concurrent.CountDownLatch(1);var executor=java.util.concurrent.Executors.newFixedThreadPool(6);
        try {
            var tasks=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for(int i=0;i<6;i++) tasks.add(executor.submit(()->{
                gate.await();try {submissions.submit(link.token(),UUID.randomUUID().toString(),"Title","Text",null,java.util.List.of());return true;}
                catch(com.binhlaig.pos.notes.share.NoteShareException ex) {return false;}
            }));
            gate.countDown();int successes=0;for(var task:tasks) if(task.get(20,java.util.concurrent.TimeUnit.SECONDS)) successes++;
            assertThat(successes).isEqualTo(2);
        } finally {gate.countDown();executor.shutdownNow();}
        assertThat(noteRepository.count()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT submission_count FROM note_share_links",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_share_submissions",Integer.class)).isEqualTo(2);
    }
    @Test void malformedRequestIdAndOwnerConfigurationValidationUseSpecificErrors() throws Exception {
        var link=share();
        mvc.perform(form(link.token(),UUID.randomUUID(),"Title","Text").with(req->{req.setParameter("requestId","invalid");return req;}))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST_ID"));
        for(String settings:java.util.List.of("{\"linkName\":\"Name\",\"maxImages\":0}","{\"linkName\":\"Name\",\"maxImages\":11}",
                "{\"linkName\":\"Name\",\"expiresInDays\":0}","{\"linkName\":\"Name\",\"shopId\":99}")) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares").with(authentication(NoteApiTest.OWNER))
                    .contentType("application/json").content(settings)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_SHARE_REQUEST"));
        }
    }
    @Test void listStatusesIncludeExpiredRevokedAndExhaustedWithoutTokens() throws Exception {
        var expired=share();var revoked=share();var exhausted=share(1,true,5);
        jdbc.update("UPDATE note_share_links SET expires_at=now()-interval '1 second' WHERE id=?",expired.id());
        shares.revoke(NoteApiTest.OWNER,revoked.id());
        submissions.submit(exhausted.token(),UUID.randomUUID().toString(),"Title","Text",null,java.util.List.of());
        assertThat(shares.list(NoteApiTest.OWNER)).extracting(com.binhlaig.pos.notes.share.dto.NoteShareResponse::status)
                .containsExactlyInAnyOrder("EXPIRED","REVOKED","LIMIT_REACHED");
        assertThat(shares.list(NoteApiTest.OWNER)).allSatisfy(link->assertThat(link.token()).isNull());
    }
    @Test void rotationPreservesIdempotencyAndQuotaAndPublicRequestSizeIsBounded() throws Exception {
        var link=share(1,true,5);UUID request=UUID.randomUUID();
        var first=submissions.submit(link.token(),request.toString(),"Title","Text",null,java.util.List.of());
        var rotated=shares.rotate(NoteApiTest.OWNER,link.id());
        assertThat(submissions.submit(rotated.token(),request.toString(),"Title","Text",null,java.util.List.of())).isEqualTo(first);
        mvc.perform(form(rotated.token(),UUID.randomUUID(),"Title","Text").with(req->{var sized=org.mockito.Mockito.spy(req);org.mockito.Mockito.doReturn(105906177L).when(sized).getContentLengthLong();return sized;}))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("IMAGE_TOO_LARGE"));
        assertThat(noteRepository.count()).isEqualTo(1);
    }

    @Test void managementRevokeAndRotateReturnTheirDocumentedResponses() throws Exception {
        var link=share();
        String rotated=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/notes/shares/"+link.id()+"/rotate")
                .with(authentication(NoteApiTest.OWNER))).andExpect(status().isOk()).andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.tokenHash").doesNotExist()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(rotated).get("token").asText()).isNotEqualTo(link.token());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/notes/shares/"+link.id()+"/revoke")
                .with(authentication(NoteApiTest.OWNER))).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.ok").value(true)).andExpect(jsonPath("$.id").value(link.id().toString()));
    }
    @Test void sharesLiteralResolvesToShareControllerAndEmptyListReturns200() throws Exception {
        var request = new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/notes/shares");
        org.springframework.web.util.ServletRequestPathUtils.parseAndCache(request);
        var selected = mappings.getHandler(request);
        assertThat(selected).isNotNull();
        var method = (org.springframework.web.method.HandlerMethod) selected.getHandler();
        assertThat(method.getBeanType()).isEqualTo(com.binhlaig.pos.notes.share.NoteShareController.class);
        assertThat(method.getMethod().getName()).isEqualTo("list");
        mvc.perform(get("/api/notes/shares").with(authentication(NoteApiTest.OWNER)))
                .andExpect(handler().handlerType(com.binhlaig.pos.notes.share.NoteShareController.class))
                .andExpect(handler().methodName("list")).andExpect(status().isOk()).andExpect(content().json("[]"));
        var registered = mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().equals(com.binhlaig.pos.notes.share.NoteShareController.class))
                .collect(java.util.stream.Collectors.toMap(entry -> entry.getValue().getMethod().getName(),
                        entry -> entry.getKey().getPatternValues()));
        assertThat(registered).containsExactlyInAnyOrderEntriesOf(Map.of(
                "list", Set.of("/api/notes/shares"), "create", Set.of("/api/notes/shares"),
                "revoke", Set.of("/api/notes/shares/{id}/revoke"), "rotate", Set.of("/api/notes/shares/{id}/rotate")));
    }
    @Test void noteUuidRoutesStayWorkingAndReservedShareSegmentNeverReachesImageUuidValidation() throws Exception {
        var created = notes.create(NoteApiTest.OWNER, new com.binhlaig.pos.notes.dto.CreateNoteRequest(
                json.valueToTree(Map.of("title", "Private note", "content", "Text"))));
        mvc.perform(get("/api/notes").with(authentication(NoteApiTest.OWNER)))
                .andExpect(handler().handlerType(NoteController.class)).andExpect(handler().methodName("list")).andExpect(status().isOk());
        mvc.perform(get("/api/notes/" + created.id()).with(authentication(NoteApiTest.OWNER)))
                .andExpect(handler().handlerType(NoteController.class)).andExpect(handler().methodName("get"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(created.id().toString()));
        mvc.perform(get("/api/notes/not-a-uuid").with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NOTE_INVALID_ID"));
        mvc.perform(get("/api/notes/shares/images").with(authentication(NoteApiTest.OWNER)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

}
