package com.helper_backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Uses the test profile, so it can only ever touch the database named by TEST_DB_URL. */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".*test.*")
class HelperBackendApplicationTests {

	@Test
	void contextLoads() {
	}

}
