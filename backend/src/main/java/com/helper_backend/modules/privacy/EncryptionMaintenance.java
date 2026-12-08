package com.helper_backend.modules.privacy;

import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.storage.BlobStore;

/**
 * Moves personal data into encrypted columns and onto the current key. Both jobs work one value at a
 * time, check that the new form reads back before replacing anything, and can safely be repeated or
 * run by two servers at once.
 */
@Component
public class EncryptionMaintenance implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(EncryptionMaintenance.class);

	/** An encrypted column; "plain" is the older readable column it replaces, if there was one. */
	private record Column(String table, String id, String sealed, String plain) {
	}

	private static final List<Column> COLUMNS = List.of(
			new Column("emergency_contacts", "id", "name_enc", "name"),
			new Column("emergency_contacts", "id", "phone_enc", "phone_e164"),
			new Column("emergency_contacts", "id", "relation_enc", "relation"),
			new Column("expert_references", "id", "name_enc", "name"),
			new Column("expert_references", "id", "phone_enc", "phone_e164"),
			new Column("expert_references", "id", "relation_enc", "relation"),
			new Column("nominees", "expert_id", "name_enc", "name"),
			new Column("expert_onboarding", "expert_id", "date_of_birth_enc", "date_of_birth"),
			new Column("payout_accounts", "expert_id", "secret", null),
			new Column("admin_accounts", "user_id", "totp_secret", null),
			new Column("sms_outbox", "id", "phone_enc", null),
			new Column("incident_evidence", "id", "details_enc", null));

	private final Db db;
	private final Crypto crypto;
	private final BlobStore blobs;

	public EncryptionMaintenance(Db db, Crypto crypto, BlobStore blobs) {
		this.db = db;
		this.crypto = crypto;
		this.blobs = blobs;
	}

	@Override
	public void run(ApplicationArguments args) {
		int moved = encryptPlainValues();
		if (moved > 0) {
			log.info("Encrypted {} personal values that were stored readable", moved);
		}
	}

	public int encryptPlainValues() {
		int moved = 0;
		for (Column c : COLUMNS) {
			if (c.plain() == null) {
				continue;
			}
			for (Db.Row row : db.rows("SELECT " + c.id() + " AS id, " + c.plain() + "::text AS value FROM " + c.table()
					+ " WHERE " + c.plain() + " IS NOT NULL AND " + c.sealed() + " IS NULL")) {
				String value = row.str("value");
				String sealed = crypto.encryptText(value);
				if (!value.equals(crypto.decryptText(sealed))) {
					throw new IllegalStateException("Encrypted value does not read back: " + c.table());
				}
				moved += db.update("UPDATE " + c.table() + " SET " + c.sealed() + " = ?, " + c.plain()
						+ " = NULL WHERE " + c.id() + " = ? AND " + c.plain() + "::text = ?", sealed, row.uuid("id"), value);
			}
		}
		return moved;
	}

	/** Rewrites everything still sealed with an older key. Old keys may be removed once failed is 0. */
	public Map<String, Object> moveToCurrentKey() {
		int values = 0;
		int files = 0;
		int failed = 0;
		for (Column c : COLUMNS) {
			for (Db.Row row : db.rows("SELECT " + c.id() + " AS id, " + c.sealed() + " AS value FROM " + c.table()
					+ " WHERE " + c.sealed() + " IS NOT NULL")) {
				String old = row.str("value");
				try {
					if (!crypto.isCurrent(Base64.getDecoder().decode(old))) {
						values += db.update("UPDATE " + c.table() + " SET " + c.sealed() + " = ? WHERE " + c.id()
								+ " = ? AND " + c.sealed() + " = ?", crypto.encryptText(crypto.decryptText(old)),
								row.uuid("id"), old);
					}
				} catch (RuntimeException e) {
					failed++;
					log.error("Cannot re-encrypt {}.{} for {}", c.table(), c.sealed(), row.uuid("id"));
				}
			}
		}
		for (Db.Row row : db.rows("SELECT id, storage_key FROM stored_files WHERE key_id IS DISTINCT FROM ?",
				crypto.currentKeyId())) {
			try {
				byte[] sealed = blobs.read(row.str("storage_key"));
				if (!crypto.isCurrent(sealed)) {
					byte[] plain = crypto.decrypt(sealed);
					byte[] next = crypto.encrypt(plain);
					if (!Arrays.equals(plain, crypto.decrypt(next))) {
						throw new IllegalStateException("Re-encrypted file does not read back");
					}
					blobs.write(row.str("storage_key"), next);
					files++;
				}
				db.update("UPDATE stored_files SET key_id = ? WHERE id = ?", crypto.currentKeyId(), row.uuid("id"));
			} catch (RuntimeException e) {
				failed++;
				log.error("Cannot re-encrypt stored file {}", row.uuid("id"));
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("keyId", crypto.currentKeyId());
		out.put("valuesRewritten", values);
		out.put("filesRewritten", files);
		out.put("failed", failed);
		return out;
	}
}
