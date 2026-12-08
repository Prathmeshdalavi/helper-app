package com.helper_backend.config;

import java.util.Arrays;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.helper_backend.common.provider.Providers;

/**
 * Chooses the adapter behind each provider seam. "local" simulates and is refused in production;
 * "none" (the default) reports the service as unavailable.
 */
@Configuration
@EnableConfigurationProperties({ RulesProperties.class, VisitProperties.class })
public class ProviderConfig {

	private static final Logger log = LoggerFactory.getLogger(ProviderConfig.class);

	private final Environment env;

	public ProviderConfig(Environment env) {
		this.env = env;
	}

	private boolean local(String name) {
		String mode = env.getProperty("providers." + name, "none");
		if (mode.equals("none")) {
			return false;
		}
		if (!mode.equals("local")) {
			throw new IllegalStateException("providers." + name + "=" + mode + " has no adapter yet");
		}
		if (Arrays.asList(env.getActiveProfiles()).contains("prod")
				|| Arrays.asList(env.getActiveProfiles()).contains("staging")) {
			throw new IllegalStateException("providers." + name + "=local is a simulation and cannot run here");
		}
		return true;
	}

	private static Providers.Delivery simulated(String what, UUID id) {
		log.info("DEV-ONLY simulated {} for {}", what, id);
		return new Providers.Delivery(true, true, "SIM-" + UUID.randomUUID());
	}

	private static final Providers.Delivery UNAVAILABLE = new Providers.Delivery(false, false, null);

	@Bean
	@ConditionalOnMissingBean
	Providers.Push push() {
		boolean local = local("push");
		return (user, title, body) -> local ? simulated("push", user) : UNAVAILABLE;
	}

	@Bean
	@ConditionalOnMissingBean
	Providers.WhatsApp whatsApp() {
		boolean local = local("whatsapp");
		return (user, template, body) -> local ? simulated("whatsapp", user) : UNAVAILABLE;
	}

	@Bean
	@ConditionalOnMissingBean
	Providers.MaskedCalling maskedCalling() {
		boolean local = local("calling");
		return (booking, caller, callee) -> local ? simulated("masked call", booking) : UNAVAILABLE;
	}

	@Bean
	@ConditionalOnMissingBean
	Providers.Payout payout() {
		boolean local = local("payout");
		return (payout, amount) -> local ? simulated("payout", payout) : UNAVAILABLE;
	}

	/** No bank is asked, so nothing is ever marked verified here. */
	@Bean
	@ConditionalOnMissingBean
	Providers.BankVerification bankVerification() {
		return expert -> Providers.Verification.PENDING;
	}

	@Bean
	@ConditionalOnMissingBean
	Providers.Kyc kyc() {
		return (expert, type) -> Providers.Verification.PENDING;
	}

	/** Real straight-line distance; the travel time is only an estimate at 18 km/h. */
	@Bean
	@ConditionalOnMissingBean
	Providers.Maps maps() {
		return (lat1, lng1, lat2, lng2) -> {
			double km = Geo.distanceKm(lat1, lng1, lat2, lng2);
			return new Providers.Route(km, (int) Math.max(1, Math.ceil(km / 18 * 60)), true);
		};
	}
}
