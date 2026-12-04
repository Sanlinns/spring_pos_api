package com.binhlaig.pos.modules.sheet;

import com.binhlaig.pos.modules.sheet.controller.WorkbookController;
import com.binhlaig.pos.modules.sheet.security.*;
import com.binhlaig.pos.modules.sheet.service.WorkbookService;
import com.binhlaig.pos.modules.sheet.repository.WorkbookRepository;
import com.binhlaig.pos.modules.sheet.entity.Workbook;
import com.binhlaig.pos.modules.sheet.dto.*;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.JwtService;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.user.UserRepository;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.fasterxml.jackson.databind.*;
import io.jsonwebtoken.*;
import javax.crypto.SecretKey;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.data.domain.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({WorkbookController.class, com.binhlaig.pos.modules.sheet.controller.WorkbookShareController.class, com.binhlaig.pos.modules.sheet.controller.PublicWorkbookController.class})
@Import({SheetSecurityConfig.class,SecurityConfig.class,JwtAuthFilter.class,WorkbookService.class})
class WorkbookApiTest {
 static SecretKey key=Keys.secretKeyFor(SignatureAlgorithm.HS512);
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
  r.add("office.jwt.diagnostics-enabled",()->false);
  r.add("office.jwt.secret-base64",()->Base64.getEncoder().encodeToString(key.getEncoded()));
  r.add("office.jwt.issuer",()->"binhlaig-office"); r.add("office.jwt.audience",()->"binhlaig-sheet-api");
  r.add("sheet.max-payload-bytes",()->2048);
 }
 @Autowired MockMvc mvc; @Autowired ObjectMapper mapper;
 @MockitoBean WorkbookRepository repo;
 @MockitoBean com.binhlaig.pos.modules.sheet.service.WorkbookShareService shares;
 @MockitoBean JwtService jwt; @MockitoBean SessionService sessions;
 @MockitoBean UserRepository users; @MockitoBean StaffRepository staff;
 @MockitoBean ShopRepository shops; @MockitoBean AdminUserRepository admins;
 Map<UUID,Workbook> storage;
 static String data="""
 {"type":"binhlaig-sheet","version":1,"sheets":[{"name":"Sheet 1","cells":{"A1":"=SUM(B1:B3)","B1":"100"},"rotations":{},"alignments":{},"fills":{},"fonts":{},"currencies":{"B1":"MMK"},"widths":{},"heights":{}}]}
 """;
 JwtBuilder claims(String owner) {
  return Jwts.builder().setSubject(owner).setIssuer("binhlaig-office").setAudience("binhlaig-sheet-api")
   .claim("type","OFFICE").setIssuedAt(new Date()).setExpiration(Date.from(Instant.now().plusSeconds(120)));
 }
 String token(String owner) {return claims(owner).signWith(key,SignatureAlgorithm.HS256).compact();}
 String auth(){return "Bearer "+token("better-auth-string-id");}
 @BeforeEach void setup() {
  storage=new HashMap<>();
  when(repo.findByIdAndOwnerId(any(),any())).thenAnswer(a->Optional.ofNullable(storage.get(a.getArgument(0))).filter(w->w.getOwnerId().equals(a.getArgument(1))));
  when(repo.lockOwned(any(),any())).thenAnswer(a->Optional.ofNullable(storage.get(a.getArgument(0))).filter(w->w.getOwnerId().equals(a.getArgument(1))));
  when(repo.saveAndFlush(any())).thenAnswer(a->{Workbook w=a.getArgument(0);Instant now=Instant.now();if(w.getId()==null){w.setId(UUID.randomUUID());w.setCreatedAt(now);w.setRevision(0L);}else w.setRevision(w.getRevision()+1);w.setUpdatedAt(now);storage.put(w.getId(),w);return w;});
  doAnswer(a->{storage.remove(((Workbook)a.getArgument(0)).getId());return null;}).when(repo).delete(any());
 }
 JsonNode create() throws Exception {
  return mapper.readTree(mvc.perform(post("/api/sheet/workbooks").header("Authorization",auth()).contentType("application/json")
   .content("{\"name\":\"Budget\",\"ownerId\":\"forged-owner\",\"data\":"+data+"}"))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.revision").value(0)).andReturn().getResponse().getContentAsString());
 }
 @Test void createSaveOpenAndRevisionConflict() throws Exception {
  String id=create().get("id").asText(); String path="/api/sheet/workbooks/"+id;
  assertThat(storage.get(UUID.fromString(id)).getOwnerId()).isEqualTo("better-auth-string-id");
  mvc.perform(put(path).header("Authorization",auth()).contentType("application/json").content("{\"revision\":0,\"data\":"+data+"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
  mvc.perform(get(path).header("Authorization",auth())).andExpect(status().isOk())
   .andExpect(jsonPath("$.data.sheets[0].cells.A1").value("=SUM(B1:B3)"));
  mvc.perform(put(path).header("Authorization",auth()).contentType("application/json").content("{\"revision\":0,\"data\":"+data+"}"))
   .andExpect(status().isConflict());
 }
 @Test void metadataRevisionAndLifecycle() throws Exception {
  String path="/api/sheet/workbooks/"+create().get("id").asText();
  mvc.perform(patch(path+"/name").header("Authorization",auth()).contentType("application/json").content("{\"name\":\"Renamed\",\"revision\":0}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
  mvc.perform(patch(path+"/star").header("Authorization",auth()).contentType("application/json").content("{\"starred\":true,\"revision\":0}"))
   .andExpect(status().isConflict());
  mvc.perform(patch(path+"/name").header("Authorization",auth()).contentType("application/json").content("{\"name\":\"Stale\",\"revision\":0}"))
   .andExpect(status().isConflict());
  mvc.perform(patch(path+"/star").header("Authorization",auth()).contentType("application/json").content("{\"starred\":true,\"revision\":1}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
  mvc.perform(post(path+"/duplicate").header("Authorization",auth())).andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("Renamed (copy)"));
  mvc.perform(delete(path+"/permanent").header("Authorization",auth())).andExpect(status().isNotFound());
  mvc.perform(delete(path).header("Authorization",auth())).andExpect(status().isNoContent());
  mvc.perform(get(path).header("Authorization",auth())).andExpect(status().isNotFound());
  mvc.perform(post(path+"/restore").header("Authorization",auth())).andExpect(status().isOk());
  mvc.perform(delete(path).header("Authorization",auth())).andExpect(status().isNoContent());
  mvc.perform(delete(path+"/permanent").header("Authorization",auth())).andExpect(status().isNoContent());
 }
 @Test void everyIdOperationEnforcesOwnership() throws Exception {
  String path="/api/sheet/workbooks/"+create().get("id").asText();
  for(var r:List.of(get(path),put(path).content("{\"revision\":0,\"data\":"+data+"}"),patch(path+"/name").content("{\"name\":\"Stolen\",\"revision\":0}"),patch(path+"/star").content("{\"starred\":true,\"revision\":0}"),post(path+"/duplicate"),delete(path),post(path+"/restore"),delete(path+"/permanent")))
   mvc.perform(r.header("Authorization","Bearer "+token("other-user")).contentType("application/json")).andExpect(status().isNotFound());
 }
 @Test void listUsesOwnerMetadataAndPagination() throws Exception {
  when(repo.list(anyString(),anyBoolean(),anyBoolean(),anyBoolean(),anyString(),any())).thenReturn(new PageImpl<>(List.of(new WorkbookSummaryResponse(UUID.randomUUID(),"Budget",true,0L,Instant.now(),Instant.now(),null,null))));
  mvc.perform(get("/api/sheet/workbooks?search=Bud%&starred=true&recent=true&size=10").header("Authorization",auth()))
   .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].data").doesNotExist());
  verify(repo).list(eq("better-auth-string-id"),eq(false),eq(true),eq(true),eq("Bud!%"),eq(PageRequest.of(0,10,Sort.by(Sort.Direction.DESC,"lastOpenedAt").and(Sort.by("id")))));
  mvc.perform(get("/api/sheet/workbooks/trash").header("Authorization",auth())).andExpect(status().isOk());
  verify(repo).list(eq("better-auth-string-id"),eq(true),eq(false),eq(false),eq(""),any());
 }
 @Test void invalidPayloadAndLimits() throws Exception {
  String path="/api/sheet/workbooks/"+create().get("id").asText();
  for(String payload:List.of("{}","{broken","{\"name\":\"Budget\",\"data\":{}}","{\"name\":\"Budget\",\"data\":"+data.replace("\"100\"","100")+"}"))
   mvc.perform(post("/api/sheet/workbooks").header("Authorization",auth()).contentType("application/json").content(payload)).andExpect(status().isBadRequest());
  mvc.perform(put(path).header("Authorization",auth()).contentType("application/json").content("{\"data\":"+data+"}" )).andExpect(status().isBadRequest());
  mvc.perform(patch(path+"/name").header("Authorization",auth()).contentType("application/json").content("{\"name\":\"Missing revision\"}" )).andExpect(status().isBadRequest());
  mvc.perform(get("/api/sheet/workbooks?size=101").header("Authorization",auth())).andExpect(status().isBadRequest());
  mvc.perform(post("/api/sheet/workbooks").header("Authorization",auth()).contentType("application/json").content(" ".repeat(2049))).andExpect(status().isPayloadTooLarge());
 }
 @Test void optimisticLockFailureReturns409() throws Exception {
  String path="/api/sheet/workbooks/"+create().get("id").asText();
  doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(Workbook.class,UUID.randomUUID())).when(repo).saveAndFlush(any());
  mvc.perform(put(path).header("Authorization",auth()).contentType("application/json").content("{\"revision\":0,\"data\":"+data+"}" )).andExpect(status().isConflict());
 }
 @Test void officeDoesNotAuthenticatePos() throws Exception {
  // Real POS verifier with an independent key; no mocked token acceptance.
  var pos=new JwtService(Base64.getEncoder().encodeToString(Keys.secretKeyFor(SignatureAlgorithm.HS256).getEncoded()),900000);
  org.springframework.test.util.ReflectionTestUtils.invokeMethod(pos,"validateSecret");
  when(jwt.extractUsername(anyString())).thenAnswer(a->pos.extractUsername(a.getArgument(0)));
  for(String path:List.of("/api/me","/api/staff/list","/api/factory/costings"))
   mvc.perform(get(path).header("Authorization",auth())).andExpect(status().isUnauthorized());
  verifyNoInteractions(repo,sessions);
 }
 @Test void invalidOfficeTokensAndPosTypesRejected() throws Exception {
  List<String> invalid=new ArrayList<>(List.of("garbage",
   claims("a").setIssuer("wrong").signWith(key,SignatureAlgorithm.HS256).compact(),claims("a").setAudience("wrong").signWith(key,SignatureAlgorithm.HS256).compact(),
   claims("a").setSubject(" ").signWith(key,SignatureAlgorithm.HS256).compact(),claims("a").setIssuedAt(null).signWith(key,SignatureAlgorithm.HS256).compact(),
   claims("a").setExpiration(null).signWith(key,SignatureAlgorithm.HS256).compact(),claims("a").claim("type",null).signWith(key,SignatureAlgorithm.HS256).compact(),
   claims("a").setIssuedAt(Date.from(Instant.now().plusSeconds(60))).signWith(key,SignatureAlgorithm.HS256).compact(),
   claims("a").setIssuedAt(Date.from(Instant.now().minusSeconds(120))).setExpiration(Date.from(Instant.now().minusSeconds(60))).signWith(key,SignatureAlgorithm.HS256).compact(),
   claims("a").setExpiration(Date.from(Instant.now().plusSeconds(1800))).signWith(key,SignatureAlgorithm.HS256).compact(),
   claims("a").signWith(Keys.secretKeyFor(SignatureAlgorithm.HS256)).compact(),
   claims("a").signWith(key,SignatureAlgorithm.HS512).compact(),
   claims("a").compact()));
  for(String type:List.of("USER","STAFF","SUPER_ADMIN")) invalid.add(claims("1").claim("type",type).signWith(key,SignatureAlgorithm.HS256).compact());
  mvc.perform(get("/api/sheet/workbooks")).andExpect(status().isUnauthorized());
  for(String t:invalid) mvc.perform(get("/api/sheet/workbooks").header("Authorization","Bearer "+t)).andExpect(status().isUnauthorized());
  verifyNoInteractions(repo,jwt,sessions,users,staff,shops,admins);
 }
 @Test void corsPreflight() throws Exception {
  mvc.perform(options("/api/sheet/workbooks").header("Origin","http://localhost:3000").header("Access-Control-Request-Method","PUT"))
   .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","http://localhost:3000"));
  verifyNoInteractions(repo,jwt,sessions);
 }
 @Test void developmentDiagnosticsExposeOnlySafeCategories() throws Exception {
  // Diagnostics are off by default, even on authentication failures.
  mvc.perform(get("/api/sheet/workbooks").header("Authorization", "Bearer invalid"))
   .andExpect(status().isUnauthorized()).andExpect(header().exists("X-Request-ID"))
   .andExpect(header().doesNotExist("X-Office-JWT-Failure"))
   .andExpect(header().doesNotExist("X-Office-Security-Chain"));
 }
 @Test void configurationFailsClosedAndRedactsSecret() {
  for(String secret:List.of("","invalid!",Base64.getEncoder().encodeToString(new byte[16])))
   assertThat(new OfficeJwtProperties(secret,"issuer","audience").verificationKey()).isNull();
  assertThat(new OfficeJwtProperties("sensitive-value","issuer","audience").toString()).doesNotContain("sensitive-value");
 }

 @Test void shareOwnerEndpointsRequireOfficeJwt() throws Exception {
  String id=UUID.randomUUID().toString();
  mvc.perform(post("/api/sheet/workbooks/"+id+"/shares").contentType("application/json").content("{\"permission\":\"EDIT\"}")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/sheet/workbooks/"+id+"/shares")).andExpect(status().isUnauthorized());
  mvc.perform(patch("/api/sheet/shares/"+id).contentType("application/json").content("{\"enabled\":true}")).andExpect(status().isUnauthorized());
  mvc.perform(delete("/api/sheet/shares/"+id)).andExpect(status().isUnauthorized());
  verifyNoInteractions(shares);
 }
 @Test void shareUsesValidatedSubjectAndReturnsCreated() throws Exception {
  UUID id=UUID.randomUUID();
  mvc.perform(post("/api/sheet/workbooks/"+id+"/shares").header("Authorization",auth()).contentType("application/json").content("{\"permission\":\"EDIT\"}"))
   .andExpect(status().isCreated()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")));
  verify(shares).create(eq("better-auth-string-id"),eq(id),any());
 }
 @Test void publicReadAndSaveNeedNoSessionOrJwt() throws Exception {
  String token="a".repeat(43);
  mvc.perform(get("/api/sheet/public/"+token).header("Authorization","Bearer invalid"))
   .andExpect(status().isOk()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")));
  mvc.perform(put("/api/sheet/public/"+token).contentType("application/json").content("{\"revision\":0,\"data\":"+data+"}"))
   .andExpect(status().isOk());
  verify(shares).open(token);verify(shares).save(eq(token),any());
  mvc.perform(post("/api/sheet/public/"+token)).andExpect(status().isUnauthorized());
 }
 @Test void publicRejectsWorkbookAndOwnerOverridesAndOversizedBodies() throws Exception {
  String path="/api/sheet/public/"+"a".repeat(43);
  for(String field:List.of("id","workbookId","ownerId","name")) {
   mvc.perform(put(path).contentType("application/json").content("{\"revision\":0,\"data\":"+data+",\""+field+"\":\"forged\"}"))
    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.path").value("/api/sheet/public/[REDACTED]"));
  }
  mvc.perform(put(path).contentType("application/json").content(" ".repeat(2049))).andExpect(status().isPayloadTooLarge());
  for(String revision:List.of("null","-1","0.5","\"0\"")) {
   mvc.perform(put(path).contentType("application/json").content("{\"revision\":"+revision+",\"data\":"+data+"}")).andExpect(status().isBadRequest());
  }
  verifyNoInteractions(shares);
 }
 @Test void publicErrorsRedactTokens() throws Exception {
  String token="a".repeat(43);
  when(shares.open(token)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.GONE,"Share unavailable"));
  mvc.perform(get("/api/sheet/public/"+token)).andExpect(status().isGone())
   .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(token))));
 }
 @Test void shareSettingsRequireStrictIntegersAndEnums() throws Exception {
  for(String body:List.of("{\"permission\":\"ADMIN\"}","{\"permission\":null}","{\"permission\":\"EDIT\",\"expiresInDays\":1.5}","{\"permission\":\"EDIT\",\"expiresInDays\":\"7\"}","{\"permission\":\"EDIT\",\"expiresInDays\":366}")) {
   mvc.perform(post("/api/sheet/workbooks/"+UUID.randomUUID()+"/shares").header("Authorization",auth()).contentType("application/json").content(body)).andExpect(status().isBadRequest());
  }
  verifyNoInteractions(shares);
 }

 @Test void publicLookupRateLimitReturns429WithoutLeakingToken() throws Exception {
  String token="z".repeat(43);
  for(int i=0;i<120;i++) mvc.perform(get("/api/sheet/public/"+token).with(r->{r.setRemoteAddr("192.0.2.123");return r;})).andExpect(status().isOk());
  mvc.perform(get("/api/sheet/public/"+token).with(r->{r.setRemoteAddr("192.0.2.123");return r;})).andExpect(status().isTooManyRequests())
   .andExpect(header().string("Retry-After","60")).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(token))));
 }

 @Test void deleteReturnsEmpty204AndRejectsRepeatedOrMissingIds() throws Exception {
  UUID id=UUID.fromString(create().path("id").asText());
  String path="/api/sheet/workbooks/"+id;
  mvc.perform(delete(path).header("Authorization",auth()).accept("application/json"))
   .andExpect(status().isNoContent()).andExpect(content().string(""));
  assertThat(storage.get(id).getDeletedAt()).isNotNull();
  mvc.perform(delete(path).header("Authorization",auth())).andExpect(status().isNotFound());
  mvc.perform(delete("/api/sheet/workbooks/"+UUID.randomUUID()).header("Authorization",auth())).andExpect(status().isNotFound());
  mvc.perform(delete("/api/sheet/workbooks/invalid-uuid").header("Authorization",auth())).andExpect(status().isBadRequest());
 }
 @Test void deleteRequiresOfficeJwtAndNeverAcceptsGuestCredentials() throws Exception {
  UUID id=UUID.fromString(create().path("id").asText());
  String path="/api/sheet/workbooks/"+id;
  mvc.perform(delete(path)).andExpect(status().isUnauthorized());
  mvc.perform(delete(path).header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
  mvc.perform(delete(path).header("Authorization","Bearer "+"a".repeat(43))).andExpect(status().isUnauthorized());
  mvc.perform(delete(path).param("token","a".repeat(43)).param("ownerId","better-auth-string-id")).andExpect(status().isUnauthorized());
  mvc.perform(delete(path).header("Authorization","Bearer "+token("another-owner")))
   .andExpect(status().isNotFound());
  mvc.perform(delete("/api/sheet/public/"+"a".repeat(43))).andExpect(status().isUnauthorized());
  assertThat(storage.get(id).getDeletedAt()).isNull();
 }

 @Test void deleteLockConflictReturnsSafe409() throws Exception {
  UUID id=UUID.randomUUID();
  when(repo.lockOwned(eq(id),anyString())).thenThrow(new org.springframework.dao.CannotAcquireLockException("internal SQL details"));
  mvc.perform(delete("/api/sheet/workbooks/"+id).header("Authorization",auth()))
   .andExpect(status().isConflict()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("internal SQL details"))));
 }

 @Test void ownerShareDeleteReturnsEmpty204AndDelegatesValidatedIdentity() throws Exception {
  UUID id=UUID.randomUUID();
  mvc.perform(delete("/api/sheet/shares/"+id).header("Authorization",auth()))
   .andExpect(status().isNoContent()).andExpect(content().string(""));
  verify(shares).delete("better-auth-string-id",id);
 }
 @Test void shareDeleteRequiresJwtAndPropagatesOwnershipAndPersistenceFailures() throws Exception {
  UUID id=UUID.randomUUID();String path="/api/sheet/shares/"+id;
  mvc.perform(delete(path).header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
  mvc.perform(delete(path).header("Authorization","Bearer "+"a".repeat(43))).andExpect(status().isUnauthorized());
  verifyNoInteractions(shares);
  doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Workbook or share not found"))
   .when(shares).delete("other-owner",id);
  mvc.perform(delete(path).header("Authorization","Bearer "+token("other-owner"))).andExpect(status().isNotFound());
  doThrow(new org.springframework.dao.DataIntegrityViolationException("private SQL details"))
   .when(shares).delete("better-auth-string-id",id);
  mvc.perform(delete(path).header("Authorization",auth())).andExpect(status().isInternalServerError())
   .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private SQL details"))));
 }

 @Test void ownerTokenEndpointRequiresOfficeJwtAndReturnsPrivateNoStore() throws Exception {
  UUID id=UUID.randomUUID();String path="/api/sheet/shares/"+id+"/token";
  mvc.perform(get(path)).andExpect(status().isUnauthorized());
  mvc.perform(get(path).header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
  mvc.perform(get(path).header("Authorization","Bearer "+"a".repeat(43))).andExpect(status().isUnauthorized());
  verifyNoInteractions(shares);
  when(shares.token("better-auth-string-id",id)).thenReturn(new com.binhlaig.pos.modules.sheet.service.WorkbookShareService.Token(id,"a".repeat(43)));
  mvc.perform(get(path).header("Authorization",auth())).andExpect(status().isOk()).andExpect(jsonPath("$.token").value("a".repeat(43))).andExpect(jsonPath("$.id").value(id.toString()))
   .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
   .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("private")));
  when(shares.token("other-owner",id)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Workbook or share not found"));
  mvc.perform(get(path).header("Authorization","Bearer "+token("other-owner"))).andExpect(status().isNotFound());
 }
 @Test void legacyTokenEndpointReturnsMachineReadableErrorAndRenewalPassesNullAndDays() throws Exception {
  UUID id=UUID.randomUUID();String path="/api/sheet/shares/"+id;
  when(shares.token("better-auth-string-id",id)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"TOKEN_NOT_RECOVERABLE"));
  mvc.perform(get(path+"/token").header("Authorization",auth())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOKEN_NOT_RECOVERABLE"))
   .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("existing URL is unchanged")));
  mvc.perform(patch(path).header("Authorization",auth()).contentType("application/json").content("{\"expiresInDays\":7}"))
   .andExpect(status().isOk());
  verify(shares).update(eq("better-auth-string-id"),eq(id),argThat(r->r.hasExpiration && r.expiresInDays==7 && !r.hasEnabled && !r.hasPermission));
  mvc.perform(patch(path).header("Authorization",auth()).contentType("application/json").content("{\"expiresInDays\":null}"))
   .andExpect(status().isOk());
  verify(shares).update(eq("better-auth-string-id"),eq(id),argThat(r->r.hasExpiration && r.expiresInDays==null && !r.hasEnabled && !r.hasPermission));
  for(String days:List.of("0","366","1.5","\"7\""))
   mvc.perform(patch(path).header("Authorization",auth()).contentType("application/json").content("{\"expiresInDays\":"+days+"}"))
    .andExpect(status().isBadRequest());
 }


 @Test void tokenFailuresHaveDistinctSafeCodesAndStatuses() throws Exception {
  UUID id=UUID.randomUUID();String path="/api/sheet/shares/"+id+"/token";
  for(var code:com.binhlaig.pos.modules.sheet.exception.ShareTokenException.Code.values()) {
   var error=new com.binhlaig.pos.modules.sheet.exception.ShareTokenException(code);
   doThrow(error).when(shares).token("better-auth-string-id",id);
   mvc.perform(get(path).header("Authorization",auth())).andExpect(status().is(error.getStatusCode().value())).andExpect(jsonPath("$.code").value(code.name()));
  }
 }

 @Test void ownerFlowNoLongerExposesManualRecoveryEndpoint() throws Exception {
  mvc.perform(post("/api/sheet/shares/"+UUID.randomUUID()+"/recover").header("Authorization",auth())
   .contentType("application/json").content("{}"))
   .andExpect(status().isNotFound());
  verifyNoInteractions(shares);
 }

 @Test void createShareExposesActual503AndConfigurationReasonInsteadOfFalseSuccess() throws Exception {
  UUID workbook=UUID.randomUUID();
  when(shares.create(eq("better-auth-string-id"),eq(workbook),any())).thenThrow(
   new com.binhlaig.pos.modules.sheet.exception.ShareTokenException(com.binhlaig.pos.modules.sheet.exception.ShareTokenException.Code.ENCRYPTION_KEY_UNAVAILABLE,"KEY_MISSING"));
  mvc.perform(post("/api/sheet/workbooks/"+workbook+"/shares").header("Authorization",auth())
   .contentType("application/json").content("{\"permission\":\"VIEW\",\"expiresInDays\":7}"))
   .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("ENCRYPTION_KEY_UNAVAILABLE"))
   .andExpect(jsonPath("$.reason").value("KEY_MISSING")).andExpect(jsonPath("$.token").doesNotExist())
   .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")));
 }
}
