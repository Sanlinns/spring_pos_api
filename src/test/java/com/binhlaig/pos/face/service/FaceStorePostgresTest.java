package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Actual PostgreSQL V78 migration/transactions, synthetic templates only; no mocked database or AI claims. */
@EnabledIfEnvironmentVariable(named="FACE_TEST_URL",matches="jdbc:postgresql://[^/]+/face_test")
class FaceStorePostgresTest {
    static final String SCHEMA="face_"+UUID.randomUUID().toString().replace("-","");
    static AnnotationConfigApplicationContext context;
    static JdbcTemplate jdbc;
    static FaceStore store;
    static TransactionTemplate tx;
    static AccountPrincipal actor;
    static String url(){return System.getenv("FACE_TEST_URL");}
    static String password(){return System.getenv().getOrDefault("FACE_TEST_PASSWORD","");}
    @Configuration @EnableTransactionManagement
    static class Config {
        @Bean javax.sql.DataSource source(){return new DriverManagerDataSource(url()+"?currentSchema="+SCHEMA,"postgres",password());}
        @Bean JdbcTemplate jdbc(javax.sql.DataSource source){return new JdbcTemplate(source);}
        @Bean FaceStore store(JdbcTemplate jdbc){return new FaceStore(jdbc);}
        @Bean PlatformTransactionManager transactions(javax.sql.DataSource source){return new DataSourceTransactionManager(source);}
    }
    @BeforeAll static void initialize() throws Exception {
        try(var connection=DriverManager.getConnection(url(),"postgres",password());var sql=connection.createStatement()) {
            sql.execute("CREATE SCHEMA "+SCHEMA);sql.execute("SET search_path TO "+SCHEMA);
            sql.execute("CREATE TABLE shops(id bigint PRIMARY KEY); CREATE TABLE staff(id bigint PRIMARY KEY,shop_id bigint,status text); CREATE TABLE users(id bigint PRIMARY KEY,shop_id bigint,roles text); CREATE TABLE login_sessions(id uuid PRIMARY KEY,shop_id bigint,account_id bigint,account_type text,expires_at timestamptz,revoked_at timestamptz)");
            sql.execute(Files.readString(Path.of("src/main/resources/db/migration/V78__staff_face_infrastructure.sql")));
            sql.execute(Files.readString(Path.of("src/main/resources/db/migration/V79__shop_face_settings.sql")));
        }
        context=new AnnotationConfigApplicationContext(Config.class);jdbc=context.getBean(JdbcTemplate.class);store=context.getBean(FaceStore.class);
        tx=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
    }
    @AfterAll static void cleanup() throws Exception {
        if(context!=null)context.close();
        try(var connection=DriverManager.getConnection(url(),"postgres",password());var sql=connection.createStatement()) {sql.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    }
    @BeforeEach void reset() {
        jdbc.execute("TRUNCATE staff_face_auth_logs,staff_face_challenges,staff_face_rate_limits,staff_face_profiles,shop_face_settings,login_sessions,staff,users,shops");
        jdbc.update("INSERT INTO shops VALUES(10),(20)");jdbc.update("INSERT INTO staff VALUES(2,10,'active'),(3,20,'active')");jdbc.update("INSERT INTO users VALUES(1,10,'ADMIN')");
        actor=new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID());session(actor.sessionId());
        // Explicitly opt in this synthetic storage fixture; production still defaults disabled.
        store.updateSettings(actor,true,null);
    }
    void session(UUID id){jdbc.update("INSERT INTO login_sessions VALUES(?,10,1,'USER',clock_timestamp()+interval '1 hour',null)",id);}
    FaceStore.Ticket enroll(){String token=FaceTokens.create();store.issue(actor,2,FaceTokens.hash(token),"ENROLL",null,60);return store.consume(actor,2,FaceTokens.hash(token),"ENROLL");}
    FaceTemplateCipher cipher(FaceProperties properties){return new FaceTemplateCipher(properties,"");}
    FaceProperties keys(){var properties=new FaceProperties();byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);properties.setTemplateKeysJson("{\"v1\":\""+Base64.getEncoder().encodeToString(bytes)+"\"}");properties.setTemplateActiveKeyVersion("v1");return properties;}
    float[] vector(){float[] values=new float[128];values[0]=1;return values;}
    FaceStore.Profile register(){var cipher=cipher(keys());store.register(actor,enroll(),cipher.encrypt(10,2,OpenCvFaceModels.VERSION,vector()),OpenCvFaceModels.VERSION);return store.profile(10,2).orElseThrow();}

    @Test void encryptedTemplateRoundTripRotationAndDeletion() {
        var properties=keys();var cipher=cipher(properties);
        store.register(actor,enroll(),cipher.encrypt(10,2,OpenCvFaceModels.VERSION,vector()),OpenCvFaceModels.VERSION);
        var profile=store.profile(10,2).orElseThrow();assertThat(profile.encrypted()).hasSize(540);
        assertThat(cipher.decrypt(10,2,profile.modelVersion(),profile.keyVersion(),profile.encrypted())).containsExactly(vector());
        String second=Base64.getEncoder().encodeToString(new byte[32]);
        properties.setTemplateKeysJson(properties.getTemplateKeysJson().replace("}",",\"v2\":\""+second+"\"}"));properties.setTemplateActiveKeyVersion("v2");
        store.rotate(10,2,cipher);var rotated=store.profile(10,2).orElseThrow();assertThat(rotated.keyVersion()).isEqualTo("v2");
        assertThat(cipher.decrypt(10,2,rotated.modelVersion(),rotated.keyVersion(),rotated.encrypted())).containsExactly(vector());
        store.delete(10,2);assertThat(store.profile(10,2)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM staff_face_auth_logs WHERE event='DELETE'",Integer.class)).isEqualTo(1);
    }
    @Test void databaseRejectsCrossTenantProfileAndInactiveIssuance() {
        var cipher=cipher(keys());
        assertThatThrownBy(()->store.issue(actor,3,FaceTokens.hash(FaceTokens.create()),"ENROLL",null,60)).isInstanceOf(FaceException.class);
        assertThatThrownBy(()->jdbc.update("INSERT INTO staff_face_profiles VALUES(?,20,2,?,'v1','model',true,clock_timestamp(),clock_timestamp(),clock_timestamp(),1)",UUID.randomUUID(),cipher.encrypt(10,2,"model",vector()).bytes()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("UPDATE staff SET status='inactive' WHERE id=2");assertThatThrownBy(this::enroll).isInstanceOf(FaceException.class);
    }
    @Test void expiredReusedWrongPurposeAndWrongSessionChallengesAreRejected() {
        String hash=FaceTokens.hash(FaceTokens.create());store.issue(actor,2,hash,"ENROLL",null,60);
        assertThatThrownBy(()->store.consume(actor,2,hash,"VERIFY")).isInstanceOf(FaceException.class);
        UUID otherSession=UUID.randomUUID();session(otherSession);
        assertThatThrownBy(()->store.consume(new AccountPrincipal(actor.accountType(),1L,10L,otherSession),2,hash,"ENROLL")).isInstanceOf(FaceException.class);
        store.consume(actor,2,hash,"ENROLL");assertThatThrownBy(()->store.consume(actor,2,hash,"ENROLL")).isInstanceOf(FaceException.class);
        final String expired=FaceTokens.hash(FaceTokens.create());store.issue(actor,2,expired,"ENROLL",null,60);
        jdbc.update("UPDATE staff_face_challenges SET created_at=clock_timestamp()-interval '2 minutes',expires_at=clock_timestamp()-interval '1 minute' WHERE token_hash=?",expired);
        assertThatThrownBy(()->store.consume(actor,2,expired,"ENROLL")).isInstanceOf(FaceException.class);
    }
    @Test void concurrentChallengeConsumptionHasExactlyOneWinner() throws Exception {
        String hash=FaceTokens.hash(FaceTokens.create());store.issue(actor,2,hash,"ENROLL",null,60);
        var ready=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(8)) {
            var attempts=java.util.stream.IntStream.range(0,16).mapToObj(i->executor.submit(()->{
                ready.await();try{store.consume(actor,2,hash,"ENROLL");return true;}catch(FaceException ex){return false;}
            })).toList();ready.countDown();int successes=0;
            for(var attempt:attempts) if(attempt.get(10,TimeUnit.SECONDS)) successes++;
            assertThat(successes).isEqualTo(1);
        }
    }
    @Test void deletionCancelsInFlightEnrollmentAndReRegistrationInvalidatesResults() {
        var pending=enroll();store.delete(10,2);
        var cipher=cipher(keys());assertThatThrownBy(()->store.register(actor,pending,cipher.encrypt(10,2,OpenCvFaceModels.VERSION,vector()),OpenCvFaceModels.VERSION)).isInstanceOf(FaceException.class);
        var profile=register();String hash=FaceTokens.hash(FaceTokens.create());store.issue(actor,2,hash,"VERIFY",profile.id(),60);
        var ticket=store.consume(actor,2,hash,"VERIFY");String grant=FaceTokens.hash(FaceTokens.create());store.grant(actor,ticket,profile.id(),grant);
        register();assertThatThrownBy(()->tx.executeWithoutResult(status->store.redeem(actor,2,grant))).isInstanceOf(FaceException.class);
    }
    @Test void resultIsSingleUseAndBoundToSession() {
        var profile=register();String hash=FaceTokens.hash(FaceTokens.create());store.issue(actor,2,hash,"VERIFY",profile.id(),60);
        var ticket=store.consume(actor,2,hash,"VERIFY");String grant=FaceTokens.hash(FaceTokens.create());store.grant(actor,ticket,profile.id(),grant);
        tx.executeWithoutResult(status->store.redeem(actor,2,grant));
        assertThatThrownBy(()->tx.executeWithoutResult(status->store.redeem(actor,2,grant))).isInstanceOf(FaceException.class);
    }
    @Test void revokedSessionCannotFinalizeConsumedChallenge() {
        var ticket=enroll();jdbc.update("UPDATE login_sessions SET revoked_at=clock_timestamp() WHERE id=?",actor.sessionId());
        var cipher=cipher(keys());assertThatThrownBy(()->store.register(actor,ticket,cipher.encrypt(10,2,OpenCvFaceModels.VERSION,vector()),OpenCvFaceModels.VERSION)).isInstanceOf(FaceException.class);
        assertThat(store.profile(10,2)).isEmpty();
    }
    @Test void sharedRateCounterCommitsEveryAttemptAndCleanupRetainsNoPayloads() {
        assertThat(store.attempt(10,"staff:2")).isEqualTo(1);assertThat(store.attempt(10,"staff:2")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema=? AND table_name='staff_face_auth_logs'",String.class,SCHEMA))
                .containsExactlyInAnyOrder("id","shop_id","staff_id","event","outcome","occurred_at");
        store.cleanup();
    }

    @Test void statisticsCountOnlyActiveValidProfilesAndReturnTheirActualLatestTimestamp() {
        var registered=register();var timestamp=java.time.OffsetDateTime.parse("2026-01-01T00:00:00Z");
        jdbc.update("UPDATE staff_face_profiles SET registered_at=?,updated_at=? WHERE id=?",timestamp,timestamp.plusHours(1),registered.id());
        var stats=store.registrationStats(10);assertThat(stats.registeredCount()).isEqualTo(1);assertThat(stats.updatedAt()).isEqualTo(timestamp.plusHours(1));
        assertThat(store.registrationStats(20).registeredCount()).isZero();assertThat(store.registrationStats(20).updatedAt()).isNull();
        jdbc.update("UPDATE staff SET status=' inactive ' WHERE id=2");
        assertThat(store.registrationStats(10).registeredCount()).isZero();assertThat(store.registrationStats(10).updatedAt()).isNull();
        jdbc.update("UPDATE staff SET status='active' WHERE id=2");jdbc.update("UPDATE staff_face_profiles SET active=false WHERE id=?",registered.id());
        assertThat(store.registrationStats(10).registeredCount()).isZero();
        jdbc.update("UPDATE staff_face_profiles SET active=true,encrypted_embedding=? WHERE id=?",new byte[29],registered.id());
        assertThat(store.registrationStats(10).registeredCount()).isZero();
        store.delete(10,2);assertThat(store.registrationStats(10).registeredCount()).isZero();
    }

    @Test void disablingPersistsAcrossContextRestartAndPreservesExistingRegistration() {
        register();var updated=store.updateSettings(actor,false,1L);assertThat(updated.enabled()).isFalse();
        context.close();context=new AnnotationConfigApplicationContext(Config.class);jdbc=context.getBean(JdbcTemplate.class);store=context.getBean(FaceStore.class);
        tx=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        assertThat(store.settings(10)).isEqualTo(updated);assertThat(store.registrationStats(10).registeredCount()).isEqualTo(1);
        assertThat(store.profile(10,2)).isPresent();
    }

    @Test void disabledShopInvalidatesOutstandingAndInFlightChallengesWithoutDeletingProfiles() {
        register();var pending=enroll();store.updateSettings(actor,false,null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM staff_face_challenges WHERE shop_id=10",Integer.class)).isZero();
        assertThat(store.profile(10,2)).isPresent();
        assertThatThrownBy(this::enroll).isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(com.binhlaig.pos.face.exception.FaceErrorCode.FACE_SHOP_DISABLED));
        store.updateSettings(actor,true,null);var cipher=cipher(keys());
        assertThatThrownBy(()->store.register(actor,pending,cipher.encrypt(10,2,OpenCvFaceModels.VERSION,vector()),OpenCvFaceModels.VERSION)).isInstanceOf(FaceException.class);
    }

    @Test void concurrentSettingsCompareAndSetHasOneWinnerAndDoesNotResetRegistrations() throws Exception {
        register();var start=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(8)) {
            var updates=java.util.stream.IntStream.range(0,8).mapToObj(i->executor.submit(()->{
                start.await();try{store.updateSettings(actor,false,1L);return true;}catch(FaceException ex){
                    assertThat(ex.getCode()).isEqualTo(com.binhlaig.pos.face.exception.FaceErrorCode.FACE_SETTINGS_CONFLICT);return false;}
            })).toList();start.countDown();int successes=0;
            for(var update:updates)if(update.get(10,TimeUnit.SECONDS))successes++;
            assertThat(successes).isEqualTo(1);assertThat(store.settings(10).version()).isEqualTo(2);
            assertThat(store.registrationStats(10).registeredCount()).isEqualTo(1);
        }
    }

    @Test void absentSettingsDefaultDisabledAndForgedShopActorCannotUpdateAnotherShop() {
        assertThat(store.settings(20)).isEqualTo(new FaceStore.ShopSettings(false,null,0));
        var wrongShop=new AccountPrincipal(actor.accountType(),actor.accountId(),20L,actor.sessionId());
        assertThatThrownBy(()->store.updateSettings(wrongShop,true,null)).isInstanceOf(FaceException.class);
        assertThat(store.settings(20).enabled()).isFalse();assertThat(store.settings(10).enabled()).isTrue();
    }
}
