package com.helper_backend.modules.admin.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;

/**
 * Every admin list in one place: paging, sorting, search, filters and dates over a fixed query per
 * resource. Only the names declared here ever reach the SQL; all values are bound. Phone numbers and
 * email addresses of customers and workers are masked by the queries themselves, so no list or export
 * can contain them. Columns starting with "_" can be searched but are never returned.
 */
@Service
@Transactional(readOnly = true)
public class RecordService {

	public static final int DEFAULT_SIZE = 25;
	public static final int MAX_SIZE = 100;
	public static final int EXPORT_LIMIT = 5000;
	private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
	private static final Pattern ALIAS = Pattern.compile("AS \"(\\w+)\"");
	private static final String UUID_VALUE = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";

	/** @param area the permission needed to read it; see AdminPermissions */
	public record Resource(String area, String sql, List<String> search, List<String> filters, String date,
			String order) {

		List<String> aliases() {
			List<String> out = new ArrayList<>();
			Matcher m = ALIAS.matcher(sql);
			while (m.find()) {
				out.add(m.group(1));
			}
			return out;
		}

		/** The column names as they appear in a response. */
		public List<String> columns() {
			return aliases().stream().filter(a -> !a.startsWith("_")).map(Resource::shown).toList();
		}

		private static String shown(String alias) {
			return alias.endsWith("Paise") ? alias.substring(0, alias.length() - 5) : alias;
		}
	}

	public record Query(int page, int size, String sort, String q, LocalDate from, LocalDate to,
			Map<String, String> filters) {
	}

	private static final String MASKED_PHONE = "'******' || right(u.phone_e164, 4)";
	private static final String MASKED_EMAIL = "left(u.email, 2) || '***@' || split_part(u.email, '@', 2)";

	private static final Map<String, Resource> RESOURCES = new LinkedHashMap<>();

	private static void define(String name, String area, String sql, List<String> search, List<String> filters,
			String date, String order) {
		RESOURCES.put(name, new Resource(area, sql, search, filters, date, order));
	}

