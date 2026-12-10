package com.helper_backend.modules.helper.service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.storage.FileStore;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.helper.dto.ExpertRequests;
import com.helper_backend.modules.onboarding.OnboardingService;
import com.helper_backend.config.VisitProperties;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;

/** Expert profile, onboarding, KYC documents and online state. */
@Service
@Transactional
public class ExpertService {

	private static final List<String> DOCS = List.of("aadhaar", "pan", "photo", "police");
	/** PAN only lowers the tax cut; the other three are needed before taking jobs. */
	private static final Set<String> REQUIRED_DOCS = Set.of("aadhaar", "photo", "police");
	private static final int EARLY_START_BEFORE_HOUR = 8;
	private static final int EARLY_START_COINS = 2;

	private final Db db;
	private final FileStore files;
	private final RateLimiter limiter;
	private final ScheduleRules schedule;
	private final Audit audit;
	private final java.time.Clock clock;
	private final OnboardingService onboarding;
	private final VisitProperties visit;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public ExpertService(Db db, FileStore files, RateLimiter limiter, ScheduleRules schedule, Audit audit,
			java.time.Clock clock, OnboardingService onboarding, VisitProperties visit,
			ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.onboarding = onboarding;
		this.visit = visit;
		this.db = db;
		this.files = files;
		this.limiter = limiter;
		this.schedule = schedule;
		this.audit = audit;
		this.clock = clock;
	}

	/** Every expert operation starts here: suspended or blocked accounts stop immediately. */
	public Db.Row require(UUID userId, boolean lock) {
		Db.Row e = db.require("Expert profile", "SELECT e.*, u.full_name, u.phone_e164, u.status AS user_status "
				+ "FROM experts e JOIN users u ON u.id = e.user_id WHERE e.user_id = ?"
				+ (lock ? " FOR UPDATE OF e" : ""), userId);
		if (!"ACTIVE".equals(e.str("status")) || !"ACTIVE".equals(e.str("user_status"))) {
			throw new ApiException(ErrorCode.FORBIDDEN, "This account is unavailable");
		}
		return e;
	}

	public long coins(UUID userId) {
		return db.count("SELECT coalesce(sum(coins), 0) FROM coin_entries WHERE expert_id = ?", userId);
	}

	public ExpertLevel level(UUID userId) {
		return levelFor(coins(userId));
	}

	/** The highest level whose configured coin threshold has been reached. */
	public ExpertLevel levelFor(long coins) {
		ConfigSnapshot config = configuration.current();
		ExpertLevel found = ExpertLevel.SEED;
		for (ExpertLevel level : ExpertLevel.values()) {
			if (coins >= coinsNeeded(config, level)) {
				found = level;
			}
		}
		return found;
	}

	public int coinsNeeded(ConfigSnapshot config, ExpertLevel level) {
		return config.get(settings.levelCoinsNeeded, ConfigContext.GLOBAL.withLevel(level.name()));
	}

	public Map<String, Object> me(UUID userId) {
		Db.Row e = require(userId, false);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", userId);
		out.put("expertId", e.str("code"));
		out.put("phone", PhoneNumbers.toNational(e.str("phone_e164")));
		out.put("name", e.str("full_name") == null ? "" : e.str("full_name"));
		out.put("area", e.str("area") == null ? "" : e.str("area"));
		out.put("language", e.str("language"));
		out.put("skills", db.rows("SELECT skill FROM expert_skills WHERE expert_id = ? ORDER BY skill", userId)
				.stream().map(r -> r.str("skill")).toList());
		out.put("online", e.bool("online"));
		out.put("profileComplete", e.time("profile_completed_at") != null);
		out.put("documents", documents(userId));
		out.put("documentNotes", documentNotes(userId));
		out.put("verified", verified(userId));
		long coins = coins(userId);
		out.put("coins", coins);
		out.put("level", levelFor(coins).label);
		return out;
	}

	public Map<String, Object> saveProfile(UUID userId, ExpertRequests.Profile req) {
		require(userId, true);
		db.update("UPDATE users SET full_name = ?, updated_at = now() WHERE id = ?",
				req.name().trim().replaceAll("\\s+", " "), userId);
		db.update("UPDATE experts SET area = ?, profile_completed_at = coalesce(profile_completed_at, now()), "
				+ "updated_at = now() WHERE user_id = ?", req.area().trim(), userId);
		db.update("DELETE FROM expert_skills WHERE expert_id = ?", userId);
		req.skills().forEach(s -> db.update("INSERT INTO expert_skills (expert_id, skill) VALUES (?, ?)", userId, s));
		return me(userId);
	}

