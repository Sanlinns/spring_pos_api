package com.binhlaig.pos.market.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.SecretKey;
import io.jsonwebtoken.security.Keys;
import java.util.Base64;
import java.util.Arrays;

@Component
public class MarketSettings {
    private final boolean enabled;
    private final SecretKey key;
    public MarketSettings(@Value("${market.enabled:${MARKET_ENABLED:false}}") boolean enabled,
            @Value("${market.bridge-secret:${MARKET_BRIDGE_SECRET:}}") String secret,
            @Value("${app.jwt.secret:}") String posSecret,
            @Value("${office.jwt.secret-base64:${OFFICE_JWT_SECRET_BASE64:}}") String officeSecret) {
        this.enabled = enabled;
        SecretKey candidate = null;
        try {
            byte[] bytes = Base64.getDecoder().decode(secret.trim());
            if (bytes.length == 32 && !same(bytes,posSecret) && !same(bytes,officeSecret))
                candidate = Keys.hmacShaKeyFor(bytes);
        } catch (IllegalArgumentException ignored) { /* fail closed */ }
        this.key = candidate;
    }
    private static boolean same(byte[] bytes, String other) {
        try { return Arrays.equals(bytes, Base64.getDecoder().decode(other.trim())); }
        catch (IllegalArgumentException ex) { return false; }
    }
    public void requireAvailable() {
        if (!enabled || key == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Market unavailable");
    }
    public SecretKey key() { requireAvailable(); return key; }
}
