package com.ernesto.walkloop;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;

/** Pure logic for WalkLoop: loop waypoints, links, weather advice. No Android imports. */
public final class Logic {
    private Logic() {}

    public static final class Pt {
        public final double lat, lon;
        public Pt(double lat, double lon) { this.lat = lat; this.lon = lon; }
    }

    /** Street factor found testing in Limerick: routed loop is ~1.25x the geometric circle. */
    public static final double INITIAL_SCALE = 0.80;

    // Loop shapes, so repeated searches do not always give the same routes.
    public static final int SHAPE_ROUND = 0;
    public static final int SHAPE_LONG = 1;
    public static final int SHAPE_WIDE = 2;
    public static final int SHAPE_OUT_BACK = 3;

    public static String shapeName(int shape) {
        switch (shape) {
            case SHAPE_LONG: return "long loop";
            case SHAPE_WIDE: return "wide loop";
            case SHAPE_OUT_BACK: return "out and back, different streets";
            default: return "round loop";
        }
    }

    /** Point offset from (lat,lon): alongKm toward bearingDeg, perpKm to the right of it. */
    public static Pt offsetPoint(double lat, double lon, double alongKm, double perpKm,
                                 double bearingDeg) {
        double b = Math.toRadians(bearingDeg);
        double northKm = alongKm * Math.cos(b) - perpKm * Math.sin(b);
        double eastKm = alongKm * Math.sin(b) + perpKm * Math.cos(b);
        double pLat = lat + northKm / 111.32;
        double pLon = lon + eastKm / (111.32 * Math.cos(Math.toRadians(lat)));
        return new Pt(pLat, pLon);
    }

    /**
     * Waypoints for a loop that starts/ends at (lat,lon), bulging toward bearingDeg.
     * Circle radius = distance/(2*pi)*scale. Shape changes the footprint:
     * round, long ellipse, wide ellipse, or out-and-back via different streets.
     */
    public static List<Pt> loopWaypoints(double lat, double lon, double distanceKm,
                                         double bearingDeg, double scale, int shape) {
        double r = distanceKm / (2.0 * Math.PI) * scale;
        List<Pt> pts = new ArrayList<>();
        if (shape == SHAPE_OUT_BACK) {
            // Out on the right side, far point, back on the left: different streets.
            pts.add(offsetPoint(lat, lon, 2.2 * r, 0.55 * r, bearingDeg));
            pts.add(offsetPoint(lat, lon, 3.0 * r, -0.15 * r, bearingDeg));
            pts.add(offsetPoint(lat, lon, 1.6 * r, -0.65 * r, bearingDeg));
            return pts;
        }
        double rx = r, ry = r;
        if (shape == SHAPE_LONG) { rx = 1.4 * r; ry = 0.7 * r; }
        if (shape == SHAPE_WIDE) { rx = 0.7 * r; ry = 1.4 * r; }
        // Ellipse centred r along the bearing; visit right, far, left.
        for (int phiDeg : new int[]{90, 0, 270}) {
            double phi = Math.toRadians(phiDeg);
            double along = r + rx * Math.cos(phi);
            double perp = ry * Math.sin(phi);
            pts.add(offsetPoint(lat, lon, along, perp, bearingDeg));
        }
        return pts;
    }

    public static List<Pt> loopWaypoints(double lat, double lon, double distanceKm,
                                         double bearingDeg, double scale) {
        return loopWaypoints(lat, lon, distanceKm, bearingDeg, scale, SHAPE_ROUND);
    }

    /** One route to build in a batch: orientation, shape and a small size variation. */
    public static final class Spec {
        public final double bearing;
        public final int shape;
        public final double scaleFactor;
        Spec(double bearing, int shape, double scaleFactor) {
            this.bearing = bearing; this.shape = shape; this.scaleFactor = scaleFactor;
        }
    }

