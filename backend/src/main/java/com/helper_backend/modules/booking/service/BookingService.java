package com.helper_backend.modules.booking.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.util.Money;
import com.helper_backend.config.PlatformProperties;
import com.helper_backend.modules.address.service.AddressService;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.zone.ZoneService;
import com.helper_backend.modules.booking.dto.BookingRequests;
import com.helper_backend.modules.booking.dto.CreateBookingRequest;
import com.helper_backend.modules.coupon.CouponService;
import com.helper_backend.modules.payment.dto.PayRequest;
import com.helper_backend.modules.payment.service.PaymentService;

/** The customer side of a booking. Every lookup is scoped to the caller. */
@Service
@Transactional
public class BookingService {

	private static final String HOME_HELP = "Home help";

	private final Db db;
	private final ScheduleRules schedule;
	private final BookingViews views;
	private final BookingLog log;
	private final AddressService addresses;
	private final PaymentService payments;
	private final RateLimiter limiter;
	private final Audit audit;
	private final PlatformProperties.Booking rules;
	private final Clock clock;
	private final SecureRandom random = new SecureRandom();

	private final ZoneService zones;
	private final CouponService coupons;

	public BookingService(Db db, ScheduleRules schedule, BookingViews views, BookingLog log, AddressService addresses,
			PaymentService payments, RateLimiter limiter, Audit audit, PlatformProperties props, Clock clock,
			ZoneService zones, CouponService coupons) {
		this.zones = zones;
		this.coupons = coupons;
		this.db = db;
		this.schedule = schedule;
		this.views = views;
		this.log = log;
		this.addresses = addresses;
		this.payments = payments;
		this.limiter = limiter;
		this.audit = audit;
		this.rules = props.booking();
		this.clock = clock;
	}

	// ---------------------------------------------------------------- availability

	public Map<String, Object> availability(LocalDate date) {
		LocalDate day = date == null ? schedule.today() : date;
		List<Map<String, Object>> slots = schedule.slots(day);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("date", day);
		out.put("timeZone", rules.zone());
		out.put("durations", options("SCHEDULE"));
		out.put("slots", slots);
		out.put("soldOut", slots.isEmpty());
		out.put("platformFee", Money.rupees(rules.platformFeePaise()));
		return out;
	}

	/** Experts who are online, verified and free right now, plus the app's "Best available" entry. */
	public Map<String, Object> instantAvailability() {
		List<Db.Row> online = db.rows("""
				SELECT e.user_id, u.full_name,
				       (SELECT round(avg(r.stars), 1) FROM booking_ratings r JOIN bookings x ON x.id = r.booking_id
				         WHERE x.expert_id = e.user_id) AS rating
				  FROM experts e JOIN users u ON u.id = e.user_id
				 WHERE e.online AND e.status = 'ACTIVE' AND u.status = 'ACTIVE'
				   AND NOT EXISTS (SELECT 1 FROM bookings b WHERE b.expert_id = e.user_id
				                    AND b.status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS'))
				 ORDER BY rating DESC NULLS LAST, e.user_id LIMIT 10
				""");
		List<Map<String, Object>> options = options("INSTANT");
		Object longest = options.isEmpty() ? 0 : options.get(options.size() - 1).get("minutes");
		List<Map<String, Object>> helpers = new ArrayList<>();
		if (!online.isEmpty()) {
			helpers.add(helper("best", "Best available", online.get(0).dbl("rating"), longest, 0));
		}
		int i = 0;
		for (Db.Row r : online) {
			helpers.add(helper(r.uuid("user_id").toString(), r.str("full_name").split("\\s+")[0], r.dbl("rating"),
					longest, ++i));
		}
		return Map.of("helpers", helpers, "durations", options);
	}

	private Map<String, Object> helper(String id, String name, Double rating, Object maxMinutes, int index) {
		Map<String, Object> h = new LinkedHashMap<>();
		h.put("id", id);
		h.put("name", name);
		h.put("etaMinutes", rules.defaultEtaMinutes());
		h.put("maxMinutes", maxMinutes);
		h.put("rating", rating);
		// The app draws a stylised map; these are positions on it, not real locations.
		h.put("mapX", 0.2 + (index * 37 % 60) / 100.0);
		h.put("mapY", 0.25 + (index * 53 % 50) / 100.0);
		return h;
	}

	public List<Map<String, Object>> options(String kind) {
		return db.json("SELECT minutes, price_paise AS \"pricePaise\", original_price_paise AS \"originalPricePaise\" "
				+ "FROM booking_options WHERE kind = ? AND active ORDER BY minutes", kind);
	}

	// ---------------------------------------------------------------- lifecycle

