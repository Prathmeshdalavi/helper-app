package com.helper_backend.modules.helper.service;

import java.time.DayOfWeek;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.provider.Providers;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.util.Money;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.helper.dto.ExpertRequests;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;

/** Earnings are a ledger; every total is derived from it, with the app's own formulas. */
@Service
@Transactional
public class EarningsService {

	private static final Pattern UPI = Pattern.compile("^[\\w.\\-]{2,}@[a-zA-Z]{2,}$");
	private static final Pattern ACCOUNT = Pattern.compile("^[0-9]{9,18}$");
	private static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");

	record Month(long jobs, long incentives, long referral, long tips, long productCost, long cashCollected,
			long earlyPayout, int panTaxBp, int noPanTaxBp) {

		/** The configured rate, rounded to whole rupees as the app does. */
		long tax(boolean hasPan) {
			return ((jobs + incentives + referral) * (hasPan ? panTaxBp : noPanTaxBp) + 500_000) / 1_000_000 * 100;
		}

		long total(boolean hasPan) {
			return jobs + incentives + referral + tips - productCost - tax(hasPan);
		}

		long remaining(boolean hasPan) {
			return total(hasPan) - cashCollected - earlyPayout;
		}
	}

	private final Db db;
	private final ExpertService experts;
	private final ScheduleRules schedule;
	private final Crypto crypto;
	private final Audit audit;

	private final Providers.BankVerification bank;
	private final Clock clock;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public EarningsService(Db db, ExpertService experts, ScheduleRules schedule, Crypto crypto, Audit audit,
			Providers.BankVerification bank, Clock clock,
			ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.bank = bank;
		this.clock = clock;
		this.db = db;
		this.experts = experts;
		this.schedule = schedule;
		this.crypto = crypto;
		this.audit = audit;
	}

