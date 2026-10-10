package com.binhlaig.pos.auth.session;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.security.web.util.matcher.IpAddressMatcher;

@Component
public class ClientMetadataResolver {
    // Restrict backend ingress to trusted proxies that strip/overwrite these headers.
    public ClientMetadata resolve(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String[] candidates = {request.getHeader("CF-Connecting-IP"),
                forwarded == null ? null : forwarded.split(",", -1)[0],
                request.getHeader("X-Real-IP"), request.getRemoteAddr()};
        String ip = null;
        for (String candidate : candidates) {
            if (candidate == null) continue;
            candidate = candidate.trim();
            if (candidate.length() > 45 || !candidate.matches("[0-9a-fA-F:.]+")) continue;
            try { new IpAddressMatcher(candidate); ip = candidate; break; }
            catch (IllegalArgumentException ignored) { /* Try the next source. */ }
        }
        return new ClientMetadata(ip, request.getHeader("CF-IPCountry"), request.getHeader("X-Geo-Region"),
                request.getHeader("X-Geo-City"), request.getHeader("User-Agent"));
    }
}
