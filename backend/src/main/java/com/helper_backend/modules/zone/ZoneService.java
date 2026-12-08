package com.helper_backend.modules.zone;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.config.Geo;

/**
 * Operational areas as circles. Mumbai, Navi Mumbai and Thane are seeded with provisional circles that
 * operations can refine. Addresses without coordinates cannot be checked and are accepted.
 */
@Service
@Transactional
public class ZoneService {

	private final Db db;
	private final Audit audit;

	public ZoneService(Db db, Audit audit) {
		this.db = db;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public boolean serviceable(double latitude, double longitude) {
		var zones = db.rows("SELECT latitude, longitude, radius_km FROM service_zones WHERE active");
		return zones.isEmpty() || zones.stream().anyMatch(z -> Geo.distanceKm(latitude, longitude, z.dbl("latitude"),
				z.dbl("longitude")) <= z.dbl("radius_km"));
	}

	public void requireServiceable(UUID bookingId) {
		Db.Row b = db.require("Booking", "SELECT latitude, longitude FROM bookings WHERE id = ?", bookingId);
		if (b.dbl("latitude") != null && b.dbl("longitude") != null
				&& !serviceable(b.dbl("latitude"), b.dbl("longitude"))) {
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
				+ "longitude AS \"longitude\", radius_km AS \"radiusKm\", active AS \"active\" FROM service_zones "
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

	/** Replaces the zones an expert works in. */
	public void assign(UUID admin, UUID expert, List<UUID> zones) {
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		db.update("DELETE FROM expert_zones WHERE expert_id = ?", expert);
		zones.forEach(zone -> db.update("INSERT INTO expert_zones (expert_id, zone_id) VALUES (?, ?)", expert, zone));
		audit.record(admin, "EXPERT_ZONES_SET", "expert", expert, String.valueOf(zones.size()));
	}
}
