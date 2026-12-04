package com.binhlaig.pos.modules.sheet.security;

import com.binhlaig.pos.modules.sheet.exception.WorkbookExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.cors.CorsConfigurationSource;

import java.io.*;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration
@EnableConfigurationProperties(OfficeJwtProperties.class)
public class SheetSecurityConfig {
    private static final Logger LOG = LoggerFactory.getLogger(SheetSecurityConfig.class);
    private static final String REQUEST_ID = "X-Request-ID";
    private static class Rejected extends IllegalArgumentException {
        final String category;
        Rejected(String category) { this.category = category; }
    }
    private static String category(RuntimeException ex) {
        if (ex instanceof Rejected rejected) return rejected.category;
        if (ex instanceof ExpiredJwtException) return "EXPIRED";
        if (ex instanceof io.jsonwebtoken.security.SignatureException) return "INVALID_SIGNATURE";
        if (ex instanceof ClaimJwtException claim) {
            if (claim instanceof IncorrectClaimException incorrect) return "INVALID_CLAIM_" + safeClaim(incorrect.getClaimName());
            if (claim instanceof MissingClaimException missing) return "MISSING_CLAIM_" + safeClaim(missing.getClaimName());
        }
        if (ex instanceof UnsupportedJwtException) return "UNSUPPORTED_JWT";
        if (ex instanceof PrematureJwtException) return "NOT_YET_VALID";
        return "MALFORMED_JWT";
    }
    private static String safeClaim(String claim) {
        return Set.of("iss", "aud", "type").contains(claim == null ? "" : claim) ? claim.toUpperCase(Locale.ROOT) : "OTHER";
    }
    @Bean
    @Order(1)
    SecurityFilterChain sheetChain(HttpSecurity http, ObjectMapper mapper,
            @Qualifier("corsConfigurationSource") CorsConfigurationSource cors,
            OfficeJwtProperties properties, Environment environment,
            @Value("${office.jwt.diagnostics-enabled:false}") boolean diagnosticsEnabled,
            @Value("${sheet.max-payload-bytes:10485760}") int maxBytes) throws Exception {
        if (maxBytes < 1 || maxBytes == Integer.MAX_VALUE) {
            throw new IllegalStateException("Invalid Sheet token lifetime or payload limit configuration");
        }
        final int payloadLimit = Math.min(maxBytes, 5 * 1024 * 1024);
        final PublicShareRateLimiter limiter = new PublicShareRateLimiter();
        final javax.crypto.SecretKey verificationKey = properties.verificationKey();
        final String issuer = properties.issuer();
        final String audience = properties.audience();
        final boolean diagnostics = diagnosticsEnabled
                && environment.acceptsProfiles(Profiles.of("office-local", "local", "dev"))
                && !environment.acceptsProfiles(Profiles.of("prod", "production"));
        if (diagnostics) LOG.info("office_jwt chain=sheet configuration={} decodedKeyLength={}",
                verificationKey == null ? "UNAVAILABLE" : "AVAILABLE", verificationKey == null ? 0 : verificationKey.getEncoded().length);
        // Construct locally: a Filter bean would also be registered as a global servlet filter.
        OncePerRequestFilter filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                request.setAttribute("sheetSensitiveRequest", Boolean.TRUE);
                boolean publicShare = request.getRequestURI().matches("/api/sheet/public/[^/]+")
                        && Set.of("GET", "PUT").contains(request.getMethod());
                String suppliedId = request.getHeader(REQUEST_ID);
                String requestId = suppliedId != null && suppliedId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
                        ? suppliedId : UUID.randomUUID().toString();
                response.setHeader(REQUEST_ID, requestId);
                response.setHeader("Cache-Control", "private, no-store");
                if (diagnostics) response.setHeader("X-Office-Security-Chain", "sheet");
                if (publicShare && !limiter.allow(request.getRemoteAddr(), request.getMethod())) {
                    response.setHeader("Retry-After", "60");
                    error(mapper, request, response, 429, "Too many requests");return;
                }
                String header = request.getHeader("Authorization");
                if (!publicShare) try {
                    if (verificationKey == null || issuer.isBlank() || audience.isBlank()) throw new Rejected("CONFIGURATION_UNAVAILABLE");
                    if (header == null || !header.startsWith("Bearer ")) throw new Rejected("MISSING_BEARER");
                    Jws<Claims> jwt = Jwts.parserBuilder().setSigningKey(verificationKey)
                            .requireIssuer(issuer).requireAudience(audience).require("type", "OFFICE").build()
                            .parseClaimsJws(header.substring(7));
                    Claims claims = jwt.getBody();
                    Instant now = Instant.now();
                    if (!"HS256".equals(jwt.getHeader().getAlgorithm())) throw new Rejected("INVALID_ALGORITHM");
                    if (claims.getSubject() == null || claims.getSubject().isBlank() || claims.getSubject().length() > 255) throw new Rejected("INVALID_SUBJECT");
                    if (claims.getIssuedAt() == null) throw new Rejected("MISSING_ISSUED_AT");
                    if (claims.getExpiration() == null) throw new Rejected("MISSING_EXPIRATION");
                    if (!claims.getExpiration().toInstant().isAfter(now)) throw new Rejected("EXPIRED");
                    if (claims.getIssuedAt().toInstant().isAfter(now)) throw new Rejected("FUTURE_ISSUED_AT");
                    if (!claims.getExpiration().after(claims.getIssuedAt()) || claims.getExpiration().toInstant().isAfter(
                            claims.getIssuedAt().toInstant().plusSeconds(OfficeJwtProperties.MAX_TTL_SECONDS))) throw new Rejected("INVALID_LIFETIME");
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(claims.getSubject(), null, List.of()));
                } catch (JwtException | IllegalArgumentException ex) {
                    SecurityContextHolder.clearContext();
                    if (diagnostics) {
                        String reason = category(ex);
                        response.setHeader("X-Office-JWT-Failure", reason);
                        LOG.info("office_jwt chain=sheet requestId={} result={} status=401", requestId, reason);
                    }
                    error(mapper, request, response, 401, "Unauthorized");
                    return;
                }
                if (diagnostics) LOG.info("office_jwt chain=sheet requestId={} result=ACCEPTED", requestId);
                // Bound actual bytes before JSON deserialization, including chunked requests.
                if (Set.of("POST", "PUT", "PATCH").contains(request.getMethod())) {
                    byte[] bytes = request.getInputStream().readNBytes(payloadLimit + 1);
                    if (bytes.length > payloadLimit) {
                        error(mapper, request, response, 413, "Workbook payload too large");
                        return;
                    }
                    chain.doFilter(buffered(request, bytes), response);
                } else {
                    chain.doFilter(request, response);
                }
            }
        };
        return http.securityMatcher("/api/sheet/**")
                .csrf(config -> config.disable())
                .cors(config -> config.configurationSource(cors))
                .formLogin(config -> config.disable())
                .httpBasic(config -> config.disable())
                .logout(config -> config.disable())
                .sessionManagement(config -> config.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(config -> config
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/sheet/public/{token}").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/sheet/public/{token}").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(config -> config
                        .authenticationEntryPoint((request, response, ex) ->
                                error(mapper, request, response, 401, "Unauthorized"))
                        .accessDeniedHandler((request, response, ex) ->
                                error(mapper, request, response, 403, "Forbidden")))
                .addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private static HttpServletRequest buffered(HttpServletRequest request, byte[] bytes) {
        return new HttpServletRequestWrapper(request) {
            @Override
            public ServletInputStream getInputStream() {
                ByteArrayInputStream input = new ByteArrayInputStream(bytes);
                return new ServletInputStream() {
                    @Override public int read() { return input.read(); }
                    @Override public boolean isFinished() { return input.available() == 0; }
                    @Override public boolean isReady() { return true; }
                    @Override public void setReadListener(ReadListener listener) {
                        throw new UnsupportedOperationException();
                    }
                };
            }
        };
    }

    private static void error(ObjectMapper mapper, HttpServletRequest request,
                              HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(),
                WorkbookExceptionHandler.body(status, message, request.getRequestURI()));
    }
}