	public Map<String, Object> create(UUID customer, CreateBookingRequest req) {
		requireActive(customer);
		limiter.hit("book", customer.toString(), 30, Duration.ofHours(1));
		requireService(req.serviceTitle());
		boolean instant = "INSTANT".equals(req.kind());
		if (instant) {
			schedule.requireOpenNow();
		}
		Db.Row option = db.find("SELECT price_paise, original_price_paise FROM booking_options "
				+ "WHERE kind = ? AND minutes = ? AND active", instant ? "INSTANT" : "SCHEDULE", req.minutes())
				.orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
						Map.of("minutes", "That visit length is not offered")));
		Instant start = instant ? clock.instant() : req.startAt();
		int surcharge = instant ? 0 : schedule.validateStart(start);
		UUID preferred = instant ? req.preferredExpertId() : null;
		if (preferred != null && db.count("SELECT count(*) FROM experts WHERE user_id = ? AND online "
				+ "AND status = 'ACTIVE'", preferred) == 0) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "That helper is no longer available");
		}
		Db.Row address = addresses.forBooking(customer, req.addressId());
		int price = option.num("price_paise") + surcharge;
		boolean coded = req.couponCode() != null && !req.couponCode().isBlank();
		int discount = coded ? coupons.discount(req.couponCode(), customer, price) : 0;
		int service = price - discount;
		int fee = rules.platformFeePaise();
		int tax = schedule.taxPaise(service);
		UUID id = UUID.randomUUID();
		db.update("""
				INSERT INTO bookings (id, code, customer_id, service_title, kind, status, start_at, minutes,
				    service_paise, original_paise, platform_fee_paise, tax_paise, total_paise,
				    address_label, address_line1, address_line2, latitude, longitude,
				    preferred_expert_id, eta_minutes, check_in_code, check_out_code, discount_paise)
				VALUES (?, 'HC' || nextval('booking_code_seq'), ?, ?, ?, 'PENDING_PAYMENT', ?, ?, ?, ?, ?, ?, ?,
				    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", id, customer, req.serviceTitle(), req.kind(), start, req.minutes(), service,
				option.num("original_price_paise") + surcharge, fee, tax, service + fee + tax, address.str("label"),
				address.str("line1"), address.str("line2"), address.dbl("latitude"), address.dbl("longitude"),
				preferred, instant ? rules.defaultEtaMinutes() : null, code(), code(), discount);
		if (coded) {
			coupons.redeemed(req.couponCode(), customer, id, discount);
		}
		zones.requireServiceable(id);
		log.status(id, "PENDING_PAYMENT", customer);
		return get(customer, id);
	}

	@Transactional(readOnly = true)
	public Map<String, Object> get(UUID customer, UUID id) {
		return views.customer(db.require("Booking", BookingViews.SELECT + " WHERE b.id = ? AND b.customer_id = ?",
				id, customer));
	}

	/** Unpaid drafts are not listed: the app only shows bookings that were paid for. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> list(UUID customer, int page, int size) {
		int limit = Math.max(1, Math.min(size, 100));
		return db.rows(BookingViews.SELECT + " WHERE b.customer_id = ? AND b.status <> 'PENDING_PAYMENT' "
				+ "AND NOT (b.status = 'CANCELLED' AND b.paid_with IS NULL) "
				+ "ORDER BY b.created_at DESC LIMIT ? OFFSET ?", customer, limit, Math.max(page, 0) * (long) limit)
				.stream().map(views::customer).toList();
	}

	public Map<String, Object> pay(UUID customer, UUID id, PayRequest how) {
		requireActive(customer);
		Db.Row b = lockOwned(customer, id);
		if (!"PENDING_PAYMENT".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This booking is not waiting for payment");
		}
		if ("SCHEDULED".equals(b.str("kind")) && !b.time("start_at").isAfter(clock.instant())) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "That time can no longer be booked");
		}
		Map<String, Object> payment = payments.charge(customer, "BOOKING", id, null, b.num("total_paise"), how,
				"Paid for " + b.str("service_title"));
		return Map.of("payment", payment, "booking", get(customer, id));
	}

	public Map<String, Object> cancel(UUID customer, UUID id) {
		Db.Row b = lockOwned(customer, id);
		BookingViews.Cancellation c = views.cancellation(b);
		if (!c.allowed()) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This booking can no longer be cancelled");
		}
		cancelLocked(b, customer, c.feePaise(), c.refundPaise());
		return get(customer, id);
	}

	/** Shared with the maintenance job and operations. The booking row must already be locked. */
	public void cancelLocked(Db.Row b, UUID actor, int feePaise, int refundPaise) {
		UUID id = b.uuid("id");
		boolean paid = !"PENDING_PAYMENT".equals(b.str("status"));
		db.update("UPDATE bookings SET status = 'CANCELLED', cancelled_at = now(), cancel_fee_paise = ?, "
				+ "refund_paise = ?, updated_at = now() WHERE id = ?", feePaise, refundPaise, id);
		db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE booking_id = ? AND status = 'PENDING'", id);
		db.update("UPDATE payments SET status = 'FAILED', updated_at = now() WHERE booking_id = ? AND status = 'PENDING'",
				id);
		if (paid && refundPaise > 0) {
			db.find("SELECT * FROM payments WHERE booking_id = ? AND purpose = 'BOOKING' AND status = 'SUCCEEDED' "
					+ "FOR UPDATE", id)
					.ifPresent(p -> payments.refund(p, refundPaise, "Refund for " + b.str("service_title")));
		}
		log.status(id, "CANCELLED", actor);
		audit.record(actor, "BOOKING_CANCELLED", "booking", id, "fee=" + feePaise + " refund=" + refundPaise);
	}

	public Map<String, Object> extend(UUID customer, UUID id, BookingRequests.Extend req) {
		requireActive(customer);
		Db.Row b = lockOwned(customer, id);
		if (!"IN_PROGRESS".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Only a running visit can be extended");
		}
		Db.Row option = db.find("SELECT price_paise FROM booking_options WHERE kind = 'EXTEND' AND minutes = ? AND active",
				req.minutes())
				.orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
						Map.of("minutes", "That extension is not offered")));
		if (b.num("extra_minutes") + req.minutes() > 240) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This visit cannot be extended any further");
		}
		Map<String, Object> payment = payments.charge(customer, "EXTENSION", id, req.minutes(),
				option.num("price_paise"), req.payment(), "Extended " + b.str("service_title"));
		return Map.of("payment", payment, "booking", get(customer, id));
	}

	public Map<String, Object> rate(UUID customer, UUID id, BookingRequests.Rating req) {
		Db.Row b = lockOwned(customer, id);
		if (!"COMPLETED".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "You can rate a visit after it is completed");
		}
		if (req.extraStar() && req.stars() != 5) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("extraStar", "The extra star needs five stars"));
		}
		if (db.update("INSERT INTO booking_ratings (booking_id, stars, extra_star) VALUES (?, ?, ?) "
				+ "ON CONFLICT (booking_id) DO NOTHING", id, req.stars(), req.extraStar()) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "This visit is already rated");
		}
		if (req.stars() == 5) {
			db.update("INSERT INTO coin_entries (expert_id, source, coins, earned_on, booking_id) "
					+ "VALUES (?, 'perfectJob', 3, ?, ?) ON CONFLICT DO NOTHING", b.uuid("expert_id"), schedule.today(), id);
		}
		if (req.favourite() != null) {
			setFavourite(customer, b.uuid("expert_id"), req.favourite());
		}
		return get(customer, id);
	}

	public Map<String, Object> favouriteBooking(UUID customer, UUID id, boolean value) {
		Db.Row b = lockOwned(customer, id);
		if (b.uuid("expert_id") == null) {
			throw new ApiException(ErrorCode.INVALID_STATE, "No expert has been assigned yet");
		}
		setFavourite(customer, b.uuid("expert_id"), value);
		return get(customer, id);
	}

	// ---------------------------------------------------------------- experts who visited

	@Transactional(readOnly = true)
	public List<Map<String, Object>> experts(UUID customer) {
		return db.json("""
				SELECT b.expert_id AS "id", u.full_name AS "name",
				       (SELECT round(avg(r.stars), 1)::float8 FROM booking_ratings r JOIN bookings x ON x.id = r.booking_id
				         WHERE x.expert_id = b.expert_id) AS "rating",
				       count(*) AS "visits",
				       EXISTS (SELECT 1 FROM favourite_experts f
				                WHERE f.customer_id = b.customer_id AND f.expert_id = b.expert_id) AS "favourite"
				  FROM bookings b JOIN users u ON u.id = b.expert_id
				 WHERE b.customer_id = ? AND b.status <> 'CANCELLED'
				 GROUP BY b.customer_id, b.expert_id, u.full_name
				 ORDER BY max(b.created_at) DESC
				""", customer);
	}

	public List<Map<String, Object>> favouriteExpert(UUID customer, UUID expert, boolean value) {
		if (db.count("SELECT count(*) FROM bookings WHERE customer_id = ? AND expert_id = ?", customer, expert) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Expert not found");
		}
		setFavourite(customer, expert, value);
		return experts(customer);
	}

	private void setFavourite(UUID customer, UUID expert, boolean value) {
		if (value) {
			db.update("INSERT INTO favourite_experts (customer_id, expert_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
					customer, expert);
		} else {
			db.update("DELETE FROM favourite_experts WHERE customer_id = ? AND expert_id = ?", customer, expert);
		}
	}

	private Db.Row lockOwned(UUID customer, UUID id) {
		return db.require("Booking", "SELECT * FROM bookings WHERE id = ? AND customer_id = ? FOR UPDATE", id, customer);
	}

	private void requireActive(UUID userId) {
		if (db.count("SELECT count(*) FROM users WHERE id = ? AND status = 'ACTIVE'", userId) == 0) {
			throw new ApiException(ErrorCode.FORBIDDEN, "This account is unavailable");
		}
	}

	private void requireService(String title) {
		if (!HOME_HELP.equals(title) && db.count("SELECT count(*) FROM (SELECT title FROM service_categories WHERE active "
				+ "UNION ALL SELECT title FROM extra_services WHERE active) s WHERE title = ?", title) == 0) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("serviceTitle", "Unknown service"));
		}
	}

	private String code() {
		return String.format("%04d", random.nextInt(10_000));
	}
}
