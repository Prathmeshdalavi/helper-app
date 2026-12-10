package com.helper_backend.modules.booking.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.util.Money;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.config.RulesProperties;
import com.helper_backend.modules.pricing.BookingTerms;
import com.helper_backend.modules.pricing.PricingEngine;
import com.helper_backend.modules.pricing.PricingService;

/** Builds the JSON that mirrors the customer app's Booking, BookingDraft, Bill and Expert models. */
@Component
public class BookingViews {

	/** The app calls the last couple of minutes of a visit "about to end". */
	private static final Duration ABOUT_TO_END = Duration.ofMinutes(2);

	public static final String SELECT = """
			SELECT b.*, eu.full_name AS expert_name, eu.phone_e164 AS expert_phone,
			       (SELECT round(avg(r.stars), 1) FROM booking_ratings r JOIN bookings x ON x.id = r.booking_id
			         WHERE x.expert_id = b.expert_id) AS expert_rating,
			       pu.full_name AS preferred_name, br.stars AS rating_stars, br.extra_star,
			       EXISTS (SELECT 1 FROM favourite_experts f
			                WHERE f.customer_id = b.customer_id AND f.expert_id = b.expert_id) AS favourited,
			       (SELECT concat_ws(':', x.status, x.minutes, x.price_paise) FROM extension_requests x
			         WHERE x.booking_id = b.id ORDER BY x.created_at DESC LIMIT 1) AS extension_request
			  FROM bookings b
			  LEFT JOIN users eu ON eu.id = b.expert_id
			  LEFT JOIN users pu ON pu.id = b.preferred_expert_id
			  LEFT JOIN booking_ratings br ON br.booking_id = b.id
			""";

	private final PricingService pricing;
	private final Clock clock;

	public BookingViews(PricingService pricing, Clock clock) {
		this.pricing = pricing;
		this.clock = clock;
	}

	public Map<String, Object> customer(Db.Row b) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", b.uuid("id"));
		out.put("code", b.str("code"));
		out.put("status", b.str("status"));
		out.put("appStatus", appStatus(b));

		Map<String, Object> draft = new LinkedHashMap<>();
		draft.put("serviceTitle", b.str("service_title"));
		draft.put("start", b.time("start_at"));
		draft.put("minutes", b.num("minutes"));
		draft.put("price", Money.rupees(b.num("service_paise")));
		draft.put("originalPrice", Money.rupees(b.num("original_paise")));
		draft.put("instant", "INSTANT".equals(b.str("kind")));
		draft.put("etaMinutes", b.numOrNull("eta_minutes"));
		draft.put("expertName", b.str("preferred_name"));
		out.put("draft", draft);

		out.put("address", Map.of("label", b.str("address_label"), "line1", b.str("address_line1"),
				"line2", b.str("address_line2")));

		Map<String, Object> bill = new LinkedHashMap<>();
		bill.put("service", Money.rupees(b.num("service_paise")));
		bill.put("original", Money.rupees(b.num("original_paise")));
		bill.put("platformFee", Money.rupees(b.num("platform_fee_paise")));
		bill.put("tax", Money.rupees(b.num("tax_paise")));
		if (b.num("travel_paise") > 0) {
			bill.put("travel", Money.rupees(b.num("travel_paise")));
		}
		bill.put("total", Money.rupees(b.num("total_paise")));
		bill.put("savings", Money.rupees(b.num("original_paise") - b.num("service_paise")));
		out.put("bill", bill);

