package com.binhlaig.pos;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

// Never start Flyway against the application's default datasource during mvn test.
// This whole-application smoke test requires a dedicated disposable database.
@EnabledIfEnvironmentVariable(named="APPLICATION_TEST_URL", matches="jdbc:postgresql://[^/]+/pos_application_test")
@SpringBootTest(properties={
        "spring.datasource.url=${APPLICATION_TEST_URL}",
        "spring.datasource.username=${APPLICATION_TEST_USER:postgres}",
        "spring.datasource.password=${APPLICATION_TEST_PASSWORD:}",
        "app.admin.bootstrap-enabled=false"
})
class PosApplicationTests {

	@Test
	void contextLoads() {
	}

}
