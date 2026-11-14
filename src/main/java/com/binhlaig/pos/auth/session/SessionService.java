package com.binhlaig.pos.auth.session;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.auth.JwtService;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.User;
import com.binhlaig.pos.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SessionService {
    private final SessionStore store;
    private final PlanLimitService plans;
    private final UserRepository users;
    private final StaffRepository staff;
    private final EntityManager em;
    private final JwtService jwt;
    private final ReverseGeocodingService geocoding;
    @Value("${app.session.refresh-ttl-seconds:64800}")
    private long ttlSeconds;
    @Value("${app.jwt.secret}")
    private String retryEncryptionSecret;

    // Domain-separated AES-GCM key; ciphertext is bound to its device session.
    private String cryptCredential(String value, UUID sid, boolean encrypt) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest(
                    ("pos-refresh-retry-v1:" + retryEncryptionSecret).getBytes(StandardCharsets.UTF_8));
            var cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            byte[] bytes = encrypt ? new byte[12] : Base64.getDecoder().decode(value);
            if (encrypt) RANDOM.nextBytes(bytes);
            byte[] iv = Arrays.copyOf(bytes, 12);
            cipher.init(encrypt ? javax.crypto.Cipher.ENCRYPT_MODE : javax.crypto.Cipher.DECRYPT_MODE,
                    new javax.crypto.spec.SecretKeySpec(key, "AES"), new javax.crypto.spec.GCMParameterSpec(128, iv));
            cipher.updateAAD(sid.toString().getBytes(StandardCharsets.UTF_8));
            if (!encrypt) return new String(cipher.doFinal(Arrays.copyOfRange(bytes, 12, bytes.length)), StandardCharsets.UTF_8);
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] result = Arrays.copyOf(iv, iv.length + encrypted.length);
            System.arraycopy(encrypted, 0, result, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(result);
        } catch (java.security.GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Refresh retry credential unavailable");
        }
    }
    private static final SecureRandom RANDOM = new SecureRandom();

    // Internal only: never serialize this result or log bearer credentials.
    public record Issued(SessionStore.Session session, @com.fasterxml.jackson.annotation.JsonIgnore String refreshToken) {
        @Override public String toString() { return "Issued[sessionId=" + session.id() + "]"; }
    }
    public static class InvalidRefresh extends ResponseStatusException {
        public InvalidRefresh() { super(HttpStatus.UNAUTHORIZED, "Invalid refresh token. Please sign in again."); }
    }
    public static class RefreshReplay extends InvalidRefresh {}

    public void lockAccount(Object account) {
        // Refresh discards any entity snapshot read before a competing reset committed.
        em.refresh(account, LockModeType.PESSIMISTIC_WRITE);
    }

    @Transactional
    public Issued create(String type, Long accountId, Long shopId, String deviceId, String deviceName) {
        return create(type, accountId, shopId, deviceId, deviceName, ClientMetadata.EMPTY);
    }

    @Transactional
    public Issued create(String type, Long accountId, Long shopId, String deviceId, String deviceName, ClientMetadata metadata) {
        return create(type, accountId, shopId, deviceId, deviceName, metadata, DeviceLocation.NONE);
    }

    @Transactional
    public Issued create(String type, Long accountId, Long shopId, String deviceId, String deviceName, ClientMetadata metadata, DeviceLocation location) {
        if (deviceId == null || !deviceId.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "deviceId must be a stable installation identifier (16-128 letters, digits, _ or -)");
        }
        if (deviceName == null || deviceName.isBlank() || deviceName.length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "deviceName is required (maximum 200 characters)");
        }
        store.lockShop(shopId);
        plans.assertShopCanUsePos(shopId);
        var active = store.active(shopId);
        boolean existingDevice = active.stream().anyMatch(s -> s.deviceId().equals(deviceId));
        Integer max = plans.getEffectiveLimits(shopId).maxDevices();
        if (!existingDevice && max != null && store.activeDevices(shopId) >= max) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device limit reached. Ask the Owner to revoke a device.");
        }
        // Installation metadata never authenticates an account or revokes a different account.
        active.stream().filter(s -> s.deviceId().equals(deviceId) && s.accountType().equals(type) && s.accountId().equals(accountId))
                .forEach(s -> store.revoke(s.id(), "REPLACED_BY_LOGIN"));
        String raw = randomToken();
        if (ttlSeconds <= 0) throw new IllegalStateException("Refresh TTL must be positive");
        var now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
        boolean gps = location != null && location.valid();
        ReverseGeocodingService.Address address = null;
        if (gps) {
            try { address = geocoding.reverse(location.latitude(), location.longitude()).orElse(null); }
            catch (RuntimeException ignored) { /* Location never determines login success. */ }
        }
        String source = gps ? "GPS" : networkSource(metadata);
        var session = new SessionStore.Session(UUID.randomUUID(), type, accountId, shopId, deviceId,
                deviceName.trim(), hash(raw), now.plusSeconds(ttlSeconds), now, null, null, now, metadata.ipAddress(), metadata.countryCode(), gps ? (address == null ? null : address.region()) : metadata.region(),
                gps ? (address == null ? null : address.city()) : metadata.city(), metadata.userAgent(),
                gps ? location.latitude() : null, gps ? location.longitude() : null, gps ? location.accuracy() : null,
                gps ? (address == null ? null : address.country()) : countryName(metadata.countryCode()),
                gps && address != null ? address.district() : null, source, "NONE".equals(source) ? null : now, metadata.region(), metadata.city());
        store.insert(session);
        return new Issued(session, raw);
    }

    @Transactional(noRollbackFor = RefreshReplay.class)
    public Issued refresh(String raw) {
        return refresh(raw, ClientMetadata.EMPTY);
    }

    @Transactional(noRollbackFor = RefreshReplay.class)
    public Issued refresh(String raw, ClientMetadata metadata) {
        return refresh(raw, metadata, null);
    }

    @Transactional(noRollbackFor = RefreshReplay.class)
    public Issued refresh(String raw, ClientMetadata metadata, String requestId) {
        if (requestId != null && !requestId.matches("[a-f0-9]{64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid refresh request identifier");
        String retryHash = requestId == null ? null : hash(requestId);
        if (raw == null || raw.length() > 256 || raw.isBlank()) throw new InvalidRefresh();
        String hash = hash(raw);
        var snapshot = store.byHash(hash).or(() -> store.consumed(hash)).orElseThrow(InvalidRefresh::new);
        // Lock order: account -> shop -> sessions. Password reset uses the same order.
        Object account = "USER".equals(snapshot.accountType())
                ? users.findById(snapshot.accountId()).orElseThrow(InvalidRefresh::new)
                : staff.findById(snapshot.accountId()).orElseThrow(InvalidRefresh::new);
        lockAccount(account);
        store.lockShop(snapshot.shopId());
        var session = store.find(snapshot.id()).orElseThrow(InvalidRefresh::new);
        if (!session.active()) throw new InvalidRefresh();
        boolean retry = !session.hash().equals(hash);
        if (retry && (retryHash == null || !store.sameRefreshRequest(hash, retryHash))) {
            // A bearer credential without the original server-held retry identifier is still replay.
            store.revoke(session.id(), "REFRESH_REPLAY");
            throw new RefreshReplay();
        }
        if (account instanceof User u && (!Objects.equals(u.getShopId(), session.shopId()) || u.getRole() == null)) throw new InvalidRefresh();
        if (account instanceof Staff s && (!Objects.equals(s.getShopId(), session.shopId()) || "inactive".equalsIgnoreCase(s.getStatus() == null ? "" : s.getStatus().trim()))) throw new InvalidRefresh();
        try { plans.assertShopCanUsePos(session.shopId()); }
        catch (IllegalArgumentException | ResponseStatusException ex) { throw new InvalidRefresh(); }
        if (retry) {
            // Return the CURRENT successor even for an old server cookie. Do not rotate
            // again, extend absolute expiry, or bypass live account/shop/revocation checks.
            String current = cryptCredential(store.retryCredential(session.id()), session.id(), false);
            if (!hash(current).equals(session.hash())) throw new IllegalStateException("Invalid retry state");
            return new Issued(session, current);
        }
        String next = randomToken();
        store.rotate(session, hash(next), metadata, retryHash, cryptCredential(next, session.id(), true));
        return new Issued(store.find(session.id()).orElseThrow(InvalidRefresh::new), next);
    }

    public boolean validAccess(String token, String type, Long accountId, Long shopId) {
        String sid = jwt.extractSessionId(token);
        if (sid == null) return false;
        var session = store.find(UUID.fromString(sid)).orElse(null);
        if (session == null || !session.active() || !session.accountType().equals(type)
                || !session.accountId().equals(accountId) || !session.shopId().equals(shopId)) return false;
        store.touch(session.id());
        return true;
    }

    @Transactional
    public void logout(String token) {
        var s = authenticatedSession(token);
        store.lockShop(s.shopId());
        store.revoke(s.id(), "LOGOUT");
    }
    public record DeviceSession(UUID sessionId, String accountType, Long accountId, String deviceId,
                                String deviceName, OffsetDateTime expiresAt, OffsetDateTime lastSeenAt, String ipAddress, String countryCode, String region,
                                String city, String userAgent, OffsetDateTime createdAt, String country, String district, Double latitude,
                                Double longitude, Double locationAccuracy, String locationSource, OffsetDateTime locationUpdatedAt) {}
    public List<DeviceSession> devices(String token, Long shopId) {
        ownerShop(token, shopId);
        return store.active(shopId).stream().map(s -> new DeviceSession(s.id(), s.accountType(), s.accountId(),
                s.deviceId(), s.deviceName(), s.expiresAt(), s.lastSeenAt(), s.ipAddress(), s.countryCode(), s.region(), s.city(), s.userAgent(), s.createdAt(),
                s.country() == null && "IP".equals(s.locationSource()) ? countryName(s.countryCode()) : s.country(),
                s.district(), s.latitude(), s.longitude(), s.locationAccuracy(), s.locationSource(), s.locationUpdatedAt())).toList();
    }
    @Transactional
    public void revokeDevice(String token, Long shopId, String deviceId) {
        ownerShop(token, shopId);
        store.lockShop(shopId);
        var sessions = store.active(shopId).stream().filter(s -> s.deviceId().equals(deviceId)).toList();
        if (sessions.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found in this shop");
        sessions.forEach(s -> store.revoke(s.id(), "OWNER_REMOTE_LOGOUT"));
    }
    private void ownerShop(String token, Long shopId) {
        var s = authenticatedSession(token);
        var user = "USER".equals(s.accountType()) ? users.findById(s.accountId()).orElse(null) : null;
        if (user == null || user.getRole() != com.binhlaig.pos.auth.Role.ADMIN || !s.shopId().equals(shopId)
                || !Objects.equals(user.getShopId(), shopId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner access to own shop required");
    }
    private SessionStore.Session authenticatedSession(String token) {
        String sid = jwt.extractSessionId(token);
        if (sid == null) throw new InvalidRefresh();
        var s = store.find(UUID.fromString(sid)).orElseThrow(InvalidRefresh::new);
        if (!s.active() || !s.accountType().equals(jwt.extractTokenType(token))
                || !s.accountId().equals(jwt.extractAccountId(token)) || !s.shopId().equals(jwt.extractShopId(token))) throw new InvalidRefresh();
        return s;
    }
    @Transactional
    public void revokeUser(User user) {
        store.lockShop(user.getShopId());
        store.revokeUser(user.getId());
    }
    static String networkSource(ClientMetadata metadata) {
        return metadata.ipAddress() != null || metadata.countryCode() != null || metadata.region() != null || metadata.city() != null ? "IP" : "NONE";
    }
    static String countryName(String code) {
        if (code == null || !Arrays.asList(Locale.getISOCountries()).contains(code.toUpperCase(Locale.ROOT))) return null;
        return new Locale.Builder().setRegion(code.toUpperCase(Locale.ROOT)).build().getDisplayCountry(Locale.ENGLISH);
    }
    static String hash(String raw) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private static String randomToken() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
