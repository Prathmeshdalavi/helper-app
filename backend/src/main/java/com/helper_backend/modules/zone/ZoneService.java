package com.helper_backend.modules.zone;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.config.Geo;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Operational areas: a circle, or a drawn GeoJSON polygon when one has been entered. With PostGIS
 * installed the database answers coverage with its spatial indexes; without it the same question is
 * answered here. Seeded circles are provisional approximations, not approved boundaries. Addresses
 * without coordinates cannot be checked and are accepted unless configuration says otherwise.
 */
@Service
@Transactional
public class ZoneService {

	public record Zone(UUID id, String city, double latitude, double longitude) {
	}

	private static final String POINT = "ST_SetSRID(ST_MakePoint(?::float8, ?::float8), 4326)::geography";
	private static final String CENTRE = "((ST_SetSRID(ST_MakePoint(longitude, latitude), 4326))::geography)";
	/** The fixed 50 km is the largest radius allowed; it lets the index narrow the rows first. */
	private static final String COVERING = "SELECT id, city, latitude, longitude FROM service_zones WHERE active AND ("
			+ "(boundary_geojson IS NOT NULL AND ST_Covers("
			+ "((ST_SetSRID(ST_GeomFromGeoJSON(boundary_geojson), 4326))::geography), " + POINT + ")) OR "
			+ "(boundary_geojson IS NULL AND ST_DWithin(" + CENTRE + ", " + POINT + ", 50000, false) AND ST_DWithin("
			+ CENTRE + ", " + POINT + ", radius_km * 1000, false))) ORDER BY radius_km, name";

	private final Db db;
	private final Audit audit;
	private final ObjectMapper json;
	private volatile Boolean postgis;

