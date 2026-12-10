package com.helper_backend.modules.privacy;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.storage.BlobStore;

/**
 * Refuses to start when the configured keys cannot open the data already stored, for example after a
 * restore with the wrong DATA_ENCRYPTION_KEY or a key rotation that dropped the old key too early.
 * Without this the backend starts and reports healthy, every encrypted file and field fails later, and
 * EncryptionMaintenance would seal new values with the wrong key next to the old ones.
 *
 * <p>It runs once all beans exist, before the server accepts requests and before any ApplicationRunner.
 * Every key id found in the data must be configured, and one sample per key id must open. A stored file
 * that is missing only gives a warning (the storage folder may not have been restored yet), and so does
 * a single value that a configured key fails to open (damage, not a wrong key). Messages name tables,
 * columns and key ids only, never a value.
 */
@Component
public class EncryptionKeyCheck implements SmartInitializingSingleton {

	private static final Logger log = LoggerFactory.getLogger(EncryptionKeyCheck.class);

	/** Sealed values start with "HC" 1 and a 4-byte key id; older values have no header. */
	private static final String SAMPLE_PER_KEY = "SELECT DISTINCT ON (k) k, v FROM (SELECT CASE"
			+ " WHEN left(%1$s::text, 12) ~ '^[A-Za-z0-9+/]{12}$'"
			+ " AND substring(decode(left(%1$s::text, 12), 'base64') FROM 1 FOR 3) = '\\x484301'::bytea"
			+ " THEN encode(substring(decode(left(%1$s::text, 12), 'base64') FROM 4 FOR 4), 'hex') ELSE '' END AS k,"
			+ " %1$s::text AS v FROM %2$s WHERE %1$s IS NOT NULL) s ORDER BY k";

	private static final String FILE_PER_KEY = "SELECT DISTINCT ON (k) coalesce(key_id, '') AS k, storage_key"
			+ " FROM stored_files ORDER BY k";

	/** What the check found: problems stop the start, warnings are only logged. */
	public record Result(List<String> problems, List<String> warnings, int valuesChecked, int filesChecked) {
	}

	private final Db db;
	private final Crypto crypto;
	private final BlobStore blobs;

	public EncryptionKeyCheck(Db db, Crypto crypto, BlobStore blobs) {
		this.db = db;
		this.crypto = crypto;
		this.blobs = blobs;
	}

	@Override
	public void afterSingletonsInstantiated() {
		Result result = check();
		result.warnings().forEach(log::warn);
		if (!result.problems().isEmpty()) {
			throw new IllegalStateException("The encryption keys do not match the stored data, not starting: "
					+ String.join("; ", result.problems())
					+ ". Set DATA_ENCRYPTION_KEY (and DATA_ENCRYPTION_PREVIOUS_KEYS) to the keys this data was sealed with.");
		}
		log.info("Encryption key check passed: {} sealed values and {} files opened with the configured keys",
				result.valuesChecked(), result.filesChecked());
	}

	public Result check() {
		List<String> problems = new ArrayList<>();
		List<String> warnings = new ArrayList<>();
		int values = 0;
		for (EncryptionMaintenance.Column c : EncryptionMaintenance.COLUMNS) {
			String where = c.table() + "." + c.sealed();
			for (Db.Row row : db.rows(SAMPLE_PER_KEY.formatted(c.sealed(), c.table()))) {
				String id = row.str("k");
				if (!id.isEmpty() && !crypto.hasKey(id)) {
					problems.add(where + " holds data sealed with key id " + id + ", which is not configured");
					continue;
				}
				values++;
				if (!opens(() -> crypto.decrypt(Base64.getDecoder().decode(row.str("v"))))) {
					if (id.isEmpty()) {
						problems.add(where + " holds data from before key ids that no configured key opens");
					} else {
						warnings.add(where + ": a value sealed with key id " + id + " does not open (damaged?)");
					}
				}
			}
		}
		int files = 0;
		for (Db.Row row : db.rows(FILE_PER_KEY)) {
			String id = row.str("k");
			if (!id.isEmpty() && !crypto.hasKey(id)) {
				problems.add("stored_files holds files sealed with key id " + id + ", which is not configured");
				continue;
			}
			byte[] sealed;
			try {
				sealed = blobs.read(row.str("storage_key"));
			} catch (RuntimeException e) {
				warnings.add("A stored file is missing from STORAGE_DIR; was the storage folder restored?");
				continue;
			}
			files++;
			if (!opens(() -> crypto.decrypt(sealed))) {
				if (id.isEmpty()) {
					problems.add("stored_files holds files from before key ids that no configured key opens");
				} else {
					warnings.add("A stored file sealed with key id " + id + " does not open (damaged?)");
				}
			}
		}
		return new Result(List.copyOf(problems), List.copyOf(warnings), values, files);
	}

	private static boolean opens(Runnable attempt) {
		try {
			attempt.run();
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}
}
