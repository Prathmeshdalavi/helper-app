package com.helper_backend.modules.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.util.Hashes;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import jakarta.annotation.PreDestroy;

/**
 * Fixed-window limiter backed by PostgreSQL (one atomic upsert per hit), so it is
 * correct across several app instances without extra infrastructure. Each hit commits at
 * once, so a rejected request still counts even if the caller rolls back.
 *
 * <p>It has a small connection pool of its own (DB_RATE_LIMIT_POOL_SIZE). Callers usually hold a transaction, and taking
 * a second connection from the same pool let a burst of requests hold every connection while
 * each waited for one more, which failed all of them.
 */
@Service
public class RateLimiter {

	private static final String UPSERT = "INSERT INTO auth_rate_limits (rl_key, window_start, hits) "
			+ "VALUES (?, ?, 1) ON CONFLICT (rl_key, window_start) "
			+ "DO UPDATE SET hits = auth_rate_limits.hits + 1 RETURNING hits";

	private final JdbcTemplate jdbc;
	private final Clock clock;

	private final HikariDataSource own;

	public RateLimiter(DataSource main, Clock clock, @Value("${platform.db.rate-limit-pool-size:3}") int poolSize)
			throws java.sql.SQLException {
		HikariConfig config = new HikariConfig();
		main.unwrap(HikariDataSource.class).copyStateTo(config);
		config.setPoolName("rate-limit");
		config.setMaximumPoolSize(poolSize);
		config.setMinimumIdle(1);
		config.setAutoCommit(true);
		this.own = new HikariDataSource(config);
		this.jdbc = new JdbcTemplate(own);
		this.clock = clock;
	}

	@PreDestroy
	void close() {
		own.close();
	}

	/** Counts one hit for (scope, identifier); throws 429 once {@code limit} is exceeded. */
	public void hit(String scope, String identifier, int limit, Duration window) {
		Instant now = clock.instant();
		long windowSeconds = window.toSeconds();
		Instant start = Instant.ofEpochSecond(now.getEpochSecond() / windowSeconds * windowSeconds);
		String key = scope + ":" + Hashes.sha256Hex(identifier).substring(0, 32);

		Integer hits = jdbc.queryForObject(UPSERT, Integer.class, key,
				OffsetDateTime.ofInstant(start, ZoneOffset.UTC));

		if (hits != null && hits > limit) {
			long retryAfter = Math.max(1, start.plusSeconds(windowSeconds).getEpochSecond() - now.getEpochSecond());
			throw new ApiException(ErrorCode.RATE_LIMITED, "Too many requests. Please try again later.",
					Map.of("retryAfterSeconds", String.valueOf(retryAfter)));
		}
	}
}
