package com.helper_backend.common.util;

import java.math.BigDecimal;

/** Money is stored as integer paise; the apps display rupees. */
public final class Money {

	private Money() {
	}

	/** 24900 -> 249, 1245 -> 12.45. */
	public static Number rupees(long paise) {
		return paise % 100 == 0 ? (Number) (paise / 100) : BigDecimal.valueOf(paise, 2);
	}
}
