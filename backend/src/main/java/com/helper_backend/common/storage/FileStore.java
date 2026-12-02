package com.helper_backend.common.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.config.PlatformProperties;

/**
 * Private image storage. The type is decided from the file bytes (never the client's name or header),
 * names are random, contents are encrypted, and nothing is served without an authorised endpoint.
 * Local disk today; swap this class for object storage in a multi-server deployment.
 */
@Component
public class FileStore {

	public record StoredFile(String contentType, byte[] bytes) {
	}

	private final Db db;
	private final Crypto crypto;
	private final Path root;
	private final int maxBytes;

	public FileStore(Db db, Crypto crypto, PlatformProperties props) {
		this.db = db;
		this.crypto = crypto;
		this.root = Path.of(props.data().storageDir()).toAbsolutePath().normalize();
		this.maxBytes = props.data().maxUploadBytes();
	}

	public UUID save(UUID owner, String purpose, MultipartFile upload) {
		if (upload == null || upload.isEmpty()) {
			throw new ApiException(ErrorCode.FILE_INVALID, "Choose a photo to upload");
		}
		if (upload.getSize() > maxBytes) {
			throw new ApiException(ErrorCode.FILE_INVALID, "The photo is too large");
		}
		try {
			byte[] bytes = upload.getBytes();
			String type = sniff(bytes);
			UUID id = UUID.randomUUID();
			String key = purpose.toLowerCase(java.util.Locale.ROOT) + "/" + id + ".bin";
			Path target = root.resolve(key).normalize();
			Files.createDirectories(target.getParent());
			Files.write(target, crypto.encrypt(bytes));
			String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
			db.update("INSERT INTO stored_files (id, owner_user_id, purpose, content_type, size_bytes, sha256, storage_key) "
					+ "VALUES (?, ?, ?, ?, ?, ?, ?)", id, owner, purpose, type, bytes.length, sha, key);
			return id;
		} catch (IOException e) {
			throw new UncheckedIOException("Could not store the upload", e);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	public StoredFile read(UUID id) {
		Db.Row row = db.require("File", "SELECT content_type, storage_key FROM stored_files WHERE id = ?", id);
		try {
			byte[] sealed = Files.readAllBytes(root.resolve(row.str("storage_key")).normalize());
			return new StoredFile(row.str("content_type"), crypto.decrypt(sealed));
		} catch (IOException e) {
			throw new UncheckedIOException("Could not read the stored file", e);
		}
	}

	static String sniff(byte[] b) {
		if (b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
			return "image/jpeg";
		}
		if (b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
			return "image/png";
		}
		throw new ApiException(ErrorCode.FILE_INVALID, "Only JPEG or PNG photos are accepted");
	}
}
