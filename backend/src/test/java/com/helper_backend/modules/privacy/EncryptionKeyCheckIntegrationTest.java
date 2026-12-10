package com.helper_backend.modules.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.storage.BlobStore;
import com.helper_backend.config.PlatformProperties;

/**
 * The start-up key check against the real schema: its SQL reads the key id out of sealed values, and a
 * different key is refused. The application context starting at all shows the check passes with the
 * right key. It adds one already-sent SMS outbox row and deletes nothing.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class EncryptionKeyCheckIntegrationTest {

	@Autowired
	Db db;
	@Autowired
	Crypto crypto;
	@Autowired
	BlobStore blobs;

	@Test
	void theRightKeyPassesAndAnotherKeyIsRefused() {
		db.update("INSERT INTO sms_outbox (phone_enc, message, status, sent_at) VALUES (?, ?, 'SENT', now())",
				crypto.encryptText("+919000000000"), "Key check sample");

		var right = new EncryptionKeyCheck(db, crypto, blobs).check();
		assertThat(right.problems()).isEmpty();
		assertThat(right.valuesChecked()).isPositive();

		Crypto other = new Crypto(new PlatformProperties(null, null, new PlatformProperties.Data(
				"another-key-used-only-inside-this-test-0123456", "unused", 1, List.of()), null));
		var wrong = new EncryptionKeyCheck(db, other, blobs).check();
		assertThat(wrong.problems()).anySatisfy(p -> assertThat(p)
				.contains("sms_outbox.phone_enc", crypto.currentKeyId(), "not configured"));
	}
}
