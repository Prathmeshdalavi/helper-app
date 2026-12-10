package com.helper_backend.modules.pricing;

import java.util.List;
import java.util.Map;

import com.helper_backend.config.RulesProperties.CancellationPolicy;
import com.helper_backend.modules.configuration.SettingCatalog.DiscountFunding;
import com.helper_backend.modules.configuration.SettingCatalog.PayModel;
import com.helper_backend.modules.configuration.SettingCatalog.TaxMode;

/**
 * What applied when a booking was made, stored with it and never rewritten. Later configuration changes
 * do not reach an existing booking.
 */
public record BookingTerms(List<Long> configVersions, Price price, Pay pay, Policy policy) {

	public record Price(long listPaise, long surchargePaise, long discountPaise, long servicePaise,
			long platformFeePaise, long travelPaise, long taxPaise, long totalPaise, TaxMode taxMode, int serviceTaxBp,
			int feeTaxBp, int gatewayExpenseBp) {
	}

	/** Rates per level, because the expert is not known yet when the customer books. */
	public record Pay(PayModel model, DiscountFunding discountFunding, int travelWorkerShareBp,
			Map<String, PricingEngine.PayRates> levels) {
	}

	public record Policy(CancellationPolicy cancellation, int cancellationFeePaise, int freeCancellationMinutes,
			int arrivedFeeBp, int beforeAssignmentFeePaise, int afterAcceptanceFeePaise,
			int approvedFreeCancellationMinutes, int approvedArrivedFeeBp, int customerNoShowWaitMinutes,
			int customerNoShowBp, int workerNoShowWaitMinutes, int rescheduleLimit, int complaintWindowHours,
			int maxExtraMinutes, boolean completionCodeRequired, Integer cancellationFeeWorkerShareBp) {

		/** How long before the start a scheduled visit may still be moved or cancelled free. */
		public int freeMinutes() {
			return cancellation == CancellationPolicy.APPROVED ? approvedFreeCancellationMinutes
					: freeCancellationMinutes;
		}
	}
}
