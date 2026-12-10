package com.helper_backend.modules.pricing;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.config.Geo;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.configuration.SettingCatalog.PayModel;
import com.helper_backend.modules.configuration.SettingCatalog.PriceModel;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.zone.ZoneService;

import tools.jackson.databind.ObjectMapper;

/** Applies configuration to the pricing engine, and freezes the result onto a booking. */
@Service
@Transactional
public class PricingService {

	/** A priced visit: the money and the terms to store with the booking. */
	public record Priced(PricingEngine.Quote quote, BookingTerms terms) {
	}

	private final Db db;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final ZoneService zones;
	private final ScheduleRules schedule;
	private final ObjectMapper json;

	public PricingService(Db db, ConfigurationService configuration, SettingCatalog settings, ZoneService zones,
			ScheduleRules schedule, ObjectMapper json) {
		this.db = db;
		this.configuration = configuration;
		this.settings = settings;
		this.zones = zones;
		this.schedule = schedule;
		this.json = json;
	}

	/** Where and what is being booked. Without coordinates there is no zone or city. */
	@Transactional(readOnly = true)
	public ConfigContext context(String serviceTitle, Double latitude, Double longitude) {
		Optional<ZoneService.Zone> zone = zones.zoneAt(latitude, longitude);
		String category = db.find("SELECT title FROM service_categories WHERE title = ? UNION ALL SELECT c.title "
				+ "FROM extra_services e JOIN service_categories c ON c.id = e.category_id WHERE e.title = ?",
				serviceTitle, serviceTitle).map(r -> r.str("title")).orElse(null);
		return new ConfigContext(zone.map(ZoneService.Zone::city).orElse(null),
				zone.map(ZoneService.Zone::id).orElse(null), category, serviceTitle, null, null);
	}

	/** The listed price and struck-through price of a duration, before surcharges. */
	public long[] basePrice(ConfigSnapshot config, ConfigContext where, String kind, int minutes) {
		Db.Row option = db.find("SELECT price_paise, original_price_paise FROM booking_options "
				+ "WHERE kind = ? AND minutes = ? AND active", kind, minutes)
				.orElseThrow(() -> unavailableLength(kind));
		if (config.get(settings.priceModel, where) == PriceModel.HOURLY) {
			long price = PricingEngine.hourly(config.get(settings.hourlyPaise, where), minutes);
			return new long[] { price, price };
		}
		var overrides = config.get("INSTANT".equals(kind) ? settings.instantOptionPrices
				: "EXTEND".equals(kind) ? settings.extendOptionPrices : settings.scheduleOptionPrices, where);
		Integer price = overrides.get(minutes);
		return price == null ? new long[] { option.num("price_paise"), option.num("original_price_paise") }
				: new long[] { price, Math.max(price, option.num("original_price_paise")) };
	}

	/**
	 * The authoritative price of a new booking. Only the duration, time, place and a coupon code come from
	 * the client; every amount is decided here.
	 *
	 * @param discount given the listed price, returns what a coupon takes off it
	 */
	public Priced price(ConfigSnapshot config, ConfigContext where, boolean instant, int minutes, Instant start,
			Double latitude, Double longitude, java.util.function.LongUnaryOperator discount) {
		if (minutes < config.get(settings.minMinutes, where) || minutes > config.get(settings.maxMinutes, where)) {
			throw unavailableLength(instant ? "INSTANT" : "SCHEDULE");
		}
		long[] base = basePrice(config, where, instant ? "INSTANT" : "SCHEDULE", minutes);
		long surcharge = schedule.surcharge(config, where, start, instant);
		int surge = config.get(settings.surgeBp, where);
		long minimum = config.get(settings.minimumChargePaise, where);
		long list = PricingEngine.listPrice(base[0], surge, surcharge, minimum);
		long original = PricingEngine.listPrice(base[1], surge, surcharge, minimum);
		long travel = travel(config, where, latitude, longitude);
		var mode = config.get(settings.taxMode, where);
		int serviceTax = config.get(settings.serviceTaxBp, where);
		int feeTax = config.get(settings.feeTaxBp, where);
		PricingEngine.Quote q;
		try {
			q = PricingEngine.quote(list, original, discount.applyAsLong(list),
					config.get(settings.platformFeePaise, where), travel, serviceTax, feeTax, mode);
		} catch (IllegalArgumentException e) {
			// A configuration that cannot produce a valid bill must not charge anyone.
			throw new ApiException(ErrorCode.INVALID_STATE, "This visit cannot be priced right now");
		}
		BookingTerms.Price price = new BookingTerms.Price(list, surcharge, q.discountPaise(), q.servicePaise(),
				q.platformFeePaise(), q.travelPaise(), q.taxPaise(), q.totalPaise(), mode, serviceTax, feeTax,
				config.get(settings.gatewayExpenseBp, where));
		BookingTerms.Pay pay = pay(config, where);
		BookingTerms.Policy policy = policy(config, where);
		return new Priced(q, new BookingTerms(config.usedVersions(), price, pay, policy));
	}

