package com.tomato.live.common;

import java.time.Duration;
import java.time.Instant;

public final class GeoUtils {

    private static final double EARTH_RADIUS_KM = 6371.0088;

    private GeoUtils() {
    }

    /** Haversine great-circle distance in kilometers. */
    public static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }

    public static boolean isValidCoordinates(Double lat, Double lng) {
        if (lat == null || lng == null) {
            return false;
        }
        return !Double.isNaN(lat) && !Double.isInfinite(lat) && lat >= -90.0 && lat <= 90.0
                && !Double.isNaN(lng) && !Double.isInfinite(lng) && lng >= -180.0 && lng <= 180.0;
    }

    public static void validateCoordinates(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isInfinite(lat) || lat < -90.0 || lat > 90.0) {
            throw ApiException.badRequest("INVALID_COORDINATES", "Latitude must be between -90 and 90");
        }
        if (Double.isNaN(lng) || Double.isInfinite(lng) || lng < -180.0 || lng > 180.0) {
            throw ApiException.badRequest("INVALID_COORDINATES", "Longitude must be between -180 and 180");
        }
    }

    public static double impliedSpeedKmh(double lat1, double lng1, Instant t1,
                                         double lat2, double lng2, Instant t2) {
        if (t1 == null || t2 == null) {
            return 0.0;
        }
        long millis = Math.abs(Duration.between(t1, t2).toMillis());
        if (millis <= 0) {
            return 0.0;
        }
        double hours = millis / 3_600_000.0;
        return distanceKm(lat1, lng1, lat2, lng2) / hours;
    }

    public static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }
}
