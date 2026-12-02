package com.helper_backend.config;

import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import com.helper_backend.modules.auth.service.HttpSmsSender;
import com.helper_backend.modules.auth.service.LoggingSmsSender;
import com.helper_backend.modules.auth.service.SmsSender;
import com.helper_backend.modules.auth.service.UnconfiguredSmsSender;

import tools.jackson.databind.ObjectMapper;

/** Chooses the SMS implementation with app.sms.provider: "log" (dev), "http" (relay) or "none". */
@Configuration
public class SmsConfig {

	@Bean
	@ConditionalOnProperty(name = "app.sms.provider", havingValue = "log")
	SmsSender loggingSmsSender(Environment env) {
		if (env.acceptsProfiles(Profiles.of("prod"))) {
			throw new IllegalStateException("The log SMS provider is not allowed in production");
		}
		return new LoggingSmsSender();
	}

	@Bean
	@ConditionalOnProperty(name = "app.sms.provider", havingValue = "http")
	SmsSender httpSmsSender(@Value("${app.sms.http.url}") URI url, @Value("${app.sms.http.token:}") String token,
			@Value("${app.sms.http.otp-template:Your HerCare code is {code}}") String template,
			ObjectMapper json, Environment env) {
		if (env.acceptsProfiles(Profiles.of("prod")) && !"https".equalsIgnoreCase(url.getScheme())) {
			throw new IllegalStateException("The SMS relay must use https in production");
		}
		return new HttpSmsSender(url, token, template, json);
	}

	@Bean
	@ConditionalOnMissingBean(SmsSender.class)
	SmsSender unconfiguredSmsSender() {
		return new UnconfiguredSmsSender();
	}
}
