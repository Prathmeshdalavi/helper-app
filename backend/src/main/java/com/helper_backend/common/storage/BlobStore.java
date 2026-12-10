package com.helper_backend.common.storage;

/**
 * Where the sealed bytes of uploads live. FileStore encrypts before writing and decrypts after
 * reading, so an implementation never sees a readable file. {@link LocalBlobStore} serves one server;
 * several servers need a shared implementation (object storage), chosen when a provider is approved.
 */
public interface BlobStore {

	/** Replaces any earlier content under the same key, never leaving a half-written file. */
	void write(String key, byte[] sealed);

	byte[] read(String key);

	/** No error when there is nothing to delete. */
	void delete(String key);
}
