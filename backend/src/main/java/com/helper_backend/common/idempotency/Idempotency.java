package com.helper_backend.common.idempotency;

import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.util.Hashes;

import tools.jackson.databind.ObjectMapper;

/**
 * Makes money and order requests safe to retry. The key row is inserted in the same transaction as
 * the work: a concurrent duplicate waits on the unique index, then replays the committed response.
 * A failed request rolls the key back, so it can be retried.
 */
@Service
public class Idempotency {

	private final Db db;
	private final ObjectMapper json;

	public Idempotency(Db db, ObjectMapper json) {
		this.db = db;
		this.json = json;
	}

	@Transactional
	public Object run(UUID userId, String scope, String key, Object request, Supplier<?> work) {
		if (key == null || key.isBlank() || key.length() > 80) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED,
					"Send an Idempotency-Key header (up to 80 characters) with this request");
		}
		String hash = Hashes.sha256Hex(json.writeValueAsString(request));
		int inserted = db.update("INSERT INTO idempotency_keys (user_id, scope, idem_key, request_hash) "
				+ "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING", userId, scope, key, hash);
		if (inserted == 0) {
			Db.Row existing = db.require("Request",
					"SELECT request_hash, response FROM idempotency_keys WHERE user_id = ? AND scope = ? AND idem_key = ?",
					userId, scope, key);
			if (!existing.str("request_hash").equals(hash)) {
				throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT,
						"This Idempotency-Key was already used for a different request");
			}
			return json.readValue(existing.str("response"), Object.class);
		}
		Object result = work.get();
		db.update("UPDATE idempotency_keys SET response = ? WHERE user_id = ? AND scope = ? AND idem_key = ?",
				json.writeValueAsString(result), userId, scope, key);
		return result;
	}
}
