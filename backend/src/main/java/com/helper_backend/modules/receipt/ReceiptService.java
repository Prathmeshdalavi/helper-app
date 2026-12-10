package com.helper_backend.modules.receipt;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.util.Money;

import tools.jackson.databind.ObjectMapper;

/**
 * Receipts for visits that were completed, or cancelled after payment. The amounts are frozen when
 * first issued; tips and refunds are reported beside them because they can happen later. This is not a
 * GST tax invoice: the legal name, GSTIN and tax treatment have not been supplied.
 */
@Service
@Transactional
public class ReceiptService {

	private final Db db;
	private final ObjectMapper json;

	public ReceiptService(Db db, ObjectMapper json) {
		this.db = db;
		this.json = json;
	}

	public Map<String, Object> receipt(UUID customer, UUID bookingId) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ? AND customer_id = ? FOR UPDATE",
				bookingId, customer);
		boolean charged = "COMPLETED".equals(b.str("status"))
				|| ("CANCELLED".equals(b.str("status")) && b.str("paid_with") != null);
		if (!charged) {
			throw new ApiException(ErrorCode.INVALID_STATE, "A receipt is available after the visit");
		}
		if (db.count("SELECT count(*) FROM receipts WHERE booking_id = ?", bookingId) == 0) {
			db.update("INSERT INTO receipts (booking_id, number, snapshot) VALUES (?, "
					+ "'HCR-' || lpad(nextval('receipt_number_seq')::text, 8, '0'), ?)", bookingId,
					json.writeValueAsString(snapshot(b)));
		}
		Db.Row r = db.require("Receipt", "SELECT * FROM receipts WHERE booking_id = ?", bookingId);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("number", r.str("number"));
		out.put("issuedAt", r.time("issued_at"));
		out.put("documentType", "RECEIPT");
		out.put("taxInvoice", false);
		json.readTree(r.str("snapshot")).properties().forEach(e -> out.put(e.getKey(), e.getValue()));
		out.put("tip", Money.rupees(db.count("SELECT coalesce(sum(amount_paise), 0) FROM payments "
				+ "WHERE booking_id = ? AND purpose = 'TIP' AND status = 'SUCCEEDED'", bookingId)));
		out.put("refunded", Money.rupees(db.count("SELECT coalesce(sum(amount_paise), 0) FROM refunds "
				+ "WHERE booking_id = ?", bookingId)));
		return out;
	}

	private static Map<String, Object> snapshot(Db.Row b) {
		Map<String, Object> s = new LinkedHashMap<>();
		s.put("bookingCode", b.str("code"));
		s.put("service", b.str("service_title"));
		s.put("minutes", b.num("minutes") + b.num("extra_minutes"));
		s.put("status", b.str("status"));
		s.put("serviceCharge", Money.rupees(b.num("service_paise")));
		s.put("discount", Money.rupees(b.num("discount_paise")));
		s.put("platformFee", Money.rupees(b.num("platform_fee_paise")));
		s.put("tax", Money.rupees(b.num("tax_paise")));
		if (b.num("travel_paise") > 0) {
			s.put("travel", Money.rupees(b.num("travel_paise")));
		}
		s.put("extraTime", Money.rupees(b.num("extra_paise")));
		s.put("total", Money.rupees((long) b.num("total_paise") + b.num("extra_paise")));
		s.put("cancellationFee", b.numOrNull("cancel_fee_paise") == null ? null
				: Money.rupees(b.num("cancel_fee_paise")));
		s.put("paidWith", b.str("paid_with"));
		return s;
	}
}
