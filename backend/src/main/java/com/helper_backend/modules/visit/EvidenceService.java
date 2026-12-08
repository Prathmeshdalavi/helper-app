package com.helper_backend.modules.visit;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.storage.FileStore;
import com.helper_backend.common.util.Hashes;
import com.helper_backend.config.Geo;

import tools.jackson.databind.ObjectMapper;

/**
 * Evidence for no-show reports. The snapshot is built only from what the server already holds, so a
 * reporter cannot write it. Photos are optional and are not proof by themselves. Nothing here decides
 * a case or moves money: making evidence a condition of a charge is a business rule not yet approved.
 */
@Service
@Transactional
public class EvidenceService {

	private static final int MAX_PHOTOS = 3;
	private static final Duration UPLOAD_WINDOW = Duration.ofHours(24);

	private final Db db;
	private final Crypto crypto;
	private final FileStore files;
	private final Audit audit;
	private final ObjectMapper json;
	private final Clock clock;

	public EvidenceService(Db db, Crypto crypto, FileStore files, Audit audit, ObjectMapper json, Clock clock) {
		this.db = db;
		this.crypto = crypto;
		this.files = files;
		this.audit = audit;
		this.json = json;
		this.clock = clock;
	}

	/** "booking" is the locked row as it was when the report was made. */
	public void snapshot(Db.Row booking, String kind, UUID reporter) {
		UUID id = booking.uuid("id");
		UUID expert = booking.uuid("expert_id");
		Db.Row e = db.require("Expert", "SELECT latitude, longitude, location_at FROM experts WHERE user_id = ?", expert);
		Map<String, Object> facts = new LinkedHashMap<>();
		facts.put("reportedAt", clock.instant().toString());
		facts.put("bookingStatus", booking.str("status"));
		facts.put("startAt", text(booking.time("start_at")));
		facts.put("assignedAt", text(booking.time("assigned_at")));
		facts.put("arrivedAt", text(booking.time("arrived_at")));
		facts.put("expertLatitude", e.get("latitude"));
		facts.put("expertLongitude", e.get("longitude"));
		facts.put("expertLocationAt", text(e.time("location_at")));
		if (e.get("latitude") != null && e.get("longitude") != null && booking.get("latitude") != null
				&& booking.get("longitude") != null) {
			facts.put("metresFromAddress", Math.round(1000 * Geo.distanceKm(e.dbl("latitude"), e.dbl("longitude"),
					booking.dbl("latitude"), booking.dbl("longitude"))));
		}
		facts.put("chatMessagesFromExpert",
				db.count("SELECT count(*) FROM chat_messages WHERE booking_id = ? AND sender_id = ?", id, expert));
		facts.put("chatMessagesFromCustomer", db.count(
				"SELECT count(*) FROM chat_messages WHERE booking_id = ? AND sender_id = ?", id,
				booking.uuid("customer_id")));
		String details = json.writeValueAsString(facts);
		db.update("INSERT INTO incident_evidence (incident_id, submitted_by, kind, details_enc, sha256) "
				+ "VALUES (?, ?, 'SNAPSHOT', ?, ?)", incident(id, kind, reporter), reporter,
				crypto.encryptText(details), Hashes.sha256Hex(details));
	}

	/** Only the person who made the report, and only soon after it. */
	public void addPhoto(UUID reporter, UUID bookingId, String kind, MultipartFile photo) {
		UUID incident = incident(bookingId, kind, reporter);
		// Locking the incident keeps the photo limit true under parallel uploads.
		Db.Row i = db.require("Report", "SELECT created_at FROM booking_incidents WHERE id = ? FOR UPDATE", incident);
		if (clock.instant().isAfter(i.time("created_at").plus(UPLOAD_WINDOW))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Photos can be added for one day after the report");
		}
		if (db.count("SELECT count(*) FROM incident_evidence WHERE incident_id = ? AND kind = 'PHOTO'", incident)
				>= MAX_PHOTOS) {
			throw new ApiException(ErrorCode.INVALID_STATE, "You can add up to three photos");
		}
		UUID file = files.save(reporter, "EVIDENCE", photo);
		db.update("INSERT INTO incident_evidence (incident_id, submitted_by, kind, file_id, sha256) "
				+ "SELECT ?, ?, 'PHOTO', id, sha256 FROM stored_files WHERE id = ?", incident, reporter, file);
	}

	public List<Map<String, Object>> forAdmin(UUID admin, UUID incident) {
		audit.record(admin, "EVIDENCE_VIEWED", "incident", incident, null);
		return db.rows("SELECT * FROM incident_evidence WHERE incident_id = ? ORDER BY created_at", incident).stream()
				.map(r -> {
					Map<String, Object> out = new LinkedHashMap<>();
					out.put("id", r.uuid("id"));
					out.put("kind", r.str("kind"));
					out.put("submittedBy", r.uuid("submitted_by"));
					out.put("createdAt", r.time("created_at"));
					out.put("sha256", r.str("sha256"));
					String details = crypto.decryptText(r.str("details_enc"));
					if (details != null) {
						out.put("details", json.readValue(details, Map.class));
						out.put("intact", Hashes.sha256Hex(details).equals(r.str("sha256")));
					}
					return out;
				}).toList();
	}

	public FileStore.StoredFile photoForAdmin(UUID admin, UUID incident, UUID evidence) {
		Db.Row row = db.require("Photo", "SELECT file_id FROM incident_evidence WHERE id = ? AND incident_id = ? "
				+ "AND kind = 'PHOTO'", evidence, incident);
		audit.record(admin, "EVIDENCE_PHOTO_VIEWED", "incident", incident, null);
		return files.read(row.uuid("file_id"));
	}

	private UUID incident(UUID booking, String kind, UUID reporter) {
		return db.require("Report", "SELECT id FROM booking_incidents WHERE booking_id = ? AND kind = ? "
				+ "AND reported_by = ? ORDER BY created_at DESC LIMIT 1", booking, kind, reporter).uuid("id");
	}

	private static String text(Object value) {
		return value == null ? null : value.toString();
	}
}