	public Map<String, Object> setLanguage(UUID userId, String language) {
		require(userId, true);
		db.update("UPDATE experts SET language = ?, updated_at = now() WHERE user_id = ?", language, userId);
		return me(userId);
	}

	public Map<String, String> documents(UUID userId) {
		Map<String, String> out = new LinkedHashMap<>();
		DOCS.forEach(d -> out.put(d, "missing"));
		db.rows("SELECT doc_type, status FROM kyc_documents WHERE expert_id = ?", userId)
				// A rejected document has to be uploaded again, which the app shows as missing.
				.forEach(r -> out.put(r.str("doc_type"), "rejected".equals(r.str("status")) ? "missing" : r.str("status")));
		return out;
	}

	/** Why each rejected document was refused, as the administrator wrote it, so the expert knows what to fix. */
	public Map<String, String> documentNotes(UUID userId) {
		Map<String, String> out = new LinkedHashMap<>();
		db.rows("SELECT doc_type, rejection_reason FROM kyc_documents WHERE expert_id = ? AND status = 'rejected' "
				+ "AND rejection_reason IS NOT NULL ORDER BY doc_type", userId)
				.forEach(r -> out.put(r.str("doc_type"), r.str("rejection_reason")));
		return out;
	}

	public boolean verified(UUID userId) {
		Map<String, String> docs = documents(userId);
		// A police certificate stays mandatory for sensitive services whatever this says.
		boolean police = configuration.current().get(settings.policeRequiredForAll);
		return REQUIRED_DOCS.stream().filter(d -> police || !"police".equals(d))
				.allMatch(d -> "verified".equals(docs.get(d)));
	}

	public Map<String, String> uploadDocument(UUID userId, String type, MultipartFile file) {
		require(userId, true);
		if (!DOCS.contains(type)) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Unknown document");
		}
		limiter.hit("kyc", userId.toString(), 20, Duration.ofHours(1));
		if ("verified".equals(documents(userId).get(type))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This document is already verified");
		}
		UUID fileId = files.save(userId, "KYC", file);
		db.update("INSERT INTO kyc_documents (expert_id, doc_type, status, file_id) VALUES (?, ?, 'inReview', ?) "
				+ "ON CONFLICT (expert_id, doc_type) DO UPDATE SET status = 'inReview', file_id = excluded.file_id, "
				+ "rejection_reason = NULL, reviewed_by = NULL, reviewed_at = NULL, updated_at = now()",
				userId, type, fileId);
		audit.record(userId, "KYC_UPLOADED", "expert", userId, type);
		return documents(userId);
	}

	public Map<String, Object> setOnline(UUID userId, boolean online) {
		Db.Row e = require(userId, true);
		if (online) {
			if (configuration.current().get(settings.maintenanceMode)) {
				throw new ApiException(ErrorCode.INVALID_STATE, "We are doing maintenance. Please try again soon.");
			}
			if (e.time("profile_completed_at") == null || !verified(userId)) {
				throw new ApiException(ErrorCode.KYC_REQUIRED,
						"Finish your profile and document verification to go online");
			}
			onboarding.requireMayWork(userId);
			if (db.count("SELECT count(*) FROM leaves WHERE expert_id = ? AND status = 'APPROVED' "
					+ "AND ? BETWEEN from_date AND to_date", userId, schedule.today()) > 0) {
				throw new ApiException(ErrorCode.INVALID_STATE, "You are on leave today");
			}
			int hour = clock.instant().atZone(schedule.zone()).getHour();
			if (hour < EARLY_START_BEFORE_HOUR) {
				db.update("INSERT INTO coin_entries (expert_id, source, coins, earned_on) VALUES (?, 'earlyStart', ?, ?) "
						+ "ON CONFLICT DO NOTHING", userId, EARLY_START_COINS, schedule.today());
			}
		} else {
			db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE expert_id = ? AND status = 'PENDING'", userId);
		}
		db.update("UPDATE experts SET online = ?, updated_at = now() WHERE user_id = ?", online, userId);
		return me(userId);
	}

	public void location(UUID userId, ExpertRequests.Location req) {
		require(userId, true);
		// A rough fix would place the expert wrongly, so it is ignored.
		if (req.accuracyMeters() != null && req.accuracyMeters() > visit.gpsAccuracyMeters()) {
			return;
		}
		db.update("UPDATE experts SET latitude = ?, longitude = ?, location_at = now() WHERE user_id = ?",
				req.latitude(), req.longitude(), userId);
		db.update("INSERT INTO location_history (expert_id, booking_id, latitude, longitude) VALUES (?, "
				+ "(SELECT id FROM bookings WHERE expert_id = ? AND status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS')), "
				+ "?, ?)", userId, userId, req.latitude(), req.longitude());
	}
}
