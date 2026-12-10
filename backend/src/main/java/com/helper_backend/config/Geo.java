package com.helper_backend.config;

/** Great-circle distance. PostGIS can replace this once the extension is installed. */
public final class Geo {

	private Geo() {
	}

	public static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
		double dLat = Math.toRadians(lat2 - lat1);
		double dLng = Math.toRadians(lng2 - lng1);
		double a = Math.pow(Math.sin(dLat / 2), 2)
				+ Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLng / 2), 2);
		return 6371.0088 * 2 * Math.asin(Math.min(1, Math.sqrt(a)));
	}
}
