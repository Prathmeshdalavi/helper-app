package com.helper_backend.modules.auth.domain;

import java.time.Instant;
import java.util.UUID;

import com.helper_backend.common.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Opaque refresh token, stored only as a SHA-256 hash. One login = one family. */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken extends BaseEntity {

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "family_id", nullable = false, updatable = false)
	private UUID familyId;

	@Column(name = "token_hash", nullable = false, updatable = false, length = 64)
	private String tokenHash;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	@Column(name = "replaced_by_id")
	private UUID replacedById;

	@Column(name = "audience", nullable = false, updatable = false, length = 20)
	private String audience = "CUSTOMER";

	protected RefreshToken() {
	}

	public RefreshToken(UUID userId, UUID familyId, String tokenHash, Instant expiresAt) {
		this.userId = userId;
		this.familyId = familyId;
		this.tokenHash = tokenHash;
		this.expiresAt = expiresAt;
	}

	public RefreshToken(UUID userId, UUID familyId, String tokenHash, Instant expiresAt, String audience) {
		this(userId, familyId, tokenHash, expiresAt);
		this.audience = audience;
	}

	public String getAudience() {
		return audience;
	}

	public UUID getUserId() {
		return userId;
	}

	public UUID getFamilyId() {
		return familyId;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getRevokedAt() {
		return revokedAt;
	}

	public boolean isRevoked() {
		return revokedAt != null;
	}

	public void revoke(Instant at, UUID replacedBy) {
		this.revokedAt = at;
		this.replacedById = replacedBy;
	}
}
