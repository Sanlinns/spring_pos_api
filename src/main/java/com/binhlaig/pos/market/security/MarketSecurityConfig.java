package com.binhlaig.pos.market.security;

import com.binhlaig.pos.market.config.MarketSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

@Configuration
public class MarketSecurityConfig {
    @Bean @Order(2)
    SecurityFilterChain marketBridgeChain(HttpSecurity http, MarketTokenVerifier verifier,
            MarketSettings settings, ObjectMapper mapper) throws Exception {
        // Local filter only; never register bridge authentication as a servlet filter.
        OncePerRequestFilter filter=new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                    throws IOException,ServletException {
                res.setHeader("Cache-Control","private, no-store");
                try {
                    settings.requireAvailable();
                    String path=req.getRequestURI().substring(req.getContextPath().length());
                    String scope=path.startsWith("/api/market/customer/") ? "customer" : "catalog";
                    if (!(scope.equals("catalog") && req.getMethod().equals("GET"))
                            && !(scope.equals("customer") && path.equals("/api/market/customer/me") && req.getMethod().equals("POST"))) {
                        error(mapper,res,405,"METHOD_NOT_ALLOWED","Method not allowed"); return;
                    }
                    String header=req.getHeader("Authorization");
                    if (header==null || !header.startsWith("Bearer ")) throw new IllegalArgumentException();
                    MarketIdentity identity=verifier.verify(header.substring(7),scope);
                    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(identity,null,List.of()));
                } catch (ResponseStatusException ex) {
                    error(mapper,res,503,"MARKET_UNAVAILABLE","Market unavailable"); return;
                } catch (JwtException | IllegalArgumentException ex) {
                    SecurityContextHolder.clearContext();
                    error(mapper,res,401,"UNAUTHORIZED","Invalid Market assertion"); return;
                }
                chain.doFilter(req,res);
            }
        };
        return http.securityMatcher("/api/market/customer/**","/api/market/shops/**")
                .csrf(c->c.disable()).cors(c->c.disable()).formLogin(c->c.disable()).httpBasic(c->c.disable())
                .logout(c->c.disable()).sessionManagement(c->c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(c->c.anyRequest().authenticated())
                .exceptionHandling(c->c.authenticationEntryPoint((req,res,ex)->error(mapper,res,401,"UNAUTHORIZED","Authentication required")))
                .addFilterBefore(filter,UsernamePasswordAuthenticationFilter.class).build();
    }
    public static void error(ObjectMapper mapper,HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(),Map.of("status",status,"code",code,"message",message));
    }
}