	public ZoneService(Db db, Audit audit, ObjectMapper json) {
		this.db = db;
		this.audit = audit;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public boolean usesPostgis() {
		if (postgis == null) {
			// Installed and reachable from here, the same test the index script uses.
			postgis = db.count("SELECT count(*) WHERE to_regprocedure('st_makepoint(double precision, double precision)') "
					+ "IS NOT NULL") > 0;
		}
		return postgis;
	}

	/** The smallest active zone covering a point, so a locality wins over the city around it. */
	@Transactional(readOnly = true)
	public Optional<Zone> zoneAt(Double latitude, Double longitude) {
		if (latitude == null || longitude == null) {
			return Optional.empty();
		}
		requirePoint(latitude, longitude);
		List<Db.Row> rows;
		if (usesPostgis()) {
			rows = db.rows(COVERING, longitude, latitude, longitude, latitude, longitude, latitude);
		} else {
			rows = db.rows("SELECT id, city, latitude, longitude, radius_km, boundary_geojson FROM service_zones "
					+ "WHERE active ORDER BY radius_km, name").stream()
					.filter(z -> z.str("boundary_geojson") == null
							? Geo.distanceKm(latitude, longitude, z.dbl("latitude"), z.dbl("longitude")) <= z
									.dbl("radius_km")
							: inside(z.str("boundary_geojson"), latitude, longitude))
					.toList();
		}
		return rows.stream().findFirst()
				.map(z -> new Zone(z.uuid("id"), z.str("city"), z.dbl("latitude"), z.dbl("longitude")));
	}

	/** With no active zone at all, nothing is restricted. */
	@Transactional(readOnly = true)
	public boolean serviceable(double latitude, double longitude) {
		requirePoint(latitude, longitude);
		return db.count("SELECT count(*) FROM service_zones WHERE active") == 0
				|| zoneAt(latitude, longitude).isPresent();
	}

	public void requireServiceable(Double latitude, Double longitude, boolean coordinatesRequired) {
		if (latitude == null || longitude == null) {
			if (coordinatesRequired) {
				throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "Add your location to this address to book");
			}
		} else if (!serviceable(latitude, longitude)) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "We do not serve this address yet");
		}
	}

	public void joinWaitlist(UUID user, double latitude, double longitude) {
		db.update("INSERT INTO zone_waitlist (user_id, latitude, longitude) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
				user, latitude, longitude);
	}

	@Transactional(readOnly = true)
	public List<Map<String, Object>> list() {
		return db.json("SELECT id AS \"id\", name AS \"name\", city AS \"city\", latitude AS \"latitude\", "
				+ "longitude AS \"longitude\", radius_km AS \"radiusKm\", active AS \"active\", "
				+ "boundary_status AS \"boundaryStatus\", boundary_geojson IS NOT NULL AS \"drawn\" FROM service_zones "
				+ "ORDER BY city, name");
	}

	public void save(UUID admin, String name, String city, double latitude, double longitude, double radiusKm,
			boolean active) {
		db.update("INSERT INTO service_zones (name, city, latitude, longitude, radius_km, active) "
				+ "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (name) DO UPDATE SET city = excluded.city, "
				+ "latitude = excluded.latitude, longitude = excluded.longitude, radius_km = excluded.radius_km, "
				+ "active = excluded.active", name, city, latitude, longitude, radiusKm, active);
		audit.record(admin, "ZONE_SAVED", "zone", name, city);
	}

	/** @param geojson a GeoJSON Polygon, or null to go back to the circle */
	public void boundary(UUID admin, UUID zone, String geojson, boolean approved) {
		if (geojson != null) {
			requirePolygon(geojson);
			// A self-crossing outline would make the spatial queries unreliable for every address.
			requireSimpleRings(geojson);
			if (usesPostgis() && db.count("SELECT count(*) WHERE ST_IsValid(ST_GeomFromGeoJSON(?))", geojson) == 0) {
				throw badBoundary("The outline must not cross itself");
			}
		}
		if (db.update("UPDATE service_zones SET boundary_geojson = ?, boundary_status = ? WHERE id = ?", geojson,
				approved ? "APPROVED" : "PROVISIONAL", zone) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Zone not found");
		}
		audit.record(admin, "ZONE_BOUNDARY_SET", "zone", zone, approved ? "APPROVED" : "PROVISIONAL");
	}

	/** Replaces the zones an expert works in. */
	public void assign(UUID admin, UUID expert, List<UUID> zones) {
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		db.update("DELETE FROM expert_zones WHERE expert_id = ?", expert);
		zones.forEach(zone -> db.update("INSERT INTO expert_zones (expert_id, zone_id) VALUES (?, ?)", expert, zone));
		audit.record(admin, "EXPERT_ZONES_SET", "expert", expert, String.valueOf(zones.size()));
	}

	private void requirePolygon(String geojson) {
		boolean valid;
		try {
			JsonNode root = json.readTree(geojson);
			JsonNode rings = root.path("coordinates");
			valid = "Polygon".equals(root.path("type").asString("")) && rings.isArray() && rings.size() > 0
					&& geojson.length() <= 100_000;
			for (int r = 0; valid && r < rings.size(); r++) {
				JsonNode ring = rings.get(r);
				valid = ring.size() >= 4 && ring.get(0).equals(ring.get(ring.size() - 1));
				for (int i = 0; valid && i < ring.size(); i++) {
					JsonNode p = ring.get(i);
					valid = p.size() == 2 && p.get(0).isNumber() && p.get(1).isNumber()
							&& Math.abs(p.get(0).asDouble()) <= 180 && Math.abs(p.get(1).asDouble()) <= 90;
				}
			}
		} catch (RuntimeException e) {
			valid = false;
		}
		if (!valid) {
			throw badBoundary("A closed GeoJSON Polygon with [longitude, latitude] points");
		}
	}

	private static void requirePoint(double latitude, double longitude) {
		// Written this way round so that NaN is refused too.
		if (!(Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180)) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("latitude", "Latitude -90 to 90 and longitude -180 to 180"));
		}
	}

	/** No two edges of a ring may cross, with or without PostGIS. */
	private void requireSimpleRings(String geojson) {
		for (JsonNode ring : json.readTree(geojson).path("coordinates")) {
			int edges = ring.size() - 1;
			for (int i = 0; i < edges; i++) {
				for (int j = i + 2; j < edges; j++) {
					if (crosses(ring.get(i), ring.get(i + 1), ring.get(j), ring.get(j + 1))) {
						throw badBoundary("The outline must not cross itself");
					}
				}
			}
		}
	}

	private static boolean crosses(JsonNode a, JsonNode b, JsonNode c, JsonNode d) {
		return side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0;
	}

	private static double side(JsonNode from, JsonNode to, JsonNode point) {
		double x = from.get(0).asDouble();
		double y = from.get(1).asDouble();
		return Math.signum((to.get(0).asDouble() - x) * (point.get(1).asDouble() - y)
				- (to.get(1).asDouble() - y) * (point.get(0).asDouble() - x));
	}

	private static ApiException badBoundary(String message) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of("boundary", message));
	}

	@Transactional(readOnly = true)
	public Map<String, Object> detail(UUID zone) {
		return db.require("Zone", "SELECT id AS \"id\", name AS \"name\", city AS \"city\", latitude AS \"latitude\", "
				+ "longitude AS \"longitude\", radius_km AS \"radiusKm\", active AS \"active\", "
				+ "boundary_status AS \"boundaryStatus\", boundary_geojson AS \"boundary\" FROM service_zones "
				+ "WHERE id = ?", zone).toJson();
	}

	/** Marks the outline now stored as the approved one. */
	public void approveBoundary(UUID admin, UUID zone) {
		if (db.update("UPDATE service_zones SET boundary_status = 'APPROVED' WHERE id = ? "
				+ "AND boundary_geojson IS NOT NULL", zone) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Draw a boundary for this zone first");
		}
		audit.record(admin, "ZONE_BOUNDARY_APPROVED", "zone", zone, null);
	}

	/** Even-odd ray casting over every ring, so holes are excluded. */
	private boolean inside(String geojson, double latitude, double longitude) {
		boolean inside = false;
		for (JsonNode ring : json.readTree(geojson).path("coordinates")) {
			for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
				double xi = ring.get(i).get(0).asDouble();
				double yi = ring.get(i).get(1).asDouble();
				double xj = ring.get(j).get(0).asDouble();
				double yj = ring.get(j).get(1).asDouble();
				if ((yi > latitude) != (yj > latitude)
						&& longitude < (xj - xi) * (latitude - yi) / (yj - yi) + xi) {
					inside = !inside;
				}
			}
		}
		return inside;
	}
}
