package com.helper_backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

class StartupSafetyTest {

	/** Random-looking values made for this test only. */
	private static Map<String, String> safe() {
		Map<String, String> p = new HashMap<>();
		p.put("app.jwt.secret", "Vq3m8Zp1Lr6Tn0Wb4Yc7Hd2Kf9Js5Ga1Xe8Uo");
		p.put("app.otp.pepper", "Mn4Bv7Cx1Za5Sd9Fg3Hj6Kl2Po8Iu0Yt4Re");
		p.put("platform.data.encryption-key", "Qw2Er5Ty8Ui1Op4As7Df0Gh3Jk6Lz9Xc2Vb");
		p.put("spring.datasource.password", "pL9-strong-database-password");
		return p;
	}

	private static java.util.List<String> check(String profile, Map<String, String> properties) {
		MockEnvironment env = new MockEnvironment();
		if (profile != null) {
			env.setActiveProfiles(profile.split(","));
		}
		properties.forEach(env::setProperty);
		return StartupSafety.problems(env);
	}

	@Test
	void aProfileMustBeNamed() {
		new ApplicationContextRunner().withUserConfiguration(StartupSafety.class)
				.run(context -> assertThat(context).hasFailed());
		new ApplicationContextRunner().withUserConfiguration(StartupSafety.class)
				.withPropertyValues("spring.profiles.active=dev").run(context -> assertThat(context).hasNotFailed());
		assertThat(check("something-else", safe())).isNotEmpty();
	}

	@Test
	void productionAndStagingAcceptOnlyASafeSetup() {
		assertThat(check("prod", safe())).isEmpty();
		assertThat(check("staging", safe())).isEmpty();
		assertThat(check("prod,dev", safe())).anyMatch(p -> p.contains("cannot be combined"));
		assertThat(check("staging,test", safe())).anyMatch(p -> p.contains("cannot be combined"));

		Map<String, String> unsafe = Map.ofEntries(
				Map.entry("app.sms.provider", "log"),
				Map.entry("platform.payments.provider", "sandbox"),
				Map.entry("providers.push", "local"),
				Map.entry("providers.whatsapp", "local"),
				Map.entry("providers.calling", "local"),
				Map.entry("providers.payout", "local"),
				Map.entry("admin.phone-login", "true"),
				Map.entry("admin.insecure-cookie", "true"),
				Map.entry("springdoc.swagger-ui.enabled", "true"),
				Map.entry("app.cors.allowed-origins", "*"),
				Map.entry("app.jwt.secret", "dev-only-secret-change-me-0123456789-abcdef"),
				Map.entry("app.otp.pepper", "short"),
				Map.entry("spring.datasource.password", "hercare_dev_password"));
		unsafe.forEach((name, value) -> {
			for (String profile : new String[] { "prod", "staging" }) {
				Map<String, String> p = safe();
				if (name.equals("platform.payments.provider")) {
					p.put("platform.payments.webhook-secret", "Zx5Cv8Bn1Mq4We7Rt0Yu3Io6Pa9Sd2Fg5Hj");
				}
				p.put(name, value);
				assertThat(check(profile, p)).as(profile + " " + name).hasSize(1);
			}
		});
	}

	@Test
	void secretsMustDifferAndAreNeverPrinted() {
		Map<String, String> p = safe();
		p.put("app.otp.pepper", p.get("app.jwt.secret"));
		assertThat(check("prod", p)).anyMatch(m -> m.contains("must be different"))
				.noneMatch(m -> m.contains(p.get("app.jwt.secret")));
	}

	@Test
	void theRepositorysOwnDevelopmentSettingsAreRefusedUnderProduction() throws Exception {
		java.util.Properties dev = new java.util.Properties();
		try (var in = getClass().getResourceAsStream("/application-dev.properties")) {
			dev.load(in);
		}
		Map<String, String> p = new HashMap<>();
		// Take each "${NAME:default}" setting at its built-in default.
		dev.stringPropertyNames().forEach(name -> p.put(name,
				dev.getProperty(name).replaceAll("^\\$\\{[A-Z_]+:(.*)}$", "$1")));
		assertThat(check("prod", p)).anyMatch(m -> m.startsWith("app.jwt.secret"))
				.anyMatch(m -> m.startsWith("platform.data.encryption-key"))
				.anyMatch(m -> m.startsWith("providers.push"))
				.anyMatch(m -> m.startsWith("admin.phone-login"));
	}
}
