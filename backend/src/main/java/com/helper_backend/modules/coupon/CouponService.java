package com.helper_backend.modules.coupon;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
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

/** Discounts that operations has configured. The server alone decides the amount. */
@Service
@Transactional
public class CouponService {


	/** Redemptions that still count: everything except drafts that were cancelled unpaid. */
	private static final String USED = "SELECT count(*) FROM coupon_redemptions r JOIN bookings b ON b.id = r.booking_id "
			+ "WHERE r.coupon_code = ? AND NOT (b.status = 'CANCELLED' AND b.paid_with IS NULL)";

	private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

	private final Db db;
	private final Audit audit;
	private final Clock clock;

	public CouponService(Db db, Audit audit, Clock clock) {
		this.db = db;
		this.audit = audit;
		this.clock = clock;
	}

	/** @return the discount on a service price; the coupon row stays locked until the booking is saved. */
	public int discount(String code, UUID user, int servicePaise, int floorPaise) {
		Db.Row c = db.find("SELECT * FROM coupons WHERE code = ? AND active FOR UPDATE", normalise(code))
				.orElseThrow(() -> refuse("This code is not valid"));
		Instant now = clock.instant();
		if (c.time("starts_at").isAfter(now) || (c.time("ends_at") != null && !c.time("ends_at").isAfter(now))) {
			throw refuse("This code is not valid today");
		}
		if (servicePaise < c.num("min_service_paise")) {
			throw refuse("This visit is below the minimum for this code");
		}
		if (c.bool("first_booking_only") && db.count("SELECT count(*) FROM bookings WHERE customer_id = ? "
				+ "AND NOT (status = 'CANCELLED' AND paid_with IS NULL)", user) > 0) {
			throw refuse("This code is for the first booking only");
		}
		if (db.count(USED + " AND r.user_id = ?", c.str("code"), user) >= c.num("per_user_limit")
				|| (c.numOrNull("total_limit") != null && db.count(USED, c.str("code")) >= c.num("total_limit"))) {
			throw refuse("This code has been used up");
		}
		long off = c.numOrNull("percent") != null ? (long) servicePaise * c.num("percent") / 100 : c.num("flat_paise");
		if (c.numOrNull("max_discount_paise") != null) {
			off = Math.min(off, c.num("max_discount_paise"));
		}
		return (int) Math.max(0, Math.min(off, servicePaise - floorPaise));
	}

	/** For a coupon the server applies by itself: no error when this customer does not qualify. */
	public int discountIfEligible(String code, UUID user, int servicePaise, int floorPaise) {
		if (db.count("SELECT count(*) FROM bookings WHERE customer_id = ? AND NOT (status = 'CANCELLED' "
				+ "AND paid_with IS NULL)", user) > 0) {
			return 0;
		}
		try {
			return discount(code, user, servicePaise, floorPaise);
		} catch (ApiException e) {
			return 0;
		}
	}

