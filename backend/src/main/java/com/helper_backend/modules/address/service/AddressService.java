package com.helper_backend.modules.address.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.address.dto.AddressRequest;

@Service
@Transactional
public class AddressService {

	private static final int MAX_PER_USER = 20;

	private final Db db;

	public AddressService(Db db) {
		this.db = db;
	}

	public List<Map<String, Object>> list(UUID userId) {
		return db.json("SELECT id, label, line1, line2, latitude, longitude, selected FROM addresses "
				+ "WHERE user_id = ? AND deleted_at IS NULL ORDER BY created_at, id", userId);
	}

	public List<Map<String, Object>> add(UUID userId, AddressRequest r) {
		lock(userId);
		if (db.count("SELECT count(*) FROM addresses WHERE user_id = ? AND deleted_at IS NULL", userId) >= MAX_PER_USER) {
			throw new ApiException(ErrorCode.INVALID_STATE, "You can save up to " + MAX_PER_USER + " addresses");
		}
		clearSelection(userId);
		db.update("INSERT INTO addresses (user_id, label, line1, line2, latitude, longitude, selected) "
				+ "VALUES (?, ?, ?, ?, ?, ?, true)", userId, r.label().trim(), r.line1().trim(), r.line2().trim(),
				r.latitude(), r.longitude());
		return list(userId);
	}

	public List<Map<String, Object>> update(UUID userId, UUID id, AddressRequest r) {
		int changed = db.update("UPDATE addresses SET label = ?, line1 = ?, line2 = ?, latitude = ?, longitude = ?, "
				+ "updated_at = now() WHERE id = ? AND user_id = ? AND deleted_at IS NULL", r.label().trim(),
				r.line1().trim(), r.line2().trim(), r.latitude(), r.longitude(), id, userId);
		requireOwned(changed);
		return list(userId);
	}

	public List<Map<String, Object>> select(UUID userId, UUID id) {
		lock(userId);
		owned(userId, id);
		clearSelection(userId);
		db.update("UPDATE addresses SET selected = true, updated_at = now() WHERE id = ?", id);
		return list(userId);
	}

	public List<Map<String, Object>> remove(UUID userId, UUID id) {
		lock(userId);
		Db.Row row = owned(userId, id);
		if (db.count("SELECT count(*) FROM addresses WHERE user_id = ? AND deleted_at IS NULL", userId) <= 1) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Keep at least one address");
		}
		db.update("UPDATE addresses SET deleted_at = now(), selected = false WHERE id = ?", id);
		if (row.bool("selected")) {
			db.update("UPDATE addresses SET selected = true WHERE id = (SELECT id FROM addresses "
					+ "WHERE user_id = ? AND deleted_at IS NULL ORDER BY created_at, id LIMIT 1)", userId);
		}
		return list(userId);
	}

	/** The address a booking is made for: the requested one, otherwise the selected one. */
	public Db.Row forBooking(UUID userId, UUID requested) {
		if (requested != null) {
			return owned(userId, requested);
		}
		return db.find("SELECT * FROM addresses WHERE user_id = ? AND selected AND deleted_at IS NULL", userId)
				.orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "Add an address before booking"));
	}

	private Db.Row owned(UUID userId, UUID id) {
		return db.require("Address", "SELECT * FROM addresses WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
				id, userId);
	}

	/** Serialises address changes per user so only one stays selected. */
	private void lock(UUID userId) {
		db.require("Account", "SELECT id FROM users WHERE id = ? FOR UPDATE", userId);
	}

	private void clearSelection(UUID userId) {
		db.update("UPDATE addresses SET selected = false WHERE user_id = ? AND selected", userId);
	}

	private static void requireOwned(int changed) {
		if (changed == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Address not found");
		}
	}
}