	public String write(BookingTerms terms) {
		return json.writeValueAsString(terms);
	}

	/**
	 * The terms of an existing booking. Bookings made before configuration existed have none stored and
	 * keep the shipped values, which are what governed them.
	 */
	@Transactional(readOnly = true)
	public BookingTerms terms(Db.Row booking) {
		String stored = booking.str("terms_snapshot");
		if (stored != null) {
			return json.readValue(stored, BookingTerms.class);
		}
		ConfigSnapshot shipped = ConfigSnapshot.shipped();
		ConfigContext any = ConfigContext.GLOBAL;
		long surcharge = schedule.surcharge(shipped, any, booking.time("start_at"),
				"INSTANT".equals(booking.str("kind")));
		BookingTerms.Price price = new BookingTerms.Price(
				(long) booking.num("service_paise") + booking.num("discount_paise"), surcharge,
				booking.num("discount_paise"), booking.num("service_paise"), booking.num("platform_fee_paise"),
				booking.num("travel_paise"), booking.num("tax_paise"), booking.num("total_paise"),
				shipped.get(settings.taxMode), shipped.get(settings.serviceTaxBp), shipped.get(settings.feeTaxBp),
				shipped.get(settings.gatewayExpenseBp));
		return new BookingTerms(List.of(), price, pay(shipped, any), policy(shipped, any));
	}

	/**
	 * Pay for a visit, or for paid extra time. The booking's frozen rates apply; a rate set for this one
	 * expert, in force when the booking was made, takes precedence.
	 */
	@Transactional(readOnly = true)
	public int workerPay(Db.Row booking, UUID expert, ExpertLevel level, boolean extension) {
		BookingTerms terms = terms(booking);
		PricingEngine.PayRates frozen = terms.pay().levels().get(level.name());
		ConfigSnapshot then = configuration.at(booking.time("created_at"));
		ConfigContext where = context(booking.str("service_title"), booking.dbl("latitude"), booking.dbl("longitude"))
				.withLevel(level.name());
		PricingEngine.PayRates rates = new PricingEngine.PayRates(
				or(then.workerOverride(settings.levelWeekdayHourlyPaise, where, expert), frozen.weekdayHourlyPaise()),
				or(then.workerOverride(settings.levelWeekendHourlyPaise, where, expert), frozen.weekendHourlyPaise()),
				or(then.workerOverride(settings.commissionBp, where, expert), frozen.commissionBp()),
				or(then.workerOverride(settings.platformFixedPaise, where, expert), frozen.fixedPaise()),
				or(then.workerOverride(settings.workerHourlyPaise, where, expert), frozen.workerHourlyPaise()));
		LocalDate day = LocalDate.ofInstant(booking.time("start_at"), schedule.zone());
		boolean weekend = day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
		long pay = PricingEngine.workerPay(terms.pay().model(), rates,
				extension ? booking.num("extra_paise") : booking.num("service_paise"),
				extension ? 0 : booking.num("discount_paise"), terms.pay().discountFunding(),
				extension ? booking.num("extra_minutes") : booking.num("minutes"), weekend, extension);
		if (!extension) {
			pay += PricingEngine.share(booking.num("travel_paise"), Math.max(0, terms.pay().travelWorkerShareBp()));
		}
		return Math.toIntExact(pay);
	}

