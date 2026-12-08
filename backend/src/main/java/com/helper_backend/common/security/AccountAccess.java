package com.helper_backend.common.security;

import java.util.Collection;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;

/**
 * Whether an account may still act, read from the database each time so that blocking, suspension and
 * deletion take effect on the next request instead of when the access token expires.
 */
@Component
public class AccountAccess {

	public enum State {
		ACTIVE,
		/** Blocked, deleted or unknown: the sign-in itself is over. */
		CLOSED,
		/** A suspended expert using the expert app. */
		SUSPENDED
	}

	private final Db db;

	public AccountAccess(Db db) {
		this.db = db;
	}

	public State of(UUID user, Collection<String> roles) {
		Db.Row row = db.find("SELECT u.status, e.status AS expert_status FROM users u "
				+ "LEFT JOIN experts e ON e.user_id = u.id WHERE u.id = ?", user).orElse(null);
		if (row == null || !"ACTIVE".equals(row.str("status"))) {
			return State.CLOSED;
		}
		return roles.contains("HELPER") && "SUSPENDED".equals(row.str("expert_status")) ? State.SUSPENDED
				: State.ACTIVE;
	}
}
