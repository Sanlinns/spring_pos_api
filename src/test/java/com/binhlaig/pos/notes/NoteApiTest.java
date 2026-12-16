package com.binhlaig.pos.notes;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.UserRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@WebMvcTest(NoteController.class)
@Import({SecurityConfig.class,JwtAuthFilter.class,NoteService.class,NoteSecurity.class})
class NoteApiTest {
 @Autowired MockMvc mvc;
 @MockitoBean NoteRepository notes;
 @MockitoBean NoteImageService images;
 @MockitoBean JwtService jwt;
 @MockitoBean UserRepository users;
 @MockitoBean StaffRepository staff;
 @MockitoBean ShopRepository shops;
 @MockitoBean AdminUserRepository admins;
 @MockitoBean SessionService sessions;
 static Authentication account(long shop,AccountPrincipal.AccountType type,long id) {
  return new UsernamePasswordAuthenticationToken(new AccountPrincipal(type,id,shop,UUID.randomUUID()),null,List.of());
 }
 static final Authentication OWNER=account(1,AccountPrincipal.AccountType.USER,1);
 Note note;
 @BeforeEach void setup() {
  note=new Note((AccountPrincipal)OWNER.getPrincipal(),"Original","Original content");
  when(notes.saveAndFlush(any())).thenAnswer(i->i.getArgument(0));
  when(notes.findByIdAndShopIdAndAccountTypeAndAccountId(note.id,1L,AccountPrincipal.AccountType.USER,1L)).thenReturn(Optional.of(note));
  when(notes.lockOwned(note.id,1L,AccountPrincipal.AccountType.USER,1L)).thenReturn(Optional.of(note));
 }
 @Test void createAndSerializeEpochAndEmptyContent() throws Exception {
  mvc.perform(post("/api/notes").with(authentication(OWNER)).contentType("application/json").content("{\"title\":\"  Note  \",\"content\":\"\"}"))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.title").value("Note"))
   .andExpect(jsonPath("$.content").value("" )).andExpect(jsonPath("$.revision").value(0))
   .andExpect(jsonPath("$.id").isString()).andExpect(jsonPath("$.createdAt").isNumber())
   .andExpect(header().string("Cache-Control","no-store, private"));
 }
 @Test void listAndGetOwnNotes() throws Exception {
  when(notes.findAllByShopIdAndAccountTypeAndAccountIdOrderByUpdatedAtDescIdDesc(1L,AccountPrincipal.AccountType.USER,1L)).thenReturn(List.of(note));
  mvc.perform(get("/api/notes").with(authentication(OWNER))).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(note.id.toString()));
  mvc.perform(get("/api/notes/"+note.id).with(authentication(OWNER))).andExpect(status().isOk()).andExpect(jsonPath("$.content").value(note.content));
 }
 @Test void emptyListAndStaffSupported() throws Exception {
  mvc.perform(get("/api/notes").with(authentication(account(1,AccountPrincipal.AccountType.STAFF,1))))
   .andExpect(status().isOk()).andExpect(content().json("[]"));
  verify(notes).findAllByShopIdAndAccountTypeAndAccountIdOrderByUpdatedAtDescIdDesc(1L,AccountPrincipal.AccountType.STAFF,1L);
 }
 @Test void partialUpdatesPreserveOmittedFieldsAndAdvanceTimestamp() throws Exception {
  long previous=note.updatedAt.toEpochMilli();
  mvc.perform(patch("/api/notes/"+note.id).with(authentication(OWNER)).contentType("application/json").content("{\"title\":\" Renamed \",\"revision\":0}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Renamed")).andExpect(jsonPath("$.content").value("Original content"));
  assertThat(note.updatedAt.toEpochMilli()).isGreaterThan(previous);
  mvc.perform(patch("/api/notes/"+note.id).with(authentication(OWNER)).contentType("application/json").content("{\"content\":\"\",\"revision\":0}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Renamed")).andExpect(jsonPath("$.content").value(""));
 }
 @ParameterizedTest @ValueSource(strings={"{\"title\":\"  \",\"revision\":0}","{\"content\":null,\"revision\":0}","{\"content\":\"x\"}","{\"content\":\"x\",\"revision\":-1}","{\"content\":\"x\",\"revision\":0.0}","{\"content\":\"x\",\"revision\":\"0\"}","{\"revision\":0}","[]","{\"shopId\":2}","{bad"})
 void invalidPatchIs400(String body) throws Exception {
  mvc.perform(patch("/api/notes/"+note.id).with(authentication(OWNER)).contentType("application/json").content(body)).andExpect(status().isBadRequest());
  verify(notes,never()).flush();
 }
 @Test void contentLimitsAndNullCharacter() throws Exception {
  var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
  for(var entry:Map.of("a".repeat(100001),"NOTE_CONTENT_TOO_LONG","bad\u0000text","NOTE_INVALID_CONTENT").entrySet()) {
   mvc.perform(post("/api/notes").with(authentication(OWNER)).contentType("application/json").content(mapper.writeValueAsString(Map.of("title","T","content",entry.getKey()))))
    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(entry.getValue()));
  }
 }
 @Test void unicodeMarkdownPreservedExactly() throws Exception {
  String text="  \u1019\u103c\u1014\u103a\u1019\u102c \u65e5\u672c\u8a9e \ud83d\ude03\n```java\nSystem.out.println(1);\n```\n";
  mvc.perform(post("/api/notes").with(authentication(OWNER)).contentType("application/json").content(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("title","\u1019\u103c\u1014\u103a\u1019\u102c \ud83d\ude03","content",text))))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.content").value(text));
 }
 @Test void deleteFinalNoteAndStaleDelete() throws Exception {
  mvc.perform(delete("/api/notes/"+note.id+"?revision=1").with(authentication(OWNER)))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOTE_VERSION_CONFLICT"));
  mvc.perform(delete("/api/notes/"+note.id+"?revision=0").with(authentication(OWNER)))
   .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
  verify(notes).delete(note);
 }
 @Test void staleUpdate() throws Exception {
  note.revision=1;
  mvc.perform(patch("/api/notes/"+note.id).with(authentication(OWNER)).contentType("application/json").content("{\"content\":\"stale\",\"revision\":0}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOTE_VERSION_CONFLICT"));
  assertThat(note.content).isEqualTo("Original content");
 }
 @Test void crossShopAccountAndAccountTypeAreNotFoundForEveryOperation() throws Exception {
  for(Authentication other:List.of(account(2,AccountPrincipal.AccountType.USER,1),account(1,AccountPrincipal.AccountType.USER,2),account(1,AccountPrincipal.AccountType.STAFF,1))) {
   mvc.perform(get("/api/notes/"+note.id).with(authentication(other))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOTE_NOT_FOUND"));
   mvc.perform(patch("/api/notes/"+note.id).with(authentication(other)).contentType("application/json").content("{\"content\":\"stolen\",\"revision\":0}")).andExpect(status().isNotFound());
   mvc.perform(delete("/api/notes/"+note.id+"?revision=0").with(authentication(other))).andExpect(status().isNotFound());
  }
  verify(notes,never()).flush();
 }
 @Test void invalidIdRevisionAndTitle() throws Exception {
  mvc.perform(get("/api/notes/not-uuid").with(authentication(OWNER))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NOTE_INVALID_ID"));
  mvc.perform(delete("/api/notes/"+note.id).with(authentication(OWNER))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NOTE_INVALID_REVISION"));
  for(String body:List.of("{}","{\"title\":null}","{\"title\":\" \"}")) {
   mvc.perform(post("/api/notes").with(authentication(OWNER)).contentType("application/json").content(body)).andExpect(status().isBadRequest());
  }
 }
 @Test void exactCharacterLimitsAndOversizedTitle() throws Exception {
  var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
  String title="T".repeat(160),content="x".repeat(100000);
  mvc.perform(post("/api/notes").with(authentication(OWNER)).contentType("application/json")
   .content(mapper.writeValueAsString(Map.of("title",title,"content",content))))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.title").value(title)).andExpect(jsonPath("$.content").value(content));
  mvc.perform(post("/api/notes").with(authentication(OWNER)).contentType("application/json")
   .content(mapper.writeValueAsString(Map.of("title",title+"T"))))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NOTE_INVALID_TITLE"));
 }
 @Test void databaseRaceAndUnexpectedFailureUseSafeErrors() throws Exception {
  doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(Note.class,note.id)).when(notes).flush();
  mvc.perform(patch("/api/notes/"+note.id).with(authentication(OWNER)).contentType("application/json").content("{\"content\":\"new\",\"revision\":0}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOTE_VERSION_CONFLICT"));
  when(notes.findAllByShopIdAndAccountTypeAndAccountIdOrderByUpdatedAtDescIdDesc(1L,AccountPrincipal.AccountType.USER,1L))
   .thenThrow(new RuntimeException("secret SQL note content"));
  mvc.perform(get("/api/notes").with(authentication(OWNER))).andExpect(status().isInternalServerError())
   .andExpect(jsonPath("$.code").value("NOTE_INTERNAL_ERROR")).andExpect(jsonPath("$.message").value("Unable to complete note request."));
 }
 @Test void unauthenticatedAllEndpointsAndInvalidBearer() throws Exception {
  for(var request:List.of(get("/api/notes"),get("/api/notes/"+note.id),post("/api/notes"),patch("/api/notes/"+note.id),delete("/api/notes/"+note.id)))
   mvc.perform(request).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
  mvc.perform(get("/api/notes").header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
  verifyNoInteractions(notes);
 } @Test void reservedSharesSegmentNeverUsesNoteIdFallback() throws Exception {
  mvc.perform(get("/api/notes/shares").with(authentication(OWNER)))
   .andExpect(handler().handlerType(org.springframework.web.servlet.resource.ResourceHttpRequestHandler.class))
   .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
  verifyNoInteractions(notes);
 }

}
