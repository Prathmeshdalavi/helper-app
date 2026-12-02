package com.helper_backend.modules.payment.service;

import java.util.UUID;

/** LOCAL TESTING ONLY: no money moves. Refused when the prod profile is active. */
public class SandboxPaymentGateway implements PaymentGateway {

	@Override
	public String name() {
		return "sandbox";
	}

	@Override
	public String createUpiCharge(UUID paymentId, int amountPaise) {
		return "sbx_" + UUID.randomUUID();
	}

	@Override
	public boolean refund(String providerRef, int amountPaise) {
		return true;
	}
}
