package com.binhlaig.pos.market;
import com.binhlaig.pos.market.config.MarketSettings;
import com.binhlaig.pos.market.security.MarketTokenVerifier;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class MarketTokenVerifierTest {
    static final byte[] KEY=new byte[32];
    static final String SECRET=Base64.getEncoder().encodeToString(KEY);
    MarketTokenVerifier verifier=new MarketTokenVerifier(new MarketSettings(true,SECRET,"",""));
    JwtBuilder token() {
        return Jwts.builder().setIssuer("binhlaig-market-auth").setAudience("binhlaig-market-api")
            .setSubject("market-catalog").claim("scope","catalog")
            .setIssuedAt(Date.from(Instant.now().minusSeconds(1))).setExpiration(Date.from(Instant.now().plusSeconds(40)));
    }
    String sign(JwtBuilder b) { return b.signWith(Keys.hmacShaKeyFor(KEY),SignatureAlgorithm.HS256).compact(); }
    @Test void acceptsCatalogAndVerifiedCustomer() {
        assertThat(verifier.verify(sign(token()),"catalog").subject()).isEqualTo("market-catalog");
        String customer=sign(token().setSubject("better-auth-123").claim("scope","customer")
            .claim("email","test@example.com").claim("name","Customer").claim("email_verified",true));
        assertThat(verifier.verify(customer,"customer").email()).isEqualTo("test@example.com");
    }
    @Test void rejectsClaimAndLifetimeViolations() {
        List<JwtBuilder> bad=List.of(token().setIssuer("wrong"),token().setAudience("wrong"),token().setSubject("wrong"),
            token().setExpiration(Date.from(Instant.now().plusSeconds(80))),token().setIssuedAt(null),token().setExpiration(null),
            token().setExpiration(Date.from(Instant.now().minusSeconds(2))),
            token().setIssuedAt(Date.from(Instant.now().plusSeconds(2))));
        for(var b:bad) assertThatThrownBy(()->verifier.verify(sign(b),"catalog")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->verifier.verify(sign(token()),"customer")).isInstanceOf(RuntimeException.class);
    }
    @Test void rejectsWrongKeyAlgorithmAndUnverifiedEmail() {
        byte[] other=new byte[32]; other[0]=1;
        assertThatThrownBy(()->verifier.verify(token().signWith(Keys.hmacShaKeyFor(other)).compact(),"catalog")).isInstanceOf(JwtException.class);
        assertThatThrownBy(()->verifier.verify(token().signWith(Keys.hmacShaKeyFor(new byte[64]),SignatureAlgorithm.HS512).compact(),"catalog")).isInstanceOf(RuntimeException.class);
        String customer=sign(token().claim("scope","customer").setSubject("user").claim("email","a@example.com").claim("name","A").claim("email_verified",false));
        assertThatThrownBy(()->verifier.verify(customer,"customer")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void disabledMissingMalformedAndReusedSecretsFailClosed() {
        for(var settings:List.of(new MarketSettings(false,SECRET,"",""),new MarketSettings(true,"","",""),
            new MarketSettings(true,"invalid","",""),new MarketSettings(true,SECRET,SECRET,""),new MarketSettings(true,SECRET,"",SECRET)))
            assertThatThrownBy(settings::requireAvailable).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
