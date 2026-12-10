package com.helper_backend.modules.pricing;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.Setting;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.helper.domain.ExpertLevel;

/**
 * "What would this visit cost, and who gets what, if these values applied?" It calls the same pricing
 * service and engine as a real booking and saves nothing.
 */
@Service
@Transactional(readOnly = true)
public class PricingPreview {

	public record Visit(String serviceTitle, boolean instant, int minutes, Instant startAt, UUID zoneId,
			Double latitude, Double longitude, String level, UUID workerId, long discountPaise) {
	}

	private final Db db;
	private final PricingService pricing;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final ScheduleRules schedule;
	private final Clock clock;

	public PricingPreview(Db db, PricingService pricing, ConfigurationService configuration, SettingCatalog settings,
			ScheduleRules schedule, Clock clock) {
		this.db = db;
		this.pricing = pricing;
		this.configuration = configuration;
		this.settings = settings;
		this.schedule = schedule;
		this.clock = clock;
	}

	/** The visit under the configuration in force, and under the same with the proposed values. */
	public Map<String, Object> preview(Visit visit, Map<String, String> proposed) {
		proposed.forEach((key, value) -> {
			try {
				Setting<?> setting = settings.require(key);
				if (value == null) {
					throw new IllegalArgumentException("A value is required");
				}
				setting.parse(value);
			} catch (RuntimeException e) {
				throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
						Map.of("changes." + key, e.getMessage() == null ? "Not a valid value" : e.getMessage()));
			}
		});
		db.require("Service", "SELECT title FROM (SELECT title FROM service_categories UNION ALL SELECT title "
				+ "FROM extra_services UNION ALL SELECT 'Home help') s WHERE title = ? LIMIT 1", visit.serviceTitle());
		Double latitude = visit.latitude();
		Double longitude = visit.longitude();
		ConfigContext where = pricing.context(visit.serviceTitle(), latitude, longitude);
		if (visit.zoneId() != null) {
			Db.Row zone = db.require("Zone", "SELECT city, latitude, longitude FROM service_zones WHERE id = ?",
					visit.zoneId());
			latitude = latitude == null ? zone.dbl("latitude") : latitude;
			longitude = longitude == null ? zone.dbl("longitude") : longitude;
			where = new ConfigContext(zone.str("city"), visit.zoneId(), where.category(), where.service(), null, null);
		}
		where = where.withWorker(visit.workerId());

		ConfigSnapshot current = configuration.current();
		ConfigSnapshot next = current.with(proposed);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("current", priced(current, where, visit, latitude, longitude));
		out.put("proposed", proposed.isEmpty() ? out.get("current") : priced(next, where, visit, latitude, longitude));
		List<String> warnings = new ArrayList<>();
		String conflict = configuration.conflict(next, where);
		if (conflict != null) {
			warnings.add(conflict);
		}
		proposed.keySet().forEach(key -> {
			Setting<?> setting = settings.require(key);
			if (!"FULL".equals(setting.status())) {
				warnings.add(key + " (" + setting.status() + "): " + setting.statusNote());
			}
		});
		out.put("warnings", warnings);
		out.put("saved", false);
		return out;
	}

	private Map<String, Object> priced(ConfigSnapshot config, ConfigContext where, Visit visit, Double latitude,
			Double longitude) {
		Instant start = visit.startAt() == null ? clock.instant() : visit.startAt();
		PricingService.Priced priced = pricing.price(config, where, visit.instant(), visit.minutes(), start, latitude,
				longitude, list -> visit.discountPaise());
		PricingEngine.Quote q = priced.quote();
		BookingTerms.Pay pay = priced.terms().pay();
		ExpertLevel level = visit.level() == null ? ExpertLevel.SEED : ExpertLevel.valueOf(visit.level());
		LocalDate day = LocalDate.ofInstant(start, schedule.zone());
		boolean weekend = day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
		long servicePay = PricingEngine.workerPay(pay.model(), pay.levels().get(level.name()), q.servicePaise(),
				q.discountPaise(), pay.discountFunding(), visit.minutes(), weekend, false);
		int gatewayBp = config.get(settings.gatewayExpenseBp, where);
		PricingEngine.Revenue revenue = PricingEngine.revenue(q, servicePay, pay.travelWorkerShareBp(), gatewayBp);

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("customerTotalPaise", q.totalPaise());
		out.put("servicePricePaise", q.servicePaise());
		out.put("originalPricePaise", q.originalPaise());
		out.put("discountPaise", q.discountPaise());
		out.put("platformFeePaise", q.platformFeePaise());
		out.put("travelPaise", q.travelPaise());
		out.put("taxPaise", q.taxPaise());
		out.put("platformCommissionPaise", revenue.commissionPaise());
		out.put("workerEarningsPaise", revenue.workerPayPaise());
		out.put("gatewayExpensePaise", revenue.gatewayExpensePaise());
		out.put("platformGrossRevenuePaise", revenue.grossPaise());
		out.put("platformNetEstimatePaise", revenue.netEstimatePaise());
		out.put("taxMode", config.get(settings.taxMode, where));
		out.put("payModel", pay.model());
		out.put("level", level);
		out.put("city", where.city());
		out.put("category", where.category());
		return out;
	}
}