    /**
     * Specs for one search batch. The seed rotates the base orientation and shuffles
     * shapes, so searching again from the same place gives different routes.
     */
    public static List<Spec> batchSpecs(long seed, int count) {
        Random rnd = new Random(seed);
        double base = rnd.nextDouble() * 360.0;
        List<Integer> shapes = new ArrayList<>();
        int[] distinct = {SHAPE_ROUND, SHAPE_LONG, SHAPE_WIDE, SHAPE_OUT_BACK};
        // Fisher-Yates shuffle of the four shapes, then repeat shuffled if needed.
        for (int round = 0; shapes.size() < count; round++) {
            int[] s = distinct.clone();
            for (int i = s.length - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                int tmp = s[i]; s[i] = s[j]; s[j] = tmp;
            }
            for (int v : s) if (shapes.size() < count) shapes.add(v);
        }
        List<Spec> specs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            double bearing = base + i * (360.0 / count) + (rnd.nextDouble() * 36.0 - 18.0);
            bearing = ((bearing % 360.0) + 360.0) % 360.0;
            double scaleFactor = 0.92 + rnd.nextDouble() * 0.16;
            specs.add(new Spec(bearing, shapes.get(i), scaleFactor));
        }
        return specs;
    }

    /** Fraction of points of a (sampled) that lie within 60 m of some point of b. */
    public static double routeSimilarity(List<Pt> a, List<Pt> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0;
        int stepA = Math.max(1, a.size() / 60);
        int stepB = Math.max(1, b.size() / 60);
        int total = 0, near = 0;
        for (int i = 0; i < a.size(); i += stepA) {
            total++;
            for (int j = 0; j < b.size(); j += stepB) {
                if (haversineKm(a.get(i), b.get(j)) < 0.06) { near++; break; }
            }
        }
        return total == 0 ? 0 : (double) near / total;
    }

    /** True if two routed shapes trace (almost) the same streets. */
    public static boolean isDuplicateRoute(List<Pt> a, List<Pt> b) {
        return Math.max(routeSimilarity(a, b), routeSimilarity(b, a)) >= 0.85;
    }

    /** Indices of kms ordered by closeness to target (closest first). */
    public static List<Integer> closenessOrder(List<Double> kms, double targetKm) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < kms.size(); i++) idx.add(i);
        for (int i = 1; i < idx.size(); i++) {
            int cur = idx.get(i);
            double curDiff = Math.abs(kms.get(cur) - targetKm);
            int j = i - 1;
            while (j >= 0 && Math.abs(kms.get(idx.get(j)) - targetKm) > curDiff) {
                idx.set(j + 1, idx.get(j));
                j--;
            }
            idx.set(j + 1, cur);
        }
        return idx;
    }

    public static double haversineKm(Pt a, Pt b) {
        double dLat = Math.toRadians(b.lat - a.lat);
        double dLon = Math.toRadians(b.lon - a.lon);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.asin(Math.sqrt(h));
    }

    public static int walkMinutes(double km) {
        return (int) Math.round(km / 5.0 * 60.0); // ~5 km/h
    }

    public static String directionName(double bearingDeg) {
        String[] names = {"North", "North-east", "East", "South-east",
                          "South", "South-west", "West", "North-west"};
        int i = (int) Math.round(((bearingDeg % 360) + 360) % 360 / 45.0) % 8;
        return names[i];
    }

    public static String fmtCoord(double v) {
        return String.format(Locale.US, "%.6f", v);
    }

    /** Persist the chosen route locally until the walk ends; never store the live GPS breadcrumb. */
    public static String encodeActiveRoute(List<Pt> points) {
        if (points == null || points.size() < 2 || points.size() > 100000) return "";
        StringBuilder out = new StringBuilder();
        for (Pt p : points) {
            if (p == null || !Double.isFinite(p.lat) || !Double.isFinite(p.lon)
                    || Math.abs(p.lat) > 85.05112878 || Math.abs(p.lon) > 180) return "";
            if (out.length() > 0) out.append(';');
            out.append(fmtCoord(p.lat)).append(',').append(fmtCoord(p.lon));
        }
        return out.toString();
    }

    /** Reject invalid saved geometry rather than creating a misleading or malformed map. */
    public static List<Pt> decodeActiveRoute(String encoded) {
        List<Pt> points = new ArrayList<>();
        if (encoded == null || encoded.isEmpty() || encoded.length() > 3000000) return points;
        String[] parts = encoded.split(";", -1);
        if (parts.length < 2 || parts.length > 100000) return points;
        try {
            for (String part : parts) {
                String[] xy = part.split(",", -1);
                if (xy.length != 2) throw new IllegalArgumentException();
                double lat = Double.parseDouble(xy[0]), lon = Double.parseDouble(xy[1]);
                if (!Double.isFinite(lat) || !Double.isFinite(lon)
                        || Math.abs(lat) > 85.05112878 || Math.abs(lon) > 180)
                    throw new IllegalArgumentException();
                points.add(new Pt(lat, lon));
            }
        } catch (IllegalArgumentException ex) { points.clear(); }
        return points;
    }

    /** Google Maps walking directions link that returns to the start, via the waypoints. */
    public static String googleMapsLink(Pt start, List<Pt> waypoints) {
        StringBuilder sb = new StringBuilder("https://www.google.com/maps/dir/?api=1");
        sb.append("&origin=").append(fmtCoord(start.lat)).append(",").append(fmtCoord(start.lon));
        sb.append("&destination=").append(fmtCoord(start.lat)).append(",").append(fmtCoord(start.lon));
        if (waypoints != null && !waypoints.isEmpty()) {
            sb.append("&waypoints=");
            for (int i = 0; i < waypoints.size(); i++) {
                if (i > 0) sb.append("%7C");
                sb.append(fmtCoord(waypoints.get(i).lat)).append(",").append(fmtCoord(waypoints.get(i).lon));
            }
        }
        sb.append("&travelmode=walking");
        return sb.toString();
    }

    public static String shareText(double km, int minutes, String link) {
        return String.format(Locale.US,
            "Join me for a circular walk: %.1f km, about %d min, starting and finishing at the same place.\n%s",
            km, minutes, link);
    }

    /** Decode a Valhalla encoded shape (polyline, precision 6). */
    public static List<Pt> decodeShape(String encoded) {
        List<Pt> pts = new ArrayList<>();
        if (encoded == null) return pts;
        int index = 0, lat = 0, lon = 0;
        while (index < encoded.length()) {
            int[] dLat = decodeValue(encoded, index); lat += dLat[0]; index = dLat[1];
            if (index >= encoded.length()) break;
            int[] dLon = decodeValue(encoded, index); lon += dLon[0]; index = dLon[1];
            pts.add(new Pt(lat / 1e6, lon / 1e6));
        }
        return pts;
    }

    private static int[] decodeValue(String s, int index) {
        int result = 0, shift = 0, b;
        do {
            b = s.charAt(index++) - 63;
            result |= (b & 0x1f) << shift;
            shift += 5;
        } while (b >= 0x20 && index < s.length());
        int value = (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
        return new int[]{value, index};
    }

    // ---- Weather advice ----

    public static final int GOOD = 0, CARE = 1, WAIT = 2;

    public static final class Advice {
        public final int level;
        public final String headline;
        public final String tip;
        Advice(int level, String headline, String tip) {
            this.level = level; this.headline = headline; this.tip = tip;
        }
    }

    /**
     * @param tempC current temperature
     * @param windKmh wind speed km/h
     * @param precipMm precipitation now / next hour, mm
     * @param rainProbNext3 max rain probability % in next 3 hours, -1 if unknown
     * @param weatherCode WMO code, -1 if unknown
     */
    public static Advice weatherAdvice(double tempC, double windKmh, double precipMm,
                                       int rainProbNext3, int weatherCode) {
        boolean thunder = weatherCode == 95 || weatherCode == 96 || weatherCode == 99;
        if (thunder) return new Advice(WAIT, "Better wait: thunderstorm",
                "Stay indoors until the storm passes. Try again later.");
        if (windKmh >= 55) return new Advice(WAIT, "Better wait: very strong wind",
                "Gusts can be dangerous near trees and traffic. Try again later.");
        if (precipMm >= 4.0) return new Advice(WAIT, "Better wait: heavy rain",
                "Heavy rain now. A shorter walk later will be much nicer.");
        if (tempC <= -5) return new Advice(WAIT, "Better wait: freezing cold",
                "Ice is likely on paths. If you go, wear shoes with grip and go slowly.");
        if (tempC >= 35) return new Advice(WAIT, "Better wait: extreme heat",
                "Walk early morning or evening, and take water.");

        boolean raining = precipMm >= 0.3 || (weatherCode >= 51 && weatherCode <= 67)
                || (weatherCode >= 80 && weatherCode <= 82);
        boolean snowing = (weatherCode >= 71 && weatherCode <= 77) || weatherCode == 85 || weatherCode == 86;
        boolean fog = weatherCode == 45 || weatherCode == 48;
        if (raining) return new Advice(CARE, "Walk with care: rain",
                "Take a waterproof jacket and shoes that grip. Shorter route today?");
        if (snowing) return new Advice(CARE, "Walk with care: snow",
                "Warm layers, hat and gloves. Watch for slippery paths.");
        if (fog) return new Advice(CARE, "Walk with care: fog",
                "Wear something bright and take care crossing roads.");
        if (rainProbNext3 >= 60) return new Advice(CARE, "Walk with care: rain likely soon",
                "Rain is likely in the next hours. Take a waterproof jacket.");
        if (windKmh >= 32) return new Advice(CARE, "Walk with care: strong wind",
                "It will feel colder than it is. A windproof jacket helps.");
        if (tempC < 2) return new Advice(CARE, "Walk with care: very cold",
                "Warm layers, hat and gloves. Watch for icy patches.");
        if (tempC > 27) return new Advice(CARE, "Walk with care: hot",
                "Take water, use sun protection and choose shade where you can.");
        if (rainProbNext3 >= 35) return new Advice(GOOD, "Good time to walk",
                "Some chance of a shower later. A light jacket is a good idea.");
        if (tempC >= 20) return new Advice(GOOD, "Good time to walk",
                "Pleasant weather. Take water and enjoy it.");
        return new Advice(GOOD, "Good time to walk", "Nice conditions for a circular walk.");
    }

    public static String weatherCondition(int code) {
        if (code < 0) return "Weather";
        if (code == 0) return "Clear sky";
        if (code <= 2) return "Partly cloudy";
        if (code == 3) return "Overcast";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code >= 61 && code <= 67) return "Rain";
        if (code >= 71 && code <= 77) return "Snow";
        if (code >= 80 && code <= 82) return "Rain showers";
        if (code == 85 || code == 86) return "Snow showers";
        if (code >= 95) return "Thunderstorm";
        return "Weather";
    }

    // ---- Walk log and monthly goals ----

    public static final class Walk {
        public final long timeMillis;
        public final double km;
        public final int minutes;
        public Walk(long timeMillis, double km, int minutes) {
            this.timeMillis = timeMillis; this.km = km; this.minutes = minutes;
        }
    }

    /** One walk per line: timeMillis|km|minutes. Stored locally on the phone. */
    public static String encodeWalks(List<Walk> walks) {
        StringBuilder sb = new StringBuilder();
        for (Walk w : walks) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(w.timeMillis).append("|")
              .append(String.format(Locale.US, "%.3f", w.km)).append("|")
              .append(w.minutes);
        }
        return sb.toString();
    }

    public static List<Walk> decodeWalks(String text) {
        List<Walk> walks = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return walks;
        for (String line : text.split("\n")) {
            String[] p = line.trim().split("\\|");
            if (p.length != 3) continue;
            try {
                long t = Long.parseLong(p[0]);
                double km = Double.parseDouble(p[1]);
                int min = Integer.parseInt(p[2]);
                if (t > 0 && km > 0) walks.add(new Walk(t, km, Math.max(0, min)));
            } catch (NumberFormatException ignored) {}
        }
        return walks;
    }

    public static final class MonthStats {
        public double km = 0;
        public int walks = 0;
        public int activeDays = 0;
        public int minutes = 0;
    }

    private static Calendar cal(long millis, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(millis);
        return c;
    }

    /** Stats for one month (month is 1-12) in the given timezone. */
    public static MonthStats monthStats(List<Walk> walks, int year, int month, TimeZone tz) {
        MonthStats s = new MonthStats();
        Set<Integer> days = new HashSet<>();
        for (Walk w : walks) {
            Calendar c = cal(w.timeMillis, tz);
            if (c.get(Calendar.YEAR) == year && c.get(Calendar.MONTH) + 1 == month) {
                s.km += w.km;
                s.walks++;
                s.minutes += w.minutes;
                days.add(c.get(Calendar.DAY_OF_MONTH));
            }
        }
        s.activeDays = days.size();
        return s;
    }

    public static String monthKey(long millis, TimeZone tz) {
        Calendar c = cal(millis, tz);
        return String.format(Locale.US, "%04d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1);
    }

    private static final String[] MONTH_NAMES = {"January", "February", "March", "April", "May",
            "June", "July", "August", "September", "October", "November", "December"};

    public static String monthLabel(String key) {
        try {
            int year = Integer.parseInt(key.substring(0, 4));
            int month = Integer.parseInt(key.substring(5, 7));
            return MONTH_NAMES[month - 1] + " " + year;
        } catch (Exception e) {
            return key;
        }
    }

    /** Stats per month key "yyyy-MM", oldest first (TreeMap order). */
    public static TreeMap<String, MonthStats> monthSummaries(List<Walk> walks, TimeZone tz) {
        TreeMap<String, MonthStats> map = new TreeMap<>();
        for (Walk w : walks) {
            String key = monthKey(w.timeMillis, tz);
            MonthStats s = map.get(key);
            if (s == null) { s = new MonthStats(); map.put(key, s); }
            s.km += w.km;
            s.walks++;
            s.minutes += w.minutes;
        }
        // Active days need a second pass per month.
        for (String key : map.keySet()) {
            int year = Integer.parseInt(key.substring(0, 4));
            int month = Integer.parseInt(key.substring(5, 7));
            map.get(key).activeDays = monthStats(walks, year, month, tz).activeDays;
        }
        return map;
    }

    /** Consecutive days with a walk, counting today or (if none yet) yesterday backwards. */
    public static int currentStreak(List<Walk> walks, long nowMillis, TimeZone tz) {
        Set<String> days = new HashSet<>();
        for (Walk w : walks) {
            Calendar c = cal(w.timeMillis, tz);
            days.add(c.get(Calendar.YEAR) + "-" + (c.get(Calendar.MONTH) + 1)
                    + "-" + c.get(Calendar.DAY_OF_MONTH));
        }
        Calendar c = cal(nowMillis, tz);
        String today = c.get(Calendar.YEAR) + "-" + (c.get(Calendar.MONTH) + 1)
                + "-" + c.get(Calendar.DAY_OF_MONTH);
        if (!days.contains(today)) c.add(Calendar.DAY_OF_MONTH, -1);
        int streak = 0;
        while (true) {
            String key = c.get(Calendar.YEAR) + "-" + (c.get(Calendar.MONTH) + 1)
                    + "-" + c.get(Calendar.DAY_OF_MONTH);
            if (!days.contains(key)) break;
            streak++;
            c.add(Calendar.DAY_OF_MONTH, -1);
        }
        return streak;
    }

    public static int daysLeftInMonth(long nowMillis, TimeZone tz) {
        Calendar c = cal(nowMillis, tz);
        return c.getActualMaximum(Calendar.DAY_OF_MONTH) - c.get(Calendar.DAY_OF_MONTH);
    }

    /** Short motivating line for the monthly goal, by fraction done (0..1+). */
    public static String goalMessage(double fraction, double kmLeft, int daysLeft) {
        if (fraction >= 1.0) return "🎉 Monthly goal reached. Amazing — keep walking for fun!";
        if (fraction >= 0.75) return String.format(Locale.US,
                "Almost there: %.1f km to go with %d days left. You can do it!", kmLeft, daysLeft);
        if (fraction >= 0.5) return "Halfway there. Keep the rhythm going!";
        if (fraction >= 0.25) return "Good start. A walk every other day keeps you on track.";
        if (fraction > 0) return "Every walk counts. One route at a time.";
        return "No walks yet this month. Pick a route and start today!";
    }

    // ---------- Monthly goal saved state ----------

    /** A goal counts as chosen/saved once the user picked one (flag), or a
     *  non-default goal is stored from an older version. */
    public static boolean goalIsSaved(double goalKm, boolean userPickedGoal) {
        return userPickedGoal || Math.abs(goalKm - 50.0) > 0.01;
    }

    public static String goalSavedLabel(double goalKm) {
        String km = goalKm == Math.floor(goalKm)
                ? String.valueOf((int) goalKm)
                : String.format(Locale.US, "%.1f", goalKm);
        return "✅ Monthly goal saved: " + km + " km";
    }

    // ---------- Route carousel ----------

    /** Index of the card nearest to a horizontal scroll offset. */
    public static int carouselIndex(int scrollX, int cardStepPx, int count) {
        if (count <= 0 || cardStepPx <= 0) return 0;
        int idx = Math.round((float) scrollX / cardStepPx);
        return Math.max(0, Math.min(count - 1, idx));
    }

    public static String carouselDots(int index, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append("  ");
            sb.append(i == index ? "●" : "○");
        }
        return sb.toString();
    }

    // ---------- Updates (GitHub Releases) ----------

    public static final String CURRENT_VERSION = "1.51";
    public static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/ernestobatistasanchez/walkloop/releases/latest";

    public static final String DOWNLOAD_URL =
            "https://github.com/ernestobatistasanchez/walkloop/releases/latest/download/WalkLoop.apk";

    public static String inviteText() {
        return "Come walking with me! WalkLoop suggests circular walking routes, checks the weather and tracks your monthly goal. Download WalkLoop for Android: " + DOWNLOAD_URL;
    }

    /** "v1.2" / "1.2.0" -> numeric parts; non-numeric suffixes are ignored. */
    public static int[] versionParts(String version) {
        if (version == null) return new int[]{0};
        String v = version.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        String[] raw = v.split("[.\\-+]");
        int[] parts = new int[Math.max(1, raw.length)];
        for (int i = 0; i < raw.length; i++) {
            String digits = raw[i].replaceAll("[^0-9].*$", "");
            try { parts[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits); }
            catch (NumberFormatException e) { parts[i] = 0; }
        }
        return parts;
    }

    /** Negative if a<b, 0 if equal, positive if a>b. 1.2 == 1.2.0, 1.10 > 1.9. */
    public static int compareVersions(String a, String b) {
        int[] pa = versionParts(a), pb = versionParts(b);
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    public static boolean isNewerVersion(String candidate, String current) {
        return candidate != null && compareVersions(candidate, current) > 0;
    }

    /** True for a downloadable Android package asset name. */
    public static boolean isApkAsset(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".apk");
    }

    /** Parse "lat, lon" typed by hand; returns null if invalid. */
    public static Pt parseCoords(String text) {
        if (text == null) return null;
        String[] parts = text.trim().split("[,; ]+");
        if (parts.length != 2) return null;
        try {
            double lat = Double.parseDouble(parts[0]);
            double lon = Double.parseDouble(parts[1]);
            if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return null;
            return new Pt(lat, lon);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
