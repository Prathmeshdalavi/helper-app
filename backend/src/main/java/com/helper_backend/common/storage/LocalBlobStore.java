package com.helper_backend.common.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.springframework.stereotype.Component;

import com.helper_backend.config.PlatformProperties;

/** Files on this server's disk, under platform.data.storage-dir. */
@Component
public class LocalBlobStore implements BlobStore {

	private final Path root;

	public LocalBlobStore(PlatformProperties props) {
		this.root = Path.of(props.data().storageDir()).toAbsolutePath().normalize();
	}

	@Override
	public void write(String key, byte[] sealed) {
		try {
			Path target = resolve(key);
			Files.createDirectories(target.getParent());
			Path draft = Files.createTempFile(target.getParent(), "part-", ".tmp");
			try {
				Files.write(draft, sealed);
				try {
					Files.move(draft, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(draft, target, StandardCopyOption.REPLACE_EXISTING);
				}
			} finally {
				Files.deleteIfExists(draft);
			}
		} catch (IOException e) {
			throw new UncheckedIOException("Could not store the file", e);
		}
	}

	@Override
	public byte[] read(String key) {
		try {
			return Files.readAllBytes(resolve(key));
		} catch (IOException e) {
			throw new UncheckedIOException("Could not read the stored file", e);
		}
	}

	@Override
	public void delete(String key) {
		try {
			Files.deleteIfExists(resolve(key));
		} catch (IOException e) {
			throw new UncheckedIOException("Could not delete the stored file", e);
		}
	}

	private Path resolve(String key) {
		Path path = root.resolve(key).normalize();
		if (!path.startsWith(root)) {
			throw new IllegalArgumentException("A storage key cannot leave the storage folder");
		}
		return path;
	}
}
