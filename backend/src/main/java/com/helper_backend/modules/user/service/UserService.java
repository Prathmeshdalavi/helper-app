package com.helper_backend.modules.user.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.user.domain.User;
import com.helper_backend.modules.user.domain.UserRole;
import com.helper_backend.modules.user.dto.UpdateProfileRequest;
import com.helper_backend.modules.user.dto.UserResponse;
import com.helper_backend.modules.user.repository.UserRepository;

/** The only entry point other modules use to read or create accounts. */
@Service
public class UserService {

	private final UserRepository users;

	public UserService(UserRepository users) {
		this.users = users;
	}

	@Transactional(readOnly = true)
	public Optional<User> findByPhone(String phoneE164) {
		return users.findByPhoneE164(phoneE164);
	}

	@Transactional
	public User createCustomer(String phoneE164, String fullName, String email, Instant termsAcceptedAt) {
		return users.save(User.newCustomer(phoneE164, fullName, email, termsAcceptedAt));
	}

	@Transactional(readOnly = true)
	public User getById(UUID id) {
		return users.findById(id)
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Account not found"));
	}

	@Transactional
	public User createAccount(String phoneE164, UserRole role, Instant termsAcceptedAt) {
		// Flushed at once: callers add rows that reference this account with plain SQL.
		return users.saveAndFlush(User.newAccount(phoneE164, role, termsAcceptedAt));
	}

	@Transactional
	public User completeName(UUID id, String name, String email) {
		User u = getById(id);
		u.updateProfile(name, email, null);
		return users.save(u);
	}

	@Transactional
	public User promoteToAdmin(UUID id) {
		User u = getById(id);
		u.promoteToAdmin();
		return users.save(u);
	}

	@Transactional
	public UserResponse updateProfile(UUID id, UpdateProfileRequest req) {
		User u = getById(id);
		String name = req.name() == null ? null : req.name().trim().replaceAll("\\s+", " ");
		if (name != null && name.length() < 2) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					java.util.Map.of("name", "Enter your full name"));
		}
		u.updateProfile(name, req.email() == null ? null : req.email().trim(), req.gender());
		return toResponse(users.save(u));
	}

	public UserResponse toResponse(User u) {
		return new UserResponse(u.getId(), u.getFullName(), PhoneNumbers.toNational(u.getPhoneE164()),
				u.getEmail(), u.getCreatedAt(), u.getGender());
	}
}