	public Map<String, Object> summary(UUID expert, int monthsBack) {
		experts.require(expert, false);
		int back = Math.max(0, Math.min(monthsBack, 12));
		LocalDate today = schedule.today();
		boolean pan = hasPan(expert);
		Month m = month(expert, today.minusMonths(back));
		Map<String, Object> month = new LinkedHashMap<>();
		month.put("jobs", Money.rupees(m.jobs()));
		month.put("incentives", Money.rupees(m.incentives()));
		month.put("referral", Money.rupees(m.referral()));
		month.put("tips", Money.rupees(m.tips()));
		month.put("productCost", Money.rupees(m.productCost()));
		month.put("cashCollected", Money.rupees(m.cashCollected()));
		month.put("earlyPayout", Money.rupees(m.earlyPayout()));
		month.put("tax", Money.rupees(m.tax(pan)));
		month.put("total", Money.rupees(m.total(pan)));
		month.put("remaining", Money.rupees(m.remaining(pan)));

		LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		List<Number> week = new ArrayList<>();
		for (int i = 0; i < 7; i++) {
			week.add(Money.rupees(db.count("SELECT coalesce(sum(amount_paise), 0) FROM earning_entries "
					+ "WHERE expert_id = ? AND type = 'JOB' AND occurred_on = ?", expert, monday.plusDays(i))));
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("monthsBack", back);
		out.put("month", month);
		out.put("week", week);
		out.put("hasPan", pan);
		out.put("earlyLimit", Money.rupees(earlyLimit(expert, pan)));
		out.put("earlyStep", Money.rupees(configuration.current().get(settings.earlyPayoutStepPaise)));
		out.put("payoutAccountStatus", db.find("SELECT verification_status FROM payout_accounts WHERE expert_id = ?",
				expert).map(r -> r.str("verification_status")).orElse(null));
		out.put("payoutAccount", db.find("SELECT masked FROM payout_accounts WHERE expert_id = ?", expert)
				.map(r -> r.str("masked")).orElse(null));
		return out;
	}

	public List<Map<String, Object>> payouts(UUID expert) {
		experts.require(expert, false);
		return db.json("SELECT id, paid_on AS \"date\", amount_paise AS \"amountPaise\", status, "
				+ "CASE kind WHEN 'EARLY' THEN 'Early payout' ELSE 'Weekly payout' END AS \"kind\" "
				+ "FROM payouts WHERE expert_id = ? ORDER BY paid_on DESC, created_at DESC LIMIT 100", expert);
	}

	/** Account numbers are encrypted at rest; only the mask is ever returned. */
	public Map<String, Object> linkAccount(UUID expert, ExpertRequests.PayoutAccount req) {
		experts.require(expert, true);
		String masked;
		String secret;
		if ("UPI".equals(req.kind())) {
			String upi = req.upiId() == null ? "" : req.upiId().trim();
			if (!UPI.matcher(upi).matches()) {
				throw invalid("upiId", "Enter a valid UPI ID");
			}
			int at = upi.indexOf('@');
			masked = upi.substring(0, 2) + "***" + upi.substring(at);
			secret = upi;
		} else {
			String account = req.accountNumber() == null ? "" : req.accountNumber().trim();
			String ifsc = req.ifsc() == null ? "" : req.ifsc().trim().toUpperCase(java.util.Locale.ROOT);
			if (!ACCOUNT.matcher(account).matches()) {
				throw invalid("accountNumber", "Enter a valid account number");
			}
			if (!IFSC.matcher(ifsc).matches()) {
				throw invalid("ifsc", "Enter a valid IFSC code");
			}
			masked = "A/c ****" + account.substring(account.length() - 4) + " (" + ifsc.substring(0, 4) + ")";
			secret = account + "|" + ifsc;
		}
		// Changing an existing destination holds payouts for a while, so a stolen login cannot redirect money.
		boolean changing = db.count("SELECT count(*) FROM payout_accounts WHERE expert_id = ?", expert) > 0;
		db.update("INSERT INTO payout_accounts (expert_id, kind, masked, secret) VALUES (?, ?, ?, ?) "
				+ "ON CONFLICT (expert_id) DO UPDATE SET kind = excluded.kind, masked = excluded.masked, "
				+ "secret = excluded.secret, updated_at = now()", expert, req.kind(), masked, crypto.encryptText(secret));
		db.update("UPDATE payout_accounts SET verification_status = ?, hold_until = ? WHERE expert_id = ?",
				bank.verify(expert), changing
				? clock.instant().plusSeconds(3600L * configuration.current().get(settings.payoutHoldHours))
				: null, expert);
		audit.record(expert, "PAYOUT_ACCOUNT_CHANGED", "expert", expert, req.kind());
		return summary(expert, 0);
	}

	/** Records the request; an operator (or a future payout provider) marks it paid or failed. */
	public Map<String, Object> earlyPayout(UUID expert, int amountRupees) {
		experts.require(expert, true); // the row lock stops two requests spending the same limit
		long amount = amountRupees * 100L;
		if (db.count("SELECT count(*) FROM payout_accounts WHERE expert_id = ?", expert) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Link a UPI ID or bank account first");
		}
		if (amount <= 0 || amount % configuration.current().get(settings.earlyPayoutStepPaise) != 0 || amount > earlyLimit(expert, hasPan(expert))) {
			throw new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "That amount is not available");
		}
		requireMinimum(amount);
		UUID id = UUID.randomUUID();
		LocalDate today = schedule.today();
		db.update("INSERT INTO payouts (id, expert_id, amount_paise, kind, status, paid_on) "
				+ "VALUES (?, ?, ?, 'EARLY', 'processing', ?)", id, expert, amount, today);
		db.update("INSERT INTO earning_entries (expert_id, type, amount_paise, occurred_on, payout_id) "
				+ "VALUES (?, 'EARLY_PAYOUT', ?, ?, ?)", expert, amount, today, id);
		audit.record(expert, "EARLY_PAYOUT_REQUESTED", "payout", id, String.valueOf(amount));
		return summary(expert, 0);
	}

