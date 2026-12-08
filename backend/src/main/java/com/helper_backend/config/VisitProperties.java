package com.helper_backend.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits for visits and onboarding ("visit.*"). Values the business has not fixed are marked
 * provisional in docs/business-rules.md.
 */
@ConfigurationProperties(prefix = "visit")
public record VisitProperties(
		@DefaultValue("15m") Duration customerNoShowAfter,
		@DefaultValue("50") int customerNoShowPercent,
		@DefaultValue("15m") Duration workerNoShowAfter,
		@DefaultValue("1000") int tipMinPaise,
		@DefaultValue("200000") int tipMaxPaise,
		@DefaultValue("7d") Duration tipWindow,
		@DefaultValue("30m") Duration reminderBefore,
		@DefaultValue("30m") Duration overdueAfter,
		@DefaultValue("100") int arrivalRadiusMeters,
		@DefaultValue("50") int gpsAccuracyMeters,
		@DefaultValue("true") boolean highRiskChecks,
		@DefaultValue("false") boolean strictOnboarding,
		@DefaultValue("2") int minReferences) {
}
