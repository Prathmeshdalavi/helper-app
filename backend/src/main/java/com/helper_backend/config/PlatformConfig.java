package com.helper_backend.config;

import java.util.Arrays;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.helper_backend.modules.payment.service.PaymentGateway;
import com.helper_backend.modules.payment.service.SandboxPaymentGateway;
import com.helper_backend.modules.payment.service.UnconfiguredPaymentGateway;

@Configuration
@EnableConfigurationProperties(PlatformProperties.class)
public class PlatformConfig {

	/** Add a real gateway here once a provider is chosen and credentials exist. */
	@Bean
	PaymentGateway paymentGateway(PlatformProperties props, Environment env) {
		String provider = props.payments().provider();
		if ("sandbox".equals(provider)) {
			if (Arrays.asList(env.getActiveProfiles()).contains("prod")) {
				throw new IllegalStateException("The sandbox payment provider is not allowed in production");
			}
			return new SandboxPaymentGateway();
		}
		if (!"none".equals(provider)) {
			throw new IllegalStateException("Unknown payment provider: " + provider);
		}
		return new UnconfiguredPaymentGateway();
	}
}
