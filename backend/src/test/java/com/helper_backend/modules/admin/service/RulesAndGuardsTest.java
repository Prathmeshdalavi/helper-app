package com.helper_backend.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.helper_backend.common.provider.Providers;
import com.helper_backend.config.ProviderConfig;
import com.helper_backend.config.RulesProperties;

class RulesAndGuardsTest {

	@Test
	void authenticatorCodesMatchTheRfcVector() {
		byte[] key = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
		assertThat(Totp.code(key, 59 / 30)).isEqualTo("287082");
		assertThat(Totp.code(key, 1111111109L / 30)).isEqualTo("081804");
	}

	@Test
	void rankingUsesTheApprovedWeights() {
		assertThat(DispatchService.score(0, 0.0, 5.0, 100, 0)).isEqualTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(DispatchService.score(30, 5.0, 5.0, 100, 0)).isEqualTo(0.35, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(DispatchService.score(5, 1.0, 4.0, 10, 2)).isGreaterThan(DispatchService.score(20, 4.0, 5.0, 100, 0));
	}

	@Test
	void theApprovedCancellationPolicyWillNotGuessUndecidedAmounts() {
		assertThatThrownBy(() -> rules(RulesProperties.CancellationPolicy.APPROVED, null, null))
				.hasMessageContaining("before-assignment-fee-paise");
		assertThat(rules(RulesProperties.CancellationPolicy.APPROVED, 100, 200).commissionPayPaise(14_900))
				.isEqualTo(13_410);
	}

	@Test
	void simulatedProvidersCannotStartInProductionOrStaging() {
		for (String profile : new String[] { "prod", "staging" }) {
			new ApplicationContextRunner().withUserConfiguration(ProviderConfig.class)
					.withPropertyValues("spring.profiles.active=" + profile, "providers.push=local")
					.run(context -> assertThat(context).hasFailed());
		}
		new ApplicationContextRunner().withUserConfiguration(ProviderConfig.class)
				.withPropertyValues("spring.profiles.active=prod").run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context.getBean(Providers.Payout.class).transfer(null, 1).accepted()).isFalse();
				});
	}

	private static RulesProperties rules(RulesProperties.CancellationPolicy policy, Integer before, Integer after) {
		Duration hour = Duration.ofHours(1);
		return new RulesProperties(policy, before, after, hour, RulesProperties.EarningsModel.COMMISSION, 1000, true, 6,
				22, hour, true, hour, hour, hour, hour);
	}
}
