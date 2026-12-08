package com.helper_backend.modules.pricing;

import java.util.List;

import com.helper_backend.modules.configuration.SettingCatalog.DiscountFunding;
import com.helper_backend.modules.configuration.SettingCatalog.PayModel;
import com.helper_backend.modules.configuration.SettingCatalog.Slab;
import com.helper_backend.modules.configuration.SettingCatalog.TaxMode;

/**
 * The only place money is calculated. Pure arithmetic on integer paise; percentages are basis points
 * and round half up to a paisa. Nothing here reads a setting or the database.
 */
public final class PricingEngine {

	/** One booking's money: total = service + platformFee + travel + tax. */
	public record Quote(long servicePaise, long originalPaise, long discountPaise, long platformFeePaise,
			long travelPaise, long taxPaise, long totalPaise) {
	}

	/** What the platform keeps. Tax is not revenue; net subtracts only the expenses that are known. */
	public record Revenue(long workerPayPaise, long commissionPaise, long grossPaise, long gatewayExpensePaise,
			long netEstimatePaise) {
	}

	private PricingEngine() {
	}

	/** Share of an amount, rounded half up. */
	public static long share(long paise, long basisPoints) {
		return (paise * basisPoints + 5_000) / 10_000;
	}

	/** The listed price of a visit before any discount: base, surge, flat surcharges, then the minimum. */
	public static long listPrice(long basePaise, int surgeBp, long surchargePaise, long minimumPaise) {
		return Math.max(basePaise + share(basePaise, surgeBp) + surchargePaise, minimumPaise);
	}

	public static long hourly(long hourlyPaise, int minutes) {
		return (hourlyPaise * minutes + 30) / 60;
	}

	/** The charge of the first slab that reaches the distance; beyond the last slab, the last charge. */
	public static long travel(double distanceKm, List<Slab> slabs) {
		for (Slab slab : slabs) {
			if (distanceKm <= slab.upToKm()) {
				return slab.paise();
			}
		}
		return slabs.isEmpty() ? 0 : slabs.get(slabs.size() - 1).paise();
	}

	/**
	 * EXCLUSIVE adds fee and tax on top of the price. INCLUSIVE treats the price as the final amount,
	 * with fee and tax inside it; the customer is never charged either one twice.
	 */
	public static Quote quote(long listPaise, long originalPaise, long discountPaise, long feePaise, long travelPaise,
			int serviceTaxBp, int feeTaxBp, TaxMode mode) {
		if (listPaise <= 0 || discountPaise < 0 || discountPaise >= listPaise || feePaise < 0 || travelPaise < 0
				|| serviceTaxBp < 0 || feeTaxBp < 0) {
			throw new IllegalArgumentException("Impossible price");
		}
		long service = listPaise - discountPaise;
		long fee = feePaise;
		long travel = travelPaise;
		long tax;
		if (mode == TaxMode.EXCLUSIVE) {
			tax = (service * serviceTaxBp + travel * serviceTaxBp + fee * feeTaxBp + 5_000) / 10_000;
		} else {
			long serviceTax = included(service - feePaise, serviceTaxBp);
			long feeTax = included(feePaise, feeTaxBp);
			long travelTax = included(travelPaise, serviceTaxBp);
			service = service - feePaise - serviceTax;
			fee = feePaise - feeTax;
			travel = travelPaise - travelTax;
			tax = serviceTax + feeTax + travelTax;
		}
		if (service <= 0) {
			throw new IllegalArgumentException("The fee is larger than the price");
		}
		return new Quote(service, Math.max(originalPaise, service), discountPaise, fee, travel, tax,
				service + fee + travel + tax);
	}

	/** Tax already inside a tax-inclusive amount, rounded half up. */
	private static long included(long gross, int basisPoints) {
		return (gross * basisPoints + (10_000 + basisPoints) / 2) / (10_000 + basisPoints);
	}

	/** Terms that decide one expert's pay. Exactly one model applies at a time. */
	public record PayRates(int weekdayHourlyPaise, int weekendHourlyPaise, int commissionBp, int fixedPaise,
			int workerHourlyPaise) {
	}

	/**
	 * @param extension true for paid extra time: a fixed commission was already taken on the booking
	 *                  itself and is not taken again
	 */
	public static long workerPay(PayModel model, PayRates rates, long servicePaise, long discountPaise,
			DiscountFunding funding, int minutes, boolean weekend, boolean extension) {
		long base = funding == DiscountFunding.PLATFORM ? servicePaise + discountPaise : servicePaise;
		return switch (model) {
			// The worker app's rate card, rounded to whole rupees as the app shows it.
			case LEVEL_RATE -> ((long) (weekend ? rates.weekendHourlyPaise() : rates.weekdayHourlyPaise()) * minutes
					+ 3_000) / 6_000 * 100;
			case PLATFORM_PERCENT -> share(base, 10_000L - rates.commissionBp());
			case PLATFORM_FIXED -> extension ? base : Math.max(0, base - rates.fixedPaise());
			case WORKER_HOURLY -> hourly(rates.workerHourlyPaise(), minutes);
		};
	}

	public static Revenue revenue(Quote q, long servicePayPaise, int travelWorkerShareBp, int gatewayExpenseBp) {
		long travelPay = share(q.travelPaise(), Math.max(0, travelWorkerShareBp));
		long workerPay = servicePayPaise + travelPay;
		long gross = q.servicePaise() + q.platformFeePaise() + q.travelPaise() - workerPay;
		long gateway = share(q.totalPaise(), gatewayExpenseBp);
		return new Revenue(workerPay, q.servicePaise() - servicePayPaise, gross, gateway, gross - gateway);
	}
}
