package com.helper_backend.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Approved business rules ("rules.*"). Where an approved rule contradicts what the apps show today,
 * the app behaviour stays the default and the approved rule is a switch: see docs/business-rules.md.
 */
@ConfigurationProperties(prefix = "rules")
public record RulesProperties(
		@DefaultValue("APP") CancellationPolicy cancellationPolicy,
		Integer beforeAssignmentFeePaise,
		Integer afterAcceptanceFeePaise,
		@DefaultValue("30m") Duration scheduledFreeCancellationBefore,
		@DefaultValue("LEVEL_RATE") EarningsModel earningsModel,
		@DefaultValue("1000") int commissionBasisPoints,
		@DefaultValue("true") boolean enforceOperatingHours,
		@DefaultValue("6") int opensAtHour,
		@DefaultValue("22") int closesAtHour,
		@DefaultValue("300s") Duration allocationTimeout,
		@DefaultValue("true") boolean makerChecker,
		@DefaultValue("24h") Duration payoutDestinationHold,
		@DefaultValue("24h") Duration complaintWindow,
		@DefaultValue("30d") Duration locationRetention,
		@DefaultValue("90d") Duration chatRetention) {

	public enum CancellationPolicy {
		APP, APPROVED
	}

	public enum EarningsModel {
		LEVEL_RATE, COMMISSION
	}

	public RulesProperties {
		// The approved policy has two amounts nobody has decided yet; refuse to guess them.
		if (cancellationPolicy == CancellationPolicy.APPROVED
				&& (beforeAssignmentFeePaise == null || afterAcceptanceFeePaise == null)) {
			throw new IllegalStateException("rules.cancellation-policy=APPROVED needs "
					+ "rules.before-assignment-fee-paise and rules.after-acceptance-fee-paise");
		}
	}

	/** Worker share of the pre-tax service value under the commission model. */
	public int commissionPayPaise(long servicePaise) {
		return Math.toIntExact((servicePaise * (10_000 - commissionBasisPoints) + 5_000) / 10_000);
	}
}
