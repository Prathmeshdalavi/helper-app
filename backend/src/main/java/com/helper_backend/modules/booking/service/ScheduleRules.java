package com.helper_backend.modules.booking.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.util.Money;
import com.helper_backend.config.PlatformProperties;
import com.helper_backend.config.RulesProperties;

/** Server side copy of the schedule screen's rules: half-hour slots, peak surcharge, lead time, tax. */
@Component
public class ScheduleRules {

	static final int FIRST_SLOT = 7 * 60;
	static final int LAST_SLOT = 20 * 60 + 30;

	private final PlatformProperties.Booking rules;
	private final Clock clock;

	private final RulesProperties business;

	public ScheduleRules(PlatformProperties props, Clock clock, RulesProperties business) {
		this.business = business;
		this.rules = props.booking();
		this.clock = clock;
	}

	public ZoneId zone() {
		return ZoneId.of(rules.zone());
	}

	public LocalDate today() {
		return LocalDate.ofInstant(clock.instant(), zone());
	}

	/** Instant visits only start inside operating hours (scheduled slots already do). */
	public void requireOpenNow() {
		int hour = ZonedDateTime.ofInstant(clock.instant(), zone()).getHour();
		if (business.enforceOperatingHours() && (hour < business.opensAtHour() || hour >= business.closesAtHour())) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "We take instant bookings from "
					+ business.opensAtHour() + ":00 to " + business.closesAtHour() + ":00");
		}
	}

	/** 7-9 am and 6-8 pm, both ends included. */
	public int surchargePaise(int minuteOfDay) {
		boolean morning = minuteOfDay >= 7 * 60 && minuteOfDay <= 9 * 60;
		boolean evening = minuteOfDay >= 18 * 60 && minuteOfDay <= 20 * 60;
		return morning || evening ? rules.peakSurchargePaise() : 0;
	}

	public List<Map<String, Object>> slots(LocalDate day) {
		ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), zone());
		LocalDate today = now.toLocalDate();
		List<Map<String, Object>> out = new ArrayList<>();
		if (day.isBefore(today) || !day.isBefore(today.plusDays(rules.bookableDays()))) {
			return out;
		}
		Instant earliest = now.toInstant().plus(rules.sameDayLead());
		for (int m = FIRST_SLOT; m <= LAST_SLOT; m += 30) {
			Instant at = day.atTime(m / 60, m % 60).atZone(zone()).toInstant();
			if (at.isBefore(earliest)) {
				continue;
			}
			Map<String, Object> slot = new LinkedHashMap<>();
			slot.put("minuteOfDay", m);
			slot.put("startAt", at);
			slot.put("extra", Money.rupees(surchargePaise(m)));
			slot.put("part", m < 12 * 60 ? "morning" : m < 17 * 60 ? "afternoon" : "evening");
			out.add(slot);
		}
		return out;
	}

	/** @return the surcharge for a valid start time; rejects anything the app could not have offered. */
	public int validateStart(Instant start) {
		if (start == null) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("startAt", "Pick a start time"));
		}
		LocalDate day = LocalDate.ofInstant(start, zone());
		return slots(day).stream()
				.filter(s -> s.get("startAt").equals(start))
				.map(s -> surchargePaise((Integer) s.get("minuteOfDay")))
				.findFirst()
				.orElseThrow(() -> new ApiException(ErrorCode.SLOT_UNAVAILABLE, "That time can no longer be booked"));
	}

	/** 5% on the service and 18% on the platform fee, rounded half up to a paisa. */
	public int taxPaise(int servicePaise) {
		long basis = (long) servicePaise * rules.serviceTaxBasisPoints()
				+ (long) rules.platformFeePaise() * rules.feeTaxBasisPoints();
		return Math.toIntExact((basis + 5_000) / 10_000);
	}
}
