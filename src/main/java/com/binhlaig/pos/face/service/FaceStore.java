package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.face.exception.FaceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;
import java.time.OffsetDateTime;
import java.util.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

@Repository
public class FaceStore {
    private final JdbcTemplate jdbc;
    public FaceStore(JdbcTemplate jdbc){this.jdbc=jdbc;}

    public record Profile(UUID id,byte[] encrypted,String keyVersion,String modelVersion,OffsetDateTime consentAt,
                          OffsetDateTime registeredAt,OffsetDateTime updatedAt) {
        @Override public String toString(){return "FaceProfile[redacted]";}
    }
    public record Ticket(String hash,String purpose,long staff,UUID profileId) {
        @Override public String toString(){return "FaceTicket[redacted]";}
    }

    public record RegistrationStats(long registeredCount,OffsetDateTime updatedAt) {}
    public record ProfileStatus(boolean registered,OffsetDateTime registeredAt) {}
    public record ShopSettings(boolean enabled,OffsetDateTime updatedAt,long version) {}

    /** Single aggregate query: never fetch encrypted template bytes for diagnostics. */
    public RegistrationStats registrationStats(long shop) {
        return jdbc.queryForObject("SELECT count(*) AS registered_count,max(greatest(p.registered_at,p.updated_at)) AS updated_at FROM staff_face_profiles p JOIN staff s ON s.id=p.staff_id AND s.shop_id=p.shop_id WHERE p.shop_id=? AND p.active=true AND lower(btrim(coalesce(s.status,'')))<>'inactive' AND p.consent_at IS NOT NULL AND octet_length(p.encrypted_embedding)=540 AND length(btrim(p.encryption_key_version))>0 AND length(btrim(p.model_version))>0",
                (rs,row)->new RegistrationStats(rs.getLong("registered_count"),rs.getObject("updated_at",OffsetDateTime.class)),shop);
    }

    public ProfileStatus profileStatus(long shop,long staff) {
        return jdbc.query("SELECT registered_at FROM staff_face_profiles WHERE shop_id=? AND staff_id=? AND active=true",
                (rs,row)->new ProfileStatus(true,rs.getObject("registered_at",OffsetDateTime.class)),shop,staff).stream()
                .findFirst().orElseGet(()->new ProfileStatus(false,null));
    }

    public ShopSettings settings(long shop) {
        return jdbc.query("SELECT face_enabled,updated_at,version FROM shop_face_settings WHERE shop_id=?",
                (rs,row)->new ShopSettings(rs.getBoolean("face_enabled"),rs.getObject("updated_at",OffsetDateTime.class),rs.getLong("version")),shop)
                .stream().findFirst().orElseGet(()->new ShopSettings(false,null,0));
    }

    public void requireShopEnabled(long shop) {
        try { if(!settings(shop).enabled()) throw new FaceException(FACE_SHOP_DISABLED); }
        catch(org.springframework.dao.DataAccessException ex) {throw new FaceException(FACE_SETTINGS_UNAVAILABLE);}
    }

    // All face mutations take this shared lock BEFORE staff locks. Disable holds the exclusive
    // settings lock, ordering in-flight enrollment, result creation and redemption across replicas.
    private void lockEnabledShop(long shop) {
        if(jdbc.queryForList("SELECT shop_id FROM shop_face_settings WHERE shop_id=? AND face_enabled=true FOR SHARE",Long.class,shop).isEmpty())
            throw new FaceException(FACE_SHOP_DISABLED);
    }

    @Transactional
    public ShopSettings updateSettings(AccountPrincipal actor,boolean enabled,Long expectedVersion) {
        requireActor(actor);
        if(actor.accountType()!=AccountPrincipal.AccountType.USER) throw new FaceException(FACE_FORBIDDEN);
        jdbc.update("INSERT INTO shop_face_settings(id,shop_id,face_enabled,updated_by) VALUES(?,?,false,?) ON CONFLICT(shop_id) DO NOTHING",
                UUID.randomUUID(),actor.shopId(),actor.accountId());
        long version=jdbc.queryForObject("SELECT version FROM shop_face_settings WHERE shop_id=? FOR UPDATE",Long.class,actor.shopId());
        if(expectedVersion!=null && expectedVersion!=version) throw new FaceException(FACE_SETTINGS_CONFLICT);
        jdbc.update("UPDATE shop_face_settings SET face_enabled=?,updated_by=?,updated_at=clock_timestamp(),version=version+1 WHERE shop_id=?",
                enabled,actor.accountId(),actor.shopId());
        if(!enabled) jdbc.update("DELETE FROM staff_face_challenges WHERE shop_id=?",actor.shopId());
        return settings(actor.shopId());
    }

