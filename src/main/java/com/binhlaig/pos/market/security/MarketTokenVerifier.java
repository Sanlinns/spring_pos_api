package com.binhlaig.pos.market.security;

import com.binhlaig.pos.market.config.MarketSettings;
import io.jsonwebtoken.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.Instant;

@Component
@RequiredArgsConstructor
public class MarketTokenVerifier {
    private final MarketSettings settings;
    public MarketIdentity verify(String token, String scope) {
        Jws<Claims> jwt = Jwts.parserBuilder().setSigningKey(settings.key())
                .requireIssuer("binhlaig-market-auth").requireAudience("binhlaig-market-api")
                .require("scope",scope).build().parseClaimsJws(token);
        Claims c=jwt.getBody();
        Instant now=Instant.now();
        if (!"HS256".equals(jwt.getHeader().getAlgorithm()) || c.getIssuedAt()==null || c.getExpiration()==null
                || c.getIssuedAt().toInstant().isAfter(now) || !c.getExpiration().toInstant().isAfter(now)
                || !c.getExpiration().after(c.getIssuedAt())
                || c.getExpiration().toInstant().isAfter(c.getIssuedAt().toInstant().plusSeconds(60))
                || c.getSubject()==null || c.getSubject().isBlank() || c.getSubject().length()>255)
            throw new IllegalArgumentException("Invalid assertion");
        if (scope.equals("catalog")) {
            if (!"market-catalog".equals(c.getSubject())) throw new IllegalArgumentException("Invalid catalog subject");
            return new MarketIdentity(c.getSubject(),scope,null,null);
        }
        String email=c.get("email",String.class), name=c.get("name",String.class);
        if (!Boolean.TRUE.equals(c.get("email_verified")) || email==null || email.length()>254
                || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
                || name==null || name.isBlank() || name.length()>180)
            throw new IllegalArgumentException("Verified identity required");
        return new MarketIdentity(c.getSubject(),scope,email,name);
    }
}
