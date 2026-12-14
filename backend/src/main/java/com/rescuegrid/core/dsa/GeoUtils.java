package com.rescuegrid.core.dsa;

/**
 * Geodesic distance and medical capability matching utilities.
 */
public final class GeoUtils {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;

    private GeoUtils() {
    }

    public static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2.0) * Math.sin(dLng / 2.0);
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        return EARTH_RADIUS_METERS * c;
    }

    public static boolean supportsCapability(String unitCapability, String requiredCapability) {
        if (requiredCapability == null || requiredCapability.isBlank() || "BLS".equalsIgnoreCase(requiredCapability)) {
            return true;
        }
        if (unitCapability == null) {
            return false;
        }
        String unit = unitCapability.toUpperCase();
        String req = requiredCapability.toUpperCase();
        if (unit.equals(req)) {
            return true;
        }
        return switch (req) {
            case "ALS" -> unit.equals("CARDIAC") || unit.equals("NEONATAL");
            case "CARDIAC" -> false;
            case "NEONATAL" -> false;
            default -> unit.equals("CARDIAC");
        };
    }

    public static String maskPhone(String phone) {
        if (phone == null || phone.length() < 4) {
            return "***-****";
        }
        String digits = phone.replaceAll("[^0-9+]", "");
        if (digits.length() <= 4) {
            return "***" + digits;
        }
        return "***-***-" + digits.substring(digits.length() - 4);
    }
}
