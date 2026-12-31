package com.ernesto.walkloop;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/** Foreground-only map for an already selected walking loop. No navigation service or location history. */
public final class ActiveWalkMap extends LinearLayout {
    private static final int GREEN = Color.rgb(18,68,58);
    private static final int TEXT = Color.rgb(23,39,34);
    private static final int ORANGE = Color.rgb(191,66,29);
    private final LocationManager manager;
    private final long started;
    private final double plannedKm;
    private final TextView stats, status;
    private final WebView map;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private LocationListener listener;
    private Location lastFix;
    private boolean ready, disposed, resumed;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed || disposed) return;
            refreshTime();
            if (lastFix != null && System.currentTimeMillis() - lastFix.getTime() > 90_000L)
                status.setText("Last known position — waiting for a fresh GPS fix");
            timer.postDelayed(this, 1000);
        }
    };

    public ActiveWalkMap(Context context, List<Logic.Pt> route, long started, double plannedKm,
                         Runnable close, Runnable finish, Runnable cancel, Runnable enableLocation) {
        super(context);
        this.started = started;
        this.plannedKm = plannedKm;
        manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        setOrientation(VERTICAL);
        setBackgroundColor(Color.rgb(245,246,244));
        setPadding(dp(12), dp(10), dp(12), dp(10));
        setClickable(true);
        setKeepScreenOn(true);

        LinearLayout header = row();
        Button back = button("‹ Back", Color.WHITE, GREEN);
        back.setOnClickListener(v -> close.run());
        header.addView(back, new LayoutParams(dp(93), dp(48)));
        TextView title = label("Walk in progress", 21, GREEN, true);
        title.setGravity(Gravity.CENTER_VERTICAL | Gravity.CENTER_HORIZONTAL);
        header.addView(title, new LayoutParams(0, dp(48), 1f));
        addView(header);

        stats = label("", 21, TEXT, true);
        stats.setGravity(Gravity.CENTER);
        stats.setPadding(0, dp(8), 0, dp(8));
        addView(stats, new LayoutParams(-1, -2));
        refreshTime();
        status = label("Waiting for your location…", 14, TEXT, false);
        status.setPadding(dp(4), dp(4), dp(4), dp(4));
        status.setGravity(Gravity.CENTER);
        addView(status, new LayoutParams(-1, -2));

        map = new WebView(context);
        map.setBackgroundColor(Color.rgb(232,239,230));
        map.setContentDescription("Walking map: orange line is the planned route; blue dot is your current position");
        map.getSettings().setJavaScriptEnabled(true);
        map.getSettings().setAllowFileAccess(false);
        map.getSettings().setAllowContentAccess(false);
        map.getSettings().setGeolocationEnabled(false);
        map.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        map.getSettings().setUserAgentString(map.getSettings().getUserAgentString() +
                " WalkLoop/1.51 (+https://github.com/ernestobatistasanchez/walkloop)");
        map.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // Internal map only; do not navigate to external pages.
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (disposed) return;
                ready = true;
                if (lastFix != null) drawFix(lastFix);
            }
        });
        addView(map, new LayoutParams(-1, 0, 1f));
        try {
            map.loadDataWithBaseURL("https://walkloop.local/", html(context, route), "text/html", "UTF-8", null);
        } catch (Exception ex) {
            status.setText("Map could not be loaded. You can still finish or cancel.");
        }

        LinearLayout controls = row();
        Button center = button("Center me", Color.WHITE, GREEN);
        center.setOnClickListener(v -> {
            if (lastFix == null || listener == null) enableLocation.run();
            if (lastFix != null) runScript("if(window.centerMe)centerMe();");
        });
        controls.addView(center, new LayoutParams(0, dp(48), 1f));
        Button full = button("Show route", Color.WHITE, GREEN);
        full.setOnClickListener(v -> runScript("if(window.showRoute)showRoute();"));
        controls.addView(full, new LayoutParams(0, dp(48), 1f));
        addView(controls, new LayoutParams(-1, -2));
        TextView note = label("Orange: planned route · Blue: your position. Map streets need internet.", 12, TEXT, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(4), 0, dp(4));
        addView(note);
        LinearLayout actions = row();
        Button finishBtn = button("Finish & save", GREEN, Color.WHITE);
        finishBtn.setOnClickListener(v -> finish.run());
        actions.addView(finishBtn, new LayoutParams(0, dp(55), 2f));
        Button cancelBtn = button("Cancel", Color.WHITE, ORANGE);
        cancelBtn.setOnClickListener(v -> cancel.run());
        actions.addView(cancelBtn, new LayoutParams(0, dp(55), 1f));
        addView(actions, new LayoutParams(-1, -2));
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private LinearLayout row() {
        LinearLayout r = new LinearLayout(getContext()); r.setOrientation(HORIZONTAL); r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }
    private TextView label(String t, int size, int color, boolean bold) {
        TextView v = new TextView(getContext());
        v.setText(t); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    private Button button(String text,int bg,int fg) {
        Button b = new Button(getContext()); b.setText(text); b.setTextSize(15); b.setAllCaps(false);
        b.setTextColor(fg); b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable(); g.setColor(bg); g.setCornerRadius(dp(10));
        b.setBackground(g); b.setPadding(dp(6),dp(4),dp(6),dp(4)); return b;
    }

    public void refreshTime() {
        long seconds = Math.max(0, (System.currentTimeMillis() - started)/1000);
        stats.setText(String.format(Locale.US, "%.1f km planned   ·   %02d:%02d:%02d",
                plannedKm, seconds/3600, (seconds/60)%60, seconds%60));
    }

    public void resumeTracking() {
        if (disposed) return;
        resumed = true;
        map.onResume();
        timer.removeCallbacks(tick); timer.post(tick);
        if (listener != null) return;
        Context c = getContext();
        boolean fine = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarse = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if ((!fine && !coarse) || manager == null) {
            status.setText("Location unavailable — tap Center me to enable position");
            return;
        }
        status.setText("Finding your position…");
        listener = new LocationListener() {
            @Override public void onLocationChanged(Location l) { acceptFix(l, false); }
            @Override public void onProviderDisabled(String provider) {
                status.setText("GPS signal unavailable — showing the planned route");
            }
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onStatusChanged(String provider,int s,Bundle b) {}
        };
        boolean any = false;
        for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (provider.equals(LocationManager.GPS_PROVIDER) && !fine) continue;
            try {
                if (manager.isProviderEnabled(provider)) {
                    Location known = manager.getLastKnownLocation(provider);
                    if (known != null) acceptFix(known, true);
                    manager.requestLocationUpdates(provider, 3000L, 3f, listener, Looper.getMainLooper());
                    any = true;
                }
            } catch (RuntimeException ignored) {}
        }
        if (!any) {
            pauseLocation();
            status.setText("Location is turned off. Enable GPS and tap Center me.");
        }
    }

    private void acceptFix(Location l, boolean cached) {
        if (!resumed || disposed || l == null) return;
        double lat=l.getLatitude(), lon=l.getLongitude();
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat)>85.05112878 || Math.abs(lon)>180) return;
        long age=System.currentTimeMillis()-l.getTime();
        if (age>120_000L || age<-30_000L) return;
        if (lastFix != null) {
            long delta=l.getTime()-lastFix.getTime();
            if (delta < 0 || (delta<15000 && l.hasAccuracy() && lastFix.hasAccuracy()
                    && l.getAccuracy()>Math.max(30,lastFix.getAccuracy()*2))) return;
        }
        lastFix = new Location(l);
        drawFix(lastFix);
        status.setText((cached ? "Last known position" : "Current position")
                + (l.hasAccuracy() ? String.format(Locale.US, " · ±%d m",Math.round(l.getAccuracy())) : ""));
    }

    private void drawFix(Location l) {
        runScript("if(window.updatePosition)updatePosition("+Logic.fmtCoord(l.getLatitude())+","+
                Logic.fmtCoord(l.getLongitude())+","+(l.hasAccuracy() ? Math.max(1,Math.min(5000,Math.round(l.getAccuracy()))) : 0)+");");
    }
    private void runScript(String js) {
        if (ready && !disposed) map.evaluateJavascript(js,null);
    }

    private void pauseLocation() {
        if (listener != null) {
            try { manager.removeUpdates(listener); } catch (RuntimeException ignored) {}
            listener=null;
        }
    }
    public void pauseTracking() {
        resumed=false; timer.removeCallbacks(tick); pauseLocation(); map.onPause();
    }
    public void dispose() {
        if (disposed) return;
        pauseTracking(); disposed=true;
        removeView(map); map.stopLoading(); map.destroy();
    }

    private static String asset(Context c,String path) throws Exception {
        try (InputStream in=c.getAssets().open(path); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buf=new byte[8192]; int n; while ((n=in.read(buf))!=-1) out.write(buf,0,n);
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    private static String html(Context c,List<Logic.Pt> route) throws Exception {
        StringBuilder pts=new StringBuilder();
        for (Logic.Pt p : route) {
            if (pts.length()>0) pts.append(',');
            pts.append('[').append(Logic.fmtCoord(p.lat)).append(',').append(Logic.fmtCoord(p.lon)).append(']');
        }
        // Leaflet is bundled locally; route and position are rendered without loading remote JavaScript.
        // Standard HTTP caching for visible tiles only; no prefetch. Source attribution remains visible.
        return "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src https://tile.openstreetmap.org data:; connect-src 'none'\">"
                + "<style>"+asset(c,"leaflet.css")+"\nhtml,body,#m{margin:0;height:100%;background:#e8efe6}#notice{position:absolute;top:10px;left:52px;right:10px;z-index:999;background:#fff;padding:6px;border-radius:6px;font:12px sans-serif;display:none}</style>"
                + "<script>"+asset(c,"leaflet.js")+"</script></head><body><div id='m'></div><div id='notice'>Street tiles unavailable; planned route is still visible.</div><script>"
                + "var pts=["+pts+"],map=L.map('m',{maxZoom:19});"
                + "var tiles=L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap contributors'}).addTo(map);"
                + "tiles.on('tileerror',function(){document.getElementById('notice').style.display='block';});tiles.on('tileload',function(){document.getElementById('notice').style.display='none';});"
                + "var line=L.polyline(pts,{color:'#bf421d',weight:6,opacity:0.94}).addTo(map);"
                + "L.circleMarker(pts[0],{radius:8,color:'white',weight:2,fillColor:'#12443a',fillOpacity:1}).addTo(map).bindTooltip('Start / finish');"
                + "window.showRoute=function(){map.fitBounds(line.getBounds(),{padding:[26,26],maxZoom:18,animate:false});};showRoute();"
                + "var dot=null,accuracy=null;window.updatePosition=function(lat,lon,m){var pos=[lat,lon];"
                + "if(!dot){dot=L.circleMarker(pos,{radius:9,color:'white',weight:3,fillColor:'#1675e0',fillOpacity:1}).addTo(map);dot.bindTooltip('You');"
                + "accuracy=L.circle(pos,{radius:Math.max(m,1),color:'#1675e0',fillOpacity:0.12,weight:1,interactive:false}).addTo(map);dot.bringToFront();}"
                + "else{dot.setLatLng(pos);accuracy.setLatLng(pos);accuracy.setRadius(Math.max(m,1));}};"
                + "window.centerMe=function(){if(dot)map.setView(dot.getLatLng(),Math.max(map.getZoom(),16),{animate:false});};"
                + "</script></body></html>";
    }
}
