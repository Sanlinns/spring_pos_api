package com.binhlaig.pos.modules.sheet;
import com.binhlaig.pos.modules.sheet.entity.Workbook;
import com.binhlaig.pos.modules.sheet.repository.WorkbookRepository;
import com.binhlaig.pos.modules.sheet.service.WorkbookService;
import com.binhlaig.pos.modules.sheet.dto.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.OptimisticLockingFailureException;
import org.flywaydb.core.Flyway;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="SHEET_TEST_URL",matches="jdbc:postgresql://[^/]+/sheet_test")
@SpringBootTest(classes=WorkbookPostgresTest.Config.class, properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=validate","spring.jpa.open-in-view=false"})
class WorkbookPostgresTest {
 @Configuration(proxyBeanMethods=false) @EnableAutoConfiguration
 @EntityScan(basePackageClasses=Workbook.class) @EnableJpaRepositories(basePackageClasses=WorkbookRepository.class)
 @Import({WorkbookService.class,com.binhlaig.pos.modules.sheet.service.WorkbookShareService.class,com.binhlaig.pos.modules.sheet.security.ShareTokenCipher.class}) static class Config {}
 static String url(){return System.getenv("SHEET_TEST_URL");}
 static String user(){return System.getenv().getOrDefault("SHEET_TEST_USER","sheet_test");}
 static String password(){return System.getenv().getOrDefault("SHEET_TEST_PASSWORD","");}
 @DynamicPropertySource static void configure(DynamicPropertyRegistry r) throws Exception {
  // Only use an explicitly supplied disposable sheet_test database; never the app datasource.
  try(Connection c=DriverManager.getConnection(url(),user(),password());Statement s=c.createStatement()) {
   s.execute("CREATE TABLE IF NOT EXISTS public.sheet_test_sentinel(id integer PRIMARY KEY)");
   s.execute("INSERT INTO public.sheet_test_sentinel VALUES(1) ON CONFLICT DO NOTHING");
  }
  Path migrationDir=Files.createTempDirectory("sheet-migration-test-");
  Files.copy(Path.of("src/main/resources/db/migration/V61__create_sheet_workbooks.sql"),migrationDir.resolve("V61__create_sheet_workbooks.sql"));
  Files.copy(Path.of("src/main/resources/db/migration/V62__workbook_sharing_and_history.sql"),migrationDir.resolve("V62__workbook_sharing_and_history.sql"));
  Files.copy(Path.of("src/main/resources/db/migration/V63__recoverable_workbook_share_tokens.sql"),migrationDir.resolve("V63__recoverable_workbook_share_tokens.sql"));
  Files.copy(Path.of("src/main/resources/db/migration/V64__share_token_encryption_metadata.sql"),migrationDir.resolve("V64__share_token_encryption_metadata.sql"));
  Flyway flyway=Flyway.configure().dataSource(url(),user(),password()).locations("filesystem:"+migrationDir.toAbsolutePath()).table("sheet_test_flyway_history").baselineOnMigrate(true).baselineVersion("60").load();
  // Exercise upgrading existing V63 ciphertext, rather than only an empty schema.
  if(flyway.info().current()==null || flyway.info().current().getVersion().compareTo(org.flywaydb.core.api.MigrationVersion.fromVersion("64"))<0) {
   Flyway.configure().dataSource(url(),user(),password()).locations("filesystem:"+migrationDir.toAbsolutePath())
    .table("sheet_test_flyway_history").baselineOnMigrate(true).baselineVersion("60").target("63").load().migrate();
   UUID fixtureWorkbook=UUID.randomUUID(),fixtureShare=UUID.randomUUID();
   String original="a".repeat(43),hash=com.binhlaig.pos.modules.sheet.service.WorkbookShareService.hash(original);
   var cipher=new com.binhlaig.pos.modules.sheet.security.ShareTokenCipher(Base64.getEncoder().encodeToString(new byte[32]));
   var encrypted=cipher.encrypt(original,fixtureShare,fixtureWorkbook,hash);
   try(Connection c=DriverManager.getConnection(url(),user(),password())) {
    try(var statement=c.prepareStatement("insert into sheet.workbooks(id,owner_id,name,data) values(?,'migration-fixture','Migration','{}'::jsonb)")) {
     statement.setObject(1,fixtureWorkbook);statement.executeUpdate();
    }
    try(var statement=c.prepareStatement("insert into sheet.workbook_shares(id,workbook_id,token_hash,permission,encrypted_token) values(?,?,?,'VIEW',?)")) {
     statement.setObject(1,fixtureShare);statement.setObject(2,fixtureWorkbook);statement.setString(3,hash);statement.setString(4,encrypted.ciphertext());statement.executeUpdate();
    }
   }
   flyway.migrate();
   try(Connection c=DriverManager.getConnection(url(),user(),password());var statement=c.prepareStatement("select encrypted_token,token_nonce,encryption_key_version from sheet.workbook_shares where id=?")) {
    statement.setObject(1,fixtureShare);
    try(var result=statement.executeQuery()) {
     assertThat(result.next()).isTrue();assertThat(result.getString(1)).isEqualTo(encrypted.ciphertext());
     assertThat(result.getString(2)).isEqualTo(encrypted.nonce());assertThat(result.getString(3)).isEqualTo("v1");
     assertThat(cipher.decrypt(result.getString(1),result.getString(2),result.getString(3),fixtureShare,fixtureWorkbook,hash)).isEqualTo(original);
    }
   }
  }
  flyway.migrate();flyway.validate();
  Files.delete(migrationDir.resolve("V64__share_token_encryption_metadata.sql"));
  Files.delete(migrationDir.resolve("V63__recoverable_workbook_share_tokens.sql"));
  Files.delete(migrationDir.resolve("V62__workbook_sharing_and_history.sql"));
  Files.delete(migrationDir.resolve("V61__create_sheet_workbooks.sql"));Files.delete(migrationDir);
  r.add("sheet.share-encryption-key-base64",()->Base64.getEncoder().encodeToString(new byte[32]));
  r.add("spring.datasource.url",WorkbookPostgresTest::url);r.add("spring.datasource.username",WorkbookPostgresTest::user);r.add("spring.datasource.password",WorkbookPostgresTest::password);
 }
 @Autowired WorkbookService service; @Autowired WorkbookRepository repo;
 @Autowired com.binhlaig.pos.modules.sheet.service.WorkbookShareService shares;
 @Autowired JdbcTemplate jdbc; @Autowired PlatformTransactionManager manager;
 ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
 @BeforeEach void clear(){repo.deleteAllInBatch();}
 @Test void migrationJsonRoundtripSearchAndLifecycle() throws Exception {
  assertThat(jdbc.queryForObject("select count(*) from public.sheet_test_sentinel",Integer.class)).isEqualTo(1);
  var data=mapper.readTree(WorkbookApiTest.data);
  var w=service.create("a",new CreateWorkbookRequest("Budget 100%",data));
  var other=service.create("b",new CreateWorkbookRequest("Budget Other",data));
  assertThat(service.open("a",w.id()).data()).isEqualTo(data);
  assertThatThrownBy(()->service.open("a",other.id())).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  assertThat(service.list("a",false,false,"100%",0,20,"updatedAt","desc").getTotalElements()).isEqualTo(1);
  assertThat(service.list("a",false,false,"no match",0,20,"updatedAt","desc").getTotalElements()).isZero();
  service.star("a",w.id(),new StarWorkbookRequest(true,repo.findById(w.id()).orElseThrow().getRevision()));
  assertThat(service.list("a",false,true,"",0,20,"updatedAt","desc").getTotalElements()).isEqualTo(1);
  assertThat(service.list("a",false,false,"",0,20,"lastOpenedAt","desc").getTotalElements()).isEqualTo(1);
  var copy=service.duplicate("a",w.id());assertThat(copy.data()).isEqualTo(data);assertThat(copy.id()).isNotEqualTo(w.id());
  var renamed=service.rename("a",w.id(),new RenameWorkbookRequest("Renamed",repo.findById(w.id()).orElseThrow().getRevision()));
  var saved=service.save("a",w.id(),new UpdateWorkbookRequest(renamed.revision(),mapper.readTree(WorkbookApiTest.data)));
  assertThat(saved.revision()).isGreaterThan(renamed.revision());
  assertThat(service.open("a",w.id()).data()).isEqualTo(data);
  assertThatThrownBy(()->service.save("a",w.id(),new UpdateWorkbookRequest(renamed.revision(),data))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  service.trash("a",w.id());assertThat(service.list("a",true,false,"",0,20,"updatedAt","desc").getTotalElements()).isEqualTo(1);
  service.restore("a",w.id());assertThat(service.list("a",true,false,"",0,20,"updatedAt","desc").getTotalElements()).isZero();
  service.trash("a",w.id());service.permanent("a",w.id());assertThat(repo.findById(w.id())).isEmpty();
  assertThat(repo.findById(other.id())).isPresent();
 }
 @Test void realConcurrentTransactionsAllowExactlyOneWriter() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Race",mapper.readTree(WorkbookApiTest.data)));
  CyclicBarrier barrier=new CyclicBarrier(2);ExecutorService executor=Executors.newFixedThreadPool(2);
  try {
   Callable<Boolean> save=()-> {
    try {
     new TransactionTemplate(manager).execute(status->{
      Workbook loaded=repo.findByIdAndOwnerId(w.id(),"a").orElseThrow();
      try{barrier.await(10,TimeUnit.SECONDS);}catch(Exception ex){throw new RuntimeException(ex);}
      loaded.setData(mapper.createObjectNode().put("writer",Thread.currentThread().getName()));loaded.setUpdatedAt(Instant.now());repo.saveAndFlush(loaded);return null;
     });return true;
    }catch(OptimisticLockingFailureException ex){return false;}
   };
   Future<Boolean> a=executor.submit(save), b=executor.submit(save);
   assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
   assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isEqualTo(1);
  }finally{executor.shutdownNow();}
 }

 com.binhlaig.pos.modules.sheet.dto.ShareMutationRequest settings(String json) throws Exception {
  return mapper.readValue(json,com.binhlaig.pos.modules.sheet.dto.ShareMutationRequest.class);
 }
 void status(Runnable call,int status) {
  assertThatThrownBy(call::run).isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(status));
 }
 SharedWorkbookUpdateRequest change(long revision) throws Exception {
  SharedWorkbookUpdateRequest r=new SharedWorkbookUpdateRequest();r.revision=revision;r.data=mapper.readTree(WorkbookApiTest.data);return r;
 }
 @Test void sharingPersistencePermissionsHistoryAndPermanentDeletion() throws Exception {
  var w=service.create("owner",new CreateWorkbookRequest("Shared",mapper.readTree(WorkbookApiTest.data)));
  var edit=shares.create("owner",w.id(),settings("{\"permission\":\"EDIT\"}"));
  var view=shares.create("owner",w.id(),settings("{\"permission\":\"VIEW\",\"expiresInDays\":null}"));
  assertThat(edit.token()).matches("[A-Za-z0-9_-]{43}");
  assertThat(edit.expiresAt()).isBetween(Instant.now().plusSeconds(6*86400),Instant.now().plusSeconds(7*86400));
  assertThat(view.expiresAt()).isNull();
  String hash=jdbc.queryForObject("select token_hash from sheet.workbook_shares where id=?",String.class,edit.id());
  assertThat(hash).matches("[0-9a-f]{64}").isEqualTo(com.binhlaig.pos.modules.sheet.service.WorkbookShareService.hash(edit.token())).isNotEqualTo(edit.token());
  String listed=mapper.writeValueAsString(shares.list("owner",w.id()));
  assertThat(listed).doesNotContain(edit.token(),hash,"token","tokenHash","ownerId");
  assertThat(shares.open(edit.token()).revision()).isEqualTo(0);
  assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isZero();
  assertThat(jdbc.queryForObject("select last_accessed_at is not null from sheet.workbook_shares where id=?",Boolean.class,edit.id())).isTrue();
  var changed=change(0);changed.data.path("sheets").get(0).path("cells").deepCopy();
  var saved=shares.save(edit.token(),changed);assertThat(saved.id()).isEqualTo(w.id());assertThat(saved.name()).isEqualTo("Shared");assertThat(saved.revision()).isEqualTo(1);
  assertThat(repo.findById(w.id()).orElseThrow().getOwnerId()).isEqualTo("owner");assertThat(repo.count()).isEqualTo(1);
  var history=jdbc.queryForMap("select * from sheet.workbook_edit_history where workbook_id=? and new_revision=1",w.id());
  assertThat(history.get("actor_type")).isEqualTo("GUEST");assertThat(history.get("share_id")).isEqualTo(edit.id());assertThat(history.get("previous_revision")).isEqualTo(0L);
  assertThat(mapper.readTree(history.get("previous_data").toString())).isEqualTo(mapper.readTree(WorkbookApiTest.data));
  status(()->shares.save(edit.token(),changed),409);status(()->shares.save(view.token(),changed),403);
  var ownerSaved=service.save("owner",w.id(),new UpdateWorkbookRequest(1L,changed.data));assertThat(ownerSaved.revision()).isEqualTo(2);
  assertThat(jdbc.queryForObject("select actor_type from sheet.workbook_edit_history where workbook_id=? and new_revision=2",String.class,w.id())).isEqualTo("OWNER");
  shares.delete("owner",edit.id());assertThat(repo.findById(w.id())).isPresent();status(()->shares.open(edit.token()),404);status(()->shares.save(edit.token(),changed),404);
  var enable=settings("{\"enabled\":true}");status(()->shares.update("owner",edit.id(),enable),404);
 }
 @Test void ownershipExpiryDisabledTrashAndPartialUpdates() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Private",mapper.readTree(WorkbookApiTest.data)));
  var r=settings("{\"permission\":\"EDIT\"}");status(()->shares.create("b",w.id(),r),404);
  var s=shares.create("a",w.id(),r);
  status(()->shares.list("b",w.id()),404);status(()->shares.update("b",s.id(),r),404);status(()->shares.delete("b",s.id()),404);
  status(()->shares.update("a",s.id(),new ShareMutationRequest()),400);
  var noExpiry=shares.update("a",s.id(),settings("{\"expiresInDays\":null}"));assertThat(noExpiry.expiresAt()).isNull();assertThat(noExpiry.permission()).isEqualTo(SharePermission.EDIT);
  shares.update("a",s.id(),settings("{\"enabled\":false}"));status(()->shares.open(s.token()),410);
  var disabledSave=change(0);status(()->shares.save(s.token(),disabledSave),410);
  shares.update("a",s.id(),settings("{\"enabled\":true,\"expiresInDays\":30}"));assertThat(shares.open(s.token()).id()).isEqualTo(w.id());
  jdbc.update("update sheet.workbook_shares set expires_at=current_timestamp-interval '1 second' where id=?",s.id());status(()->shares.open(s.token()),410);status(()->shares.save(s.token(),disabledSave),410);
  for(String token:List.of("bad","a".repeat(43),"!".repeat(43))) status(()->shares.open(token),404);
  shares.update("a",s.id(),settings("{\"expiresInDays\":null}"));service.trash("a",w.id());status(()->shares.open(s.token()),410);
  service.restore("a",w.id());status(()->shares.open(s.token()),410);service.trash("a",w.id());service.permanent("a",w.id());
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_shares where workbook_id=?",Long.class,w.id())).isZero();
 }
 @Test void concurrentOwnerAndGuestCannotOverwriteEachOther() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Race",mapper.readTree(WorkbookApiTest.data)));
  var s=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  var change=change(0);CyclicBarrier start=new CyclicBarrier(2);ExecutorService pool=Executors.newFixedThreadPool(2);
  try {
   Callable<Boolean> guest=()->{start.await();try{shares.save(s.token(),change);return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}catch(OptimisticLockingFailureException e){return false;}};
   Callable<Boolean> owner=()->{start.await();try{service.save("a",w.id(),new UpdateWorkbookRequest(0L,change.data));return true;}catch(org.springframework.web.server.ResponseStatusException e){assertThat(e.getStatusCode().value()).isEqualTo(409);return false;}catch(OptimisticLockingFailureException e){return false;}};
   var g=pool.submit(guest);var o=pool.submit(owner);assertThat(List.of(g.get(20,TimeUnit.SECONDS),o.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
   assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isEqualTo(1);
   assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_edit_history where workbook_id=?",Long.class,w.id())).isEqualTo(1);
  } finally {pool.shutdownNow();}
 }
 @Test void guestValidatesDataAndCannotSelectAnotherWorkbook() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Shared",mapper.readTree(WorkbookApiTest.data)));
  var other=service.create("b",new CreateWorkbookRequest("Private",mapper.readTree(WorkbookApiTest.data)));
  var s=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  var bad=change(0);((com.fasterxml.jackson.databind.node.ObjectNode)bad.data.path("sheets").get(0).path("cells")).put("AA101","bad");status(()->shares.save(s.token(),bad),400);
  var valid=change(0);shares.save(s.token(),valid);assertThat(repo.findById(other.id()).orElseThrow().getRevision()).isZero();assertThat(repo.findById(other.id()).orElseThrow().getOwnerId()).isEqualTo("b");
 }

 @Test void shareDeletionCommittedBeforeWaitingSaveIsEnforced() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Race",mapper.readTree(WorkbookApiTest.data)));
  var s=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));var request=change(0);
  ExecutorService pool=Executors.newSingleThreadExecutor();
  try {
   java.util.concurrent.atomic.AtomicReference<Future<?>> pending=new java.util.concurrent.atomic.AtomicReference<>();
   new TransactionTemplate(manager).execute(tx->{
    repo.lockOwned(w.id(),"a").orElseThrow();
    jdbc.queryForObject("select id from sheet.workbook_shares where id=? for update",UUID.class,s.id());
    CountDownLatch started=new CountDownLatch(1);
    pending.set(pool.submit(()->{started.countDown();status(()->shares.save(s.token(),request),404);}));
    try {assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();}catch(InterruptedException e){throw new RuntimeException(e);}
    shares.delete("a",s.id());return null;
   });
   pending.get().get(10,TimeUnit.SECONDS);assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isZero();
   assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_edit_history where workbook_id=?",Long.class,w.id())).isZero();
  } finally {pool.shutdownNow();}
 }

 @Test void deletePreservesHistoryRevokesAllSharesAndUpdatesPagination() throws Exception {
  var data=mapper.readTree(WorkbookApiTest.data);
  var w=service.create("a",new CreateWorkbookRequest("Delete me",data));
  var other=service.create("a",new CreateWorkbookRequest("Keep me",data));
  var foreign=service.create("b",new CreateWorkbookRequest("Other owner",data));
  var edit=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  var view=shares.create("a",w.id(),settings("{\"permission\":\"VIEW\"}"));
  var keep=shares.create("a",other.id(),settings("{\"permission\":\"EDIT\"}"));
  shares.save(edit.token(),change(0));
  assertThat(service.list("a",false,false,"",0,1,"updatedAt","desc").getTotalElements()).isEqualTo(2);
  status(()->service.trash("b",w.id()),404);
  service.trash("a",w.id());
  var page=service.list("a",false,false,"",0,1,"updatedAt","desc");
  assertThat(page.getTotalElements()).isEqualTo(1);assertThat(page.getTotalPages()).isEqualTo(1);
  assertThat(page.getContent()).extracting(WorkbookSummaryResponse::id).containsExactly(other.id());
  assertThat(service.list("a",true,false,"",0,20,"updatedAt","desc").getContent()).extracting(WorkbookSummaryResponse::id).containsExactly(w.id());
  var row=repo.findById(w.id()).orElseThrow();assertThat(row.getDeletedAt()).isNotNull();assertThat(row.getOwnerId()).isEqualTo("a");
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_shares where workbook_id=? and (enabled or revoked_at is null)",Long.class,w.id())).isZero();
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_edit_history where workbook_id=?",Long.class,w.id())).isEqualTo(2);
  assertThat(jdbc.queryForObject("select actor_type from sheet.workbook_edit_history where workbook_id=? and new_revision=1",String.class,w.id())).isEqualTo("GUEST");
  for(String token:List.of(edit.token(),view.token())) {
   status(()->shares.open(token),410);status(()->shares.save(token,new SharedWorkbookUpdateRequest()),410);
  }
  status(()->service.save("a",w.id(),new UpdateWorkbookRequest(row.getRevision(),data)),404);
  status(()->service.trash("a",w.id()),404);
  assertThat(shares.open(keep.token()).id()).isEqualTo(other.id());assertThat(repo.findById(foreign.id()).orElseThrow().getRevision()).isZero();
  service.restore("a",w.id());status(()->shares.open(edit.token()),410);status(()->shares.open(view.token()),410);
  service.trash("a",w.id());service.permanent("a",w.id());
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_shares where workbook_id=?",Long.class,w.id())).isZero();
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_edit_history where workbook_id=?",Long.class,w.id())).isZero();
  assertThat(repo.findById(other.id())).isPresent();assertThat(repo.findById(foreign.id())).isPresent();
 }
 @Test void deleteTransactionRollbackRestoresWorkbookSharesAndHistory() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Rollback",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  new TransactionTemplate(manager).execute(tx->{service.trash("a",w.id());tx.setRollbackOnly();return null;});
  assertThat(repo.findById(w.id()).orElseThrow().getDeletedAt()).isNull();
  assertThat(shares.open(share.token()).revision()).isZero();
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_edit_history where workbook_id=?",Long.class,w.id())).isZero();
 }
 @Test void deleteWinsBeforeWaitingOwnerAndGuestSaves() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Delete first",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));var request=change(0);
  ExecutorService pool=Executors.newFixedThreadPool(2);List<Future<?>> pending=new ArrayList<>();
  try {
   new TransactionTemplate(manager).execute(tx->{
    service.trash("a",w.id());CountDownLatch started=new CountDownLatch(2);
    pending.add(pool.submit(()->{started.countDown();status(()->shares.save(share.token(),request),410);}));
    pending.add(pool.submit(()->{
     started.countDown();
     assertThatThrownBy(()->service.save("a",w.id(),new UpdateWorkbookRequest(0L,request.data)))
      .satisfies(ex->{
       if(ex instanceof org.springframework.web.server.ResponseStatusException response)
        assertThat(response.getStatusCode().value()).isEqualTo(404);
       else assertThat(ex).isInstanceOf(OptimisticLockingFailureException.class);
      });
    }));
    try {
     assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
     for(Future<?> f:pending) assertThatThrownBy(()->f.get(150,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
    } catch(InterruptedException e) {throw new RuntimeException(e);}
    return null;
   });
   for(Future<?> f:pending) f.get(10,TimeUnit.SECONDS);
   assertThat(repo.findById(w.id()).orElseThrow().getDeletedAt()).isNotNull();
   assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isEqualTo(1);
  } finally {pool.shutdownNow();}
 }
 @Test void ownerAndGuestSavesCanFinishBeforeWaitingDeleteWithoutDeadlock() throws Exception {
  for(boolean guest:List.of(false,true)) {
   var w=service.create("a",new CreateWorkbookRequest("Save first",mapper.readTree(WorkbookApiTest.data)));
   var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));var request=change(0);
   ExecutorService pool=Executors.newSingleThreadExecutor();
   java.util.concurrent.atomic.AtomicReference<Future<?>> pending=new java.util.concurrent.atomic.AtomicReference<>();
   try {
    new TransactionTemplate(manager).execute(tx->{
     if(guest) shares.save(share.token(),request);else service.save("a",w.id(),new UpdateWorkbookRequest(0L,request.data));
     CountDownLatch started=new CountDownLatch(1);
     pending.set(pool.submit(()->{started.countDown();service.trash("a",w.id());}));
     try {
      assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
      assertThatThrownBy(()->pending.get().get(150,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
     } catch(InterruptedException e) {throw new RuntimeException(e);}
     return null;
    });
    pending.get().get(10,TimeUnit.SECONDS);
    var row=repo.findById(w.id()).orElseThrow();assertThat(row.getDeletedAt()).isNotNull();assertThat(row.getRevision()).isEqualTo(2);
    status(()->shares.open(share.token()),410);
   } finally {pool.shutdownNow();}
  }
 }
 @Test void simultaneousDeletesOnlyTrashOneSelectedWorkbookOnce() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Delete race",mapper.readTree(WorkbookApiTest.data)));
  ExecutorService pool=Executors.newFixedThreadPool(2);CyclicBarrier start=new CyclicBarrier(2);
  try {
   Callable<Integer> remove=()->{start.await();try{service.trash("a",w.id());return 204;}catch(org.springframework.web.server.ResponseStatusException e){return e.getStatusCode().value();}};
   var first=pool.submit(remove);var second=pool.submit(remove);
   assertThat(List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(204,404);
   assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isEqualTo(1);
  } finally {pool.shutdownNow();}
 }

 @Test void permanentShareDeletionPreservesWorkbookOtherLinksAndGuestHistory() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Shared",mapper.readTree(WorkbookApiTest.data)));
  var edit=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  var view=shares.create("a",w.id(),settings("{\"permission\":\"VIEW\"}"));
  var other=service.create("b",new CreateWorkbookRequest("Unrelated",mapper.readTree(WorkbookApiTest.data)));
  var otherShare=shares.create("b",other.id(),settings("{\"permission\":\"EDIT\"}"));
  shares.save(edit.token(),change(0));
  var original=com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(w.id()).orElseThrow());
  var originalOther=com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(other.id()).orElseThrow());
  var viewRow=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",view.id());
  var otherRow=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",otherShare.id());
  var history=jdbc.queryForMap("select * from sheet.workbook_edit_history where workbook_id=?",w.id());
  status(()->shares.delete("b",edit.id()),404);
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_shares where id=?",Long.class,edit.id())).isEqualTo(1);
  shares.delete("a",edit.id());
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_shares where id=? or token_hash=?",Long.class,edit.id(),com.binhlaig.pos.modules.sheet.service.WorkbookShareService.hash(edit.token()))).isZero();
  assertThat(shares.list("a",w.id()).get("shares")).extracting(com.binhlaig.pos.modules.sheet.service.WorkbookShareService.Share::id).containsExactly(view.id());
  status(()->shares.open(edit.token()),404);var stale=change(1);status(()->shares.save(edit.token(),stale),404);
  status(()->shares.delete("a",edit.id()),404);
  assertThat(com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(w.id()).orElseThrow())).isEqualTo(original);
  assertThat(com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(other.id()).orElseThrow())).isEqualTo(originalOther);
  assertThat(jdbc.queryForMap("select * from sheet.workbook_shares where id=?",view.id())).isEqualTo(viewRow);
  assertThat(jdbc.queryForMap("select * from sheet.workbook_shares where id=?",otherShare.id())).isEqualTo(otherRow);
  var retained=jdbc.queryForMap("select * from sheet.workbook_edit_history where workbook_id=?",w.id());
  assertThat(retained.get("share_id")).isNull();history.put("share_id",null);assertThat(retained).isEqualTo(history);
  assertThat(retained.get("actor_type")).isEqualTo("GUEST");
 }
 @Test void disabledLinkRemainsListedAndCanBeReenabledWithSameTokenBeforeDeletion() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Disable",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  String hash=jdbc.queryForObject("select token_hash from sheet.workbook_shares where id=?",String.class,share.id());
  shares.update("a",share.id(),settings("{\"enabled\":false}"));
  var listed=shares.list("a",w.id()).get("shares");assertThat(listed).hasSize(1);assertThat(listed.getFirst().enabled()).isFalse();
  status(()->shares.open(share.token()),410);
  assertThat(jdbc.queryForObject("select token_hash from sheet.workbook_shares where id=?",String.class,share.id())).isEqualTo(hash);
  shares.update("a",share.id(),settings("{\"enabled\":true}"));assertThat(shares.open(share.token()).id()).isEqualTo(w.id());
  assertThat(jdbc.queryForObject("select token_hash from sheet.workbook_shares where id=?",String.class,share.id())).isEqualTo(hash);
  shares.update("a",share.id(),settings("{\"enabled\":false}"));shares.delete("a",share.id());
  assertThat(shares.list("a",w.id()).get("shares")).isEmpty();status(()->shares.open(share.token()),404);
 }
 @Test void permanentShareDeletionRollsBackWithHistoryReferences() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Rollback share",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));shares.save(share.token(),change(0));
  new TransactionTemplate(manager).execute(tx->{shares.delete("a",share.id());tx.setRollbackOnly();return null;});
  assertThat(shares.open(share.token()).revision()).isEqualTo(1);
  assertThat(jdbc.queryForObject("select share_id from sheet.workbook_edit_history where workbook_id=?",UUID.class,w.id())).isEqualTo(share.id());
 }
 @Test void guestSaveCommittedBeforeWaitingShareDeletionKeepsSnapshotWithoutShare() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Share save race",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));var request=change(0);
  ExecutorService pool=Executors.newSingleThreadExecutor();
  java.util.concurrent.atomic.AtomicReference<Future<?>> pending=new java.util.concurrent.atomic.AtomicReference<>();
  try {
   new TransactionTemplate(manager).execute(tx->{
    shares.save(share.token(),request);CountDownLatch started=new CountDownLatch(1);
    pending.set(pool.submit(()->{started.countDown();shares.delete("a",share.id());}));
    try {
     assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
     assertThatThrownBy(()->pending.get().get(150,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
    }catch(InterruptedException e){throw new RuntimeException(e);}
    return null;
   });
   pending.get().get(10,TimeUnit.SECONDS);assertThat(repo.findById(w.id()).orElseThrow().getRevision()).isEqualTo(1);
   var history=jdbc.queryForMap("select * from sheet.workbook_edit_history where workbook_id=?",w.id());
   assertThat(history.get("actor_type")).isEqualTo("GUEST");assertThat(history.get("share_id")).isNull();
   status(()->shares.open(share.token()),404);status(()->shares.save(share.token(),request),404);
  }finally{pool.shutdownNow();}
 }

 @Test void ownerCopiesAndRenewsExpiredOrDisabledLinksWithoutChangingIdentity() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Renew",mapper.readTree(WorkbookApiTest.data)));
  var workbookBefore=com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(w.id()).orElseThrow());
  for(String permission:List.of("VIEW","EDIT")) {
   var share=shares.create("a",w.id(),settings("{\"permission\":\""+permission+"\",\"expiresInDays\":1}"));
   var original=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",share.id());
   assertThat(original.get("encrypted_token").toString()).doesNotContain(share.token());
   assertThat(shares.token("a",share.id()).token()).isEqualTo(share.token());
   jdbc.update("update sheet.workbook_shares set expires_at=current_timestamp-interval '1 day' where id=?",share.id());
   assertThat(shares.token("a",share.id()).token()).isEqualTo(share.token());
   assertThat(shares.list("a",w.id()).get("shares")).allMatch(com.binhlaig.pos.modules.sheet.service.WorkbookShareService.Share::recoverable);
   status(()->shares.open(share.token()),410);var request=change(0);status(()->shares.save(share.token(),request),410);
   Instant before=Instant.now();var renewed=shares.update("a",share.id(),settings("{\"expiresInDays\":7}"));
   assertThat(renewed.expiresAt()).isBetween(before.plusSeconds(7*86400),Instant.now().plusSeconds(7*86400));
   assertThat(renewed.permission().name()).isEqualTo(permission);assertThat(renewed.enabled()).isTrue();
   assertThat(shares.open(share.token()).id()).isEqualTo(w.id());
   shares.update("a",share.id(),settings("{\"enabled\":false}"));
   assertThat(shares.token("a",share.id()).token()).isEqualTo(share.token());
   var disabledRenewal=shares.update("a",share.id(),settings("{\"expiresInDays\":null}"));
   assertThat(disabledRenewal.expiresAt()).isNull();assertThat(disabledRenewal.enabled()).isFalse();assertThat(disabledRenewal.recoverable()).isTrue();
   status(()->shares.open(share.token()),410);status(()->shares.save(share.token(),request),410);
   shares.update("a",share.id(),settings("{\"enabled\":true}"));assertThat(shares.open(share.token()).permission().name()).isEqualTo(permission);
   var after=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",share.id());
   for(String field:List.of("id","workbook_id","token_hash","encrypted_token","permission","enabled","created_at","revoked_at"))
    assertThat(after.get(field)).as(field).isEqualTo(original.get(field));
  }
  assertThat(com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(w.id()).orElseThrow())).isEqualTo(workbookBefore);
 }
 @Test void copyRejectsUnauthorizedRevokedDeletedAndCorruptedLinks() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Recovery",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  status(()->shares.token("b",share.id()),404);status(()->shares.token("a",UUID.randomUUID()),404);
  jdbc.update("update sheet.workbook_shares set encrypted_token='broken' where id=?",share.id());
  status(()->shares.token("a",share.id()),500);
  assertThat(shares.open(share.token()).id()).isEqualTo(w.id()); // Public access depends only on the hash and share state.
  assertThat(shares.list("a",w.id()).get("shares").getFirst().recoverable()).isFalse();
  var revoked=shares.create("a",w.id(),settings("{\"permission\":\"VIEW\"}"));
  jdbc.update("update sheet.workbook_shares set enabled=false,revoked_at=current_timestamp where id=?",revoked.id());
  status(()->shares.token("a",revoked.id()),410);var renew=settings("{\"expiresInDays\":7,\"enabled\":true}");status(()->shares.update("a",revoked.id(),renew),410);
  shares.delete("a",share.id());status(()->shares.token("a",share.id()),404);status(()->shares.update("a",share.id(),renew),404);
 }
 @Test void legacyHashOnlyLinksRenewButCannotBeCopiedOrSilentlyRotated() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Legacy",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  jdbc.update("update sheet.workbook_shares set encrypted_token=null,expires_at=current_timestamp-interval '1 day' where id=?",share.id());
  assertThatThrownBy(()->shares.token("a",share.id())).isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,e->{
   assertThat(e.getStatusCode().value()).isEqualTo(409);assertThat(e.getReason()).isEqualTo("TOKEN_NOT_RECOVERABLE");
  });
  assertThat(shares.list("a",w.id()).get("shares").getFirst().recoverable()).isFalse();
  shares.update("a",share.id(),settings("{\"expiresInDays\":365}"));assertThat(shares.open(share.token()).id()).isEqualTo(w.id());
  assertThat(jdbc.queryForObject("select encrypted_token from sheet.workbook_shares where id=?",String.class,share.id())).isNull();
  assertThat(jdbc.queryForObject("select token_hash from sheet.workbook_shares where id=?",String.class,share.id())).isEqualTo(com.binhlaig.pos.modules.sheet.service.WorkbookShareService.hash(share.token()));
 }




 @Test void persistedTokensSurviveNewServiceInstanceAndKeyFailuresDoNotWrite() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Restart",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  String key=Base64.getEncoder().encodeToString(new byte[32]);
  var restarted=new com.binhlaig.pos.modules.sheet.service.WorkbookShareService(jdbc,repo,service,new com.binhlaig.pos.modules.sheet.security.ShareTokenCipher(key));
  assertThat(new TransactionTemplate(manager).execute(tx->restarted.token("a",share.id())).token()).isEqualTo(share.token());
  var before=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",share.id());
  byte[] wrong=new byte[32];Arrays.fill(wrong,(byte)1);
  for(String config:List.of("",Base64.getEncoder().encodeToString(wrong))) {
   var unavailable=new com.binhlaig.pos.modules.sheet.service.WorkbookShareService(jdbc,repo,service,new com.binhlaig.pos.modules.sheet.security.ShareTokenCipher(config));
   assertThatThrownBy(()->new TransactionTemplate(manager).execute(tx->unavailable.token("a",share.id())))
    .isInstanceOfSatisfying(com.binhlaig.pos.modules.sheet.exception.ShareTokenException.class,e->{
     assertThat(e.code()).isEqualTo(config.isEmpty()?"ENCRYPTION_KEY_UNAVAILABLE":"TOKEN_DECRYPTION_FAILED");
     assertThat(e.getStatusCode().value()).isEqualTo(config.isEmpty()?503:500);
    });
  }
  assertThat(jdbc.queryForMap("select * from sheet.workbook_shares where id=?",share.id())).isEqualTo(before);
  assertThat(shares.open(share.token()).id()).isEqualTo(w.id());
 }

 private org.springframework.context.ConfigurableApplicationContext restartBackend(String key) {return restartBackend(key,"");}
 private org.springframework.context.ConfigurableApplicationContext restartBackend(String key,String legacyKey) {
  Map<String,Object> settings=new HashMap<>();
  settings.put("spring.datasource.url",url());settings.put("spring.datasource.username",user());settings.put("spring.datasource.password",password());
  settings.put("spring.flyway.enabled",false);settings.put("spring.jpa.hibernate.ddl-auto","validate");
  settings.put("sheet.share-encryption-key-base64",key);settings.put("sheet.share-token-key-base64",legacyKey);settings.put("sheet.share-encryption-key-version","v1");settings.put("spring.main.banner-mode","off");
  return new org.springframework.boot.builder.SpringApplicationBuilder(Config.class)
   .web(org.springframework.boot.WebApplicationType.NONE).logStartupInfo(false)
   .initializers(context->context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("isolatedRestartTest",settings))).run();
 }
 @Test void sameShareTokenSurvivesLegacyFallbackAndRestartWithCanonicalSameKey() throws Exception {
  String key=Base64.getEncoder().encodeToString(new byte[32]);
  com.binhlaig.pos.modules.sheet.service.WorkbookShareService.Created created;
  UUID workbook;
  try(var first=restartBackend("",key)) {
   var firstWorkbooks=first.getBean(WorkbookService.class);
   workbook=firstWorkbooks.create("restart-owner",new CreateWorkbookRequest("Persistent link",mapper.readTree(WorkbookApiTest.data))).id();
   created=first.getBean(com.binhlaig.pos.modules.sheet.service.WorkbookShareService.class)
    .create("restart-owner",workbook,settings("{\"permission\":\"EDIT\"}"));
  }
  var stored=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",created.id());
  var workbookBefore=com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(workbook).orElseThrow());
  try(var second=restartBackend(key)) {
   var reopened=second.getBean(com.binhlaig.pos.modules.sheet.service.WorkbookShareService.class);
   assertThat(reopened.list("restart-owner",workbook).get("shares")).hasSize(1);
   var copied=reopened.token("restart-owner",created.id());assertThat(copied.id()).isEqualTo(created.id());assertThat(copied.token()).isEqualTo(created.token());
  }
  assertThat(jdbc.queryForMap("select * from sheet.workbook_shares where id=?",created.id())).isEqualTo(stored);
  assertThat(com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(workbook).orElseThrow())).isEqualTo(workbookBefore);
 }
 @Test void repeatedListAndCopyNeverRotateOrMutateStoredLinksInAnyCopyableState() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Copy only",mapper.readTree(WorkbookApiTest.data)));
  var share=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  for(String state:List.of("active","expired","disabled")) {
   if(state.equals("expired")) jdbc.update("update sheet.workbook_shares set expires_at=current_timestamp-interval '1 day' where id=?",share.id());
   if(state.equals("disabled")) shares.update("a",share.id(),settings("{\"enabled\":false}"));
   var before=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",share.id());
   for(int i=0;i<3;i++) {
    var listed=shares.list("a",w.id()).get("shares");assertThat(listed).hasSize(1);assertThat(listed.getFirst().recoverable()).isTrue();
    assertThat(shares.token("a",share.id()).token()).isEqualTo(share.token());
   }
   assertThat(jdbc.queryForMap("select * from sheet.workbook_shares where id=?",share.id())).isEqualTo(before);
   if(!state.equals("active")) status(()->shares.open(share.token()),410);
  }
 }

 @Test void unavailableEncryptionKeyFailsBeforeInsertWithoutChangingExistingLinksOrWorkbook() throws Exception {
  var w=service.create("a",new CreateWorkbookRequest("Creation configuration",mapper.readTree(WorkbookApiTest.data)));
  var existing=shares.create("a",w.id(),settings("{\"permission\":\"EDIT\"}"));
  var originalRow=jdbc.queryForMap("select * from sheet.workbook_shares where id=?",existing.id());
  var originalWorkbook=com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(w.id()).orElseThrow());
  var request=settings("{\"permission\":\"VIEW\"}");
  var unavailable=new com.binhlaig.pos.modules.sheet.service.WorkbookShareService(jdbc,repo,service,new com.binhlaig.pos.modules.sheet.security.ShareTokenCipher(""));
  assertThatThrownBy(()->new TransactionTemplate(manager).execute(tx->unavailable.create("a",w.id(),request)))
   .isInstanceOfSatisfying(com.binhlaig.pos.modules.sheet.exception.ShareTokenException.class,e->{
    assertThat(e.getStatusCode().value()).isEqualTo(503);assertThat(e.code()).isEqualTo("ENCRYPTION_KEY_UNAVAILABLE");assertThat(e.configurationReason()).isEqualTo("KEY_MISSING");
   });
  assertThat(jdbc.queryForObject("select count(*) from sheet.workbook_shares where workbook_id=?",Long.class,w.id())).isEqualTo(1);
  assertThat(jdbc.queryForMap("select * from sheet.workbook_shares where id=?",existing.id())).isEqualTo(originalRow);
  assertThat(com.binhlaig.pos.modules.sheet.service.WorkbookService.response(repo.findById(w.id()).orElseThrow())).isEqualTo(originalWorkbook);
  assertThat(shares.token("a",existing.id()).token()).isEqualTo(existing.token());
 }
}
