package com.helper_backend.modules.payment.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.config.PlatformProperties;
import com.helper_backend.modules.booking.service.BookingLog;
import com.helper_backend.modules.payment.dto.PayRequest;

import tools.jackson.databind.ObjectMapper;

/**
 * Charges, settlement and refunds. Amounts are always computed by the caller from server data.
 * Lock order everywhere: booking row, then payment row, then wallet row.
 */
@Service
@Transactional
public class PaymentService {

	private static final Duration SIGNATURE_TOLERANCE = Duration.ofMinutes(5);

	public record WebhookEvent(String eventId, String providerRef, String status, Integer amountPaise) {
	}

	private final Db db;
	private final WalletService wallet;
	private final PaymentGateway gateway;
	private final BookingLog bookingLog;
	private final Audit audit;
	private final PlatformProperties props;
	private final ObjectMapper json;
	private final Clock clock;

	private final LedgerService ledger;

	public PaymentService(Db db, WalletService wallet, PaymentGateway gateway, BookingLog bookingLog, Audit audit,
			PlatformProperties props, ObjectMapper json, Clock clock, LedgerService ledger) {
		this.ledger = ledger;
		this.db = db;
		this.wallet = wallet;
		this.gateway = gateway;
		this.bookingLog = bookingLog;
		this.audit = audit;
		this.props = props;
		this.json = json;
		this.clock = clock;
	}

