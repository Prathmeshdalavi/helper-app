package com.helper_backend.modules.payment.service;

import java.util.UUID;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;

/** Default until a provider is chosen: online payments fail loudly, refunds stay pending. */
public class UnconfiguredPaymentGateway implements PaymentGateway {

	@Override
	public String name() {
		return "none";
	}

	@Override
	public String createUpiCharge(UUID paymentId, int amountPaise) {
		throw new ApiException(ErrorCode.PAYMENT_UNAVAILABLE, "Online payments are not available right now");
	}

	@Override
	public boolean refund(String providerRef, int amountPaise) {
		return false;
	}
}
