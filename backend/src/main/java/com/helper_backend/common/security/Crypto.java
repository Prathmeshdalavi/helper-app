package com.helper_backend.common.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.helper_backend.config.PlatformProperties;

/**
 * AES-256-GCM for data at rest and HMAC for webhook signatures.
 *
 * <p>Rotation: new data is sealed with the current key and carries that key's id. Older keys listed in
 * platform.data.previous-keys can still open what they sealed, including data written before ids
 * existed. EncryptionMaintenance rewrites old data, after which an old key can be dropped.
 */
@Component
public class Crypto {

	private static final int IV_BYTES = 12;
	private static final int TAG_BITS = 128;
	private static final byte[] MAGIC = { 'H', 'C', 1 };
	private static final int ID_BYTES = 4;
	private static final int HEADER = MAGIC.length + ID_BYTES;

	/** Key id (hex) to key; the current key is first. */
	private final Map<String, SecretKeySpec> keys = new LinkedHashMap<>();
	private final String currentId;
	private final SecureRandom random = new SecureRandom();

	public Crypto(PlatformProperties props) {
		this.currentId = add(props.data().encryptionKey(), "platform.data.encryption-key (env DATA_ENCRYPTION_KEY)");
		for (String old : props.data().previousKeys()) {
			if (!old.isBlank()) {
				add(old.trim(), "platform.data.previous-keys (env DATA_ENCRYPTION_PREVIOUS_KEYS)");
			}
		}
	}

	private String add(String secret, String name) {
		if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
			throw new IllegalStateException(name + " must be set and at least 32 bytes long");
		}
		byte[] key = sha256(secret.getBytes(StandardCharsets.UTF_8));
		String id = HexFormat.of().formatHex(sha256(key), 0, ID_BYTES);
		keys.putIfAbsent(id, new SecretKeySpec(key, "AES"));
		return id;
	}

	public String currentKeyId() {
		return currentId;
	}

	/** True when a key with this id (see currentKeyId) is configured, current or previous. */
	public boolean hasKey(String id) {
		return keys.containsKey(id);
	}

	public byte[] encrypt(byte[] plain) {
		try {
			byte[] iv = new byte[IV_BYTES];
			random.nextBytes(iv);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, keys.get(currentId), new GCMParameterSpec(TAG_BITS, iv));
			byte[] sealed = cipher.doFinal(plain);
			return ByteBuffer.allocate(HEADER + iv.length + sealed.length).put(MAGIC)
					.put(HexFormat.of().parseHex(currentId)).put(iv).put(sealed).array();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Encryption failed", e);
		}
	}

	public byte[] decrypt(byte[] sealed) {
		String id = keyId(sealed);
		if (id != null && keys.containsKey(id)) {
			byte[] plain = open(keys.get(id), sealed, HEADER);
			if (plain != null) {
				return plain;
			}
		}
		// Data written before key ids: GCM rejects a wrong key, so each one can safely be tried.
		for (SecretKeySpec key : keys.values()) {
			byte[] plain = open(key, sealed, 0);
			if (plain != null) {
				return plain;
			}
		}
		throw new IllegalStateException("Decryption failed: no configured key opens this data");
	}

	/** True when the data is already sealed with the current key. */
	public boolean isCurrent(byte[] sealed) {
		return currentId.equals(keyId(sealed)) && open(keys.get(currentId), sealed, HEADER) != null;
	}

	private static String keyId(byte[] sealed) {
		return sealed.length > HEADER && Arrays.equals(sealed, 0, MAGIC.length, MAGIC, 0, MAGIC.length)
				? HexFormat.of().formatHex(sealed, MAGIC.length, HEADER) : null;
	}

	private static byte[] open(SecretKeySpec key, byte[] sealed, int from) {
		if (sealed.length < from + IV_BYTES + TAG_BITS / 8) {
			return null;
		}
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, from, IV_BYTES));
			return cipher.doFinal(sealed, from + IV_BYTES, sealed.length - from - IV_BYTES);
		} catch (javax.crypto.AEADBadTagException e) {
			return null;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Decryption failed", e);
		}
	}

	/** Null stays null, so optional columns need no special case. */
	public String encryptText(String plain) {
		return plain == null ? null : Base64.getEncoder().encodeToString(encrypt(plain.getBytes(StandardCharsets.UTF_8)));
	}

	public String decryptText(String sealed) {
		return sealed == null ? null
				: new String(decrypt(Base64.getDecoder().decode(sealed)), StandardCharsets.UTF_8);
	}

	/** The value of a column being moved to encryption: the sealed one, else the old plain one. */
	public String reveal(String sealed, String stillPlain) {
		return sealed == null ? stillPlain : decryptText(sealed);
	}

	private static byte[] sha256(byte[] input) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(input);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 not available", e);
		}
	}

	public static String hmacHex(String secret, String message) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA256 unavailable", e);
		}
	}
}