	/** The money view of a booking for operations: what each side gets. */
	@Transactional(readOnly = true)
	public Map<String, Object> breakdown(UUID bookingId) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ?", bookingId);
		BookingTerms terms = terms(b);
		var p = terms.price();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("price", p);
		out.put("configVersions", terms.configVersions());
		// Paid extra time is charged untaxed and its pay is in expert_pay_paise, as the ledger posts it.
		long extra = b.num("extra_paise");
		out.put("extraPaise", extra);
		if (b.numOrNull("expert_pay_paise") != null) {
			long travelPay = PricingEngine.share(p.travelPaise(), Math.max(0, terms.pay().travelWorkerShareBp()));
			out.put("revenue", PricingEngine.revenue(
					new PricingEngine.Quote(p.servicePaise() + extra, p.servicePaise() + extra, p.discountPaise(),
							p.platformFeePaise(), p.travelPaise(), p.taxPaise(), p.totalPaise() + extra),
					b.num("expert_pay_paise") - travelPay, terms.pay().travelWorkerShareBp(), p.gatewayExpenseBp()));
		}
		return out;
	}

	private long travel(ConfigSnapshot config, ConfigContext where, Double latitude, Double longitude) {
		var slabs = config.get(settings.travelSlabs, where);
		if (slabs.isEmpty() || latitude == null || longitude == null
				|| config.get(settings.travelReference, where) != SettingCatalog.TravelReference.ZONE_CENTRE) {
			return 0;
		}
		return zones.zoneAt(latitude, longitude).map(z -> PricingEngine.travel(
				Geo.distanceKm(latitude, longitude, z.latitude(), z.longitude()), slabs)).orElse(0L);
	}

	private BookingTerms.Pay pay(ConfigSnapshot config, ConfigContext where) {
		PayModel model = config.get(settings.payModel, where);
		Map<String, PricingEngine.PayRates> levels = new LinkedHashMap<>();
		for (ExpertLevel level : ExpertLevel.values()) {
			ConfigContext at = where.withLevel(level.name());
			levels.put(level.name(), new PricingEngine.PayRates(config.get(settings.levelWeekdayHourlyPaise, at),
					config.get(settings.levelWeekendHourlyPaise, at), config.get(settings.commissionBp, at),
					config.get(settings.platformFixedPaise, at), config.get(settings.workerHourlyPaise, at)));
		}
		return new BookingTerms.Pay(model, config.get(settings.discountFunding, where),
				config.get(settings.travelWorkerShareBp, where), levels);
	}

	private BookingTerms.Policy policy(ConfigSnapshot c, ConfigContext w) {
		return new BookingTerms.Policy(c.get(settings.cancellationPolicy, w), c.get(settings.cancellationFeePaise, w),
				c.get(settings.freeCancellationMinutes, w), c.get(settings.arrivedFeeBp, w),
				c.get(settings.approvedBeforeAssignmentFeePaise, w), c.get(settings.approvedAfterAcceptanceFeePaise, w),
				c.get(settings.approvedFreeCancellationMinutes, w), c.get(settings.approvedArrivedFeeBp, w),
				c.get(settings.customerNoShowWaitMinutes, w), c.get(settings.customerNoShowBp, w),
				c.get(settings.workerNoShowWaitMinutes, w), c.get(settings.rescheduleLimit, w),
				c.get(settings.complaintWindowHours, w), c.get(settings.maxExtraMinutes, w),
				c.get(settings.completionCodeRequired, w), c.get(settings.cancellationFeeWorkerShareBp, w));
	}

	private static int or(Integer override, int frozen) {
		return override == null ? frozen : override;
	}

	private static ApiException unavailableLength(String kind) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of("minutes",
				"EXTEND".equals(kind) ? "That extension is not offered" : "That visit length is not offered"));
	}
}
