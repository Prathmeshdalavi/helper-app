package com.helper_backend.modules.payment.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** WALLET, or UPI with either one of the app's UPI shortcuts or a typed UPI id. */
public record PayRequest(
		@NotNull(message = "Choose how to pay")
		@Pattern(regexp = "^(WALLET|UPI)$", message = "Method must be WALLET or UPI") String method,
		@Pattern(regexp = "^(gpay|phonepe|paytm|bhim)$", message = "Unknown UPI app") String upiApp,
		@Size(max = 80) @Pattern(regexp = "^[\\w.\\-]{2,}@\\w{2,}$", message = "Enter a valid UPI ID") String upiId) {

	public String label() {
		if ("WALLET".equals(method)) {
			return "Wallet";
		}
		if (upiApp != null) {
			return switch (upiApp) {
				case "gpay" -> "GPay UPI";
				case "phonepe" -> "PhonePe UPI";
				case "paytm" -> "Paytm UPI";
				default -> "BHIM UPI";
			};
		}
		return "UPI";
	}
}
