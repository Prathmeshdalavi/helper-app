package com.helper_backend.common.audit;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;

/** Append-only record of security and money relevant actions. Never pass secrets or phone numbers. */
@Component
public class Audit {

	private static final Logger log = LoggerFactory.getLogger("audit");

	private final Db db;

	public Audit(Db db) {
		this.db = db;
	}

	public void record(UUID actor, String action, String entityType, Object entityId, String detail) {
		db.update("INSERT INTO audit_log (actor_id, action, entity_type, entity_id, detail) VALUES (?, ?, ?, ?, ?)",
				actor, action, entityType, entityId == null ? null : entityId.toString(), detail);
		log.info("action={} entity={} id={} actor={}", action, entityType, entityId, actor);
	}
}
