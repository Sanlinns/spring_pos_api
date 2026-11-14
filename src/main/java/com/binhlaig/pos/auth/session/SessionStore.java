package com.binhlaig.pos.auth.session;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.OffsetDateTime;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class SessionStore {
    private final JdbcTemplate jdbc;
    private static final String COLUMNS = "id,account_type,account_id,shop_id,device_id,device_name,refresh_token_hash,"
            + "created_at,expires_at,last_seen_at,revoked_at,revocation_reason,ip_address,country_code,region,city,user_agent,latitude,longitude,location_accuracy,country,district,location_source,location_updated_at,network_region,network_city";

    public record Session(UUID id, String accountType, Long accountId, Long shopId,
                          String deviceId, String deviceName, String hash, OffsetDateTime expiresAt,
                          OffsetDateTime lastSeenAt, OffsetDateTime revokedAt, String revocationReason, OffsetDateTime createdAt, String ipAddress, String countryCode,
                          String region, String city, String userAgent, Double latitude, Double longitude, Double locationAccuracy,
                          String country, String district, String locationSource, OffsetDateTime locationUpdatedAt,
                          String networkRegion, String networkCity) {
        public boolean active() { return revokedAt == null && expiresAt.isAfter(OffsetDateTime.now(java.time.ZoneOffset.UTC)); }
    }

    private final org.springframework.jdbc.core.RowMapper<Session> mapper = (rs, row) -> new Session(
            rs.getObject("id", UUID.class), rs.getString("account_type"), rs.getLong("account_id"),
            rs.getLong("shop_id"), rs.getString("device_id"), rs.getString("device_name"),
            rs.getString("refresh_token_hash"), rs.getObject("expires_at", OffsetDateTime.class),
            rs.getObject("last_seen_at", OffsetDateTime.class), rs.getObject("revoked_at", OffsetDateTime.class),
            rs.getString("revocation_reason"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getString("ip_address"), rs.getString("country_code"), rs.getString("region"),
            rs.getString("city"), rs.getString("user_agent"), rs.getObject("latitude", Double.class),
            rs.getObject("longitude", Double.class), rs.getObject("location_accuracy", Double.class), rs.getString("country"),
            rs.getString("district"), rs.getString("location_source"), rs.getObject("location_updated_at", OffsetDateTime.class),
            rs.getString("network_region"), rs.getString("network_city"));

    // All mutations acquire the shop row lock, across every application instance.
    public void lockShop(Long shopId) {
        jdbc.queryForObject("select id from shops where id = ? for update", Long.class, shopId);
    }
    public Optional<Session> find(UUID id) {
        return jdbc.query("select " + COLUMNS + " from login_sessions where id = ?", mapper, id).stream().findFirst();
    }
    public Optional<Session> byHash(String hash) {
        return jdbc.query("select " + COLUMNS + " from login_sessions where refresh_token_hash = ?", mapper, hash).stream().findFirst();
    }
    public Optional<Session> consumed(String hash) {
        return jdbc.query("select " + COLUMNS + " from login_sessions where id = (select session_id from consumed_refresh_tokens where token_hash=?)",
                mapper, hash).stream().findFirst();
    }
    public int activeDevices(Long shopId) {
        return jdbc.queryForObject("select count(distinct device_id) from login_sessions where shop_id=? and revoked_at is null and expires_at > ?",
                Integer.class, shopId, OffsetDateTime.now(java.time.ZoneOffset.UTC));
    }
    public List<Session> active(Long shopId) {
        return jdbc.query("select " + COLUMNS + " from login_sessions where shop_id=? and revoked_at is null and expires_at > ? order by last_seen_at desc",
                mapper, shopId, OffsetDateTime.now(java.time.ZoneOffset.UTC));
    }
    public void insert(Session s) {
        jdbc.update("insert into login_sessions (id,account_type,account_id,shop_id,device_id,device_name,refresh_token_hash,created_at,expires_at,last_seen_at,ip_address,country_code,region,city,user_agent,latitude,longitude,location_accuracy,country,district,location_source,location_updated_at,network_region,network_city) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                s.id(), s.accountType(), s.accountId(), s.shopId(), s.deviceId(), s.deviceName(), s.hash(),
                s.createdAt(), s.expiresAt(), s.lastSeenAt(), s.ipAddress(), s.countryCode(), s.region(), s.city(), s.userAgent(), s.latitude(), s.longitude(), s.locationAccuracy(), s.country(),
                s.district(), s.locationSource(), s.locationUpdatedAt(), s.networkRegion(), s.networkCity());
    }
    public boolean sameRefreshRequest(String tokenHash, String requestHash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from consumed_refresh_tokens where token_hash=? and request_hash=?)", Boolean.class, tokenHash, requestHash));
    }
    public String retryCredential(UUID sid) {
        return jdbc.queryForObject("select retry_credential from login_sessions where id=?", String.class, sid);
    }
    public void rotate(Session s, String nextHash, ClientMetadata metadata, String requestHash, String encryptedCredential) {
        jdbc.update("insert into consumed_refresh_tokens(token_hash,session_id,consumed_at,request_hash) values (?,?,?,?)", s.hash(), s.id(), OffsetDateTime.now(java.time.ZoneOffset.UTC), requestHash);
        jdbc.update("update login_sessions set retry_credential=? where id=?", encryptedCredential, s.id());
        jdbc.update("update login_sessions set refresh_token_hash=?, last_seen_at=?, ip_address=coalesce(?,ip_address), country_code=coalesce(?,country_code), network_region=coalesce(?,network_region), network_city=coalesce(?,network_city), user_agent=coalesce(?,user_agent) where id=?",
                nextHash, OffsetDateTime.now(java.time.ZoneOffset.UTC), metadata.ipAddress(), metadata.countryCode(), metadata.region(), metadata.city(), metadata.userAgent(), s.id());
        if (!"GPS".equals(s.locationSource()) && !"NONE".equals(SessionService.networkSource(metadata))) {
            jdbc.update("update login_sessions set country=coalesce(?,country), region=coalesce(?,region), city=coalesce(?,city), location_source='IP', location_updated_at=? where id=?",
                    SessionService.countryName(metadata.countryCode()), metadata.region(), metadata.city(), OffsetDateTime.now(java.time.ZoneOffset.UTC), s.id());
        }
    }
    public void revoke(UUID id, String reason) {
        jdbc.update("update login_sessions set revoked_at=?, revocation_reason=? where id=? and revoked_at is null", OffsetDateTime.now(java.time.ZoneOffset.UTC), reason, id);
    }
    public void revokeUser(Long userId) {
        jdbc.update("update login_sessions set revoked_at=?, revocation_reason='PASSWORD_RESET' where account_type='USER' and account_id=? and revoked_at is null",
                OffsetDateTime.now(java.time.ZoneOffset.UTC), userId);
    }
    public void touch(UUID id) {
        jdbc.update("update login_sessions set last_seen_at=? where id=? and revoked_at is null", OffsetDateTime.now(java.time.ZoneOffset.UTC), id);
    }
}
