package com.helper_backend.modules.admin.controller;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.admin.service.AdminService;
import com.helper_backend.modules.admin.service.Exporter;
import com.helper_backend.modules.admin.service.InsightService;
import com.helper_backend.modules.admin.service.RecordService;

/** Paged lists, exports, dashboard, reports and the customer and worker overviews. Money is in rupees. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminRecordsController {

	private static final Set<String> RESERVED = Set.of("page", "size", "sort", "q", "from", "to", "format");

	private final RecordService records;
	private final InsightService insights;
	private final AdminService admin;
	private final Audit audit;

	public AdminRecordsController(RecordService records, InsightService insights, AdminService admin, Audit audit) {
		this.records = records;
		this.insights = insights;
		this.admin = admin;
		this.audit = audit;
	}

	/** The lists this role may read, with their columns, filters and sort order. */
	@GetMapping("/records")
	public ApiResponse<Map<String, Object>> index(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role) {
		caller(jwt);
		Map<String, Object> out = new LinkedHashMap<>();
		records.resources().forEach((name, r) -> {
			if (AdminPermissions.has(role, r.area(), false)) {
				Map<String, Object> info = new LinkedHashMap<>();
				info.put("columns", r.columns());
				info.put("filters", r.filters());
				info.put("searchable", !r.search().isEmpty());
				info.put("dateFilter", r.date() != null);
				info.put("defaultSort", r.order());
				out.put(name, info);
			}
		});
		return ApiResponse.ok(out);
	}

	@GetMapping("/records/{name}")
	public ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable String name,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + RecordService.DEFAULT_SIZE) int size,
			@RequestParam(required = false) String sort, @RequestParam(required = false) String q,
			@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
			@RequestParam(defaultValue = "json") String format, @RequestParam Map<String, String> all) {
		UUID caller = caller(jwt);
		RecordService.Resource resource = records.resource(name);
		if (!AdminPermissions.has(role, resource.area(), false)) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Your role does not include this");
		}
		Map<String, String> filters = new LinkedHashMap<>(all);
		filters.keySet().removeAll(RESERVED);
		RecordService.Query query = new RecordService.Query(page, size, sort, q, from, to, filters);
		if ("json".equals(format)) {
			return ResponseEntity.ok().cacheControl(CacheControl.noStore())
					.body(ApiResponse.ok(records.page(name, query)));
		}
		return file(caller, name, format, resource.columns(), records.all(name, query));
	}

	@GetMapping("/dashboard")
	public ApiResponse<Map<String, Object>> dashboard(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role,
			@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
		caller(jwt);
		return ApiResponse.ok(insights.dashboard(from, to, AdminPermissions.has(role, "finance", false)));
	}

	@GetMapping("/reports/{name}")
	public ResponseEntity<?> report(@AuthenticationPrincipal Jwt jwt, @PathVariable String name,
			@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
			@RequestParam(defaultValue = "json") String format) {
		UUID caller = caller(jwt);
		List<Map<String, Object>> rows = insights.report(name, from, to);
		if ("json".equals(format)) {
			return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(rows));
		}
		List<String> columns = rows.isEmpty() ? List.of() : new ArrayList<>(rows.get(0).keySet());
		return file(caller, name, format, columns, rows);
	}

	@GetMapping("/users/{id}")
	public ApiResponse<Map<String, Object>> customer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(insights.customer(id));
	}

	@GetMapping("/experts/{id}")
	public ApiResponse<Map<String, Object>> worker(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(insights.worker(id));
	}

	private ResponseEntity<byte[]> file(UUID caller, String name, String format, List<String> columns,
			List<Map<String, Object>> rows) {
		boolean truncated = rows.size() > RecordService.EXPORT_LIMIT;
		List<Map<String, Object>> kept = truncated ? rows.subList(0, RecordService.EXPORT_LIMIT) : rows;
		byte[] body;
		String type;
		switch (format) {
			case "csv" -> {
				body = Exporter.csv(columns, kept);
				type = "text/csv;charset=UTF-8";
			}
			case "xlsx" -> {
				body = Exporter.xlsx(columns, kept);
				type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
			}
			case "pdf" -> {
				body = Exporter.pdf(name, columns, kept);
				type = "application/pdf";
			}
			default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("format", "json, csv, xlsx or pdf"));
		}
		audit.record(caller, "EXPORTED", "report", name, format + " " + kept.size() + " rows");
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(type))
				.header("Content-Disposition", "attachment; filename=\"" + name + "." + format + "\"")
				.header("X-Content-Type-Options", "nosniff").header("X-Truncated", String.valueOf(truncated)).body(body);
	}

	private UUID caller(Jwt jwt) {
		UUID id = CurrentUser.id(jwt);
		admin.guard(id);
		return id;
	}
}