	static {
		define("customers", "users", "SELECT u.id AS \"id\", u.full_name AS \"name\", " + MASKED_PHONE
				+ " AS \"phone\", " + MASKED_EMAIL + " AS \"email\", u.status AS \"status\", u.created_at AS \"createdAt\", "
				+ "(SELECT count(*) FROM bookings b WHERE b.customer_id = u.id) AS \"bookings\", "
				+ "right(u.phone_e164, 10) AS \"_phone\" FROM users u WHERE u.role = 'CUSTOMER'",
				List.of("name", "_phone"), List.of("id", "status"), "createdAt", "-createdAt");
		define("workers", "experts", "SELECT e.user_id AS \"id\", e.code AS \"code\", u.full_name AS \"name\", "
				+ MASKED_PHONE + " AS \"phone\", e.area AS \"area\", e.status AS \"status\", e.online AS \"online\", "
				+ "(SELECT count(*) FROM kyc_documents k WHERE k.expert_id = e.user_id AND k.status = 'inReview') "
				+ "AS \"documentsInReview\", e.created_at AS \"createdAt\", right(u.phone_e164, 10) AS \"_phone\" "
				+ "FROM experts e JOIN users u ON u.id = e.user_id",
				List.of("name", "code", "area", "_phone"), List.of("id", "status", "online"), "createdAt", "-createdAt");
		define("bookings", "bookings", "SELECT b.id AS \"id\", b.code AS \"code\", b.kind AS \"kind\", "
				+ "b.status AS \"status\", b.service_title AS \"service\", b.start_at AS \"startAt\", "
				+ "b.minutes AS \"minutes\", b.total_paise AS \"totalPaise\", b.discount_paise AS \"discountPaise\", "
				+ "b.customer_id AS \"customerId\", b.expert_id AS \"expertId\", b.created_at AS \"createdAt\" "
				+ "FROM bookings b", List.of("code", "service"),
				List.of("id", "status", "kind", "service", "customerId", "expertId"), "createdAt", "-createdAt");
		define("payments", "finance", "SELECT p.id AS \"id\", p.user_id AS \"userId\", p.booking_id AS \"bookingId\", "
				+ "p.purpose AS \"purpose\", p.method AS \"method\", p.status AS \"status\", p.provider AS \"provider\", "
				+ "p.amount_paise AS \"amountPaise\", p.created_at AS \"createdAt\" FROM payments p",
				List.of(), List.of("id", "userId", "bookingId", "purpose", "method", "status"), "createdAt", "-createdAt");
		define("refunds", "finance", "SELECT r.id AS \"id\", r.user_id AS \"userId\", r.booking_id AS \"bookingId\", "
				+ "r.payment_id AS \"paymentId\", r.destination AS \"destination\", r.status AS \"status\", "
				+ "r.amount_paise AS \"amountPaise\", r.created_at AS \"createdAt\" FROM refunds r",
				List.of(), List.of("userId", "bookingId", "status", "destination"), "createdAt", "-createdAt");
		define("payouts", "finance", "SELECT p.id AS \"id\", p.expert_id AS \"expertId\", e.code AS \"code\", "
				+ "p.kind AS \"kind\", p.status AS \"status\", p.amount_paise AS \"amountPaise\", "
				+ "p.created_by AS \"createdBy\", p.approved_by AS \"approvedBy\", p.paid_on AS \"paidOn\", "
				+ "p.created_at AS \"createdAt\" FROM payouts p JOIN experts e ON e.user_id = p.expert_id",
				List.of("code"), List.of("expertId", "status", "kind"), "createdAt", "-createdAt");
		define("earnings", "finance", "SELECT x.id AS \"id\", x.expert_id AS \"expertId\", e.code AS \"code\", "
				+ "x.type AS \"type\", x.amount_paise AS \"amountPaise\", x.booking_id AS \"bookingId\", "
				+ "x.occurred_on AS \"day\", x.created_at AS \"createdAt\" FROM earning_entries x "
				+ "JOIN experts e ON e.user_id = x.expert_id",
				List.of("code"), List.of("expertId", "type", "bookingId"), "createdAt", "-createdAt");
		define("ledger", "finance", "SELECT l.id AS \"id\", j.event_type AS \"event\", l.account AS \"account\", "
				+ "l.party_id AS \"partyId\", j.booking_id AS \"bookingId\", l.debit_paise AS \"debitPaise\", "
				+ "l.credit_paise AS \"creditPaise\", j.created_at AS \"createdAt\" FROM ledger_lines l "
				+ "JOIN ledger_journals j ON j.id = l.journal_id",
				List.of(), List.of("event", "account", "partyId", "bookingId"), "createdAt", "-createdAt");
		define("wallet-entries", "finance", "SELECT w.id AS \"id\", w.user_id AS \"userId\", w.title AS \"title\", "
				+ "w.amount_paise AS \"amountPaise\", w.booking_id AS \"bookingId\", w.created_at AS \"createdAt\" "
				+ "FROM wallet_entries w", List.of("title"), List.of("userId", "bookingId"), "createdAt", "-createdAt");
		define("complaints", "support", "SELECT c.id AS \"id\", c.booking_id AS \"bookingId\", c.user_id AS \"userId\", "
				+ "c.category AS \"category\", c.description AS \"description\", c.status AS \"status\", "
				+ "c.resolution AS \"resolution\", c.created_at AS \"createdAt\", c.resolved_at AS \"resolvedAt\" "
				+ "FROM complaints c", List.of("description"), List.of("status", "category", "userId", "bookingId"),
				"createdAt", "-createdAt");
		define("safety-events", "safety", "SELECT s.id AS \"id\", s.expert_id AS \"expertId\", e.code AS \"code\", "
				+ "s.kind AS \"kind\", s.reason AS \"reason\", s.booking_id AS \"bookingId\", "
				+ "s.resolved_at IS NOT NULL AS \"resolved\", s.created_at AS \"createdAt\" FROM safety_events s "
				+ "JOIN experts e ON e.user_id = s.expert_id",
				List.of("code", "reason"), List.of("kind", "resolved", "expertId", "bookingId"), "createdAt",
				"-createdAt");
		define("incidents", "safety", "SELECT i.id AS \"id\", i.booking_id AS \"bookingId\", i.expert_id AS \"expertId\", "
				+ "i.kind AS \"kind\", i.note AS \"note\", i.resolved_at IS NOT NULL AS \"resolved\", "
				+ "i.created_at AS \"createdAt\" FROM booking_incidents i",
				List.of("note"), List.of("kind", "resolved", "bookingId", "expertId"), "createdAt", "-createdAt");
		define("coupons", "coupons", "SELECT c.code AS \"code\", c.percent AS \"percent\", c.flat_paise AS \"flatPaise\", "
				+ "c.max_discount_paise AS \"maxDiscountPaise\", c.min_service_paise AS \"minServicePaise\", "
				+ "c.first_booking_only AS \"firstBookingOnly\", c.per_user_limit AS \"perUserLimit\", "
				+ "c.total_limit AS \"totalLimit\", c.starts_at AS \"startsAt\", c.ends_at AS \"endsAt\", "
				+ "c.active AS \"active\", c.advertised AS \"advertised\", (SELECT count(*) FROM coupon_redemptions r WHERE r.coupon_code = c.code) "
				+ "AS \"redemptions\" FROM coupons c", List.of("code"), List.of("active"), "startsAt", "code");
		define("coupon-redemptions", "coupons", "SELECT r.booking_id AS \"bookingId\", r.coupon_code AS \"code\", "
				+ "r.user_id AS \"userId\", r.discount_paise AS \"discountPaise\", r.created_at AS \"createdAt\" "
				+ "FROM coupon_redemptions r", List.of("code"), List.of("code", "userId"), "createdAt", "-createdAt");
		define("zones", "zones", "SELECT z.id AS \"id\", z.name AS \"name\", z.city AS \"city\", "
				+ "z.radius_km AS \"radiusKm\", z.active AS \"active\", z.boundary_status AS \"boundaryStatus\", "
				+ "z.created_at AS \"createdAt\" FROM service_zones z",
				List.of("name", "city"), List.of("city", "active", "boundaryStatus"), "createdAt", "name");
		define("waitlist", "zones", "SELECT w.user_id AS \"userId\", w.latitude AS \"latitude\", "
				+ "w.longitude AS \"longitude\", w.created_at AS \"createdAt\" FROM zone_waitlist w",
				List.of(), List.of("userId"), "createdAt", "-createdAt");
		define("categories", "config", "SELECT c.id AS \"id\", c.title AS \"title\", c.tagline AS \"tagline\", "
				+ "c.price_paise AS \"pricePaise\", c.original_price_paise AS \"originalPricePaise\", "
				+ "c.active AS \"active\", c.display_order AS \"displayOrder\" FROM service_categories c",
				List.of("title"), List.of("active"), null, "displayOrder");
		define("extra-services", "config", "SELECT s.id AS \"id\", s.title AS \"title\", s.price_paise AS \"pricePaise\", "
				+ "s.active AS \"active\", s.category_id AS \"categoryId\", s.display_order AS \"displayOrder\" "
				+ "FROM extra_services s", List.of("title"), List.of("active", "categoryId"), null, "displayOrder");
		define("booking-options", "config", "SELECT o.kind AS \"kind\", o.minutes AS \"minutes\", "
				+ "o.price_paise AS \"pricePaise\", o.original_price_paise AS \"originalPricePaise\", "
				+ "o.active AS \"active\" FROM booking_options o", List.of(), List.of("kind", "active"), null, "kind");
		define("config-versions", "config", "SELECT v.id AS \"id\", v.version_no AS \"version\", "
				+ "v.setting_key AS \"key\", v.state AS \"state\", v.location_type AS \"locationType\", "
				+ "v.location_ref AS \"locationRef\", v.service_type AS \"serviceType\", v.service_ref AS \"serviceRef\", "
				+ "v.worker_type AS \"workerType\", v.worker_ref AS \"workerRef\", v.previous_value AS \"oldValue\", "
				+ "v.value AS \"newValue\", v.reason AS \"reason\", v.created_by AS \"changedBy\", "
				+ "v.decided_by AS \"approvedBy\", v.effective_from AS \"effectiveFrom\", v.created_at AS \"createdAt\" "
				+ "FROM config_version_states v", List.of("key", "reason"),
				List.of("key", "state", "changedBy", "approvedBy"), "createdAt", "-version");
		define("admins", "accounts", "SELECT a.user_id AS \"id\", a.email AS \"email\", a.admin_role AS \"role\", "
				+ "a.active AS \"active\", a.totp_enabled AS \"mfaEnabled\", a.locked_until AS \"lockedUntil\", "
				+ "a.approvals_blocked_until AS \"approvalsBlockedUntil\", a.created_at AS \"createdAt\" "
				+ "FROM admin_accounts a", List.of("email"), List.of("role", "active"), "createdAt", "email");
		define("audit-log", "audit", "SELECT a.id AS \"id\", a.actor_id AS \"actorId\", a.action AS \"action\", "
				+ "a.entity_type AS \"entityType\", a.entity_id AS \"entityId\", a.detail AS \"detail\", "
				+ "a.created_at AS \"createdAt\" FROM audit_log a",
				List.of("action", "detail"), List.of("action", "entityType", "entityId", "actorId"), "createdAt", "-id");
		define("announcements", "announcements", "SELECT a.id AS \"id\", a.kind AS \"kind\", a.title AS \"title\", "
				+ "a.body AS \"body\", a.active AS \"active\", a.published_at AS \"publishedAt\" FROM announcements a",
				List.of("title", "body"), List.of("kind", "active"), "publishedAt", "-publishedAt");
		define("notification-preferences", "announcements", "SELECT p.user_id AS \"userId\", "
				+ "p.language AS \"language\", p.marketing AS \"marketing\", p.updated_at AS \"updatedAt\" "
				+ "FROM notification_preferences p", List.of(), List.of("userId", "language", "marketing"),
				"updatedAt", "-updatedAt");
	}

