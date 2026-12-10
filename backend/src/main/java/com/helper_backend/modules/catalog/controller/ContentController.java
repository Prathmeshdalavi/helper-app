package com.helper_backend.modules.catalog.controller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.coupon.CouponService;

/** Read-only content the customer app currently keeps as demo data. */
@RestController
@RequestMapping("/api/v1")
public class ContentController {

	private final Db db;
	private final CouponService coupons;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public ContentController(Db db, CouponService coupons, ConfigurationService configuration,
			SettingCatalog settings) {
		this.db = db;
		this.coupons = coupons;
		this.configuration = configuration;
		this.settings = settings;
	}

	/** Reviews come only from real customer ratings; written reviews are not collected by either app. */
	@GetMapping("/catalog/categories/{slug}")
	public ApiResponse<Map<String, Object>> category(@PathVariable String slug) {
		Map<String, Object> out = db.require("Service", "SELECT slug AS \"id\", title, tagline, "
				+ "price_paise AS \"pricePaise\", original_price_paise AS \"originalPricePaise\", rating::float8 AS rating, "
				+ "about, duration_label AS duration, included, not_included AS \"notIncluded\" "
				+ "FROM service_categories WHERE slug = ? AND active", slug).toJson();
		out.put("reviewCount", db.count("SELECT count(*) FROM booking_ratings r JOIN bookings b ON b.id = r.booking_id "
				+ "WHERE b.service_title = ?", out.get("title")));
		out.put("reviews", List.of());
		return ApiResponse.ok(out);
	}

	@GetMapping("/catalog/extras")
	public ApiResponse<List<Map<String, Object>>> extras() {
		return ApiResponse.ok(db.json("SELECT title, tagline, price_paise AS \"pricePaise\" FROM extra_services "
				+ "WHERE active ORDER BY display_order"));
	}

	@GetMapping("/catalog/tasks")
	public ApiResponse<List<Map<String, Object>>> tasks() {
		return ApiResponse.ok(db.json("SELECT title, included, not_included AS \"notIncluded\" FROM task_groups "
				+ "ORDER BY display_order"));
	}

	@GetMapping("/offers")
	public ApiResponse<List<Map<String, Object>>> offers(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(coupons.offers(CurrentUser.id(jwt),
				configuration.current().get(settings.firstBookingCoupon)));
	}

	@GetMapping("/support/faq")
	public ApiResponse<List<Map<String, Object>>> faq() {
		Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
		for (Db.Row r : db.rows("SELECT category, question, answer, action FROM faqs WHERE active ORDER BY display_order")) {
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("question", r.str("question"));
			item.put("answer", r.str("answer"));
			item.put("action", r.str("action"));
			grouped.computeIfAbsent(r.str("category"), k -> new ArrayList<>()).add(item);
		}
		return ApiResponse.ok(grouped.entrySet().stream()
				.map(e -> Map.<String, Object>of("title", e.getKey(), "items", e.getValue()))
				.toList());
	}
}
