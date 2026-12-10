package com.helper_backend.modules.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.storage.BlobStore;
import com.helper_backend.config.PlatformProperties;

/** The decisions of the start-up key check. The SQL it uses is covered by EncryptionKeyCheckIntegrationTest. */
class EncryptionKeyCheckTest {

	private static final String KEY = "the-right-key-used-only-inside-this-unit-test-0";
	private static final String OLD = "an-older-key-used-only-inside-this-unit-test-1";
	private static final String WRONG = "a-wrong-key-used-only-inside-this-unit-test-22";

	private final Db db = mock(Db.class);
	private final BlobStore blobs = mock(BlobStore.class);
	private final List<String> sealedValues = new ArrayList<>();
	private final Map<String, String> files = new HashMap<>();
	private final Map<String, byte[]> stored = new HashMap<>();

	private static Crypto crypto(String current, String... previous) {
		return new Crypto(new PlatformProperties(null, null,
				new PlatformProperties.Data(current, "unused", 1, List.of(previous)), null));
	}

	@BeforeEach
	void setUp() {
		// Stands in for the database: one table with sealed values, and stored_files.
		when(db.rows(anyString())).thenAnswer(inv -> {
			String sql = inv.getArgument(0);
			List<Db.Row> rows = new ArrayList<>();
			if (sql.contains("FROM stored_files")) {
				files.forEach((key, id) -> rows.add(new Db.Row(Map.of("k", id, "storage_key", key))));
			} else if (sql.contains("FROM sms_outbox")) {
				sealedValues.forEach(v -> rows.add(new Db.Row(Map.of("k", keyIdOf(v), "v", v))));
			}
			return rows;
		});
		when(blobs.read(anyString())).thenAnswer(inv -> {
			byte[] bytes = stored.get(inv.<String>getArgument(0));
			if (bytes == null) {
				throw new UncheckedIOException(new java.io.IOException("missing"));
			}
			return bytes;
		});
	}

	private static String keyIdOf(String sealed) {
		byte[] b = Base64.getDecoder().decode(sealed);
		return b[0] == 'H' && b[1] == 'C' && b[2] == 1 ? HexFormat.of().formatHex(b, 3, 7) : "";
	}

	private void storeFile(String key, Crypto sealedBy) {
		stored.put(key, sealedBy.encrypt("file".getBytes(StandardCharsets.UTF_8)));
		files.put(key, sealedBy.currentKeyId());
	}

	@Test
	void dataSealedWithTheConfiguredKeyPasses() {
		Crypto crypto = crypto(KEY);
		sealedValues.add(crypto.encryptText("+919876543210"));
		storeFile("kyc/a", crypto);

		var result = new EncryptionKeyCheck(db, crypto, blobs).check();

		assertThat(result.problems()).isEmpty();
		assertThat(result.warnings()).isEmpty();
		assertThat(result.valuesChecked()).isEqualTo(1);
		assertThat(result.filesChecked()).isEqualTo(1);
	}

	@Test
	void aWrongKeyStopsTheStartAndNoValueIsQuoted() {
		String sealed = crypto(KEY).encryptText("+919876543210");
		sealedValues.add(sealed);
		storeFile("kyc/a", crypto(KEY));
		EncryptionKeyCheck check = new EncryptionKeyCheck(db, crypto(WRONG), blobs);

		var result = check.check();

		assertThat(result.problems()).hasSize(2);
		assertThat(result.problems().get(0)).contains("sms_outbox.phone_enc", crypto(KEY).currentKeyId(), "not configured");
		assertThat(result.problems().get(1)).contains("stored_files");
		assertThatThrownBy(check::afterSingletonsInstantiated)
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("not starting")
				.hasMessageNotContaining(sealed)
				.hasMessageNotContaining("9876543210")
				.hasMessageNotContaining(KEY)
				.hasMessageNotContaining(WRONG);
	}

	@Test
	void dataUnderAPreviousKeyPassesWhileThatKeyIsListed() {
		sealedValues.add(crypto(OLD).encryptText("old"));
		sealedValues.add(crypto(KEY).encryptText("new"));
		storeFile("kyc/old", crypto(OLD));

		assertThat(new EncryptionKeyCheck(db, crypto(KEY, OLD), blobs).check().problems()).isEmpty();
		assertThat(new EncryptionKeyCheck(db, crypto(KEY), blobs).check().problems()).hasSize(2);
	}

	@Test
	void aMissingFileOnlyWarns() {
		Crypto crypto = crypto(KEY);
		storeFile("kyc/a", crypto);
		stored.clear();

		var result = new EncryptionKeyCheck(db, crypto, blobs).check();

		assertThat(result.problems()).isEmpty();
		assertThat(result.warnings()).singleElement().asString().contains("STORAGE_DIR");
	}

	@Test
	void aDamagedValueUnderAConfiguredKeyOnlyWarns() {
		Crypto crypto = crypto(KEY);
		byte[] sealed = crypto.encrypt("value".getBytes(StandardCharsets.UTF_8));
		sealed[sealed.length - 1] ^= 1;
		sealedValues.add(Base64.getEncoder().encodeToString(sealed));

		var result = new EncryptionKeyCheck(db, crypto, blobs).check();

		assertThat(result.problems()).isEmpty();
		assertThat(result.warnings()).singleElement().asString().contains("does not open");
	}

	@Test
	void dataFromBeforeKeyIdsMustOpenWithAConfiguredKey() throws Exception {
		// The format before key ids: 12-byte IV, then the AES-GCM output.
		byte[] iv = new byte[12];
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(
				MessageDigest.getInstance("SHA-256").digest(KEY.getBytes(StandardCharsets.UTF_8)), "AES"),
				new GCMParameterSpec(128, iv));
		byte[] body = cipher.doFinal("legacy".getBytes(StandardCharsets.UTF_8));
		sealedValues.add(Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + body.length).put(iv).put(body).array()));

		assertThat(new EncryptionKeyCheck(db, crypto(KEY), blobs).check().problems()).isEmpty();
		assertThat(new EncryptionKeyCheck(db, crypto(WRONG), blobs).check().problems())
				.singleElement().asString().contains("before key ids");
	}

	@Test
	void anEmptyDatabasePasses() {
		var result = new EncryptionKeyCheck(db, crypto(KEY), blobs).check();
		assertThat(result.problems()).isEmpty();
		assertThat(result.valuesChecked()).isZero();
	}
}
