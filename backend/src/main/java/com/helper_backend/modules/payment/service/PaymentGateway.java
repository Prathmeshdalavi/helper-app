package com.helper_backend.modules.payment.service;

import java.util.UUID;

/** Seam for a payment provider. Money only moves when the provider confirms through the signed webhook. */
public interface PaymentGateway {

	String name();

	/** Starts a UPI collect or intent and returns the provider's reference. */
	String createUpiCharge(UUID paymentId, int amountPaise);

	/** @return true when the provider has completed the refund, false when it is still in progress. */
	boolean refund(String providerRef, int amountPaise);
}