    public Optional<Profile> profile(long shop,long staff) {
        return jdbc.query("SELECT * FROM staff_face_profiles WHERE shop_id=? AND staff_id=? AND active=true",
                (rs,row)->new Profile(rs.getObject("id",UUID.class),rs.getBytes("encrypted_embedding"),rs.getString("encryption_key_version"),
                        rs.getString("model_version"),rs.getObject("consent_at",OffsetDateTime.class),rs.getObject("registered_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class)),shop,staff).stream().findFirst();
    }

    /** Row lock orders issuance, finalization, re-registration and deletion across replicas. */
    public void lockStaff(long shop,long staff,boolean active) {
        String sql="SELECT id FROM staff WHERE id=? AND shop_id=?"+(active?" AND lower(btrim(coalesce(status,'')))<>'inactive'":"")+" FOR UPDATE";
        if(jdbc.queryForList(sql,Long.class,staff,shop).isEmpty()) throw new FaceException(FACE_STAFF_UNAVAILABLE);
    }

    @Transactional
    public void issue(AccountPrincipal actor,long staff,String hash,String purpose,UUID profileId,int ttlSeconds) {
        lockEnabledShop(actor.shopId());
        lockStaff(actor.shopId(),staff,true);
        requireActor(actor);
        if("VERIFY".equals(purpose) && profile(actor.shopId(),staff).filter(p->p.id().equals(profileId)).isEmpty())
            throw new FaceException(FACE_NOT_REGISTERED);
        jdbc.update("INSERT INTO staff_face_challenges(token_hash,shop_id,staff_id,account_type,account_id,session_id,purpose,profile_id,expires_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp()+(? * interval '1 second'))",
                hash,actor.shopId(),staff,actor.accountType().name(),actor.accountId(),actor.sessionId(),purpose,profileId,ttlSeconds);
    }

    /** Commit consumption BEFORE inference: a failed image/PAD submission cannot replay the challenge. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Ticket consume(AccountPrincipal actor,long staff,String hash,String purpose) {
        lockEnabledShop(actor.shopId());
        requireActor(actor);
        var tickets=jdbc.query("UPDATE staff_face_challenges SET consumed_at=clock_timestamp() WHERE token_hash=? AND shop_id=? AND staff_id=? AND account_type=? AND account_id=? AND session_id=? AND purpose=? AND consumed_at IS NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp() RETURNING profile_id",
                (rs,row)->new Ticket(hash,purpose,staff,rs.getObject("profile_id",UUID.class)),hash,actor.shopId(),staff,actor.accountType().name(),actor.accountId(),actor.sessionId(),purpose);
        if(tickets.size()!=1) throw new FaceException(FACE_CHALLENGE_INVALID);
        return tickets.getFirst();
    }

    private void requireConsumed(AccountPrincipal actor,Ticket ticket) {
        requireActor(actor);
        Integer count=jdbc.queryForObject("SELECT count(*) FROM staff_face_challenges WHERE token_hash=? AND shop_id=? AND staff_id=? AND account_type=? AND account_id=? AND session_id=? AND purpose=? AND consumed_at IS NOT NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp()",
                Integer.class,ticket.hash(),actor.shopId(),ticket.staff(),actor.accountType().name(),actor.accountId(),actor.sessionId(),ticket.purpose());
        if(count==null || count!=1) throw new FaceException(FACE_CHALLENGE_INVALID);
    }

    @Transactional
    public void register(AccountPrincipal actor,Ticket ticket,FaceTemplateCipher.Sealed template,String model) {
        lockEnabledShop(actor.shopId());
        if(!"ENROLL".equals(ticket.purpose()) || actor.accountType()!=AccountPrincipal.AccountType.USER) throw new FaceException(FACE_FORBIDDEN);
        lockStaff(actor.shopId(),ticket.staff(),true);
        requireConsumed(actor,ticket);
        jdbc.update("INSERT INTO staff_face_profiles(id,shop_id,staff_id,encrypted_embedding,encryption_key_version,model_version,active,consent_at,registered_at,updated_at,registered_by) VALUES(?,?,?,?,?,?,true,clock_timestamp(),clock_timestamp(),clock_timestamp(),?) ON CONFLICT(shop_id,staff_id) DO UPDATE SET id=excluded.id,encrypted_embedding=excluded.encrypted_embedding,encryption_key_version=excluded.encryption_key_version,model_version=excluded.model_version,active=true,consent_at=excluded.consent_at,registered_at=excluded.registered_at,updated_at=excluded.updated_at,registered_by=excluded.registered_by",
                UUID.randomUUID(),actor.shopId(),ticket.staff(),template.bytes(),template.keyVersion(),model,actor.accountId());
        invalidate(actor.shopId(),ticket.staff());
        audit(actor.shopId(),ticket.staff(),"ENROLL","SUCCESS");
    }

    @Transactional
    public void grant(AccountPrincipal actor,Ticket ticket,UUID profileId,String hash) {
        lockEnabledShop(actor.shopId());
        lockStaff(actor.shopId(),ticket.staff(),true); requireConsumed(actor,ticket);
        if(!"VERIFY".equals(ticket.purpose()) || !profileId.equals(ticket.profileId())
                || profile(actor.shopId(),ticket.staff()).filter(p->p.id().equals(profileId)).isEmpty()) throw new FaceException(FACE_CHALLENGE_INVALID);
        issue(actor,ticket.staff(),hash,"RESULT",profileId,30);
        jdbc.update("UPDATE staff_face_challenges SET invalidated_at=clock_timestamp() WHERE token_hash=?",ticket.hash());
        audit(actor.shopId(),ticket.staff(),"VERIFY","SUCCESS");
    }

    /** Called within the session-issuance transaction; rollback cannot create two sessions. */
    @Transactional
    public void redeem(AccountPrincipal actor,long staff,String hash) {
        lockEnabledShop(actor.shopId());
        lockStaff(actor.shopId(),staff,true);
        requireActor(actor);
        var profile=profile(actor.shopId(),staff).orElseThrow(()->new FaceException(FACE_NOT_REGISTERED));
        int changed=jdbc.update("UPDATE staff_face_challenges SET consumed_at=clock_timestamp() WHERE token_hash=? AND purpose='RESULT' AND shop_id=? AND staff_id=? AND account_type=? AND account_id=? AND session_id=? AND profile_id=? AND consumed_at IS NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp()",
                hash,actor.shopId(),staff,actor.accountType().name(),actor.accountId(),actor.sessionId(),profile.id());
        if(changed!=1) throw new FaceException(FACE_CHALLENGE_INVALID);
    }

    @Transactional
    public void delete(long shop,long staff) {
        lockStaff(shop,staff,false);
        invalidate(shop,staff);
        jdbc.update("DELETE FROM staff_face_profiles WHERE shop_id=? AND staff_id=?",shop,staff);
        audit(shop,staff,"DELETE","SUCCESS");
    }

    private void invalidate(long shop,long staff) {
        jdbc.update("UPDATE staff_face_challenges SET invalidated_at=clock_timestamp() WHERE shop_id=? AND staff_id=? AND invalidated_at IS NULL",shop,staff);
    }

    private void requireActor(AccountPrincipal actor) {
        Integer count=jdbc.queryForObject("SELECT count(*) FROM login_sessions s WHERE s.id=? AND s.shop_id=? AND s.account_id=? AND s.account_type=? AND s.revoked_at IS NULL AND s.expires_at>clock_timestamp() AND ((s.account_type='USER' AND EXISTS(SELECT 1 FROM users u WHERE u.id=s.account_id AND u.shop_id=s.shop_id AND u.roles='ADMIN')) OR (s.account_type='STAFF' AND EXISTS(SELECT 1 FROM staff m WHERE m.id=s.account_id AND m.shop_id=s.shop_id AND lower(btrim(coalesce(m.status,'')))<>'inactive')))",
                Integer.class,actor.sessionId(),actor.shopId(),actor.accountId(),actor.accountType().name());
        if(count==null || count!=1) throw new FaceException(FACE_FORBIDDEN);
    }

    @Transactional
    public void rotate(long shop,long staff,FaceTemplateCipher cipher) {
        lockStaff(shop,staff,false);
        var existing=profile(shop,staff).orElseThrow(()->new FaceException(FACE_NOT_REGISTERED));
        float[] plain=cipher.decrypt(shop,staff,existing.modelVersion(),existing.keyVersion(),existing.encrypted());
        try {
            var encrypted=cipher.encrypt(shop,staff,existing.modelVersion(),plain);
            jdbc.update("UPDATE staff_face_profiles SET encrypted_embedding=?,encryption_key_version=?,updated_at=clock_timestamp() WHERE id=?",encrypted.bytes(),encrypted.keyVersion(),existing.id());
            invalidate(shop,staff); audit(shop,staff,"KEY_ROTATE","SUCCESS");
        } finally {Arrays.fill(plain,0);}
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public int attempt(long shop,String scope) {
        return jdbc.queryForObject("INSERT INTO staff_face_rate_limits(shop_id,scope,window_start,attempts) VALUES(?,?,date_trunc('minute',clock_timestamp()),1) ON CONFLICT(shop_id,scope,window_start) DO UPDATE SET attempts=staff_face_rate_limits.attempts+1 RETURNING attempts",Integer.class,shop,scope);
    }

    public void audit(long shop,long staff,String event,String outcome) {
        jdbc.update("INSERT INTO staff_face_auth_logs(id,shop_id,staff_id,event,outcome) VALUES(?,?,?,?,?)",UUID.randomUUID(),shop,staff,event,outcome);
    }

    @Transactional
    public void cleanup() {
        jdbc.update("DELETE FROM staff_face_challenges WHERE expires_at<clock_timestamp()-interval '1 hour'");
        jdbc.update("DELETE FROM staff_face_rate_limits WHERE window_start<clock_timestamp()-interval '1 hour'");
        jdbc.update("DELETE FROM staff_face_auth_logs WHERE occurred_at<clock_timestamp()-interval '30 days'");
    }
}
