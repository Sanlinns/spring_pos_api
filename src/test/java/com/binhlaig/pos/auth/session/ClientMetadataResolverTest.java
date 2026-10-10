package com.binhlaig.pos.auth.session;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;

class ClientMetadataResolverTest {
    private final ClientMetadataResolver resolver = new ClientMetadataResolver();
    @Test void usesProxyPriorityAndFirstForwardedAddress() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Real-IP", "192.0.2.3");
        request.addHeader("X-Forwarded-For", "198.51.100.2, 10.0.0.1");
        request.addHeader("CF-Connecting-IP", "203.0.113.1");
        assertThat(resolver.resolve(request).ipAddress()).isEqualTo("203.0.113.1");
        request.removeHeader("CF-Connecting-IP");
        assertThat(resolver.resolve(request).ipAddress()).isEqualTo("198.51.100.2");
        request.removeHeader("X-Forwarded-For");
        assertThat(resolver.resolve(request).ipAddress()).isEqualTo("192.0.2.3");
        request.removeHeader("X-Real-IP");
        assertThat(resolver.resolve(request).ipAddress()).isEqualTo("127.0.0.1");
        assertThat(resolver.resolve(request).city()).isNull();
    }
    @Test void boundsAndSanitizesUntrustedTextAndRejectsInvalidIp() {
        var request = new MockHttpServletRequest();
        request.addHeader("CF-Connecting-IP", "evil.example");
        request.addHeader("User-Agent", "a".repeat(600));
        request.addHeader("X-Geo-City", "Tokyo\r\n");
        assertThat(resolver.resolve(request).ipAddress()).isEqualTo("127.0.0.1");
        assertThat(resolver.resolve(request).userAgent()).hasSize(512);
        assertThat(resolver.resolve(request).city()).isEqualTo("Tokyo");
    }
}
