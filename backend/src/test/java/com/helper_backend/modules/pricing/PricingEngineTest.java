package com.helper_backend.modules.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.helper_backend.modules.configuration.SettingCatalog.DiscountFunding;
import com.helper_backend.modules.configuration.SettingCatalog.PayModel;
import com.helper_backend.modules.configuration.SettingCatalog.Slab;
import com.helper_backend.modules.configuration.SettingCatalog.TaxMode;

class PricingEngineTest {

	private static final PricingEngine.PayRates RATES = new PricingEngine.PayRates(12_000, 14_000, 1000, 2500, 9_000);

	@Test
	void todaysBillIsUnchanged() {
		// 129 rupee hour, 10 rupee fee, 5% on the service and 18% on the fee.
		var q = PricingEngine.quote(12_900, 25_000, 0, 1000, 0, 500, 1800, TaxMode.EXCLUSIVE);
		assertThat(q.taxPaise()).isEqualTo(825);
		assertThat(q.totalPaise()).isEqualTo(14_725);
		assertThat(q.originalPaise()).isEqualTo(25_000);
	}

	@Test
	void anInclusivePriceNeverAddsFeeOrTaxAgain() {
		var q = PricingEngine.quote(12_900, 12_900, 0, 1000, 0, 500, 1800, TaxMode.INCLUSIVE);
		assertThat(q.totalPaise()).isEqualTo(12_900);
		assertThat(q.taxPaise()).isEqualTo(567 + 153);
		assertThat(q.servicePaise() + q.platformFeePaise() + q.taxPaise()).isEqualTo(12_900);
	}

	@Test
	void surgeSurchargesMinimumAndTravelSlabs() {
		assertThat(PricingEngine.listPrice(10_000, 2000, 500, 0)).isEqualTo(12_500);
		assertThat(PricingEngine.listPrice(7_900, 0, 0, 9_900)).isEqualTo(9_900);
		List<Slab> slabs = List.of(new Slab(2, 0), new Slab(5, 2000));
		assertThat(PricingEngine.travel(1.9, slabs)).isZero();
		assertThat(PricingEngine.travel(4.0, slabs)).isEqualTo(2000);
		assertThat(PricingEngine.travel(30, slabs)).isEqualTo(2000);
		assertThat(PricingEngine.travel(30, List.of())).isZero();
	}

	@Test
	void exactlyOnePayModelApplies() {
		assertThat(pay(PayModel.LEVEL_RATE, DiscountFunding.SHARED, false, false)).isEqualTo(12_000);
		assertThat(pay(PayModel.LEVEL_RATE, DiscountFunding.SHARED, true, false)).isEqualTo(14_000);
		assertThat(pay(PayModel.PLATFORM_PERCENT, DiscountFunding.SHARED, false, false)).isEqualTo(13_410);
		// When the platform funds a discount, the expert is paid as if there were none.
		assertThat(pay(PayModel.PLATFORM_PERCENT, DiscountFunding.PLATFORM, false, false)).isEqualTo(14_310);
		assertThat(pay(PayModel.PLATFORM_FIXED, DiscountFunding.SHARED, false, false)).isEqualTo(12_400);
		// A fixed commission is taken once, not again on extra time.
		assertThat(pay(PayModel.PLATFORM_FIXED, DiscountFunding.SHARED, false, true)).isEqualTo(14_900);
		assertThat(pay(PayModel.WORKER_HOURLY, DiscountFunding.SHARED, false, false)).isEqualTo(9_000);
	}

	@Test
	void revenueLeavesOutTaxAndCountsKnownExpenses() {
		var q = PricingEngine.quote(14_900, 14_900, 0, 1000, 2000, 500, 1800, TaxMode.EXCLUSIVE);
		var r = PricingEngine.revenue(q, 12_000, 5000, 200);
		assertThat(r.workerPayPaise()).isEqualTo(13_000);
		assertThat(r.commissionPaise()).isEqualTo(2_900);
		assertThat(r.grossPaise()).isEqualTo(14_900 + 1000 + 2000 - 13_000);
		assertThat(r.netEstimatePaise()).isEqualTo(r.grossPaise() - PricingEngine.share(q.totalPaise(), 200));
	}

	@Test
	void impossibleAmountsAreRefused() {
		assertThatThrownBy(() -> PricingEngine.quote(100, 100, 100, 0, 0, 0, 0, TaxMode.EXCLUSIVE))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PricingEngine.quote(100, 100, 0, -1, 0, 0, 0, TaxMode.EXCLUSIVE))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PricingEngine.quote(900, 900, 0, 1000, 0, 500, 1800, TaxMode.INCLUSIVE))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private static long pay(PayModel model, DiscountFunding funding, boolean weekend, boolean extension) {
		return PricingEngine.workerPay(model, RATES, 14_900, 1000, funding, 60, weekend, extension);
	}
}