	/** Created by operations; never more than what is still due. */
	public UUID weeklyPayout(UUID createdBy, UUID expert, int amountRupees) {
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		long amount = amountRupees * 100L;
		if (amount <= 0 || amount > month(expert, schedule.today()).remaining(
				"verified".equals(experts.documents(expert).get("pan")))) {
			throw new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "That is more than is due");
		}
		requireMinimum(amount);
		UUID id = UUID.randomUUID();
		LocalDate today = schedule.today();
		db.update("INSERT INTO payouts (id, expert_id, amount_paise, kind, status, paid_on, created_by) "
				+ "VALUES (?, ?, ?, 'WEEKLY', 'processing', ?, ?)", id, expert, amount, today, createdBy);
		db.update("INSERT INTO earning_entries (expert_id, type, amount_paise, occurred_on, payout_id) "
				+ "VALUES (?, 'EARLY_PAYOUT', ?, ?, ?)", expert, amount, today, id);
		return id;
	}

	private void requireMinimum(long amount) {
		int minimum = configuration.current().get(settings.payoutMinimumPaise);
		if (amount < minimum) {
			throw new ApiException(ErrorCode.INVALID_STATE, "The smallest payout is " + Money.rupees(minimum) + " rupees");
		}
	}

	/** What is still due this month: used for early payouts and shop orders. */
	long remainingPaise(UUID expert) {
		return month(expert, schedule.today()).remaining(hasPan(expert));
	}

	private long earlyLimit(UUID expert, boolean pan) {
		ConfigSnapshot config = configuration.current();
		long limit = Math.max(0,
				month(expert, schedule.today()).remaining(pan) * config.get(settings.earlyPayoutPercent) / 100);
		return limit - limit % config.get(settings.earlyPayoutStepPaise);
	}

	private boolean hasPan(UUID expert) {
		return "verified".equals(experts.documents(expert).get("pan"));
	}

	private Month month(UUID expert, LocalDate any) {
		LocalDate from = any.withDayOfMonth(1);
		Map<String, Long> sums = new java.util.HashMap<>();
		db.rows("SELECT type, sum(amount_paise) AS total FROM earning_entries WHERE expert_id = ? "
				+ "AND occurred_on >= ? AND occurred_on < ? GROUP BY type", expert, from, from.plusMonths(1))
				.forEach(r -> sums.put(r.str("type"), r.lng("total")));
		// A past month keeps the tax rate that was in force when it ended.
		java.time.Instant end = from.plusMonths(1).atStartOfDay(schedule.zone()).toInstant().minusMillis(1);
		ConfigSnapshot rates = configuration.at(end.isBefore(clock.instant()) ? end : clock.instant());
		return new Month(sums.getOrDefault("JOB", 0L), sums.getOrDefault("INCENTIVE", 0L),
				sums.getOrDefault("REFERRAL", 0L), sums.getOrDefault("TIP", 0L),
				sums.getOrDefault("PRODUCT_COST", 0L), sums.getOrDefault("CASH_COLLECTED", 0L),
				sums.getOrDefault("EARLY_PAYOUT", 0L), rates.get(settings.tdsWithPanBp),
				rates.get(settings.tdsWithoutPanBp));
	}

	public Map<String, Object> rateCard(UUID expert) {
		List<Map<String, Object>> levels = new ArrayList<>();
		ConfigSnapshot config = configuration.current();
		for (ExpertLevel l : ExpertLevel.values()) {
			ConfigContext at = ConfigContext.GLOBAL.withLevel(l.name());
			levels.add(Map.of("label", l.label, "coinsNeeded", experts.coinsNeeded(config, l), "weekdayHourly",
					Money.rupees(config.get(settings.levelWeekdayHourlyPaise, at)), "weekendHourly",
					Money.rupees(config.get(settings.levelWeekendHourlyPaise, at)), "weekdayMinimum", l.weekdayMinimum,
					"weekendMinimum", l.weekendMinimum));
		}
		return Map.of("current", experts.level(expert).label, "levels", levels,
				"checkInBonus", ExpertLevel.CHECK_IN_BONUS, "distanceMin", ExpertLevel.DISTANCE_MIN,
				"distanceMax", ExpertLevel.DISTANCE_MAX, "rainBonus", ExpertLevel.RAIN_BONUS);
	}

	private static ApiException invalid(String field, String message) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of(field, message));
	}
}
