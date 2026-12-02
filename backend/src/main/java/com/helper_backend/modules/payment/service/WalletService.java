package com.helper_backend.modules.payment.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.util.Money;

/** Every balance change happens under a row lock and writes a ledger line in the same transaction. */
@Service
@Transactional
public class WalletService {

	public static final int MIN_TOPUP_PAISE = 5_000;
	public static final int MAX_TOPUP_PAISE = 1_000_000;
	static final int BONUS_THRESHOLD_PAISE = 50_000;
	static final int BONUS_PERCENT = 5;

	private final Db db;

	public WalletService(Db db) {
		this.db = db;
	}

	public Map<String, Object> view(UUID userId) {
		Db.Row w = lock(userId);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("cash", Money.rupees(w.lng("cash_paise")));
		out.put("bonus", Money.rupees(w.lng("bonus_paise")));
		out.put("balance", Money.rupees(w.lng("cash_paise") + w.lng("bonus_paise")));
		out.put("minTopUp", Money.rupees(MIN_TOPUP_PAISE));
		out.put("maxTopUp", Money.rupees(MAX_TOPUP_PAISE));
		out.put("bonusThreshold", Money.rupees(BONUS_THRESHOLD_PAISE));
		out.put("bonusPercent", BONUS_PERCENT);
		out.put("entries", db.json("SELECT title, detail, amount_paise AS \"amountPaise\", created_at AS \"at\" "
				+ "FROM wallet_entries WHERE user_id = ? ORDER BY created_at DESC LIMIT 100", userId));
		return out;
	}

	/** The app rounds the bonus down to whole rupees. */
	public static long bonusFor(long amountPaise) {
		return amountPaise >= BONUS_THRESHOLD_PAISE ? amountPaise * BONUS_PERCENT / 100 / 100 * 100 : 0;
	}

	/** Spends cash first, then bonus. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void spend(UUID userId, long amountPaise, String title, UUID bookingId) {
		Db.Row w = lock(userId);
		long cash = w.lng("cash_paise");
		long bonus = w.lng("bonus_paise");
		if (cash + bonus < amountPaise) {
			throw new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "Wallet balance is too low. Add money first.");
		}
		long fromCash = Math.min(cash, amountPaise);
		db.update("UPDATE wallets SET cash_paise = cash_paise - ?, bonus_paise = bonus_paise - ?, updated_at = now() "
				+ "WHERE user_id = ?", fromCash, amountPaise - fromCash, userId);
		entry(userId, title, null, -amountPaise, bookingId);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void topUp(UUID userId, long amountPaise) {
		lock(userId);
		long bonus = bonusFor(amountPaise);
		db.update("UPDATE wallets SET cash_paise = cash_paise + ?, bonus_paise = bonus_paise + ?, updated_at = now() "
				+ "WHERE user_id = ?", amountPaise, bonus, userId);
		entry(userId, "Added to wallet", null, amountPaise, null);
		if (bonus > 0) {
			entry(userId, "Bonus on top-up", BONUS_PERCENT + "% extra", bonus, null);
		}
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void refund(UUID userId, long amountPaise, String title, UUID bookingId) {
		lock(userId);
		db.update("UPDATE wallets SET cash_paise = cash_paise + ?, updated_at = now() WHERE user_id = ?",
				amountPaise, userId);
		entry(userId, title, "Instant refund", amountPaise, bookingId);
	}

	private Db.Row lock(UUID userId) {
		db.update("INSERT INTO wallets (user_id) VALUES (?) ON CONFLICT (user_id) DO NOTHING", userId);
		return db.require("Wallet", "SELECT cash_paise, bonus_paise FROM wallets WHERE user_id = ? FOR UPDATE", userId);
	}

	private void entry(UUID userId, String title, String detail, long amountPaise, UUID bookingId) {
		db.update("INSERT INTO wallet_entries (user_id, title, detail, amount_paise, booking_id) VALUES (?, ?, ?, ?, ?)",
				userId, title, detail, amountPaise, bookingId);
	}
}
