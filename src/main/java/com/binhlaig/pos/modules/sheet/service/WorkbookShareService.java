package com.binhlaig.pos.modules.sheet.service;

import com.binhlaig.pos.modules.sheet.dto.*;
import com.binhlaig.pos.modules.sheet.entity.Workbook;
import com.binhlaig.pos.modules.sheet.repository.WorkbookRepository;
import com.binhlaig.pos.modules.sheet.security.ShareTokenCipher;
import com.binhlaig.pos.modules.sheet.exception.ShareTokenException;
import static com.binhlaig.pos.modules.sheet.exception.ShareTokenException.Code.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@Transactional
public class WorkbookShareService {
 private static final SecureRandom RANDOM=new SecureRandom();
 private final JdbcTemplate jdbc;
 private final WorkbookRepository workbooks;
 private final WorkbookService service;
 private final ShareTokenCipher cipher;
 public WorkbookShareService(JdbcTemplate jdbc,WorkbookRepository workbooks,WorkbookService service,ShareTokenCipher cipher) {
  this.jdbc=jdbc;this.workbooks=workbooks;this.service=service;this.cipher=cipher;
 }
 public record Share(UUID id,UUID workbookId,SharePermission permission,boolean enabled,Instant expiresAt,
                     Instant createdAt,Instant lastAccessedAt,boolean recoverable) {}
 public record Created(UUID id,String token,UUID workbookId,SharePermission permission,boolean enabled,Instant expiresAt,Instant createdAt) {
  @Override public String toString() {return "Created[id="+id+",token=REDACTED]";}
 }
 public record Shared(UUID id,String name,Long revision,SharePermission permission,JsonNode data) {}
 public record Saved(UUID id,String name,Long revision) {}
 public record Token(UUID id,String token) {
  @Override public String toString() {return "Token[REDACTED]";}
 }
 private record Stored(Share view,Instant revokedAt,String tokenHash,String encryptedToken,String nonce,String keyVersion) {}
 private static Instant instant(ResultSet rs,String column) throws SQLException {
  Timestamp value=rs.getTimestamp(column);return value==null?null:value.toInstant();
 }
 private Stored row(ResultSet rs,int index) throws SQLException {
  UUID id=rs.getObject("id",UUID.class),workbookId=rs.getObject("workbook_id",UUID.class);
  String hash=rs.getString("token_hash"),encrypted=rs.getString("encrypted_token");
  Instant revoked=instant(rs,"revoked_at");
  return new Stored(new Share(id,workbookId,SharePermission.valueOf(rs.getString("permission")),
   rs.getBoolean("enabled"),instant(rs,"expires_at"),instant(rs,"created_at"),instant(rs,"last_accessed_at"),false),
   revoked,hash,encrypted,rs.getString("token_nonce"),rs.getString("encryption_key_version"));
 }
 // Decrypt only for authorized owner responses, never for public hash-based authorization.
 private Share ownerView(Stored stored) {
  Share s=stored.view();
  boolean recoverable=stored.revokedAt()==null && cipher.recoverable(stored.encryptedToken(),stored.nonce(),stored.keyVersion(),s.id(),s.workbookId(),stored.tokenHash());
  return new Share(s.id(),s.workbookId(),s.permission(),s.enabled(),s.expiresAt(),s.createdAt(),s.lastAccessedAt(),recoverable);
 }
 private static ResponseStatusException missing() {return new ShareTokenException(SHARE_NOT_FOUND);}
 private Workbook owned(String owner,UUID id) {
  return workbooks.findByIdAndOwnerId(id,owner).filter(w->w.getDeletedAt()==null).orElseThrow(WorkbookShareService::missing);
 }
 private static Timestamp timestamp(Instant value) {return value==null?null:Timestamp.from(value);}
 private static Instant expiration(Integer days) {return days==null?null:Instant.now().plus(days,ChronoUnit.DAYS);}
 public Created create(String owner,UUID id,ShareMutationRequest request) {
  workbooks.lockActiveOwnedForSharing(id,owner).orElseThrow(WorkbookShareService::missing);
  if(request==null || !request.hasPermission || request.hasEnabled) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Permission is required; enabled is not a creation field");
  byte[] bytes=new byte[32];RANDOM.nextBytes(bytes);
  String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  UUID shareId=UUID.randomUUID();Instant now=Instant.now();
  Instant expires=expiration(request.hasExpiration?request.expiresInDays:Integer.valueOf(7));
  String hash=hash(token);var encrypted=cipher.encrypt(token,shareId,id,hash);
  jdbc.update("insert into sheet.workbook_shares(id,workbook_id,token_hash,encrypted_token,token_nonce,encryption_key_version,permission,enabled,expires_at,created_at,updated_at) values(?,?,?,?,?,?,?,true,?,?,?)",
   shareId,id,hash,encrypted.ciphertext(),encrypted.nonce(),encrypted.keyVersion(),request.permission.name(),timestamp(expires),timestamp(now),timestamp(now));
  return new Created(shareId,token,id,request.permission,true,expires,now);
 }
 public Map<String,List<Share>> list(String owner,UUID id) {
  owned(owner,id);
  return Map.of("shares",jdbc.query("select * from sheet.workbook_shares where workbook_id=? order by created_at desc,id",this::row,id).stream().map(this::ownerView).toList());
 }
 private Stored lockOwnedShare(String owner,UUID id) {
  Stored candidate=jdbc.query("select * from sheet.workbook_shares where id=?",this::row,id)
   .stream().findFirst().orElseThrow(WorkbookShareService::missing);
  workbooks.lockOwned(candidate.view().workbookId(),owner)
   .filter(w->w.getDeletedAt()==null).orElseThrow(WorkbookShareService::missing);
  return lock(id);
 }
 private Stored lock(UUID id) {
  return jdbc.query("select * from sheet.workbook_shares where id=? for update",this::row,id).stream().findFirst().orElseThrow(WorkbookShareService::missing);
 }
 public Share update(String owner,UUID id,ShareMutationRequest r) {
  Stored stored=lockOwnedShare(owner,id);Share s=stored.view();
  if(r==null || (!r.hasPermission && !r.hasExpiration && !r.hasEnabled)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Provide at least one share setting");
  if(stored.revokedAt()!=null) throw new ShareTokenException(SHARE_REVOKED);
  jdbc.update("update sheet.workbook_shares set permission=?,expires_at=?,enabled=?,updated_at=? where id=?",
   (r.hasPermission?r.permission:s.permission()).name(),timestamp(r.hasExpiration?expiration(r.expiresInDays):s.expiresAt()),
   r.hasEnabled?r.enabled:s.enabled(),timestamp(Instant.now()),id);
  return ownerView(lock(id));
 }
 public Token token(String owner,UUID id) {
  Stored stored=lockOwnedShare(owner,id);
  if(stored.revokedAt()!=null) throw new ShareTokenException(SHARE_REVOKED);
  Share s=stored.view();
  return new Token(s.id(),cipher.decrypt(stored.encryptedToken(),stored.nonce(),stored.keyVersion(),s.id(),s.workbookId(),stored.tokenHash()));
 }
 public void delete(String owner,UUID id) {
  Stored stored=lockOwnedShare(owner,id);
  // Keep the same workbook-before-share locks as guest saves until commit. The existing
  // ON DELETE SET NULL history FK preserves snapshots and anonymous actor attribution.
  int deleted=jdbc.update("delete from sheet.workbook_shares where id=? and workbook_id=?",id,stored.view().workbookId());
  if(deleted!=1) throw missing();
 }
 public static boolean matches(String token,String expectedHash) {
  return token!=null && token.matches("[A-Za-z0-9_-]{43}") && expectedHash!=null && MessageDigest.isEqual(
   hash(token).getBytes(StandardCharsets.US_ASCII),expectedHash.getBytes(StandardCharsets.US_ASCII));
 }
 public static String hash(String token) {
  try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));}
  catch(NoSuchAlgorithmException ex) {throw new IllegalStateException("SHA-256 unavailable");}
 }
 private Stored authorized(String token) {
  if(token==null || !token.matches("[A-Za-z0-9_-]{43}")) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Share not found");
  // The initial lookup only resolves identity; it grants no access. Lock workbook before share,
  // then re-read and validate the share while both locks are held until transaction completion.
  Stored candidate=jdbc.query("select * from sheet.workbook_shares where token_hash=?",this::row,hash(token))
   .stream().findFirst().orElseThrow(WorkbookShareService::missing);
  workbooks.lockById(candidate.view().workbookId()).orElseThrow(WorkbookShareService::missing);
  Stored stored=lock(candidate.view().id());
  Share s=stored.view();
  if(!s.enabled() || stored.revokedAt()!=null || (s.expiresAt()!=null && !s.expiresAt().isAfter(Instant.now())))
   throw new ResponseStatusException(HttpStatus.GONE,"Share is no longer available");
  return stored;
 }
 private Workbook workbook(Share share) {
  return workbooks.findById(share.workbookId()).filter(w->w.getDeletedAt()==null).orElseThrow(WorkbookShareService::missing);
 }
 private void accessed(UUID id) {jdbc.update("update sheet.workbook_shares set last_accessed_at=? where id=?",timestamp(Instant.now()),id);}
 public Shared open(String token) {
  Share share=authorized(token).view();Workbook w=workbook(share);accessed(share.id());
  return new Shared(w.getId(),w.getName(),w.getRevision(),share.permission(),w.getData());
 }
 public Saved save(String token,SharedWorkbookUpdateRequest request) {
  Share share=authorized(token).view();
  if(share.permission()!=SharePermission.EDIT) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Share is read only");
  Workbook w=workbook(share);
  // Workbook then share remain locked until commit, matching deletion and revocation.
  var saved=service.save(w.getOwnerId(),w.getId(),new UpdateWorkbookRequest(request.revision,request.data));
  jdbc.update("update sheet.workbook_edit_history set actor_type='GUEST',share_id=? where workbook_id=? and new_revision=?",share.id(),w.getId(),saved.revision());
  accessed(share.id());return new Saved(saved.id(),saved.name(),saved.revision());
 }
}
