package com.binhlaig.pos.modules.sheet.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

@ConfigurationProperties(prefix = "office.jwt")
public record OfficeJwtProperties(String secretBase64, String issuer, String audience) {
    public static final long MAX_TTL_SECONDS = 900;

    // Invalid or absent Office configuration disables Office authentication only.
    public SecretKey verificationKey() {
        try {
            if (secretBase64 == null || issuer == null || issuer.isBlank()
                    || audience == null || audience.isBlank()) return null;
            byte[] bytes = Base64.getDecoder().decode(secretBase64);
            return bytes.length < 32 ? null : new SecretKeySpec(bytes, "HmacSHA256");
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Override public String toString() {
        return "OfficeJwtProperties[secretBase64=REDACTED]";
    }
}
