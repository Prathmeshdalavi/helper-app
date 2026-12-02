package com.helper_backend.modules.user.domain;

import java.time.Instant;

import com.helper_backend.common.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "users")
public class User extends BaseEntity {

	@Column(name = "phone_e164", nullable = false, updatable = false, length = 16)
	private String phoneE164;

	@Column(name = "full_name", length = 60)
	private String fullName;

	@Column(name = "email", length = 254)
	private String email;

	@Enumerated(EnumType.STRING)
	@Column(name = "role", nullable = false, length = 20)
	private UserRole role;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private UserStatus status;

	@Column(name = "terms_accepted_at")
	private Instant termsAcceptedAt;

	@Column(name = "gender", length = 10)
	private String gender;

	protected User() {
	}

	public static User newCustomer(String phoneE164, String fullName, String email, Instant termsAcceptedAt) {
		User u = new User();
		u.phoneE164 = phoneE164;
		u.fullName = fullName;
		u.email = email;
		u.role = UserRole.CUSTOMER;
		u.status = UserStatus.ACTIVE;
		u.termsAcceptedAt = termsAcceptedAt;
		return u;
	}

	/** An account with no name yet (expert or administrator sign-in). */
	public static User newAccount(String phoneE164, UserRole role, Instant termsAcceptedAt) {
		User u = newCustomer(phoneE164, null, null, termsAcceptedAt);
		u.role = role;
		return u;
	}

	/** Null leaves a field unchanged; an empty email clears it. */
	public void updateProfile(String name, String newEmail, String newGender) {
		if (name != null) {
			this.fullName = name;
		}
		if (newEmail != null) {
			this.email = newEmail.isEmpty() ? null : newEmail;
		}
		if (newGender != null) {
			this.gender = newGender;
		}
	}

	public void promoteToAdmin() {
		this.role = UserRole.ADMIN;
	}

	public String getGender() {
		return gender;
	}

	public String getPhoneE164() {
		return phoneE164;
	}

	public String getFullName() {
		return fullName;
	}

	public String getEmail() {
		return email;
	}

	public UserRole getRole() {
		return role;
	}

	public UserStatus getStatus() {
		return status;
	}

	public Instant getTermsAcceptedAt() {
		return termsAcceptedAt;
	}

	public boolean isActive() {
		return status == UserStatus.ACTIVE;
	}
}
