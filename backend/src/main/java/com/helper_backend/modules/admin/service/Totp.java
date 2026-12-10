package com.helper_backend.modules.admin.service;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Time based one-time codes (RFC 6238, SHA-1, 30 seconds, 6 digits), as authenticator apps expect. */
public final class Totp {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private Totp() {
	}

	public static String newSecret() {
		byte[] raw = new byte[20];
		new SecureRandom().nextBytes(raw);
		StringBuilder out = new StringBuilder();
		int buffer = 0;
		int bits = 0;
		for (byte b : raw) {
			buffer = (buffer << 8) | (b & 0xff);
			bits += 8;
			while (bits >= 5) {
				out.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31));
				bits -= 5;
			}
		}
		return out.toString();
	}

	static byte[] decode(String secret) {
		ByteBuffer out = ByteBuffer.allocate(secret.length() * 5 / 8);
		int buffer = 0;
		int bits = 0;
		for (char c : secret.toCharArray()) {
			buffer = (buffer << 5) | ALPHABET.indexOf(c);
			bits += 5;
			if (bits >= 8) {
				out.put((byte) (buffer >> (bits - 8)));
				bits -= 8;
			}
		}
		return out.array();
	}

	static String code(byte[] key, long step) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(key, "HmacSHA1"));
			byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
			int offset = hash[hash.length - 1] & 0xf;
			int value = ByteBuffer.wrap(hash, offset, 4).getInt() & 0x7fffffff;
			return String.format("%06d", value % 1_000_000);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA1 unavailable", e);
		}
	}

	/** @return the time step the code belongs to (one step of clock drift allowed), or null. */
	public static Long matchingStep(String secret, String submitted, long epochSeconds) {
		byte[] key = decode(secret);
		long now = epochSeconds / 30;
		for (long step = now - 1; step <= now + 1; step++) {
			if (code(key, step).equals(submitted)) {
				return step;
			}
		}
		return null;
	}
}
