package com.helper_backend.modules.admin.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.helper.service.ExpertService;

/** Dashboard figures, money reports and the customer and worker overviews. Reads only. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class InsightService {

	private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
	private static final String DAY = "(%s AT TIME ZONE 'Asia/Kolkata')::date";

	private final Db db;
	private final ExpertService experts;
	private final Clock clock;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public InsightService(Db db, ExpertService experts, Clock clock, ConfigurationService configuration,
			SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.db = db;
		this.experts = experts;
		this.clock = clock;
	}

	private record Range(LocalDate from, LocalDate to, Instant start, Instant end) {
	}

	/** Defaults to the last 30 days; at most a year, to keep the queries bounded. */
	private Range range(LocalDate from, LocalDate to) {
		LocalDate last = to == null ? LocalDate.ofInstant(clock.instant(), INDIA) : to;
		LocalDate first = from == null ? last.minusDays(29) : from;
		if (first.isAfter(last) || first.isBefore(last.minusDays(366))) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("from", "Choose a range of up to one year"));
		}
		return new Range(first, last, first.atStartOfDay(INDIA).toInstant(),
				last.plusDays(1).atStartOfDay(INDIA).toInstant());
	}

	public Map<String, Object> dashboard(LocalDate from, LocalDate to, boolean money) {
		Range r = range(from, to);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("from", r.from());
		out.put("to", r.to());
		out.put("bookingsByStatus", db.json("SELECT status AS \"status\", count(*) AS \"count\" FROM bookings "
				+ "WHERE created_at >= ? AND created_at < ? GROUP BY status ORDER BY status", r.start(), r.end()));
		out.put("newCustomers", db.count("SELECT count(*) FROM users WHERE role = 'CUSTOMER' AND created_at >= ? "
				+ "AND created_at < ?", r.start(), r.end()));
		out.put("newWorkers", db.count("SELECT count(*) FROM experts WHERE created_at >= ? AND created_at < ?",
				r.start(), r.end()));
		Map<String, Object> now = new LinkedHashMap<>();
		now.put("workersOnline", db.count("SELECT count(*) FROM experts WHERE online AND status = 'ACTIVE'"));
		now.put("documentsInReview", db.count("SELECT count(*) FROM kyc_documents WHERE status = 'inReview'"));
		now.put("openComplaints", db.count("SELECT count(*) FROM complaints WHERE status = 'OPEN'"));
		now.put("openSafetyEvents", db.count("SELECT count(*) FROM safety_events WHERE resolved_at IS NULL"));
		now.put("openIncidents", db.count("SELECT count(*) FROM booking_incidents WHERE resolved_at IS NULL"));
		now.put("waitingForExpert", db.count("SELECT count(*) FROM bookings WHERE status = 'CONFIRMED'"));
		ConfigSnapshot config = configuration.current();
		Instant moment = clock.instant();
		Instant escalated = moment.minusSeconds(3600L * config.get(settings.escalationHours));
		now.put("complaintsPastEscalation", db.count("SELECT count(*) FROM complaints WHERE status = 'OPEN' "
				+ "AND created_at < ?", escalated));
		now.put("safetyEventsPastEscalation", db.count("SELECT count(*) FROM safety_events WHERE resolved_at IS NULL "
				+ "AND created_at < ?", escalated));
		now.put("lateArrivals", db.count("SELECT count(*) FROM bookings WHERE status = 'ASSIGNED' "
				+ "AND greatest(assigned_at, start_at) < ?",
				moment.minusSeconds(60L * config.get(settings.arrivalTargetMinutes))));
		now.put("workersBelowRating", db.count("SELECT count(*) FROM (SELECT b.expert_id FROM booking_ratings r "
				+ "JOIN bookings b ON b.id = r.booking_id GROUP BY b.expert_id HAVING avg(r.stars) * 10 < ?) low",
				config.get(settings.ratingReviewTenths)));
		Instant reviewedFrom = moment.minus(Duration.ofDays(config.get(settings.documentValidDays)));
		now.put("documentsExpiringSoon", db.count("SELECT count(*) FROM kyc_documents WHERE status = 'verified' "
				+ "AND reviewed_at > ? AND reviewed_at <= ?", reviewedFrom,
				reviewedFrom.plus(Duration.ofDays(config.get(settings.documentExpiryReminderDays)))));
		out.put("now", now);
		out.put("daily", db.json("SELECT " + DAY.formatted("created_at") + " AS \"day\", count(*) AS \"bookings\", "
				+ "count(*) FILTER (WHERE status = 'COMPLETED') AS \"completed\", "
				+ "count(*) FILTER (WHERE status = 'CANCELLED') AS \"cancelled\" FROM bookings "
				+ "WHERE created_at >= ? AND created_at < ? GROUP BY 1 ORDER BY 1", r.start(), r.end()));
		if (money) {
			out.put("money", db.require("Totals", "SELECT "
					+ "coalesce(sum(total_paise + extra_paise), 0)::bigint AS \"completedValuePaise\", "
					+ "coalesce(sum(platform_fee_paise), 0)::bigint AS \"platformFeesPaise\", "
					+ "coalesce(sum(tax_paise), 0)::bigint AS \"taxPaise\", "
					+ "coalesce(sum(discount_paise), 0)::bigint AS \"discountsPaise\", "
					+ "coalesce(sum(expert_pay_paise), 0)::bigint AS \"workerPayPaise\", "
					+ "coalesce(sum(total_paise + extra_paise - tax_paise - coalesce(expert_pay_paise, 0)), 0)::bigint "
					+ "AS \"platformRevenuePaise\" FROM bookings WHERE status = 'COMPLETED' AND completed_at >= ? "
					+ "AND completed_at < ?", r.start(), r.end()).toJson());
			out.put("payoutsWaiting", db.require("Payouts", "SELECT count(*) AS \"count\", "
					+ "coalesce(sum(amount_paise), 0)::bigint AS \"amountPaise\" FROM payouts "
					+ "WHERE status = 'processing'").toJson());
		}
		return out;
	}

	public List<Map<String, Object>> report(String name, LocalDate from, LocalDate to) {
		Range r = range(from, to);
		String completed = " FROM bookings WHERE status = 'COMPLETED' AND completed_at >= ? AND completed_at < ?";
		String sums = "count(*) AS \"visits\", sum(total_paise + extra_paise)::bigint AS \"customerPaidPaise\", "
				+ "sum(discount_paise)::bigint AS \"discountsPaise\", sum(tax_paise)::bigint AS \"taxPaise\", "
				+ "sum(coalesce(expert_pay_paise, 0))::bigint AS \"workerPayPaise\", "
				+ "sum(total_paise + extra_paise - tax_paise - coalesce(expert_pay_paise, 0))::bigint "
				+ "AS \"platformRevenuePaise\"";
		return switch (name) {
			case "revenue-by-day" -> db.json("SELECT " + DAY.formatted("completed_at") + " AS \"day\", " + sums
					+ completed + " GROUP BY 1 ORDER BY 1", r.start(), r.end());
			case "revenue-by-service" -> db.json("SELECT service_title AS \"service\", " + sums + completed
					+ " GROUP BY 1 ORDER BY 1", r.start(), r.end());
			case "worker-earnings" -> db.json("SELECT e.code AS \"code\", x.type AS \"type\", count(*) AS \"entries\", "
					+ "sum(x.amount_paise)::bigint AS \"amountPaise\" FROM earning_entries x "
					+ "JOIN experts e ON e.user_id = x.expert_id WHERE x.occurred_on BETWEEN ? AND ? "
					+ "GROUP BY e.code, x.type ORDER BY e.code, x.type", r.from(), r.to());
			// What was recorded as tax on completed visits. It is not a tax invoice or a return.
			case "tax" -> db.json("SELECT to_char(completed_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM') AS \"month\", "
					+ "count(*) AS \"visits\", sum(service_paise + platform_fee_paise + travel_paise)::bigint "
					+ "AS \"taxableValuePaise\", sum(tax_paise)::bigint AS \"taxPaise\"" + completed
					+ " GROUP BY 1 ORDER BY 1", r.start(), r.end());
			case "refunds" -> db.json("SELECT " + DAY.formatted("created_at") + " AS \"day\", destination "
					+ "AS \"destination\", status AS \"status\", count(*) AS \"refunds\", "
					+ "sum(amount_paise)::bigint AS \"amountPaise\" FROM refunds WHERE created_at >= ? "
					+ "AND created_at < ? GROUP BY 1, 2, 3 ORDER BY 1, 2, 3", r.start(), r.end());
			case "reconciliation" -> reconciliation(r);
			default -> throw new ApiException(ErrorCode.NOT_FOUND, "Report not found");
		};
	}

	/** Each line counts records that disagree; zero everywhere means the books and records match. */
	private List<Map<String, Object>> reconciliation(Range r) {
		return List.of(
				check("Ledger debits equal credits (all time)", "SELECT CASE WHEN coalesce(sum(debit_paise), 0) = "
						+ "coalesce(sum(credit_paise), 0) THEN 0 ELSE 1 END FROM ledger_lines"),
				check("Gateway payments without a ledger entry", "SELECT count(*) FROM payments p "
						+ "WHERE p.status = 'SUCCEEDED' AND p.method <> 'WALLET' AND p.created_at >= ? AND p.created_at < ? "
						+ "AND NOT EXISTS (SELECT 1 FROM ledger_journals j WHERE j.event_key = 'payment:' || p.id)",
						r.start(), r.end()),
				check("Completed visits without a ledger entry", "SELECT count(*) FROM bookings b "
						+ "WHERE b.status = 'COMPLETED' AND b.completed_at >= ? AND b.completed_at < ? "
						+ "AND NOT EXISTS (SELECT 1 FROM ledger_journals j WHERE j.event_key = 'visit:' || b.id)",
						r.start(), r.end()),
				check("Paid payouts without a ledger entry", "SELECT count(*) FROM payouts p WHERE p.status = 'paid' "
						+ "AND p.created_at >= ? AND p.created_at < ? AND NOT EXISTS (SELECT 1 FROM ledger_journals j "
						+ "WHERE j.event_key = 'payout:' || p.id)", r.start(), r.end()),
				check("Wallets whose balance differs from their entries (all time)", "SELECT count(*) FROM wallets w "
						+ "WHERE w.cash_paise + w.bonus_paise <> coalesce((SELECT sum(e.amount_paise) "
						+ "FROM wallet_entries e WHERE e.user_id = w.user_id), 0)"),
				check("Refunds still waiting at the gateway (all time)",
						"SELECT count(*) FROM refunds WHERE status = 'PENDING'"));
	}

	private Map<String, Object> check(String name, String sql, Object... args) {
		long found = db.count(sql, args);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("check", name);
		out.put("mismatches", found);
		out.put("ok", found == 0);
		return out;
	}

	public Map<String, Object> customer(UUID id) {
		Map<String, Object> out = new LinkedHashMap<>(db.require("Customer", "SELECT u.id AS \"id\", "
				+ "u.full_name AS \"name\", '******' || right(u.phone_e164, 4) AS \"phone\", u.status AS \"status\", "
				+ "u.created_at AS \"createdAt\" FROM users u WHERE u.id = ? AND u.role = 'CUSTOMER'", id).toJson());
		out.put("wallet", db.find("SELECT cash_paise AS \"cashPaise\", bonus_paise AS \"bonusPaise\" FROM wallets "
				+ "WHERE user_id = ?", id).map(Db.Row::toJson).orElse(null));
		out.put("bookingsByStatus", db.json("SELECT status AS \"status\", count(*) AS \"count\" FROM bookings "
				+ "WHERE customer_id = ? GROUP BY status ORDER BY status", id));
		out.put("recentBookings", db.json("SELECT id AS \"id\", code AS \"code\", status AS \"status\", "
				+ "service_title AS \"service\", total_paise AS \"totalPaise\", created_at AS \"createdAt\" "
				+ "FROM bookings WHERE customer_id = ? ORDER BY created_at DESC LIMIT 10", id));
		out.put("complaints", db.count("SELECT count(*) FROM complaints WHERE user_id = ?", id));
		return out;
	}

	public Map<String, Object> worker(UUID id) {
		Map<String, Object> out = new LinkedHashMap<>(db.require("Expert", "SELECT e.user_id AS \"id\", "
				+ "e.code AS \"code\", u.full_name AS \"name\", '******' || right(u.phone_e164, 4) AS \"phone\", "
				+ "e.area AS \"area\", e.status AS \"status\", e.online AS \"online\", e.created_at AS \"createdAt\" "
				+ "FROM experts e JOIN users u ON u.id = e.user_id WHERE e.user_id = ?", id).toJson());
		long coins = experts.coins(id);
		out.put("coins", coins);
		out.put("level", experts.levelFor(coins).name());
		out.put("documents", db.json("SELECT doc_type AS \"type\", status AS \"status\", "
				+ "rejection_reason AS \"rejectionReason\", reviewed_at AS \"reviewedAt\" FROM kyc_documents "
				+ "WHERE expert_id = ? ORDER BY doc_type", id));
		out.put("zones", db.json("SELECT z.id AS \"id\", z.name AS \"name\" FROM expert_zones x "
				+ "JOIN service_zones z ON z.id = x.zone_id WHERE x.expert_id = ? ORDER BY z.name", id));
		out.put("completedVisits", db.count("SELECT count(*) FROM bookings WHERE expert_id = ? "
				+ "AND status = 'COMPLETED'", id));
		out.put("skills", db.rows("SELECT skill FROM expert_skills WHERE expert_id = ? ORDER BY skill", id)
				.stream().map(r -> r.str("skill")).toList());
		out.put("rating", db.require("Rating", "SELECT round(avg(r.stars), 1)::float8 AS \"average\", "
				+ "count(*) AS \"count\" FROM booking_ratings r JOIN bookings b ON b.id = r.booking_id "
				+ "WHERE b.expert_id = ?", id).toJson());
		// The status only: no account number, not even masked, belongs on this page.
		out.put("payoutAccount", db.find("SELECT kind AS \"kind\", verification_status AS \"verificationStatus\", "
				+ "hold_until AS \"holdUntil\" FROM payout_accounts WHERE expert_id = ?", id)
				.map(Db.Row::toJson).orElse(null));
		return out;
	}
}
