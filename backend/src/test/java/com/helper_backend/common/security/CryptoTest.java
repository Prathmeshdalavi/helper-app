package com.helper_backend.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import com.helper_backend.config.PlatformProperties;

class CryptoTest {

	private static final String OLD = "first-key-used-only-inside-this-unit-test-000";
	private static final String NEW = "second-key-used-only-inside-this-unit-test-11";

	private static Crypto crypto(String current, String... previous) {
		return new Crypto(new PlatformProperties(null, null,
				new PlatformProperties.Data(current, "unused", 1, List.of(previous)), null));
	}

	@Test
	void dataSealedWithAnOldKeyStaysReadableAndCanBeMovedToTheNewOne() {
		String sealedOld = crypto(OLD).encryptText("secret value");
		Crypto rotated = crypto(NEW, OLD);

		assertThat(rotated.decryptText(sealedOld)).isEqualTo("secret value");
		assertThat(rotated.isCurrent(java.util.Base64.getDecoder().decode(sealedOld))).isFalse();
		byte[] moved = rotated.encrypt("secret value".getBytes(StandardCharsets.UTF_8));
		assertThat(rotated.isCurrent(moved)).isTrue();
		assertThat(crypto(NEW).decrypt(moved)).asString(StandardCharsets.UTF_8).isEqualTo("secret value");
		assertThatThrownBy(() -> crypto(NEW).decryptText(sealedOld)).hasMessageContaining("no configured key");
	}

	@Test
	void dataWrittenBeforeKeyIdsIsStillRead() throws Exception {
		// The previous format: 12 byte IV followed by the AES-GCM output.
		byte[] iv = new byte[12];
		iv[0] = 7;
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(
				MessageDigest.getInstance("SHA-256").digest(OLD.getBytes(StandardCharsets.UTF_8)), "AES"),
				new GCMParameterSpec(128, iv));
		byte[] sealed = cipher.doFinal("older".getBytes(StandardCharsets.UTF_8));
		byte[] legacy = ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array();

		assertThat(crypto(OLD).decrypt(legacy)).asString(StandardCharsets.UTF_8).isEqualTo("older");
		assertThat(crypto(NEW, OLD).decrypt(legacy)).asString(StandardCharsets.UTF_8).isEqualTo("older");
		assertThat(crypto(OLD).isCurrent(legacy)).isFalse();
	}

	@Test
	void tamperedDataAndShortKeysAreRefused() {
		Crypto crypto = crypto(OLD);
		byte[] sealed = crypto.encrypt(new byte[] { 1, 2, 3 });
		sealed[sealed.length - 1] ^= 1;
		assertThatThrownBy(() -> crypto.decrypt(sealed)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> crypto(NEW, "too-short")).hasMessageContaining("32 bytes");
	}
}
