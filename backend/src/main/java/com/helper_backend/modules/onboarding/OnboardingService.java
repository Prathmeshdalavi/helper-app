package com.helper_backend.modules.onboarding;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.config.VisitProperties;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;

/**
 * The approved onboarding checks. Baby care and elder care always need police verification,
 * references and training. The other checks are recorded now and enforced for going online only when
 * {@code visit.strict-onboarding} is on, because the worker app has no screens for them yet.
 */
@Service
@Transactional
public class OnboardingService {

	private static final int ADULT = 18;

	private final Db db;
	private final Audit audit;
	private final VisitProperties rules;
	private final Clock clock;
	private final Crypto crypto;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public OnboardingService(Db db, Audit audit, VisitProperties rules, Crypto crypto, Clock clock,
			ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.crypto = crypto;
		this.db = db;
		this.audit = audit;
		this.rules = rules;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Map<String, Object> view(UUID expert) {
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ?", expert);
		Db.Row o = row(expert);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("dateOfBirth", o == null ? null : birthDate(o));
		out.put("addressProofVerified", o != null && o.time("address_proof_verified_at") != null);
		out.put("livenessVerified", o != null && o.time("liveness_verified_at") != null);
		out.put("skillAssessed", o != null && o.time("skill_assessed_at") != null);
		out.put("trainingPassed", o != null && current(o.time("training_passed_at")));
		out.put("approved", o != null && current(o.time("approved_at")));
		out.put("references", references(expert));
		out.put("missing", missing(expert));
		out.put("clearedForSensitiveServices", clearedForHighRisk(expert));
		out.put("enforced", configuration.current().get(settings.strictOnboarding));
		return out;
	}

	/** Everything still open before this person meets the full approved standard. */
	@Transactional(readOnly = true)
	public List<String> missing(UUID expert) {
		Db.Row o = row(expert);
		List<String> out = new ArrayList<>();
		if (o == null || birthDate(o) == null) {
			out.add("DATE_OF_BIRTH");
		}
		for (String doc : List.of("aadhaar", "photo")) {
			if (!documentCurrent(expert, doc)) {
				out.add("DOCUMENT_" + doc.toUpperCase(Locale.ROOT));
			}
		}
		if (o == null || o.time("address_proof_verified_at") == null) {
			out.add("ADDRESS_PROOF");
		}
		if (o == null || o.time("liveness_verified_at") == null) {
			out.add("LIVENESS");
		}
		if (o == null || o.time("skill_assessed_at") == null) {
			out.add("SKILL_ASSESSMENT");
		}
		if (o == null || !current(o.time("training_passed_at"))) {
			out.add("TRAINING");
		}
		if (db.count("SELECT count(*) FROM payout_accounts WHERE expert_id = ?", expert) == 0) {
			out.add("BANK_OR_UPI");
		}
		if (db.count("SELECT count(*) FROM emergency_contacts WHERE user_id = ?", expert) < 2) {
			out.add("TWO_EMERGENCY_CONTACTS");
		}
		if (db.count("SELECT count(*) FROM consents WHERE user_id = ? AND document = 'WORKER_AGREEMENT'", expert) == 0) {
			out.add("AGREEMENT");
		}
		if (o == null || !current(o.time("approved_at"))) {
			out.add("APPROVAL");
		}
		return out;
	}

	@Transactional(readOnly = true)
	public boolean clearedForHighRisk(UUID expert) {
		if (!rules.highRiskChecks()) {
			return true;
		}
		Db.Row o = row(expert);
		return o != null && current(o.time("training_passed_at")) && documentCurrent(expert, "police")
				&& db.count("SELECT count(*) FROM expert_references WHERE expert_id = ? AND verified_at IS NOT NULL",
						expert) >= configuration.current().get(settings.minReferences);
	}

	/** Called before an expert goes online. */
	@Transactional(readOnly = true)
	public void requireMayWork(UUID expert) {
		Db.Row o = row(expert);
		if (o != null && birthDate(o) != null && underAge(birthDate(o))) {
			throw new ApiException(ErrorCode.KYC_REQUIRED, "You must be 18 or older to take visits");
		}
		if (configuration.current().get(settings.strictOnboarding) && !missing(expert).isEmpty()) {
			throw new ApiException(ErrorCode.KYC_REQUIRED, "Finish your verification to go online");
		}
	}

	public void dateOfBirth(UUID expert, LocalDate dob) {
		if (underAge(dob) || dob.isBefore(LocalDate.now(clock).minusYears(100))) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("dateOfBirth", "You must be 18 or older"));
		}
		ensure(expert);
		if (db.update("UPDATE expert_onboarding SET date_of_birth_enc = ?, date_of_birth = NULL, updated_at = now() "
				+ "WHERE expert_id = ? AND approved_at IS NULL", crypto.encryptText(dob.toString()), expert) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Approved details can only be changed by support");
		}
	}

	public void addReference(UUID expert, String name, String phone, String relation) {
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		String e164 = PhoneNumbers.toE164(phone);
		if (db.count("SELECT count(*) FROM users WHERE id = ? AND phone_e164 = ?", expert, e164) > 0) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "A reference must be another person");
		}
		if (db.count("SELECT count(*) FROM expert_references WHERE expert_id = ?", expert) >= 5) {
			throw new ApiException(ErrorCode.INVALID_STATE, "You can add up to five references");
		}
		String national = PhoneNumbers.toNational(e164);
		if (references(expert).stream().noneMatch(r -> national.equals(r.get("phone")))) {
			db.update("INSERT INTO expert_references (expert_id, name_enc, phone_enc, relation_enc) VALUES (?, ?, ?, ?)",
					expert, crypto.encryptText(name.trim()), crypto.encryptText(e164),
					crypto.encryptText(relation.trim()));
		}
	}

	public void verifyReference(UUID admin, UUID expert, UUID reference) {
		if (db.update("UPDATE expert_references SET verified_at = now(), verified_by = ? WHERE id = ? AND expert_id = ?",
				admin, reference, expert) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Reference not found");
		}
		audit.record(admin, "REFERENCE_VERIFIED", "expert", expert, null);
	}

	/** Operations records what was checked in person or by a future provider. Null leaves a value as it is. */
	public void record(UUID admin, UUID expert, LocalDate dob, Boolean addressProof, Boolean liveness, Boolean skill,
			Boolean training, Boolean approved) {
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		ensure(expert);
		if (dob != null) {
			db.update("UPDATE expert_onboarding SET date_of_birth_enc = ?, date_of_birth = NULL WHERE expert_id = ?",
					crypto.encryptText(dob.toString()), expert);
		}
		mark(expert, "address_proof_verified_at", addressProof);
		mark(expert, "liveness_verified_at", liveness);
		mark(expert, "skill_assessed_at", skill);
		mark(expert, "training_passed_at", training);
		if (Boolean.TRUE.equals(approved)) {
			List<String> open = new ArrayList<>(missing(expert));
			open.remove("APPROVAL");
			if (!open.isEmpty() || underAge(birthDate(row(expert)))) {
				throw new ApiException(ErrorCode.INVALID_STATE, "Still missing: " + String.join(", ", open));
			}
		}
		if (approved != null) {
			db.update("UPDATE expert_onboarding SET approved_at = ?, approved_by = ? WHERE expert_id = ?",
					approved ? clock.instant() : null, approved ? admin : null, expert);
		}
		db.update("UPDATE expert_onboarding SET updated_at = now() WHERE expert_id = ?", expert);
		audit.record(admin, "ONBOARDING_RECORDED", "expert", expert, "approved=" + approved);
	}

	/** Verified documents older than eleven months, for the yearly re-check. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> reverificationDue() {
		return db.json("SELECT expert_id AS \"expertId\", doc_type AS \"item\", reviewed_at AS \"checkedAt\" "
				+ "FROM kyc_documents WHERE status = 'verified' AND reviewed_at < ? ORDER BY reviewed_at LIMIT 200",
				clock.instant().minus(validFor().minusDays(30)));
	}

	private void mark(UUID expert, String column, Boolean value) {
		if (value != null) {
			db.update("UPDATE expert_onboarding SET " + column + " = ? WHERE expert_id = ?",
					value ? clock.instant() : null, expert);
		}
	}

	private LocalDate birthDate(Db.Row o) {
		return o.str("date_of_birth_enc") == null ? o.date("date_of_birth")
				: LocalDate.parse(crypto.decryptText(o.str("date_of_birth_enc")));
	}

	private List<Map<String, Object>> references(UUID expert) {
		return db.rows("SELECT * FROM expert_references WHERE expert_id = ? ORDER BY created_at", expert).stream()
				.map(r -> {
					Map<String, Object> out = new LinkedHashMap<>();
					out.put("id", r.uuid("id"));
					out.put("name", crypto.reveal(r.str("name_enc"), r.str("name")));
					out.put("phone", PhoneNumbers.toNational(crypto.reveal(r.str("phone_enc"), r.str("phone_e164"))));
					out.put("relation", crypto.reveal(r.str("relation_enc"), r.str("relation")));
					out.put("verified", r.time("verified_at") != null);
					return out;
				}).toList();
	}

	private void ensure(UUID expert) {
		db.update("INSERT INTO expert_onboarding (expert_id) VALUES (?) ON CONFLICT DO NOTHING", expert);
	}

	private Db.Row row(UUID expert) {
		return db.find("SELECT * FROM expert_onboarding WHERE expert_id = ?", expert).orElse(null);
	}

	private Duration validFor() {
		return Duration.ofDays(configuration.current().get(settings.documentValidDays));
	}

	private boolean documentCurrent(UUID expert, String type) {
		return db.count("SELECT count(*) FROM kyc_documents WHERE expert_id = ? AND doc_type = ? "
				+ "AND status = 'verified' AND reviewed_at > ?", expert, type, clock.instant().minus(validFor())) > 0;
	}

	private boolean current(Instant checked) {
		return checked != null && checked.isAfter(clock.instant().minus(validFor()));
	}

	private boolean underAge(LocalDate dob) {
		return dob == null || Period.between(dob, LocalDate.now(clock)).getYears() < ADULT;
	}
}