	/**
	 * What may be advertised to this customer right now: coupons marked for the app, and the first
	 * booking coupon applied by configuration. The words come from the coupon itself, so an offer is
	 * never shown that checkout would refuse for these reasons.
	 */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> offers(UUID user, String automatic) {
		Instant now = clock.instant();
		boolean booked = db.count("SELECT count(*) FROM bookings WHERE customer_id = ? "
				+ "AND NOT (status = 'CANCELLED' AND paid_with IS NULL)", user) > 0;
		List<Map<String, Object>> out = new ArrayList<>();
		for (Db.Row c : db.rows("SELECT * FROM coupons WHERE active AND (advertised OR code = ?) "
				+ "ORDER BY code <> ?, code", automatic, automatic)) {
			String code = c.str("code");
			boolean applied = code.equals(automatic);
			if (c.time("starts_at").isAfter(now) || (c.time("ends_at") != null && !c.time("ends_at").isAfter(now))
					|| (booked && (applied || c.bool("first_booking_only")))
					|| db.count(USED + " AND r.user_id = ?", code, user) >= c.num("per_user_limit")
					|| (c.numOrNull("total_limit") != null && db.count(USED, code) >= c.num("total_limit"))) {
				continue;
			}
			String badge = c.numOrNull("percent") != null ? c.num("percent") + "% off"
					: "\u20b9" + c.num("flat_paise") / 100 + " off";
			StringBuilder detail = new StringBuilder(
					applied ? "Applied automatically at checkout." : "Enter code " + code + " at checkout.");
			if (c.numOrNull("percent") != null && c.numOrNull("max_discount_paise") != null) {
				detail.append(" Up to \u20b9").append(c.num("max_discount_paise") / 100).append('.');
			}
			if (c.num("min_service_paise") > 0) {
				detail.append(" On services of \u20b9").append(c.num("min_service_paise") / 100).append(" or more.");
			}
			if (c.time("ends_at") != null) {
				detail.append(" Ends ").append(DAY.format(c.time("ends_at").atZone(ZONE))).append('.');
			}
			out.add(Map.of("code", code, "badge", badge, "automatic", applied, "detail", detail.toString(),
					"title", badge + (applied || c.bool("first_booking_only") ? " your first booking" : " a booking")));
		}
		return out;
	}

	public void redeemed(String code, UUID user, UUID bookingId, int discountPaise) {
		if (discountPaise > 0) {
			db.update("INSERT INTO coupon_redemptions (booking_id, coupon_code, user_id, discount_paise) "
					+ "VALUES (?, ?, ?, ?)", bookingId, normalise(code), user, discountPaise);
		}
	}

	@Transactional(readOnly = true)
	public List<Map<String, Object>> list() {
		return db.json("SELECT code AS \"code\", percent AS \"percent\", flat_paise AS \"flatPaise\", "
				+ "max_discount_paise AS \"maxDiscountPaise\", min_service_paise AS \"minServicePaise\", "
				+ "first_booking_only AS \"firstBookingOnly\", per_user_limit AS \"perUserLimit\", "
				+ "advertised AS \"advertised\", total_limit AS \"totalLimit\", starts_at AS \"startsAt\", ends_at AS \"endsAt\", active AS \"active\" "
				+ "FROM coupons ORDER BY code");
	}

	/** Amounts arrive in rupees, like the rest of the API. */
	public void save(UUID admin, String code, Integer percent, Integer flat, Integer maxDiscount, int minService,
			boolean firstBookingOnly, int perUserLimit, Integer totalLimit, Instant endsAt, boolean active, Boolean advertised) {
		if ((percent == null) == (flat == null)) {
			throw refuse("Give either a percentage or a flat amount");
		}
		db.update("INSERT INTO coupons (code, percent, flat_paise, max_discount_paise, min_service_paise, "
				+ "first_booking_only, per_user_limit, total_limit, ends_at, active, advertised) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, coalesce(?::boolean, false)) "
				+ "ON CONFLICT (code) DO UPDATE SET percent = excluded.percent, flat_paise = excluded.flat_paise, "
				+ "max_discount_paise = excluded.max_discount_paise, min_service_paise = excluded.min_service_paise, "
				+ "first_booking_only = excluded.first_booking_only, per_user_limit = excluded.per_user_limit, "
				+ "total_limit = excluded.total_limit, ends_at = excluded.ends_at, active = excluded.active, "
				+ "advertised = coalesce(?::boolean, coupons.advertised)",
				normalise(code), percent, paise(flat), paise(maxDiscount), minService * 100, firstBookingOnly,
				perUserLimit, totalLimit, endsAt, active, advertised, advertised);
		audit.record(admin, "COUPON_SAVED", "coupon", normalise(code), null);
	}

	private static Integer paise(Integer rupees) {
		return rupees == null ? null : Math.multiplyExact(rupees, 100);
	}

	private static String normalise(String code) {
		return code.trim().toUpperCase(Locale.ROOT);
	}

	private static ApiException refuse(String message) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("couponCode", message));
	}
}
