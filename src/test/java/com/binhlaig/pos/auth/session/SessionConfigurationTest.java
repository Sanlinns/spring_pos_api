package com.binhlaig.pos.auth.session;

import com.binhlaig.pos.auth.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class SessionConfigurationTest {
    @Test void environmentControlsAccessAndSessionTtl() throws Exception {
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test-env", Map.of(
                "APP_JWT_EXPIRATION_MS", "120000", "APP_SESSION_REFRESH_TTL_SECONDS", "3600",
                "APP_JWT_SECRET", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")));
        environment.getPropertySources().addLast(new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).getFirst());
        assertThat(environment.getProperty("app.session.refresh-ttl-seconds", Long.class)).isEqualTo(3600L);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(environment); context.register(JwtService.class); context.refresh();
            var jwt = context.getBean(JwtService.class);
            var token = jwt.generateAdminToken(1L,"admin","SUPER_ADMIN");
            long remaining = jwt.extractExpiration(token).getTime() - System.currentTimeMillis();
            assertThat(remaining).isBetween(118000L,120000L);
        }
    }
    @Test void defaultsAreFifteenMinutesAndEighteenHours() throws Exception {
        var environment = new org.springframework.core.env.AbstractEnvironment() {};
        environment.getPropertySources().addLast(new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).getFirst());
        assertThat(environment.getProperty("app.jwt.expiration-ms", Long.class)).isEqualTo(900000L);
        assertThat(environment.getProperty("app.session.refresh-ttl-seconds", Long.class)).isEqualTo(64800L);
    }
}
