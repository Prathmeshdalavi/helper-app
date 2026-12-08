package com.helper_backend.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Business rules and integration settings (the "platform.*" properties). */
@ConfigurationProperties(prefix = "platform")
public record PlatformProperties(
		@DefaultValue Booking booking,
		@DefaultValue Payments payments,
		@DefaultValue Data data,
		@DefaultValue Admin admin) {

	/** Values match what the customer app displays today. */
	public record Booking(
			@DefaultValue("Asia/Kolkata") String zone,
			@DefaultValue("1000") int platformFeePaise,
			@DefaultValue("500") int serviceTaxBasisPoints,
			@DefaultValue("1800") int feeTaxBasisPoints,
			@DefaultValue("4900") int cancellationFeePaise,
			@DefaultValue("2h") Duration freeCancellationBefore,
			@DefaultValue("1000") int peakSurchargePaise,
			@DefaultValue("1h") Duration sameDayLead,
			@DefaultValue("7") int bookableDays,
			@DefaultValue("30m") Duration paymentWindow,
			@DefaultValue("30m") Duration dispatchLead,
			@DefaultValue("60m") Duration unassignedTimeout,
			@DefaultValue("60s") Duration offerTtl,
			@DefaultValue("10") int defaultEtaMinutes) {
	}

	/** provider: "none" (UPI unavailable) or "sandbox" (local testing only, refused in prod). */
	public record Payments(@DefaultValue("none") String provider, String webhookSecret) {
	}

	public record Data(String encryptionKey, @DefaultValue("./var/storage") String storageDir,
			@DefaultValue("5242880") int maxUploadBytes, @DefaultValue List<String> previousKeys) {
	}

	/** Phone numbers (10 digits) allowed to sign in as administrators. Empty = no admin access. */
	public record Admin(@DefaultValue List<String> phones) {
	}
}
