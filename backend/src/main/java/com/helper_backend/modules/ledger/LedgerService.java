package com.helper_backend.modules.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.persistence.Db;

/**
 * Append-only double entry record of real money. Each business event has one key, so replaying it
 * (a repeated webhook, a retried request) posts nothing. Wallet-to-booking moves stay inside
 * CUSTOMER_FUNDS and are not journalled.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class LedgerService {

	private record Line(String account, UUID party, long debit, long credit) {
	}

	private final Db db;

	public LedgerService(Db db) {
		this.db = db;
	}

	/** Money arrived from the payment gateway. */
	public void received(UUID paymentId, UUID customer, UUID bookingId, long paise) {
		post("PAYMENT", "payment:" + paymentId, bookingId, List.of(
				new Line("GATEWAY_CLEARING", null, paise, 0),
				new Line("CUSTOMER_FUNDS", customer, 0, paise)));
	}

	/** Money going back to the card or UPI account it came from. */
	public void refundedToSource(UUID paymentId, UUID customer, UUID bookingId, long paise) {
		post("REFUND", "refund:" + paymentId, bookingId, List.of(
				new Line("CUSTOMER_FUNDS", customer, paise, 0),
				new Line("GATEWAY_CLEARING", null, 0, paise)));
	}

	/** A finished visit splits what the customer paid between tax, the expert and the platform. */
	public void visitCompleted(UUID bookingId, UUID customer, UUID expert, long totalPaise, long taxPaise,
			long expertPaise) {
		List<Line> lines = new ArrayList<>();
		lines.add(new Line("CUSTOMER_FUNDS", customer, totalPaise, 0));
		if (taxPaise > 0) {
			lines.add(new Line("TAX_PAYABLE", null, 0, taxPaise));
		}
		if (expertPaise > 0) {
			lines.add(new Line("WORKER_PAYABLE", expert, 0, expertPaise));
		}
		long platform = totalPaise - taxPaise - expertPaise;
		if (platform != 0) {
			// Level rates can pay an expert more than the visit earned: then the platform bears the gap.
			lines.add(new Line("PLATFORM_REVENUE", null, Math.max(-platform, 0), Math.max(platform, 0)));
		}
		post("VISIT", "visit:" + bookingId, bookingId, lines);
	}

	/** The whole tip becomes owed to the expert. */
	public void tipped(UUID paymentId, UUID customer, UUID expert, UUID bookingId, long paise) {
		post("TIP", "tip:" + paymentId, bookingId, List.of(
				new Line("CUSTOMER_FUNDS", customer, paise, 0),
				new Line("WORKER_PAYABLE", expert, 0, paise)));
	}

	/** The part of a cancelled booking the platform keeps: it stops being the customer's money. */
	public void cancellationKept(UUID bookingId, UUID customer, long paise) {
		post("CANCELLATION", "cancel:" + bookingId, bookingId, List.of(
				new Line("CUSTOMER_FUNDS", customer, paise, 0),
				new Line("PLATFORM_REVENUE", null, 0, paise)));
	}

	/** The platform gives money back after it was earned: its revenue funds the refund. */
	public void goodwill(UUID paymentId, UUID customer, UUID bookingId, long paise) {
		post("GOODWILL", "goodwill:" + paymentId, bookingId, List.of(
				new Line("PLATFORM_REVENUE", null, paise, 0),
				new Line("CUSTOMER_FUNDS", customer, 0, paise)));
	}

	/** A wallet bonus is the platform's money becoming spendable by the customer. */
	public void bonusGranted(UUID paymentId, UUID customer, long paise) {
		post("WALLET_BONUS", "bonus:" + paymentId, null, List.of(
				new Line("PLATFORM_REVENUE", null, paise, 0),
				new Line("CUSTOMER_FUNDS", customer, 0, paise)));
	}

	/** An earning entry that is not a visit or a tip: an incentive, cash already held, or a product bought. */
	public void adjusted(UUID earningEntry, UUID expert, long paise, boolean owedToExpert) {
		post("ADJUSTMENT", "earning:" + earningEntry, null, owedToExpert
				? List.of(new Line("WORKER_ADJUSTMENTS", expert, paise, 0), new Line("WORKER_PAYABLE", expert, 0, paise))
				: List.of(new Line("WORKER_PAYABLE", expert, paise, 0), new Line("WORKER_ADJUSTMENTS", expert, 0, paise)));
	}

	/** The expert's part of a cancellation fee the platform kept. */
	public void cancellationShared(UUID bookingId, UUID expert, long paise) {
		post("CANCELLATION_SHARE", "cancel-share:" + bookingId, bookingId, List.of(
				new Line("PLATFORM_REVENUE", null, paise, 0),
				new Line("WORKER_PAYABLE", expert, 0, paise)));
	}

	public void payoutPaid(UUID payoutId, UUID expert, long paise) {
		post("PAYOUT", "payout:" + payoutId, null, List.of(
				new Line("WORKER_PAYABLE", expert, paise, 0),
				new Line("PAYOUT_CLEARING", null, 0, paise)));
	}

	private void post(String type, String key, UUID bookingId, List<Line> lines) {
		UUID journal = UUID.randomUUID();
		int added = db.update("INSERT INTO ledger_journals (id, event_type, event_key, booking_id) VALUES (?, ?, ?, ?) "
				+ "ON CONFLICT (event_key) DO NOTHING", journal, type, key, bookingId);
		if (added == 0) {
			return;
		}
		for (Line line : lines) {
			db.update("INSERT INTO ledger_lines (journal_id, account, party_id, debit_paise, credit_paise) "
					+ "VALUES (?, ?, ?, ?, ?)", journal, line.account(), line.party(), line.debit(), line.credit());
		}
	}

	/** Account balances for reconciliation; debits and credits must always be equal overall. */
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public List<Map<String, Object>> trialBalance() {
		return db.json("SELECT account AS \"account\", sum(debit_paise)::bigint AS \"debitPaise\", "
				+ "sum(credit_paise)::bigint AS \"creditPaise\" FROM ledger_lines GROUP BY account ORDER BY account");
	}
}
