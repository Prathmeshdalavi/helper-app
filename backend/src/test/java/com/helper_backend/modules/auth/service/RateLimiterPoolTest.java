package com.helper_backend.modules.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.helper_backend.IntegrationTestSupport;
import com.zaxxer.hikari.HikariDataSource;

/** The limiter's own pool must connect exactly as the main one does, and not depend on it. */
class RateLimiterPoolTest extends IntegrationTestSupport {

	@Test
	void theOwnPoolKeepsDriverPropertiesAndWorksWhileTheMainPoolIsFull() throws Exception {
		String name = "pool-probe-" + UUID.randomUUID().toString().substring(0, 8);
		try (HikariDataSource main = new HikariDataSource()) {
			main.setJdbcUrl(System.getenv("TEST_DB_URL"));
			main.setUsername(System.getenv("TEST_DB_USER"));
			main.setPassword(System.getenv("TEST_DB_PASSWORD"));
			main.setMaximumPoolSize(1);
			main.setConnectionTimeout(2000);
			// A managed database (Cloud SQL's socket factory, TLS) is often configured this way.
			main.addDataSourceProperty("ApplicationName", name);

			try (Connection held = main.getConnection(); Statement query = held.createStatement()) {
				RateLimiter limiter = new RateLimiter(main, Clock.systemUTC(), 2);
				try {
					limiter.hit("probe", name, 5, Duration.ofMinutes(1));
					try (ResultSet found = query
							.executeQuery("select count(*) from pg_stat_activity where application_name = '" + name + "'")) {
						found.next();
						assertThat(found.getInt(1)).as("main connection plus at most two of the limiter")
								.isBetween(2, 3);
					}
				} finally {
					limiter.close();
				}
			}
		}
	}
}