		out.put("paidWith", b.str("paid_with"));
		out.put("checkInOtp", b.str("check_in_code"));
		out.put("checkOutOtp", b.str("check_out_code"));
		out.put("createdAt", b.time("created_at"));
		out.put("expert", expert(b));
		out.put("rating", b.numOrNull("rating_stars"));
		out.put("extraStar", b.bool("extra_star"));
		out.put("favourited", b.bool("favourited"));
		out.put("extraMinutes", b.num("extra_minutes"));
		out.put("extraPaid", Money.rupees(b.num("extra_paise")));
		out.put("arrivedAt", b.time("arrived_at"));
		out.put("startedAt", b.time("started_at"));
		out.put("completedAt", b.time("completed_at"));
		out.put("extensionRequest", extensionRequest(b));
		out.put("terms", terms(b));
		out.put("cancellation", cancellationPreview(b));
		out.put("cancelFee", b.numOrNull("cancel_fee_paise") == null ? null : Money.rupees(b.num("cancel_fee_paise")));
		out.put("refundAmount", b.numOrNull("refund_paise") == null ? null : Money.rupees(b.num("refund_paise")));
		return out;
	}

	/** The rules frozen on this booking that the app has to explain to the customer. */
	private Map<String, Object> terms(Db.Row b) {
		BookingTerms.Policy p = pricing.terms(b).policy();
		Map<String, Object> out = new LinkedHashMap<>(rules(p));
		out.put("reschedulesUsed", b.num("reschedule_count"));
		return out;
	}

	/** The cancellation, reschedule and extra time rules as the customer needs to read them. */
	static Map<String, Object> rules(BookingTerms.Policy p) {
		boolean approved = p.cancellation() == RulesProperties.CancellationPolicy.APPROVED;
		return Map.of("freeCancellationMinutes", p.freeMinutes(),
				"cancellationFee", Money.rupees(approved ? p.afterAcceptanceFeePaise() : p.cancellationFeePaise()),
				"arrivedFeePercent", (approved ? p.approvedArrivedFeeBp() : p.arrivedFeeBp()) / 100,
				"rescheduleLimit", p.rescheduleLimit(), "maxExtraMinutes", p.maxExtraMinutes(),
				"complaintWindowHours", p.complaintWindowHours());
	}

	private static Map<String, Object> extensionRequest(Db.Row b) {
		String stored = b.str("extension_request");
		if (stored == null || !"IN_PROGRESS".equals(b.str("status"))) {
			return null;
		}
		String[] part = stored.split(":");
		return Map.of("status", part[0], "minutes", Integer.parseInt(part[1]),
				"price", Money.rupees(Long.parseLong(part[2])));
	}

	private static Map<String, Object> expert(Db.Row b) {
		if (b.uuid("expert_id") == null) {
			return null;
		}
		boolean live = switch (b.str("status")) {
			case "ASSIGNED", "ARRIVED", "IN_PROGRESS" -> true;
			default -> false;
		};
		Map<String, Object> e = new LinkedHashMap<>();
		e.put("id", b.uuid("expert_id"));
		e.put("name", b.str("expert_name"));
		e.put("rating", b.dbl("expert_rating"));
		// The number is shared only while the visit is live.
		e.put("phone", live ? "+91 " + PhoneNumbers.toNational(b.str("expert_phone")) : null);
		return e;
	}

	String appStatus(Db.Row b) {
		return switch (b.str("status")) {
			case "PENDING_PAYMENT" -> "pendingPayment";
			case "CONFIRMED", "ASSIGNED" -> "confirmed";
			case "ARRIVED" -> "arrived";
			case "IN_PROGRESS" -> {
				Instant end = b.time("started_at")
						.plus(Duration.ofMinutes(b.num("minutes") + b.num("extra_minutes")));
				yield clock.instant().isBefore(end.minus(ABOUT_TO_END)) ? "inProgress" : "aboutToEnd";
			}
			case "COMPLETED" -> "completed";
			default -> "cancelled";
		};
	}

	/**
	 * Under the app's written policy a scheduled visit is free to cancel until the cut-off before the
	 * start, an instant one until an expert is assigned; later it costs the fee; after arrival the arrival
	 * charge applies; a running or finished visit cannot be cancelled. The APPROVED policy uses its own
	 * amounts. Both read the terms frozen on the booking, never today's settings.
	 */
	public Cancellation cancellation(Db.Row b) {
		String status = b.str("status");
		if ("PENDING_PAYMENT".equals(status)) {
			return new Cancellation(true, true, 0, 0);
		}
		if (!"CONFIRMED".equals(status) && !"ASSIGNED".equals(status) && !"ARRIVED".equals(status)) {
			return new Cancellation(false, false, 0, 0);
		}
		BookingTerms.Policy p = pricing.terms(b).policy();
		boolean approved = p.cancellation() == RulesProperties.CancellationPolicy.APPROVED;
		int total = b.num("total_paise");
		long fee;
		if ("ARRIVED".equals(status)) {
			fee = PricingEngine.share(total, approved ? p.approvedArrivedFeeBp() : p.arrivedFeeBp());
		} else {
			Instant cutoff = b.time("start_at").minusSeconds(60L * p.freeMinutes());
			boolean scheduled = "SCHEDULED".equals(b.str("kind"));
			if (approved) {
				boolean early = scheduled && !clock.instant().isAfter(cutoff);
				fee = early ? 0
						: "CONFIRMED".equals(status) ? p.beforeAssignmentFeePaise() : p.afterAcceptanceFeePaise();
			} else {
				boolean free = scheduled ? clock.instant().isBefore(cutoff) : "CONFIRMED".equals(status);
				fee = free ? 0 : p.cancellationFeePaise();
			}
		}
		int charged = (int) Math.min(Math.max(fee, 0), total);
		return new Cancellation(true, charged == 0, charged, total - charged);
	}

	public record Cancellation(boolean allowed, boolean free, int feePaise, int refundPaise) {
	}

	private Map<String, Object> cancellationPreview(Db.Row b) {
		Cancellation c = cancellation(b);
		return Map.of("allowed", c.allowed(), "free", c.free(), "fee", Money.rupees(c.feePaise()),
				"refund", Money.rupees(c.refundPaise()));
	}
}
