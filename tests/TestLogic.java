import com.ernesto.walkloop.Logic;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;

public class TestLogic {
    static int passed = 0, failed = 0;
    static void check(String name, boolean ok) {
        if (ok) { passed++; } else { failed++; System.out.println("FAIL: " + name); }
    }
    public static void main(String[] args) {
        double lat = 52.6638, lon = -8.6267; // Limerick
        Logic.Pt start = new Logic.Pt(lat, lon);

        for (double d : new double[]{2, 3, 5}) {
            for (double b : new double[]{0, 120, 240}) {
                List<Logic.Pt> wps = Logic.loopWaypoints(lat, lon, d, b, Logic.INITIAL_SCALE);
                check("3 waypoints " + d + "/" + b, wps.size() == 3);
                // geometric loop length through waypoints back to start, scaled circle
                double geo = Logic.haversineKm(start, wps.get(0));
                for (int i = 1; i < 3; i++) geo += Logic.haversineKm(wps.get(i - 1), wps.get(i));
                geo += Logic.haversineKm(wps.get(2), start);
                check("geo loop near scaled target " + d + "/" + b + " geo=" + geo,
                        Math.abs(geo - d * Logic.INITIAL_SCALE) / d < 0.12);
                // farthest waypoint roughly opposite: distance ~2r
                double maxDist = 0;
                for (Logic.Pt p : wps) maxDist = Math.max(maxDist, Logic.haversineKm(start, p));
                check("loop reaches out " + d + "/" + b, maxDist > d * 0.18 && maxDist < d * 0.45);
            }
        }
        // bearings bulge different ways: north loop waypoint lat > start, south < start
        List<Logic.Pt> north = Logic.loopWaypoints(lat, lon, 3, 0, 0.8);
        check("north loop goes north", north.get(1).lat > lat + 0.003);
        List<Logic.Pt> south = Logic.loopWaypoints(lat, lon, 3, 180, 0.8);
        check("south loop goes south", south.get(1).lat < lat - 0.003);
        check("direction names", Logic.directionName(0).equals("North")
                && Logic.directionName(120).equals("South-east")
                && Logic.directionName(240).equals("South-west"));

        check("walk minutes 5km=60", Logic.walkMinutes(5) == 60);
        check("walk minutes 2km=24", Logic.walkMinutes(2) == 24);

        String link = Logic.googleMapsLink(start, north);
        check("gmaps link origin=destination", link.contains("origin=52.663800,-8.626700")
                && link.contains("destination=52.663800,-8.626700"));
        check("gmaps link walking + waypoints", link.contains("travelmode=walking")
                && link.contains("waypoints=") && link.contains("%7C"));
        String share = Logic.shareText(3.0, 36, link);
        check("share text", share.contains("3.0 km") && share.contains("36 min") && share.contains(link));

        // polyline decode: encode known points manually via roundtrip of a sample shape
        // "_p~iF~ps|U" style is precision5; build precision6 sample with decoder inverse check:
        // lat 52.6638 -> 52663800, lon -8.6267 -> -8626700 encoded below by hand in test helper
        String enc = encode(52663800) + encode(-8626700) + encode(10000) + encode(-5000);
        List<Logic.Pt> pts = Logic.decodeShape(enc);
        check("decode 2 points", pts.size() == 2);
        check("decode first point", Math.abs(pts.get(0).lat - 52.6638) < 1e-6
                && Math.abs(pts.get(0).lon + 8.6267) < 1e-6);
        check("decode delta", Math.abs(pts.get(1).lat - 52.6738) < 1e-6
                && Math.abs(pts.get(1).lon + 8.6317) < 1e-6);
        check("decode empty", Logic.decodeShape("").isEmpty() && Logic.decodeShape(null).isEmpty());

        // weather advice thresholds
        check("good mild", Logic.weatherAdvice(15, 10, 0, 10, 1).level == Logic.GOOD);
        check("good shower chance tip", Logic.weatherAdvice(15, 10, 0, 40, 2).level == Logic.GOOD);
        check("care rain likely", Logic.weatherAdvice(12, 10, 0, 70, 3).level == Logic.CARE);
        check("care raining", Logic.weatherAdvice(12, 10, 1.0, 90, 63).level == Logic.CARE);
        check("care strong wind", Logic.weatherAdvice(12, 40, 0, 10, 3).level == Logic.CARE);
        check("care cold", Logic.weatherAdvice(0, 10, 0, 10, 1).level == Logic.CARE);
        check("care hot", Logic.weatherAdvice(30, 10, 0, 0, 0).level == Logic.CARE);
        check("care fog", Logic.weatherAdvice(8, 5, 0, 10, 45).level == Logic.CARE);
        check("care snow", Logic.weatherAdvice(0, 10, 0.5, 80, 73).level == Logic.CARE);
        check("wait thunder", Logic.weatherAdvice(18, 20, 2, 90, 95).level == Logic.WAIT);
        check("wait heavy rain", Logic.weatherAdvice(12, 10, 5, 100, 65).level == Logic.WAIT);
        check("wait storm wind", Logic.weatherAdvice(12, 70, 0, 10, 3).level == Logic.WAIT);
        check("wait freezing", Logic.weatherAdvice(-8, 10, 0, 10, 1).level == Logic.WAIT);
        check("wait extreme heat", Logic.weatherAdvice(37, 10, 0, 0, 0).level == Logic.WAIT);
        check("advice has tip", Logic.weatherAdvice(15, 10, 0, 10, 1).tip.length() > 5);
        check("condition names", Logic.weatherCondition(0).equals("Clear sky")
                && Logic.weatherCondition(63).equals("Rain")
                && Logic.weatherCondition(95).equals("Thunderstorm"));

        check("parse coords ok", Logic.parseCoords("52.6638, -8.6267") != null);
        check("parse coords bad", Logic.parseCoords("hello") == null
                && Logic.parseCoords("999, 0") == null && Logic.parseCoords("") == null);

        // ---- v1.1: varied batches ----
        List<Logic.Spec> batchA = Logic.batchSpecs(12345L, 6);
        List<Logic.Spec> batchB = Logic.batchSpecs(987654L, 6);
        check("batch has 6 specs", batchA.size() == 6 && batchB.size() == 6);
        Set<Integer> shapesA = new HashSet<>();
        for (Logic.Spec s : batchA) shapesA.add(s.shape);
        check("batch uses all 4 shapes", shapesA.size() == 4);
        boolean bearingsDiffer = false;
        for (int i = 0; i < 6; i++) {
            if (Math.abs(batchA.get(i).bearing - batchB.get(i).bearing) > 5) bearingsDiffer = true;
        }
        check("different seed rotates bearings", bearingsDiffer);
        List<Logic.Spec> batchA2 = Logic.batchSpecs(12345L, 6);
        check("same seed is deterministic",
                Math.abs(batchA.get(0).bearing - batchA2.get(0).bearing) < 1e-9
                        && batchA.get(0).shape == batchA2.get(0).shape);
        boolean spread = true;
        for (int i = 0; i < 6; i++) {
            for (int j = i + 1; j < 6; j++) {
                double diff = Math.abs(batchA.get(i).bearing - batchA.get(j).bearing) % 360;
                if (Math.min(diff, 360 - diff) < 20) spread = false;
            }
        }
        check("batch bearings spread out", spread);
        boolean scaleOk = true;
        for (Logic.Spec s : batchA) if (s.scaleFactor < 0.9 || s.scaleFactor > 1.1) scaleOk = false;
        check("scale factor near 1", scaleOk);

        // shapes produce different footprints, all roughly loop-sized
        for (int shape : new int[]{Logic.SHAPE_ROUND, Logic.SHAPE_LONG,
                Logic.SHAPE_WIDE, Logic.SHAPE_OUT_BACK}) {
            List<Logic.Pt> wps = Logic.loopWaypoints(lat, lon, 3, 40, 0.8, shape);
            check("shape " + shape + " has 3 waypoints", wps.size() == 3);
            double geo = Logic.haversineKm(start, wps.get(0));
            for (int i = 1; i < 3; i++) geo += Logic.haversineKm(wps.get(i - 1), wps.get(i));
            geo += Logic.haversineKm(wps.get(2), start);
            check("shape " + shape + " geo near scaled target geo=" + geo,
                    Math.abs(geo - 3 * 0.8) / 3 < 0.22);
        }
        List<Logic.Pt> round = Logic.loopWaypoints(lat, lon, 3, 40, 0.8, Logic.SHAPE_ROUND);
        List<Logic.Pt> longLoop = Logic.loopWaypoints(lat, lon, 3, 40, 0.8, Logic.SHAPE_LONG);
        check("long loop reaches farther than round",
                Logic.haversineKm(start, longLoop.get(1)) > Logic.haversineKm(start, round.get(1)));

        // duplicate detection
        List<Logic.Pt> trace = new ArrayList<>();
        for (int i = 0; i <= 40; i++) trace.add(new Logic.Pt(lat + i * 0.0002, lon + i * 0.0001));
        List<Logic.Pt> traceCopy = new ArrayList<>();
        for (Logic.Pt p : trace) traceCopy.add(new Logic.Pt(p.lat + 0.00005, p.lon));
        List<Logic.Pt> traceFar = new ArrayList<>();
        for (int i = 0; i <= 40; i++) traceFar.add(new Logic.Pt(lat - i * 0.0002, lon - 0.01));
        check("identical trace is duplicate", Logic.isDuplicateRoute(trace, traceCopy));
        check("different trace is not duplicate", !Logic.isDuplicateRoute(trace, traceFar));
        check("similarity self = 1", Logic.routeSimilarity(trace, trace) > 0.99);

        // closeness order
        List<Integer> order = Logic.closenessOrder(Arrays.asList(2.6, 3.05, 3.4, 2.95), 3.0);
        check("closeness order", order.equals(Arrays.asList(1, 3, 0, 2)));

        // ---- v1.1: walk log and monthly goals ----
        TimeZone dublin = TimeZone.getTimeZone("Europe/Dublin");
        List<Logic.Walk> walks = new ArrayList<>();
        walks.add(new Logic.Walk(millis(2026, 12, 5, dublin), 3.0, 36));
        walks.add(new Logic.Walk(millis(2026, 12, 5, dublin), 2.0, 24));
        walks.add(new Logic.Walk(millis(2026, 12, 20, dublin), 5.0, 60));
        walks.add(new Logic.Walk(millis(2026, 11, 15, dublin), 4.0, 48));
        walks.add(new Logic.Walk(millis(2027, 1, 2, dublin), 6.0, 72));

        String encoded = Logic.encodeWalks(walks);
        List<Logic.Walk> decoded = Logic.decodeWalks(encoded);
        check("walk encode/decode roundtrip", decoded.size() == 5
                && Math.abs(decoded.get(2).km - 5.0) < 1e-9
                && decoded.get(0).minutes == 36);
        check("decode empty/garbage", Logic.decodeWalks("").isEmpty()
                && Logic.decodeWalks(null).isEmpty()
                && Logic.decodeWalks("junk\n1|2").isEmpty());

        Logic.MonthStats dec = Logic.monthStats(walks, 2026, 12, dublin);
        check("december km", Math.abs(dec.km - 10.0) < 1e-9);
        check("december walks/minutes", dec.walks == 3 && dec.minutes == 120);
        check("december active days", dec.activeDays == 2);
        Logic.MonthStats jan = Logic.monthStats(walks, 2027, 1, dublin);
        check("january separate month", Math.abs(jan.km - 6.0) < 1e-9 && jan.walks == 1);
        Logic.MonthStats none = Logic.monthStats(walks, 2026, 10, dublin);
        check("empty month zeros", none.km == 0 && none.walks == 0 && none.activeDays == 0);

        TreeMap<String, Logic.MonthStats> summaries = Logic.monthSummaries(walks, dublin);
        check("summaries keys", summaries.keySet().equals(
                new java.util.TreeSet<>(Arrays.asList("2026-11", "2026-12", "2027-01"))));
        check("summary december active days", summaries.get("2026-12").activeDays == 2);
        check("month label", Logic.monthLabel("2026-12").equals("December 2026")
                && Logic.monthLabel("2027-01").equals("January 2027"));

        // streak: walks 28,29,30 Dec; today 30 Dec -> 3; today 31 Dec -> still 3; 2 Jan -> 0
        List<Logic.Walk> streakWalks = new ArrayList<>();
        streakWalks.add(new Logic.Walk(millis(2026, 12, 28, dublin), 2, 24));
        streakWalks.add(new Logic.Walk(millis(2026, 12, 29, dublin), 2, 24));
        streakWalks.add(new Logic.Walk(millis(2026, 12, 30, dublin), 2, 24));
        check("streak 3 today", Logic.currentStreak(streakWalks,
                millis(2026, 12, 30, dublin), dublin) == 3);
        check("streak alive next day", Logic.currentStreak(streakWalks,
                millis(2026, 12, 31, dublin), dublin) == 3);
        check("streak broken", Logic.currentStreak(streakWalks,
                millis(2027, 1, 2, dublin), dublin) == 0);
        check("streak empty", Logic.currentStreak(new ArrayList<>(),
                millis(2026, 12, 30, dublin), dublin) == 0);

        check("days left in december", Logic.daysLeftInMonth(
                millis(2026, 12, 30, dublin), dublin) == 1);
        check("goal message reached", Logic.goalMessage(1.05, 0, 3).contains("reached"));
        check("goal message almost", Logic.goalMessage(0.8, 10, 5).contains("Almost"));
        check("goal message halfway", Logic.goalMessage(0.55, 20, 10).contains("Halfway"));
        check("goal message start", Logic.goalMessage(0, 50, 30).contains("No walks"));

        java.util.List<Logic.Pt> path = java.util.Arrays.asList(
                new Logic.Pt(52.660001,-8.630002), new Logic.Pt(52.670003,-8.640004));
        java.util.List<Logic.Pt> restored = Logic.decodeActiveRoute(Logic.encodeActiveRoute(path));
        check("walk route survives restart", restored.size()==2 && Math.abs(restored.get(1).lat-52.670003)<1e-6);
        check("empty old walk route tolerated", Logic.decodeActiveRoute("").isEmpty());
        check("truncated active route rejected", Logic.decodeActiveRoute("1,2;").isEmpty());
        check("invalid active route rejected", Logic.decodeActiveRoute("NaN,2;3,4").isEmpty());
        check("coordinate bounds validated", Logic.decodeActiveRoute("89,2;3,4").isEmpty());
        check("active route precision and longitude", restored.size()==2 && Math.abs(restored.get(0).lon+8.630002)<1e-6);
        check("new application version compares above 1.4", Logic.isNewerVersion("v1.51","1.4"));
        check("invite shares the permanent APK link", Logic.inviteText().contains(Logic.DOWNLOAD_URL) && Logic.DOWNLOAD_URL.endsWith("/releases/latest/download/WalkLoop.apk"));
        check("version 1.2 == v1.2.0", Logic.compareVersions("1.2", "v1.2.0") == 0);
        check("version 1.10 > 1.9", Logic.compareVersions("1.10", "1.9") > 0);
        check("version 1.3 newer than 1.2", Logic.isNewerVersion("v1.3", "1.2"));
        check("version 1.2 not newer than 1.2", !Logic.isNewerVersion("v1.2", "1.2"));
        check("version 1.1 not newer than 1.2", !Logic.isNewerVersion("v1.1", "1.2"));
        check("version 2.0 newer than 1.9.9", Logic.isNewerVersion("2.0", "1.9.9"));
        check("version null safe", !Logic.isNewerVersion(null, "1.2"));
        check("apk asset", Logic.isApkAsset("WalkLoop.apk") && Logic.isApkAsset("walkloop.APK"));
        check("non-apk asset", !Logic.isApkAsset("notes.txt") && !Logic.isApkAsset(null));
        check("release url", Logic.LATEST_RELEASE_URL.contains("ernestobatistasanchez/walkloop/releases/latest"));

        check("goal saved flag", Logic.goalIsSaved(50, true));
        check("goal default not saved", !Logic.goalIsSaved(50, false));
        check("goal non-default saved", Logic.goalIsSaved(80, false));
        check("goal saved label", Logic.goalSavedLabel(50).contains("Monthly goal saved: 50 km"));
        check("goal saved label decimal", Logic.goalSavedLabel(42.5).contains("42.5 km"));
        check("carousel first", Logic.carouselIndex(0, 300, 6) == 0);
        check("carousel middle", Logic.carouselIndex(610, 300, 6) == 2);
        check("carousel clamp end", Logic.carouselIndex(99999, 300, 6) == 5);
        check("carousel clamp start", Logic.carouselIndex(-50, 300, 6) == 0);
        check("carousel dots", Logic.carouselDots(1, 3).equals("○  ●  ○"));

        System.out.println("TESTS " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static long millis(int year, int month, int day, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.set(year, month - 1, day, 12, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    static String encode(int value) {
        int v = value < 0 ? ~(value << 1) : (value << 1);
        StringBuilder sb = new StringBuilder();
        while (v >= 0x20) {
            sb.append((char) ((0x20 | (v & 0x1f)) + 63));
            v >>= 5;
        }
        sb.append((char) (v + 63));
        return sb.toString();
    }
}