	private final Db db;

	public RecordService(Db db) {
		this.db = db;
	}

	public Map<String, Resource> resources() {
		return RESOURCES;
	}

	public Resource resource(String name) {
		Resource r = RESOURCES.get(name);
		if (r == null) {
			throw new ApiException(ErrorCode.NOT_FOUND, "List not found");
		}
		return r;
	}

	public Map<String, Object> page(String name, Query query) {
		Resource r = resource(name);
		if (query.page() < 0 || query.page() > 100_000 || query.size() < 1 || query.size() > MAX_SIZE) {
			throw invalid("size", "Page from 0, size from 1 to " + MAX_SIZE);
		}
		List<Object> args = new ArrayList<>();
		String from = " FROM (" + r.sql() + ") r" + where(r, query, args);
		long total = db.count("SELECT count(*)" + from, args.toArray());
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("items", rows(r, from + order(r, query.sort()) + " LIMIT " + query.size() + " OFFSET "
				+ (long) query.page() * query.size(), args));
		out.put("page", query.page());
		out.put("size", query.size());
		out.put("total", total);
		out.put("totalPages", (total + query.size() - 1) / query.size());
		return out;
	}

	/** Up to EXPORT_LIMIT rows (one more tells the caller that something was left out). */
	public List<Map<String, Object>> all(String name, Query query) {
		Resource r = resource(name);
		List<Object> args = new ArrayList<>();
		String from = " FROM (" + r.sql() + ") r" + where(r, query, args);
		return rows(r, from + order(r, query.sort()) + " LIMIT " + (EXPORT_LIMIT + 1), args);
	}