	/** Wallet payments settle at once; UPI payments stay PENDING until the provider confirms. */
	public Map<String, Object> charge(UUID userId, String purpose, UUID bookingId, Integer extendMinutes,
			int amountPaise, PayRequest how, String walletTitle) {
		boolean viaWallet = "WALLET".equals(how.method());
		if (viaWallet && "TOPUP".equals(purpose)) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Add money to the wallet with UPI");
		}
		if (bookingId != null) {
			// A new attempt replaces an unfinished one; a late success on the old one is refunded.
			db.update("UPDATE payments SET status = 'FAILED', updated_at = now() WHERE booking_id = ? AND purpose = ? "
					+ "AND status = 'PENDING'", bookingId, purpose);
		}
		UUID id = UUID.randomUUID();
		String provider = viaWallet ? "wallet" : gateway.name();
		String ref = viaWallet ? null : gateway.createUpiCharge(id, amountPaise);
		db.update("INSERT INTO payments (id, user_id, purpose, booking_id, extend_minutes, amount_paise, method, "
				+ "method_label, status, provider, provider_ref) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)",
				id, userId, purpose, bookingId, extendMinutes, amountPaise, how.method(), how.label(), provider, ref);
		if (viaWallet) {
			wallet.spend(userId, amountPaise, walletTitle, bookingId);
			settle(id, true);
		}
		return view(userId, id);
	}

	public Map<String, Object> view(UUID userId, UUID paymentId) {
		return db.require("Payment", "SELECT id, purpose, booking_id AS \"bookingId\", amount_paise AS \"amountPaise\", "
				+ "method, method_label AS \"methodLabel\", status, provider, provider_ref AS \"providerRef\", "
				+ "created_at AS \"createdAt\" FROM payments WHERE id = ? AND user_id = ?", paymentId, userId).toJson();
	}

	/** Provider callback. Authenticity, freshness, amount and single processing are all checked. */
	public void webhook(String timestamp, String signature, String body) {
		verifySignature(timestamp, signature, body);
		WebhookEvent event;
		try {
			event = json.readValue(body, WebhookEvent.class);
		} catch (RuntimeException e) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Malformed request body");
		}
		if (event.eventId() == null || event.eventId().length() > 80 || event.providerRef() == null
				|| event.amountPaise() == null
				|| !("SUCCEEDED".equals(event.status()) || "FAILED".equals(event.status()))) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Malformed request body");
		}
		if (db.update("INSERT INTO payment_events (event_id) VALUES (?) ON CONFLICT DO NOTHING", event.eventId()) == 0) {
			return; // already processed
		}
		Db.Row p = db.require("Payment", "SELECT id, amount_paise FROM payments WHERE provider_ref = ?",
				event.providerRef());
		if (p.num("amount_paise") != event.amountPaise()) {
			throw new ApiException(ErrorCode.CONFLICT, "Amount does not match the payment");
		}
		settle(p.uuid("id"), "SUCCEEDED".equals(event.status()));
	}

	/** Local testing stand-in for the provider callback; only exists with the sandbox provider. */
	public Map<String, Object> sandboxComplete(UUID userId, UUID paymentId, boolean success) {
		if (!"sandbox".equals(gateway.name())) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Resource not found");
		}
		db.require("Payment", "SELECT id FROM payments WHERE id = ? AND user_id = ? AND provider = 'sandbox'",
				paymentId, userId);
		settle(paymentId, success);
		return view(userId, paymentId);
	}

	void settle(UUID paymentId, boolean success) {
		Db.Row ref = db.require("Payment", "SELECT booking_id FROM payments WHERE id = ?", paymentId);
		Db.Row booking = ref.uuid("booking_id") == null ? null
				: db.require("Booking", "SELECT * FROM bookings WHERE id = ? FOR UPDATE", ref.uuid("booking_id"));
		Db.Row p = db.require("Payment", "SELECT * FROM payments WHERE id = ? FOR UPDATE", paymentId);
		String current = p.str("status");
		if ("SUCCEEDED".equals(current) || ("FAILED".equals(current) && !success)) {
			return;
		}
		if (!success) {
			setStatus(paymentId, "FAILED");
			return;
		}
		boolean stale = "FAILED".equals(current);
		UUID userId = p.uuid("user_id");
		int amount = p.num("amount_paise");
		if (!"WALLET".equals(p.str("method"))) {
			ledger.received(paymentId, userId, p.uuid("booking_id"), amount);
		}
		if ("TOPUP".equals(p.str("purpose"))) {
			setStatus(paymentId, "SUCCEEDED");
			wallet.topUp(userId, paymentId, amount);
		} else if (!stale && "BOOKING".equals(p.str("purpose")) && "PENDING_PAYMENT".equals(booking.str("status"))) {
			setStatus(paymentId, "SUCCEEDED");
			db.update("UPDATE bookings SET status = 'CONFIRMED', paid_with = ?, updated_at = now() WHERE id = ?",
					p.str("method_label"), booking.uuid("id"));
			bookingLog.status(booking.uuid("id"), "CONFIRMED", userId);
		} else if (!stale && "TIP".equals(p.str("purpose")) && db.count("SELECT count(*) FROM payments "
				+ "WHERE booking_id = ? AND purpose = 'TIP' AND status = 'SUCCEEDED'", booking.uuid("id")) == 0) {
			setStatus(paymentId, "SUCCEEDED");
			db.update("INSERT INTO earning_entries (expert_id, type, amount_paise, booking_id, occurred_on) "
					+ "VALUES (?, 'TIP', ?, ?, (now() AT TIME ZONE 'Asia/Kolkata')::date)", booking.uuid("expert_id"),
					amount, booking.uuid("id"));
			ledger.tipped(paymentId, userId, booking.uuid("expert_id"), booking.uuid("id"), amount);
		} else if (!stale && "EXTENSION".equals(p.str("purpose")) && "IN_PROGRESS".equals(booking.str("status"))) {
			setStatus(paymentId, "SUCCEEDED");
			db.update("UPDATE bookings SET extra_minutes = extra_minutes + ?, extra_paise = extra_paise + ?, "
					+ "updated_at = now() WHERE id = ?", p.num("extend_minutes"), amount, booking.uuid("id"));
			db.update("UPDATE extension_requests SET status = 'USED' WHERE booking_id = ? AND status = 'APPROVED' "
					+ "AND minutes = ?", booking.uuid("id"), p.num("extend_minutes"));
		} else {
			// Money arrived for something that can no longer happen: record it and give it back.
			if (stale && db.count("SELECT count(*) FROM payments WHERE booking_id = ? AND purpose = 'BOOKING' "
					+ "AND status = 'SUCCEEDED'", p.uuid("booking_id")) > 0 && "BOOKING".equals(p.str("purpose"))) {
				refund(p, amount, "Refund for a duplicate payment");
				return;
			}
			setStatus(paymentId, "SUCCEEDED");
			refund(p, amount, "Refund for " + booking.str("service_title"));
		}
		audit.record(userId, "PAYMENT_SUCCEEDED", "payment", paymentId, p.str("purpose"));
	}

	/** Refunds go back to where the money came from; wallet refunds are instant. */
	public void refund(Db.Row payment, int amountPaise, String title) {
		if (amountPaise <= 0) {
			return;
		}
		boolean toWallet = "WALLET".equals(payment.str("method"));
		// The row is claimed first: a payment is refunded once, however often a provider repeats itself.
		if (db.update("INSERT INTO refunds (user_id, booking_id, payment_id, amount_paise, destination, status) "
				+ "VALUES (?, ?, ?, ?, ?, 'PENDING') ON CONFLICT (payment_id) DO NOTHING", payment.uuid("user_id"),
				payment.uuid("booking_id"), payment.uuid("id"), amountPaise, toWallet ? "WALLET" : "SOURCE") == 0) {
			return;
		}
		boolean done = toWallet;
		if (toWallet) {
			wallet.refund(payment.uuid("user_id"), amountPaise, title, payment.uuid("booking_id"));
		} else {
			done = gateway.refund(payment.str("provider_ref"), amountPaise);
			if (done) {
				ledger.refundedToSource(payment.uuid("id"), payment.uuid("user_id"), payment.uuid("booking_id"), amountPaise);
			}
		}
		if (done) {
			db.update("UPDATE refunds SET status = 'COMPLETED', updated_at = now() WHERE payment_id = ?",
					payment.uuid("id"));
		}
		audit.record(payment.uuid("user_id"), "REFUND", "payment", payment.uuid("id"), String.valueOf(amountPaise));
	}

	private void setStatus(UUID id, String status) {
		db.update("UPDATE payments SET status = ?, updated_at = now() WHERE id = ?", status, id);
	}

	private void verifySignature(String timestamp, String signature, String body) {
		String secret = props.payments().webhookSecret();
		if (secret == null || secret.length() < 32) {
			throw new ApiException(ErrorCode.PAYMENT_UNAVAILABLE, "Payment webhooks are not configured");
		}
		long sent;
		try {
			sent = Long.parseLong(timestamp);
		} catch (NumberFormatException e) {
			throw new ApiException(ErrorCode.UNAUTHORIZED, "Invalid signature");
		}
		String expected = Crypto.hmacHex(secret, timestamp + "." + body);
		boolean fresh = Math.abs(clock.instant().getEpochSecond() - sent) <= SIGNATURE_TOLERANCE.toSeconds();
		if (!fresh || signature == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
				signature.getBytes(StandardCharsets.UTF_8))) {
			throw new ApiException(ErrorCode.UNAUTHORIZED, "Invalid signature");
		}
	}
}
