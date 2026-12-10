package com.helper_backend.modules.booking.service;

import java.time.Clock;
import java.time.DayOfWeek;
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
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.SettingCatalog;

/** The schedule screen's rules, from configuration: slots, surcharges, lead time and opening hours. */
@Component
public class ScheduleRules {

	private final String zoneName;
	private final Clock clock;
	private final SettingCatalog settings;

	public ScheduleRules(PlatformProperties props, Clock clock, SettingCatalog settings) {
		this.zoneName = props.booking().zone();
		this.clock = clock;
		this.settings = settings;
	}

	public ZoneId zone() {
		return ZoneId.of(zoneName);
	}

	public LocalDate today() {
		return LocalDate.ofInstant(clock.instant(), zone());
	}

	/** Instant visits only start inside operating hours (scheduled slots already do). */
	public void requireOpenNow(ConfigSnapshot config, ConfigContext where) {
		int hour = ZonedDateTime.ofInstant(clock.instant(), zone()).getHour();
		int opens = config.get(settings.opensAtHour, where);
		int closes = config.get(settings.closesAtHour, where);
		if (config.get(settings.enforceOperatingHours, where) && (hour < opens || hour >= closes)) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE,
					"We take instant bookings from " + opens + ":00 to " + closes + ":00");
		}
	}

	/** Peak (scheduled visits only), weekend and festival amounts for a start time. */
	public long surcharge(ConfigSnapshot config, ConfigContext where, Instant start, boolean instant) {
		ZonedDateTime at = ZonedDateTime.ofInstant(start, zone());
		int minute = at.getHour() * 60 + at.getMinute();
		long extra = 0;
		if (!instant && config.get(settings.peakWindows, where).stream()
				.anyMatch(w -> minute >= w.fromMinute() && minute <= w.toMinute())) {
			extra += config.get(settings.peakSurchargePaise, where);
		}
		DayOfWeek day = at.getDayOfWeek();
		if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
			extra += config.get(settings.weekendSurchargePaise, where);
		}
		if (config.get(settings.festivalDates, where).contains(at.toLocalDate())) {
			extra += config.get(settings.festivalSurchargePaise, where);
		}
		return extra;
	}

	public List<Map<String, Object>> slots(ConfigSnapshot config, ConfigContext where, LocalDate day) {
		ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), zone());
		LocalDate today = now.toLocalDate();
		List<Map<String, Object>> out = new ArrayList<>();
		if (day.isBefore(today) || !day.isBefore(today.plusDays(config.get(settings.bookableDays, where)))) {
			return out;
		}
		Instant earliest = now.toInstant().plusSeconds(60L * config.get(settings.sameDayLeadMinutes, where));
		int step = config.get(settings.slotIntervalMinutes, where);
		for (int m = config.get(settings.firstSlotMinute, where); m <= config.get(settings.lastSlotMinute, where); m += step) {
			Instant at = day.atTime(m / 60, m % 60).atZone(zone()).toInstant();
			if (at.isBefore(earliest)) {
				continue;
			}
			Map<String, Object> slot = new LinkedHashMap<>();
			slot.put("minuteOfDay", m);
			slot.put("startAt", at);
			slot.put("extra", Money.rupees(surcharge(config, where, at, false)));
			slot.put("part", m < 12 * 60 ? "morning" : m < 17 * 60 ? "afternoon" : "evening");
			out.add(slot);
		}
		return out;
	}

	/** Rejects any start the app could not have offered. */
	public void validateStart(ConfigSnapshot config, ConfigContext where, Instant start) {
		if (start == null) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("startAt", "Pick a start time"));
		}
		if (slots(config, where, LocalDate.ofInstant(start, zone())).stream()
				.noneMatch(s -> s.get("startAt").equals(start))) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "That time can no longer be booked");
		}
	}
}