	private List<Map<String, Object>> rows(Resource r, String tail, List<Object> args) {
		List<String> hidden = r.aliases().stream().filter(a -> a.startsWith("_")).toList();
		return db.json("SELECT *" + tail, args.toArray()).stream().map(row -> {
			hidden.forEach(row::remove);
			return row;
		}).toList();
	}

	private String where(Resource r, Query query, List<Object> args) {
		List<String> clauses = new ArrayList<>();
		if (query.q() != null && !query.q().isBlank()) {
			if (r.search().isEmpty()) {
				throw invalid("q", "This list cannot be searched; use its filters");
			}
			String like = "%" + query.q().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
			List<String> any = new ArrayList<>();
			for (String column : r.search()) {
				any.add("\"" + column + "\" ILIKE ?");
				args.add(like);
			}
			clauses.add("(" + String.join(" OR ", any) + ")");
		}
		query.filters().forEach((name, value) -> {
			if (!r.filters().contains(name)) {
				throw invalid(name, "Not a filter of this list. Use one of: " + String.join(", ", r.filters()));
			}
			// Ids are compared as ids, so their indexes are used.
			clauses.add(value.matches(UUID_VALUE) && !"entityId".equals(name) ? "\"" + name + "\" = CAST(? AS uuid)"
					: "\"" + name + "\"::text = ?");
			args.add(value);
		});
		if (query.from() != null || query.to() != null) {
			if (r.date() == null) {
				throw invalid("from", "This list has no date");
			}
			if (query.from() != null && query.to() != null && query.from().isAfter(query.to())) {
				throw invalid("from", "The range ends before it starts");
			}
			if (query.from() != null) {
				clauses.add("\"" + r.date() + "\" >= ?");
				args.add(start(query.from()));
			}
			if (query.to() != null) {
				clauses.add("\"" + r.date() + "\" < ?");
				args.add(start(query.to().plusDays(1)));
			}
		}
		return clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
	}

	private static Instant start(LocalDate day) {
		return day.atStartOfDay(INDIA).toInstant();
	}

	private static String order(Resource r, String sort) {
		String wanted = sort == null || sort.isBlank() ? r.order() : sort;
		boolean descending = wanted.startsWith("-");
		String name = descending ? wanted.substring(1) : wanted;
		String alias = r.aliases().stream().filter(a -> !a.startsWith("_") && Resource.shown(a).equals(name))
				.findFirst().orElseThrow(() -> invalid("sort", "Sort by one of: " + String.join(", ", r.columns())));
		// The first column breaks ties, so a row is not repeated or skipped between pages.
		return " ORDER BY \"" + alias + "\"" + (descending ? " DESC" : " ASC") + ", 1";
	}

	private static ApiException invalid(String field, String message) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of(field, message));
	}
}
