package com.ernesto.walkloop;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.pm.PackageInfo;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.provider.MediaStore;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** WalkLoop: varied circular walks from your current location, weather advice, monthly goals. */
public class MainActivity extends Activity {
    private static final int REQ_LOCATION = 11;
    private static final int REQ_SAVE_STORY = 14;
    private static final int REQ_WALK_LOCATION = 15;
    private ActiveWalkMap activeMap;
    private String pendingStory;
    private static final int GREEN = Color.parseColor("#12443A");
    private static final int GREEN_LIGHT = Color.parseColor("#246F5B");
    private static final int BG = Color.parseColor("#F5F6F4");
    private static final int CARD = Color.WHITE;
    private static final int ACCENT = Color.parseColor("#BF421D");
    private static final int ACCENT_PALE = Color.parseColor("#FCECE5");
    private static final int BORDER = Color.parseColor("#DFE5E0");
    private static final int TEXT = Color.parseColor("#172722");
    private static final int MUTED = Color.parseColor("#52645C");
    private static final int AMBER = Color.parseColor("#B26A00");
    private static final int RED = Color.parseColor("#B3261E");
    private static final int ROUTES_PER_BATCH = 6;

    private FrameLayout frameRoot;
    private final ScrollView[] pages = new ScrollView[3];
    private final Button[] navButtons = new Button[3];
    private int currentPage = 0;
    private LinearLayout weatherCard;
    private LinearLayout goalCard;
    private LinearLayout activeCard;
    private LinearLayout historyBox;
    private TextView locationStatus;
    private TextView statusText;
    private LinearLayout resultsBox;
    private Button moreRoutesBtn;
    private Button updateBtn;
    private TextView updateStatus;
    private EditText customKm;
    private EditText manualCoords;
    private EditText manualWalkKm;
    private Button manualDateBtn;
    private final List<Button> distanceButtons = new ArrayList<>();
    private double selectedKm = 3.0;
    private double lastTargetKm = 3.0;
    private Logic.Pt start;
    private boolean locating = false;
    private boolean generating = false;
    private LocationManager locationManager;
    private LocationListener pendingListener;

    private SharedPreferences prefs;
    private List<Logic.Walk> walks = new ArrayList<>();
    private double goalKm = 50.0;
    private boolean editingGoal = false;
    private boolean goalJustSaved = false;
    private long manualDateMillis = System.currentTimeMillis();
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            refreshActiveCard();
            if (activeMap != null) activeMap.refreshTime();
            if (activeWalkStart() > 0) ticker.postDelayed(this, 30000);
        }
    };

    private static final class Route {
        double bearing, km;
        int minutes, shape;
        List<Logic.Pt> waypoints;
        List<Logic.Pt> shapePts;
        String link;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        prefs = getSharedPreferences("walkloop", MODE_PRIVATE);
        walks = Logic.decodeWalks(prefs.getString("walks", ""));
        goalKm = prefs.getFloat("goalKm", 50f);
        if (savedInstanceState != null) pendingStory = savedInstanceState.getString("pendingStory");
        buildUi();
        refreshGoalCard();
        refreshHistory();
        refreshActiveCard();
        if (activeWalkStart() > 0) {
            ticker.postDelayed(tickRunnable, 30000);
            // A saved route can be reopened after the app is restarted.
            if (savedInstanceState != null && savedInstanceState.getBoolean("activeMapOpen"))
                frameRoot.post(this::showActiveMap);
        }
        // On open: if permission already granted, locate + weather right away.
        if (hasLocationPermission()) {
            locate();
        } else {
            locationStatus.setText("Tap “Use my location” so WalkLoop can check the weather and build circular routes from where you are.");
            setWeatherMessage("Weather will appear here once WalkLoop knows your location.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (goalCard != null) {
            refreshGoalCard();
            refreshActiveCard();
        }
        if (activeMap != null) activeMap.resumeTracking();
    }

    @Override protected void onPause() {
        if (activeMap != null) activeMap.pauseTracking();
        super.onPause();
    }

    @Override protected void onDestroy() {
        closeActiveMap();
        stopListening();
        ticker.removeCallbacks(tickRunnable);
        super.onDestroy();
    }

    // ---------- UI helpers ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private TextView text(String s, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLineSpacing(dp(2), 1.0f);
        return t;
    }

    private Button bigButton(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(bg, 12));
        b.setMinHeight(dp(52));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable surface = rounded(CARD, 18);
        surface.setStroke(dp(1), BORDER);
        c.setBackground(surface);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    private EditText input(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(16);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setInputType(inputType);
        GradientDrawable field = rounded(Color.parseColor("#F7F8F6"), 10);
        field.setStroke(dp(1), BORDER);
        e.setBackground(field);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    private LinearLayout screen(FrameLayout host, int index) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(12), dp(18), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pages[index] = scroll;
        host.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return content;
    }

    private void showPage(int page) {
        currentPage = page;
        for (int i = 0; i < pages.length; i++) {
            boolean selected = i == page;
            pages[i].setVisibility(selected ? View.VISIBLE : View.GONE);
            navButtons[i].setSelected(selected);
            navButtons[i].setTextColor(selected ? ACCENT : MUTED);
            navButtons[i].setBackground(rounded(selected ? ACCENT_PALE : Color.WHITE, 10));
        }
    }

    @Override public void onBackPressed() {
        if (activeMap != null) { closeActiveMap(); return; }
        if (currentPage != 0) showPage(0);
        else super.onBackPressed();
    }

    private void buildUi() {
        frameRoot = new FrameLayout(this);
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(BG);
        frameRoot.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.WHITE);
        header.setPadding(dp(18), dp(12), dp(18), dp(12));
        ImageView mark = new ImageView(this);
        mark.setImageResource(getApplicationInfo().icon);
        mark.setContentDescription("WalkLoop");
        header.addView(mark, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(12), 0, 0, 0);
        brand.addView(text("WalkLoop", 24, TEXT, true));
        brand.addView(text("Walk. Explore. Repeat.", 13, MUTED, false));
        header.addView(brand, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shell.addView(header);
        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        shell.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        FrameLayout host = new FrameLayout(this);
        shell.addView(host, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout explore = screen(host, 0);
        LinearLayout activity = screen(host, 1);
        LinearLayout settings = screen(host, 2);

        explore.addView(text("Explore", 32, TEXT, true));
        explore.addView(text("Find a circular walk near you.", 16, MUTED, false));

        activeCard = card();
        activeCard.setVisibility(View.GONE);
        explore.addView(activeCard);

        LinearLayout locationCard = card();
        locationCard.addView(text("START POINT", 12, MUTED, true));
        explore.addView(locationCard);
        locationStatus = text("", 15, MUTED, false);
        locationStatus.setPadding(0, dp(6), 0, 0);
        locationCard.addView(locationStatus);

        Button locateBtn = bigButton("Use my location", GREEN, Color.WHITE);
        locateBtn.setOnClickListener(v -> {
            if (hasLocationPermission()) locate();
            else requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
        });
        locationCard.addView(locateBtn);

        LinearLayout manualArea = new LinearLayout(this);
        manualArea.setOrientation(LinearLayout.VERTICAL);
        manualArea.setVisibility(View.GONE);
        Button manualToggle = bigButton("Enter coordinates instead", Color.parseColor("#E7F1EB"), GREEN);
        manualToggle.setOnClickListener(v -> {
            boolean open = manualArea.getVisibility() == View.VISIBLE;
            manualArea.setVisibility(open ? View.GONE : View.VISIBLE);
            manualToggle.setText(open ? "Enter coordinates instead" : "Hide manual location");
        });
        locationCard.addView(manualToggle);
        locationCard.addView(manualArea);
        TextView manualLabel = text("Latitude, longitude", 14, MUTED, false);
        manualLabel.setPadding(0, dp(16), 0, dp(6));
        manualArea.addView(manualLabel);
        LinearLayout manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.HORIZONTAL);
        manualCoords = input("52.6638, -8.6267", InputType.TYPE_CLASS_TEXT);
        manualRow.addView(manualCoords, new LinearLayout.LayoutParams(0, dp(52), 1f));
        Button manualBtn = new Button(this);
        manualBtn.setText("Set start");
        manualBtn.setAllCaps(false);
        manualBtn.setTextColor(Color.WHITE);
        manualBtn.setTypeface(Typeface.DEFAULT_BOLD);
        manualBtn.setBackground(rounded(GREEN_LIGHT, 10));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(112), dp(52));
        mlp.leftMargin = dp(8);
        manualBtn.setLayoutParams(mlp);
        manualBtn.setOnClickListener(v -> {
            Logic.Pt p = Logic.parseCoords(manualCoords.getText().toString());
            if (p == null) toast("Please type coordinates like 52.6638, -8.6267");
            else setStart(p, "Start point set from typed coordinates.");
        });
        manualRow.addView(manualBtn);
        manualArea.addView(manualRow);


        LinearLayout routeCard = card();
        routeCard.addView(text("PLAN A WALK", 12, MUTED, true));
        explore.addView(routeCard);
        TextView distLabel = text("Choose your distance", 18, TEXT, true);
        distLabel.setPadding(0, dp(6), 0, dp(10));
        routeCard.addView(distLabel);

        LinearLayout distRow = new LinearLayout(this);
        distRow.setOrientation(LinearLayout.HORIZONTAL);
        for (double km : new double[]{2, 3, 5}) {
            Button b = new Button(this);
            b.setText(((int) km) + " km");
            b.setTextSize(19);
            b.setAllCaps(false);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(60), 1f);
            if (km != 2) lp.leftMargin = dp(10);
            b.setLayoutParams(lp);
            final double value = km;
            b.setOnClickListener(v -> selectDistance(value));
            distanceButtons.add(b);
            distRow.addView(b);
        }
        routeCard.addView(distRow);
        selectDistance(3.0);

        customKm = input("Custom distance (km)",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        clp.topMargin = dp(10);
        customKm.setLayoutParams(clp);
        routeCard.addView(customKm);

        Button generateBtn = bigButton("Find circular routes", ACCENT, Color.WHITE);
        generateBtn.setOnClickListener(v -> generateRoutes(false));
        routeCard.addView(generateBtn);


        weatherCard = card();
        explore.addView(weatherCard);
        statusText = text("", 15, MUTED, false);
        statusText.setPadding(0, dp(12), 0, 0);
        explore.addView(statusText);

        resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        explore.addView(resultsBox);

        moreRoutesBtn = bigButton("Find other routes", GREEN_LIGHT, Color.WHITE);
        moreRoutesBtn.setVisibility(View.GONE);
        moreRoutesBtn.setOnClickListener(v -> generateRoutes(true));
        explore.addView(moreRoutesBtn);


        activity.addView(text("Activity", 32, TEXT, true));
        activity.addView(text("Every walk counts.", 16, MUTED, false));
        goalCard = card();
        activity.addView(goalCard);
        activity.addView(buildLogCard());

        settings.addView(text("Settings", 32, TEXT, true));
        LinearLayout updateCard = card();
        updateCard.addView(text("Application", 20, TEXT, true));
        updateCard.addView(text("Installed version " + installedVersion(), 15, MUTED, false));
        updateBtn = bigButton("Check for updates", GREEN, Color.WHITE);
        updateBtn.setOnClickListener(v -> checkForUpdates());
        updateCard.addView(updateBtn);
        updateStatus = text("", 15, MUTED, false);
        updateStatus.setPadding(0, dp(8), 0, 0);
        updateCard.addView(updateStatus);
        settings.addView(updateCard);
        LinearLayout inviteCard = card();
        inviteCard.addView(text("Walk together", 20, TEXT, true));
        inviteCard.addView(text("Give a friend the latest version of WalkLoop.", 15, MUTED, false));
        Button invite = bigButton("Invite friends", ACCENT, Color.WHITE);
        invite.setOnClickListener(v -> inviteFriends());
        inviteCard.addView(invite);
        settings.addView(inviteCard);
        LinearLayout about = card();
        about.addView(text("About WalkLoop", 20, TEXT, true));
        about.addView(text("Created by Ernesto Batista Sánchez", 17, GREEN, true));
        about.addView(text("Version " + installedVersion(), 14, MUTED, false));
        settings.addView(about);
        TextView foot = text("Routes use OpenStreetMap walking paths and need internet. Distances are approximate. Weather by Open-Meteo / MET Norway. Your walks and goal stay on this phone.",
                14, MUTED, false);
        foot.setPadding(0, dp(20), 0, 0);
        settings.addView(foot);


        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.WHITE);
        nav.setPadding(dp(10), dp(7), dp(10), dp(7));
        String[] labels = {"Explore", "Activity", "Settings"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button button = new Button(this);
            button.setAllCaps(false);
            button.setText(labels[i]);
            button.setTextSize(15);
            button.setTypeface(Typeface.DEFAULT_BOLD);
            button.setMinHeight(dp(54));
            button.setPadding(dp(4), dp(7), dp(4), dp(7));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(3);
            nlp.rightMargin = dp(3);
            nav.addView(button, nlp);
            navButtons[i] = button;
            button.setOnClickListener(v -> showPage(index));
        }
        View bottomDivider = new View(this);
        bottomDivider.setBackgroundColor(BORDER);
        shell.addView(bottomDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        shell.addView(nav);
        setContentView(frameRoot);
        showPage(0);
    }

    private LinearLayout buildLogCard() {
        LinearLayout c = card();
        c.addView(text("Log a walk", 20, TEXT, true));
        TextView hint = text("Walked without a WalkLoop route? Add it here so it counts for your goal.",
                14, MUTED, false);
        hint.setPadding(0, dp(4), 0, dp(10));
        c.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        manualWalkKm = input("km, e.g. 3.5",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        row.addView(manualWalkKm, new LinearLayout.LayoutParams(0, dp(52), 1f));
        manualDateBtn = new Button(this);
        manualDateBtn.setAllCaps(false);
        manualDateBtn.setTextColor(GREEN);
        manualDateBtn.setTypeface(Typeface.DEFAULT_BOLD);
        manualDateBtn.setBackground(rounded(Color.parseColor("#E7F1EB"), 10));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(150), dp(52));
        dlp.leftMargin = dp(8);
        manualDateBtn.setLayoutParams(dlp);
        updateManualDateBtn();
        manualDateBtn.setOnClickListener(v -> {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(manualDateMillis);
            new DatePickerDialog(this, (view, year, month, day) -> {
                Calendar picked = Calendar.getInstance();
                picked.set(year, month, day, 12, 0, 0);
                manualDateMillis = picked.getTimeInMillis();
                updateManualDateBtn();
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)).show();
        });
        row.addView(manualDateBtn);
        c.addView(row);

        Button addBtn = bigButton("Add walk", GREEN, Color.WHITE);
        addBtn.setOnClickListener(v -> {
            double km;
            try {
                km = Double.parseDouble(manualWalkKm.getText().toString().trim().replace(",", "."));
            } catch (Exception e) {
                toast("Please type the distance in km, e.g. 3.5");
                return;
            }
            if (km < 0.1 || km > 100) {
                toast("Please type a distance between 0.1 and 100 km.");
                return;
            }
            long when = manualDateMillis;
            Calendar today = Calendar.getInstance();
            Calendar picked = Calendar.getInstance();
            picked.setTimeInMillis(when);
            if (picked.get(Calendar.YEAR) == today.get(Calendar.YEAR)
                    && picked.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)) {
                when = System.currentTimeMillis();
            }
            manualWalkKm.setText("");
            logWalk(km, Logic.walkMinutes(km), when);
        });
        c.addView(addBtn);

        TextView histTitle = text("Recent walks", 18, TEXT, true);
        histTitle.setPadding(0, dp(16), 0, dp(4));
        c.addView(histTitle);
        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(historyBox);
        return c;
    }

    private void updateManualDateBtn() {
        String label = new SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
                .format(new Date(manualDateMillis));
        manualDateBtn.setText("📅 " + label);
    }

    private void selectDistance(double km) {
        selectedKm = km;
        for (Button b : distanceButtons) {
            boolean active = b.getText().toString().equals(((int) km) + " km");
            b.setBackground(rounded(active ? ACCENT : Color.parseColor("#F5F6F4"), 12));
            b.setTextColor(active ? Color.WHITE : TEXT);
        }
        if (customKm != null) customKm.setText("");
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- Monthly goal and walk log ----------

    private TimeZone tz() { return TimeZone.getDefault(); }

    private void saveWalks() {
        prefs.edit().putString("walks", Logic.encodeWalks(walks)).apply();
    }

    private void refreshGoalCard() {
        if (goalCard == null) return;
        goalCard.removeAllViews();
        long now = System.currentTimeMillis();
        Calendar cal = Calendar.getInstance();
        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH) + 1;
        Logic.MonthStats s = Logic.monthStats(walks, year, month, tz());
        double fraction = goalKm > 0 ? s.km / goalKm : 0;
        double kmLeft = Math.max(0, goalKm - s.km);
        int streak = Logic.currentStreak(walks, now, tz());

        goalCard.addView(text("MONTHLY GOAL · " + Logic.monthLabel(Logic.monthKey(now, tz())).toUpperCase(Locale.ENGLISH),
                12, MUTED, true));
        TextView big = text(String.format(Locale.US, "%.1f km", s.km),
                44, TEXT, true);
        big.setPadding(0, dp(6), 0, dp(6));
        goalCard.addView(big);
        goalCard.addView(text("of " + trimKm(goalKm) + " km monthly target", 16, MUTED, false));

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress((int) Math.round(Math.min(1.0, fraction) * 1000));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(
                fraction >= 1.0 ? GREEN_LIGHT : ACCENT));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                Color.parseColor("#DEE6E1")));
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(16)));
        goalCard.addView(bar);

        TextView progress = text(String.format(Locale.US, "%d%% complete · %.1f km remaining",
                Math.round(fraction * 100), kmLeft), 15, TEXT, true);
        progress.setPadding(0, dp(12), 0, dp(8));
        goalCard.addView(progress);
        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] metricValues = {String.valueOf(s.walks), String.valueOf(s.activeDays), String.valueOf(streak)};
        String[] metricNames = {"Walks", "Active days", "Day streak"};
        for(int i=0;i<metricValues.length;i++) {
            LinearLayout metric = new LinearLayout(this);
            metric.setOrientation(LinearLayout.VERTICAL);
            metric.setPadding(dp(8), dp(10), dp(8), dp(10));
            metric.setBackground(rounded(Color.parseColor("#F5F6F4"), 12));
            metric.addView(text(metricValues[i], 25, TEXT, true));
            metric.addView(text(metricNames[i], 13, MUTED, false));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if(i>0) mlp.leftMargin = dp(6);
            statsRow.addView(metric, mlp);
        }
        goalCard.addView(statsRow);

        TextView msg = text(Logic.goalMessage(fraction, kmLeft, Logic.daysLeftInMonth(now, tz())),
                15, MUTED, false);
        msg.setPadding(0, dp(4), 0, dp(10));
        goalCard.addView(msg);

        boolean saved = Logic.goalIsSaved(goalKm, prefs.getBoolean("goalPicked", false));
        if (saved && !editingGoal) {
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setBackground(rounded(Color.parseColor("#E7F1EB"), 14));
            pill.setPadding(dp(14), dp(10), dp(8), dp(10));
            TextView savedText = text(Logic.goalSavedLabel(goalKm)
                    + (goalJustSaved ? "  🎉" : ""), 16, GREEN, true);
            pill.addView(savedText, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button change = new Button(this);
            change.setText("Change");
            change.setTextSize(14);
            change.setAllCaps(false);
            change.setTextColor(GREEN);
            change.setBackground(rounded(Color.WHITE, 10));
            change.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(44)));
            change.setOnClickListener(v -> {
                editingGoal = true;
                goalJustSaved = false;
                refreshGoalCard();
            });
            pill.addView(change);
            goalCard.addView(pill);
            if (goalJustSaved) {
                goalCard.setScaleX(0.97f);
                goalCard.setScaleY(0.97f);
                goalCard.animate().scaleX(1f).scaleY(1f).setDuration(450).start();
            }
        } else {
            TextView choose = text("Choose your monthly goal:", 14, MUTED, false);
            goalCard.addView(choose);
            LinearLayout presetRow = new LinearLayout(this);
            presetRow.setOrientation(LinearLayout.HORIZONTAL);
            presetRow.setPadding(0, dp(6), 0, 0);
            for (double preset : new double[]{30, 50, 80, 100}) {
                Button b = new Button(this);
                b.setText(((int) preset) + " km");
                b.setTextSize(15);
                b.setAllCaps(false);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                boolean active = Math.abs(goalKm - preset) < 0.01;
                b.setBackground(rounded(active ? GREEN : Color.parseColor("#E7F1EB"), 10));
                b.setTextColor(active ? Color.WHITE : TEXT);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
                if (preset != 30) lp.leftMargin = dp(8);
                b.setLayoutParams(lp);
                final double value = preset;
                b.setOnClickListener(v -> setGoal(value));
                presetRow.addView(b);
            }
            goalCard.addView(presetRow);

            LinearLayout customRow = new LinearLayout(this);
            customRow.setOrientation(LinearLayout.HORIZONTAL);
            customRow.setPadding(0, dp(8), 0, 0);
            EditText customGoal = input("Your own goal in km",
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            customGoal.setBackground(rounded(Color.parseColor("#F5F6F4"), 10));
            customRow.addView(customGoal, new LinearLayout.LayoutParams(0, dp(48), 1f));
            Button setBtn = new Button(this);
            setBtn.setText("Set goal");
            setBtn.setAllCaps(false);
            setBtn.setTextColor(Color.WHITE);
            setBtn.setTypeface(Typeface.DEFAULT_BOLD);
            setBtn.setBackground(rounded(GREEN_LIGHT, 10));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(110), dp(48));
            slp.leftMargin = dp(8);
            setBtn.setLayoutParams(slp);
            setBtn.setOnClickListener(v -> {
                try {
                    double g = Double.parseDouble(
                            customGoal.getText().toString().trim().replace(",", "."));
                    if (g < 1 || g > 1000) toast("Please choose a goal between 1 and 1000 km.");
                    else setGoal(g);
                } catch (Exception e) {
                    toast("Please type your goal in km, e.g. 60");
                }
            });
            customRow.addView(setBtn);
            goalCard.addView(customRow);
            if (saved) {
                Button keep = new Button(this);
                keep.setText("Keep my " + trimKm(goalKm) + " km goal");
                keep.setAllCaps(false);
                keep.setTextColor(GREEN);
                keep.setBackground(rounded(Color.parseColor("#E7F1EB"), 10));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
                klp.topMargin = dp(8);
                keep.setLayoutParams(klp);
                keep.setOnClickListener(v -> {
                    editingGoal = false;
                    refreshGoalCard();
                });
                goalCard.addView(keep);
            }
        }
    }

    private void setGoal(double km) {
        goalKm = km;
        editingGoal = false;
        goalJustSaved = true;
        prefs.edit().putFloat("goalKm", (float) km)
                .putBoolean("goalPicked", true).apply();
        refreshGoalCard();
        toast(Logic.goalSavedLabel(km) + ". You can do it!");
    }

    private void refreshHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        if (walks.isEmpty()) {
            historyBox.addView(text("No walks saved yet. Finish a route or add one above.",
                    14, MUTED, false));
        } else {
            List<Logic.Walk> sorted = new ArrayList<>(walks);
            Collections.sort(sorted, (a, b) -> Long.compare(b.timeMillis, a.timeMillis));
            SimpleDateFormat fmt = new SimpleDateFormat("EEE d MMM", Locale.ENGLISH);
            int shown = 0;
            for (Logic.Walk w : sorted) {
                if (shown++ >= 8) break;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView label = text(String.format(Locale.US, "%s · %.1f km · %d min",
                        fmt.format(new Date(w.timeMillis)), w.km, w.minutes), 15, TEXT, false);
                row.addView(label, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Button shareWalk = new Button(this);
                shareWalk.setText("Share");
                shareWalk.setAllCaps(false);
                shareWalk.setTextColor(GREEN);
                shareWalk.setBackground(rounded(Color.parseColor("#E7F1EB"), 8));
                shareWalk.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(44)));
                shareWalk.setContentDescription("Share walk on " + fmt.format(new Date(w.timeMillis)));
                shareWalk.setOnClickListener(v -> showStory(w));
                row.addView(shareWalk);
                Button del = new Button(this);
                del.setText("✕");
                del.setTextColor(MUTED);
                del.setBackground(rounded(Color.parseColor("#F5F6F4"), 8));
                del.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(40)));
                final Logic.Walk toDelete = w;
                del.setOnClickListener(v -> new AlertDialog.Builder(this)
                        .setTitle("Delete this walk?")
                        .setMessage(String.format(Locale.US, "%.1f km on %s will be removed from your log.",
                                toDelete.km, fmt.format(new Date(toDelete.timeMillis))))
                        .setPositiveButton("Delete", (d, which) -> {
                            walks.remove(toDelete);
                            saveWalks();
                            refreshGoalCard();
                            refreshHistory();
                        })
                        .setNegativeButton("Cancel", null)
                        .show());
                row.addView(del);
                historyBox.addView(row);
            }
        }
        // Previous months summary.
        TreeMap<String, Logic.MonthStats> summaries = Logic.monthSummaries(walks, tz());
        String currentKey = Logic.monthKey(System.currentTimeMillis(), tz());
        List<String> keys = new ArrayList<>(summaries.keySet());
        Collections.reverse(keys);
        int shownMonths = 0;
        for (String key : keys) {
            if (key.equals(currentKey)) continue;
            if (shownMonths++ >= 6) break;
            Logic.MonthStats s = summaries.get(key);
            TextView line = text(String.format(Locale.US, "%s: %.1f km · %d walks · %d active days",
                    Logic.monthLabel(key), s.km, s.walks, s.activeDays), 14, MUTED, false);
            line.setPadding(0, dp(6), 0, 0);
            historyBox.addView(line);
        }
    }

    /** Save a walk, update goal/history, celebrate if it completes the month goal. */
    private void logWalk(double km, int minutes, long whenMillis) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(whenMillis);
        Logic.MonthStats before = Logic.monthStats(walks,
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, tz());
        Logic.Walk saved = new Logic.Walk(whenMillis, km, minutes);
        walks.add(saved);
        saveWalks();
        refreshGoalCard();
        refreshHistory();
        Logic.MonthStats after = Logic.monthStats(walks,
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, tz());
        boolean goalReached = before.km < goalKm && after.km >= goalKm;
        if (goalReached) celebrate();
        new AlertDialog.Builder(this)
                .setTitle(goalReached ? "Monthly goal reached!" : "Walk saved!")
                .setMessage(String.format(Locale.US, "%.1f km · %d min logged\nThis month: %.1f / %s km.\nShare your achievement?",
                        km, minutes, after.km, trimKm(goalKm)))
                .setPositiveButton("Share results", (d, which) -> showStory(saved))
                .setNegativeButton("Done", null)
                .show();
    }

    private void inviteFriends() {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Walk with me on WalkLoop");
        send.putExtra(Intent.EXTRA_TEXT, Logic.inviteText());
        try { startActivity(Intent.createChooser(send, "Invite friends")); }
        catch (Exception e) { toast("No sharing app is available."); }
    }

    /** Preview a privacy-friendly, vertical story. No coordinates or raw route are exported. */
    private void showStory(Logic.Walk walk) {
        try {
            Bitmap image = StoryCard.render(walk);
            File dir = new File(getCacheDir(), "stories");
            if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException("Cannot create story folder");
            // Retain recent unique images so another app can finish reading its granted URI.
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) {
                if (f.getName().matches("walk-[0-9a-f-]+[.]png")
                        && System.currentTimeMillis() - f.lastModified() > 7L * 24 * 60 * 60 * 1000)
                    f.delete();
            }
            File file = new File(dir, "walk-" + java.util.UUID.randomUUID() + ".png");
            try (FileOutputStream stream = new FileOutputStream(file)) {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    throw new java.io.IOException("Cannot encode story");
            }
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(18), dp(6), dp(18), dp(12));
            ImageView preview = new ImageView(this);
            preview.setImageBitmap(image);
            preview.setContentDescription("WalkLoop story with logged distance, duration and date");
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            content.addView(preview, new LinearLayout.LayoutParams(-1, dp(290)));
            content.addView(text("Share to Instagram or Facebook if the app offers Stories in your share menu. Or save the image and add it to your story manually. No location is included.", 14, MUTED, false));
            new AlertDialog.Builder(this).setTitle("Your walk story").setView(content)
                    .setPositiveButton("Share image", (d, which) -> shareStory(file))
                    .setNeutralButton("Save image", (d, which) -> saveStoryImage(file))
                    .setNegativeButton("Close", null).show();
        } catch (Exception e) { toast("Could not create the walk story."); }
    }

    private void shareStory(File file) {
        Uri uri = UpdateFileProvider.storyUriFor(this, file);
        Intent send = new Intent(Intent.ACTION_SEND).setType("image/png");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri("WalkLoop story", uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(send, "Share walk story")); }
        catch (Exception e) { toast("No sharing app is available. You can save the image instead."); }
    }

    private void saveStoryImage(File file) {
        if (Build.VERSION.SDK_INT >= 29) {
            Uri output = null;
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, "WalkLoop-" + System.currentTimeMillis() + ".png");
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/WalkLoop");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                output = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (output == null) throw new java.io.IOException("Cannot save image");
                copyStory(file, output);
                ContentValues complete = new ContentValues();
                complete.put(MediaStore.Images.Media.IS_PENDING, 0);
                if (getContentResolver().update(output, complete, null, null) != 1)
                    throw new java.io.IOException("Could not finalize image");
                toast("Saved to Pictures/WalkLoop. Open Instagram or Facebook Stories and choose the image.");
                return;
            } catch (Exception e) {
                if (output != null) try { getContentResolver().delete(output, null, null); } catch (Exception ignored) {}
            }
        }
        // Older Android: use the system file picker without broad storage permission.
        pendingStory = file.getName();
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("image/png")
                .addCategory(Intent.CATEGORY_OPENABLE);
        create.putExtra(Intent.EXTRA_TITLE, "WalkLoop-" + System.currentTimeMillis() + ".png");
        try { startActivityForResult(create, REQ_SAVE_STORY); }
        catch (Exception e) { pendingStory = null; toast("Could not open the save image picker."); }
    }

    private void copyStory(File file, Uri output) throws java.io.IOException {
        try (InputStream in = new java.io.FileInputStream(file);
             OutputStream out = getContentResolver().openOutputStream(output)) {
            if (out == null) throw new java.io.IOException("No output stream");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("pendingStory", pendingStory);
        state.putBoolean("activeMapOpen", activeMap != null);
        super.onSaveInstanceState(state);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SAVE_STORY) return;
        String name = pendingStory;
        pendingStory = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || name == null) return;
        if (!name.matches("walk-[0-9a-f-]+[.]png")) return;
        try {
            copyStory(new File(new File(getCacheDir(), "stories"), name), data.getData());
            toast("Image saved. Open Instagram or Facebook Stories to select it.");
        } catch (Exception e) { toast("Could not save the image."); }
    }

    // ---------- Active walk timer ----------

    private long activeWalkStart() { return prefs.getLong("activeStart", 0); }

    private void refreshActiveCard() {
        if (activeCard == null) return;
        long started = activeWalkStart();
        if (started <= 0) {
            activeCard.setVisibility(View.GONE);
            return;
        }
        float km = prefs.getFloat("activeKm", 0f);
        long elapsedMin = Math.max(0, (System.currentTimeMillis() - started) / 60000);
        activeCard.removeAllViews();
        activeCard.setVisibility(View.VISIBLE);
        activeCard.addView(text("⏱ Walk in progress", 18, GREEN, true));
        TextView info = text(String.format(Locale.US,
                "Route of %.1f km · %d min so far. Enjoy your walk!", km, elapsedMin),
                15, TEXT, false);
        info.setPadding(0, dp(6), 0, 0);
        activeCard.addView(info);
        if (!prefs.getString("activeRoute", "").isEmpty()) {
            Button openMap = bigButton("Open walk map", ACCENT, Color.WHITE);
            openMap.setOnClickListener(v -> showActiveMap());
            activeCard.addView(openMap);
        }
        Button finish = bigButton("✅ Finish walk — save it", GREEN, Color.WHITE);
        finish.setOnClickListener(v -> finishActiveWalk());
        activeCard.addView(finish);
        Button cancel = bigButton("Cancel this walk", Color.parseColor("#E7F1EB"), GREEN);
        cancel.setOnClickListener(v -> confirmCancelActiveWalk());
        activeCard.addView(cancel);
    }

    private void clearActiveWalk() {
        prefs.edit().remove("activeStart").remove("activeKm").remove("activeRoute").apply();
        ticker.removeCallbacks(tickRunnable);
        closeActiveMap();
        refreshActiveCard();
    }

    private void finishActiveWalk() {
        long startAt = activeWalkStart();
        if (startAt <= 0) return;
        float routeKm = prefs.getFloat("activeKm", 0f);
        clearActiveWalk();
        int minutes = (int) Math.max(1, (System.currentTimeMillis() - startAt) / 60000);
        logWalk(routeKm, minutes, System.currentTimeMillis());
    }

    private void confirmCancelActiveWalk() {
        new AlertDialog.Builder(this).setTitle("Cancel this walk?")
                .setMessage("Nothing will be added to your walking history.")
                .setNegativeButton("Keep walking", null)
                .setPositiveButton("Cancel walk", (d, w) -> {
                    clearActiveWalk();
                    toast("Walk cancelled. Nothing was saved.");
                }).show();
    }

    private void startWalk(Route r) {
        if (activeWalkStart() > 0) {
            if (!prefs.getString("activeRoute", "").isEmpty()) showActiveMap();
            else toast("You already have a walk in progress. Finish or cancel it first.");
            return;
        }
        String geometry = Logic.encodeActiveRoute(r.shapePts);
        if (geometry.isEmpty()) { toast("No usable path for this route. Choose another route."); return; }
        prefs.edit()
                .putLong("activeStart", System.currentTimeMillis())
                .putFloat("activeKm", (float) r.km)
                .putString("activeRoute", geometry)
                .apply();
        refreshActiveCard();
        ticker.removeCallbacks(tickRunnable);
        ticker.postDelayed(tickRunnable, 30000);
        showPage(0);
        pages[0].smoothScrollTo(0, 0);
        showActiveMap();
    }

    private void showActiveMap() {
        if (activeMap != null || activeWalkStart() <= 0) return;
        List<Logic.Pt> route = Logic.decodeActiveRoute(prefs.getString("activeRoute", ""));
        if (route.size() < 2) {
            toast("This older walk has no saved map. You can still finish it normally.");
            return;
        }
        activeMap = new ActiveWalkMap(this, route, activeWalkStart(),
                prefs.getFloat("activeKm", 0f),
                this::closeActiveMap, this::finishActiveWalk, this::confirmCancelActiveWalk,
                () -> {
                    if (hasLocationPermission()) {
                        if (activeMap != null) activeMap.resumeTracking();
                    } else {
                        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_WALK_LOCATION);
                    }
                });
        frameRoot.addView(activeMap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        activeMap.resumeTracking();
    }

    private void closeActiveMap() {
        if (activeMap == null) return;
        ActiveWalkMap map = activeMap;
        activeMap = null;
        map.dispose();
        frameRoot.removeView(map);
    }

    // ---------- Confetti ----------

    private void celebrate() {
        ConfettiView confetti = new ConfettiView(this);
        frameRoot.addView(confetti, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        confetti.start();
    }

    private static final class ConfettiView extends View {
        private static final int[] COLORS = {
                Color.parseColor("#246F5B"), Color.parseColor("#F2C14E"),
                Color.parseColor("#E4572E"), Color.parseColor("#3A86FF"),
                Color.parseColor("#9B5DE5")};
        private final Paint paint = new Paint();
        private final Random rnd = new Random();
        private float[] x, y, speed, size, angle;
        private int[] color;
        private long startAt;

        ConfettiView(android.content.Context ctx) { super(ctx); }

        void start() {
            int n = 110;
            x = new float[n]; y = new float[n]; speed = new float[n];
            size = new float[n]; angle = new float[n]; color = new int[n];
            startAt = System.currentTimeMillis();
            post(() -> {
                for (int i = 0; i < n; i++) {
                    x[i] = rnd.nextFloat() * getWidth();
                    y[i] = -rnd.nextFloat() * getHeight() * 0.6f;
                    speed[i] = 260 + rnd.nextFloat() * 420;
                    size[i] = 12 + rnd.nextFloat() * 18;
                    angle[i] = rnd.nextFloat() * 360;
                    color[i] = COLORS[rnd.nextInt(COLORS.length)];
                }
                invalidate();
            });
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (x == null) return;
            float elapsed = (System.currentTimeMillis() - startAt) / 1000f;
            for (int i = 0; i < x.length; i++) {
                float py = y[i] + speed[i] * elapsed;
                if (py > getHeight() + 40) continue;
                paint.setColor(color[i]);
                canvas.save();
                canvas.rotate(angle[i] + elapsed * 140, x[i], py);
                canvas.drawRect(x[i] - size[i] / 2, py - size[i] / 4,
                        x[i] + size[i] / 2, py + size[i] / 4, paint);
                canvas.restore();
            }
            if (elapsed < 3.2f) {
                postInvalidateDelayed(16);
            } else if (getParent() instanceof ViewGroup) {
                ((ViewGroup) getParent()).removeView(this);
            }
        }
    }

    // ---------- Location ----------

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_WALK_LOCATION) {
            if (activeMap != null) activeMap.resumeTracking();
            return;
        }
        if (requestCode == REQ_LOCATION) {
            if (hasLocationPermission()) locate();
            else {
                locationStatus.setText("Location permission was not given. You can type a start point below instead.");
                setWeatherMessage("No location, so no local weather. Type a start point to see weather there.");
            }
        }
    }

    private void locate() {
        if (locating) return;
        locating = true;
        locationStatus.setText("Finding your location…");
        Location best = null;
        try {
            for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                Location l = locationManager.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException ignored) {}
        if (best != null && System.currentTimeMillis() - best.getTime() < 5 * 60 * 1000) {
            locating = false;
            setStart(new Logic.Pt(best.getLatitude(), best.getLongitude()),
                    "Using your current location (±" + Math.round(best.getAccuracy()) + " m).");
            return;
        }
        final Handler handler = new Handler(Looper.getMainLooper());
        pendingListener = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                stopListening();
                locating = false;
                setStart(new Logic.Pt(l.getLatitude(), l.getLongitude()),
                        "Using your current location (±" + Math.round(l.getAccuracy()) + " m).");
            }
            @Override public void onProviderDisabled(String p) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onStatusChanged(String p, int s, Bundle e) {}
        };
        try {
            boolean any = false;
            for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(provider, 0, 0, pendingListener, Looper.getMainLooper());
                    any = true;
                }
            }
            if (!any) {
                locating = false;
                locationStatus.setText("Location is turned off on the phone. Turn it on, or type a start point below.");
                if (best != null) setStart(new Logic.Pt(best.getLatitude(), best.getLongitude()),
                        "Using your last known location.");
                return;
            }
        } catch (SecurityException e) {
            locating = false;
            locationStatus.setText("WalkLoop has no location permission. Type a start point below instead.");
            return;
        }
        final Location fallback = best;
        handler.postDelayed(() -> {
            if (locating) {
                stopListening();
                locating = false;
                if (fallback != null) {
                    setStart(new Logic.Pt(fallback.getLatitude(), fallback.getLongitude()),
                            "GPS was slow, so WalkLoop is using your last known location. Tap “Use my location” to try again.");
                } else {
                    locationStatus.setText("Could not get your location. Check GPS is on, try again outside, or type a start point below.");
                }
            }
        }, 20000);
    }

    private void stopListening() {
        if (pendingListener != null) {
            try { locationManager.removeUpdates(pendingListener); } catch (Exception ignored) {}
            pendingListener = null;
        }
    }

    private void setStart(Logic.Pt p, String message) {
        start = p;
        locationStatus.setText(message);
        fetchWeather(p);
    }

    // ---------- Weather ----------

    private void setWeatherMessage(String s) {
        weatherCard.removeAllViews();
        weatherCard.addView(text("WEATHER", 12, MUTED, true));
        TextView t = text(s, 15, MUTED, false);
        t.setPadding(0, dp(6), 0, 0);
        weatherCard.addView(t);
    }

    private void showWeather(double tempC, String condition, double windKmh,
                             int rainProb, Logic.Advice advice) {
        weatherCard.removeAllViews();
        int color = advice.level == Logic.GOOD ? GREEN_LIGHT : advice.level == Logic.CARE ? AMBER : RED;
        String icon = advice.level == Logic.GOOD ? "🟢" : advice.level == Logic.CARE ? "🟡" : "🔴";
        weatherCard.addView(text("WEATHER NOW", 12, MUTED, true));
        weatherCard.addView(text(String.format(Locale.US, "%.0f°", tempC), 36, TEXT, true));
        String line = String.format(Locale.US, "%s · Wind %.0f km/h", condition, windKmh);
        if (rainProb >= 0) line += " · Rain " + rainProb + "%";
        TextView l = text(line, 16, TEXT, false);
        l.setPadding(0, dp(6), 0, 0);
        weatherCard.addView(l);
        TextView h = text(icon + " " + advice.headline, 19, color, true);
        h.setPadding(0, dp(8), 0, 0);
        weatherCard.addView(h);
        TextView tip = text(advice.tip, 15, MUTED, false);
        tip.setPadding(0, dp(4), 0, 0);
        weatherCard.addView(tip);
    }

    private void fetchWeather(Logic.Pt p) {
        setWeatherMessage("Checking the weather here…");
        new Thread(() -> {
            try {
                String url = "https://api.open-meteo.com/v1/forecast?latitude=" + p.lat
                        + "&longitude=" + p.lon
                        + "&current=temperature_2m,weather_code,wind_speed_10m,precipitation"
                        + "&hourly=precipitation_probability&forecast_days=2&timezone=auto";
                JSONObject j = new JSONObject(httpGet(url));
                JSONObject cur = j.getJSONObject("current");
                double temp = cur.getDouble("temperature_2m");
                int code = cur.optInt("weather_code", -1);
                double wind = cur.optDouble("wind_speed_10m", 0);
                double precip = cur.optDouble("precipitation", 0);
                int rainProb = -1;
                try {
                    JSONArray times = j.getJSONObject("hourly").getJSONArray("time");
                    JSONArray probs = j.getJSONObject("hourly").getJSONArray("precipitation_probability");
                    String now = cur.getString("time");
                    String hourKey = now.substring(0, 13);
                    for (int i = 0; i < times.length(); i++) {
                        if (times.getString(i).startsWith(hourKey)) {
                            for (int k = i; k < Math.min(i + 3, probs.length()); k++) {
                                if (!probs.isNull(k)) rainProb = Math.max(rainProb, probs.getInt(k));
                            }
                            break;
                        }
                    }
                } catch (Exception ignored) {}
                Logic.Advice advice = Logic.weatherAdvice(temp, wind, precip, rainProb, code);
                String condition = Logic.weatherCondition(code);
                int rp = rainProb;
                runOnUiThread(() -> showWeather(temp, condition, wind, rp, advice));
            } catch (Exception e) {
                fetchWeatherFallback(p);
            }
        }).start();
    }

    /** MET Norway fallback if Open-Meteo is unavailable. */
    private void fetchWeatherFallback(Logic.Pt p) {
        try {
            String url = String.format(Locale.US,
                    "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f", p.lat, p.lon);
            JSONObject j = new JSONObject(httpGet(url));
            JSONArray series = j.getJSONObject("properties").getJSONArray("timeseries");
            JSONObject first = series.getJSONObject(0).getJSONObject("data");
            JSONObject details = first.getJSONObject("instant").getJSONObject("details");
            double temp = details.getDouble("air_temperature");
            double windKmh = details.optDouble("wind_speed", 0) * 3.6;
            double precip = 0;
            String symbol = "";
            if (first.has("next_1_hours")) {
                JSONObject n1 = first.getJSONObject("next_1_hours");
                precip = n1.optJSONObject("details") != null
                        ? n1.getJSONObject("details").optDouble("precipitation_amount", 0) : 0;
                symbol = n1.getJSONObject("summary").optString("symbol_code", "");
            }
            int code = symbolToCode(symbol);
            int rainProb = precip >= 0.3 ? 80 : precip > 0 ? 50 : 10;
            Logic.Advice advice = Logic.weatherAdvice(temp, windKmh, precip, rainProb, code);
            String condition = Logic.weatherCondition(code);
            runOnUiThread(() -> showWeather(temp, condition, windKmh, -1, advice));
        } catch (Exception e) {
            runOnUiThread(() -> setWeatherMessage(
                    "Could not load the weather (no internet?). You can still generate routes."));
        }
    }

    private int symbolToCode(String symbol) {
        String s = symbol.toLowerCase(Locale.US);
        if (s.contains("thunder")) return 95;
        if (s.contains("snow")) return 73;
        if (s.contains("rain")) return s.contains("light") ? 61 : 63;
        if (s.contains("fog")) return 45;
        if (s.contains("cloudy")) return s.contains("partly") ? 2 : 3;
        if (s.contains("clearsky") || s.contains("fair")) return 1;
        return -1;
    }

    // ---------- Routes ----------

    private void generateRoutes(boolean more) {
        if (generating) return;
        if (start == null) {
            toast("First tap “Use my location” or type a start point.");
            return;
        }
        double target;
        if (more) {
            target = lastTargetKm;
        } else {
            target = selectedKm;
            String custom = customKm.getText().toString().trim();
            if (!custom.isEmpty()) {
                try {
                    target = Double.parseDouble(custom.replace(",", "."));
                } catch (NumberFormatException e) {
                    toast("Please type a distance like 4 or 4.5");
                    return;
                }
            }
            if (target < 0.5 || target > 30) {
                toast("Please choose a distance between 0.5 and 30 km.");
                return;
            }
            lastTargetKm = target;
        }
        generating = true;
        moreRoutesBtn.setVisibility(View.GONE);
        resultsBox.removeAllViews();
        statusText.setText("Building " + ROUTES_PER_BATCH + " different circular routes of about "
                + trimKm(target) + " km…");
        final double targetKm = target;
        final Logic.Pt from = start;
        // Fresh seed every search: orientations and shapes rotate, routes differ.
        final long seed = System.nanoTime() ^ (new Random().nextLong());
        new Thread(() -> {
            List<Route> routes = new ArrayList<>();
            String error = null;
            try {
                routes = buildBatch(from, targetKm, seed);
            } catch (Exception e) {
                error = e.getMessage();
            }
            List<Route> done = routes;
            String err = error;
            runOnUiThread(() -> {
                generating = false;
                if (done.isEmpty()) {
                    statusText.setText("Could not build routes. Check internet and try again."
                            + (err != null ? " (" + err + ")" : ""));
                } else {
                    statusText.setText(done.size() + " routes, closest to " + trimKm(targetKm)
                            + " km first. Swipe sideways to see them all.");
                    showRoutes(done);
                    moreRoutesBtn.setVisibility(View.VISIBLE);
                }
            });
        }).start();
    }

    /** Build a batch in parallel, drop near-identical traces, sort by closeness. */
    private List<Route> buildBatch(Logic.Pt from, double targetKm, long seed) throws Exception {
        List<Route> kept = new ArrayList<>();
        String lastError = null;
        for (int round = 0; round < 3 && kept.size() < ROUTES_PER_BATCH; round++) {
            int want = round == 0 ? ROUTES_PER_BATCH : ROUTES_PER_BATCH - kept.size() + 2;
            List<Logic.Spec> specs = Logic.batchSpecs(seed + round * 7919L, want);
            ExecutorService pool = Executors.newFixedThreadPool(3);
            List<Future<Route>> futures = new ArrayList<>();
            for (Logic.Spec spec : specs) {
                futures.add(pool.submit(() -> buildRoute(from, targetKm, spec)));
            }
            pool.shutdown();
            List<Route> batch = new ArrayList<>();
            for (Future<Route> f : futures) {
                try {
                    Route r = f.get();
                    if (r != null) batch.add(r);
                } catch (Exception e) {
                    lastError = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                }
            }
            // Closest first, then keep only traces that are not near-duplicates.
            List<Double> kms = new ArrayList<>();
            for (Route r : batch) kms.add(r.km);
            for (int idx : Logic.closenessOrder(kms, targetKm)) {
                Route candidate = batch.get(idx);
                boolean duplicate = false;
                for (Route existing : kept) {
                    if (Logic.isDuplicateRoute(candidate.shapePts, existing.shapePts)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate && kept.size() < ROUTES_PER_BATCH) kept.add(candidate);
            }
            if (round == 0 && kept.size() >= 4) break;
        }
        if (kept.isEmpty() && lastError != null) throw new Exception(lastError);
        // Final order: closest to the requested distance first.
        List<Double> kms = new ArrayList<>();
        for (Route r : kept) kms.add(r.km);
        List<Route> sorted = new ArrayList<>();
        for (int idx : Logic.closenessOrder(kms, targetKm)) sorted.add(kept.get(idx));
        return sorted;
    }

    private Route buildRoute(Logic.Pt from, double targetKm, Logic.Spec spec) throws Exception {
        double scale = Logic.INITIAL_SCALE * spec.scaleFactor;
        Route route = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            List<Logic.Pt> wps = Logic.loopWaypoints(from.lat, from.lon, targetKm,
                    spec.bearing, scale, spec.shape);
            JSONObject trip = valhallaRoute(from, wps);
            JSONObject summary = trip.getJSONObject("summary");
            double km = summary.getDouble("length");
            route = new Route();
            route.bearing = spec.bearing;
            route.shape = spec.shape;
            route.km = km;
            route.minutes = Logic.walkMinutes(km);
            route.waypoints = wps;
            route.shapePts = new ArrayList<>();
            JSONArray legs = trip.getJSONArray("legs");
            for (int i = 0; i < legs.length(); i++) {
                route.shapePts.addAll(Logic.decodeShape(legs.getJSONObject(i).optString("shape", "")));
            }
            route.link = Logic.googleMapsLink(from, wps);
            if (Math.abs(km - targetKm) / targetKm <= 0.10) break;
            scale *= targetKm / km;
            scale = Math.max(0.35, Math.min(1.4, scale));
        }
        return route;
    }

    private JSONObject valhallaRoute(Logic.Pt from, List<Logic.Pt> wps) throws Exception {
        JSONObject body = new JSONObject();
        JSONArray locations = new JSONArray();
        locations.put(locJson(from));
        for (Logic.Pt p : wps) locations.put(locJson(p));
        locations.put(locJson(from));
        body.put("locations", locations);
        body.put("costing", "pedestrian");
        body.put("directions_type", "none");
        JSONObject opts = new JSONObject();
        opts.put("units", "kilometers");
        body.put("directions_options", opts);
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                String response = httpPost("https://valhalla1.openstreetmap.de/route", body.toString());
                JSONObject j = new JSONObject(response);
                if (j.has("trip")) return j.getJSONObject("trip");
                throw new Exception("route service returned no route");
            } catch (Exception e) {
                last = e;
                Thread.sleep(1200);
            }
        }
        throw last != null ? last : new Exception("route service unavailable");
    }

    private JSONObject locJson(Logic.Pt p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("lat", p.lat);
        o.put("lon", p.lon);
        return o;
    }

    private void showRoutes(List<Route> routes) {
        resultsBox.removeAllViews();
        if (routes.isEmpty()) return;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        final int cardW = screenW - dp(72); // peek of next card shows there is more
        final int step = cardW + dp(12);

        TextView hint = text(routes.size() + " routes · Swipe to explore", 16, TEXT, true);
        hint.setPadding(0, dp(10), 0, dp(2));
        resultsBox.addView(hint);

        final HorizontalScrollView carousel = new HorizontalScrollView(this);
        carousel.setHorizontalScrollBarEnabled(false);
        carousel.setClipToPadding(false);
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        carousel.addView(track);

        final TextView dots = text(Logic.carouselDots(0, routes.size()), 18, GREEN, true);
        dots.setGravity(Gravity.CENTER);
        final TextView counter = text("Route 1 of " + routes.size(), 14, MUTED, false);
        counter.setGravity(Gravity.CENTER);

        final int[] current = {0};
        Runnable updateDots = () -> {
            dots.setText(Logic.carouselDots(current[0], routes.size()));
            counter.setText("Route " + (current[0] + 1) + " of " + routes.size());
        };
        carousel.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            int idx = Logic.carouselIndex(x, step, routes.size());
            if (idx != current[0]) {
                current[0] = idx;
                updateDots.run();
            }
        });
        // Snap to nearest card when the swipe settles.
        carousel.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_UP
                    || event.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                carousel.postDelayed(() -> {
                    int idx = Logic.carouselIndex(carousel.getScrollX(), step, routes.size());
                    current[0] = idx;
                    updateDots.run();
                    carousel.smoothScrollTo(idx * step, 0);
                }, 120);
            }
            return false;
        });

        for (int idx = 0; idx < routes.size(); idx++) {
            Route r = routes.get(idx);
            LinearLayout card = card();

            card.addView(text("ROUTE " + (idx + 1) + " / " + routes.size() + " · " + Logic.directionName(r.bearing)
                    + " " + Logic.shapeName(r.shape), 13, MUTED, true));
            card.addView(text(String.format(Locale.US, "%.1f km", r.km), 36, TEXT, true));
            TextView info = text(String.format(Locale.US, "About %d min · Circular route",
                    r.minutes), 16, TEXT, false);
            info.setPadding(0, dp(4), 0, dp(10));
            card.addView(info);

            WebView map = new WebView(this);
            map.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));
            WebSettings ws = map.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            map.setBackgroundColor(Color.parseColor("#E8F0E9"));
            map.loadDataWithBaseURL("https://walkloop.local/", mapHtml(r), "text/html", "UTF-8", null);
            card.addView(map);

            LinearLayout walkRow = new LinearLayout(this);
            walkRow.setOrientation(LinearLayout.HORIZONTAL);
            Button startBtn = new Button(this);
            startBtn.setText("Start walk");
            startBtn.setTextSize(16);
            startBtn.setAllCaps(false);
            startBtn.setTypeface(Typeface.DEFAULT_BOLD);
            startBtn.setTextColor(Color.WHITE);
            startBtn.setBackground(rounded(ACCENT, 12));
            LinearLayout.LayoutParams s1 = new LinearLayout.LayoutParams(0, dp(54), 1f);
            s1.topMargin = dp(10);
            startBtn.setLayoutParams(s1);
            startBtn.setOnClickListener(v -> startWalk(r));
            walkRow.addView(startBtn);
            Button doneBtn = new Button(this);
            doneBtn.setText("Log walk");
            doneBtn.setTextSize(16);
            doneBtn.setAllCaps(false);
            doneBtn.setTypeface(Typeface.DEFAULT_BOLD);
            doneBtn.setTextColor(GREEN);
            doneBtn.setBackground(rounded(Color.parseColor("#E7F1EB"), 12));
            LinearLayout.LayoutParams s2 = new LinearLayout.LayoutParams(0, dp(54), 1f);
            s2.topMargin = dp(10);
            s2.leftMargin = dp(8);
            doneBtn.setLayoutParams(s2);
            doneBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Save this walk?")
                    .setMessage(String.format(Locale.US,
                            "%.1f km today will count toward your monthly goal.", r.km))
                    .setPositiveButton("Save walk", (d, which) ->
                            logWalk(r.km, r.minutes, System.currentTimeMillis()))
                    .setNegativeButton("Cancel", null)
                    .show());
            walkRow.addView(doneBtn);
            card.addView(walkRow);

            Button open = bigButton("Open in Google Maps", Color.parseColor("#E7F1EB"), GREEN);
            open.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(r.link)));
                } catch (Exception e) {
                    toast("Could not open Google Maps.");
                }
            });
            card.addView(open);

            Button share = bigButton("Share route", Color.parseColor("#E7F1EB"), GREEN);
            share.setOnClickListener(v -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_SUBJECT, "Circular walk " + String.format(Locale.US, "%.1f km", r.km));
                send.putExtra(Intent.EXTRA_TEXT, Logic.shareText(r.km, r.minutes, r.link));
                startActivity(Intent.createChooser(send, "Share route"));
            });
            card.addView(share);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(8);
            if (idx > 0) clp.leftMargin = dp(12);
            card.setLayoutParams(clp);
            track.addView(card);
        }
        resultsBox.addView(carousel);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(0, dp(8), 0, 0);
        Button prev = new Button(this);
        prev.setText("‹ Prev");
        prev.setAllCaps(false);
        prev.setTextColor(GREEN);
        prev.setTypeface(Typeface.DEFAULT_BOLD);
        prev.setBackground(rounded(Color.parseColor("#E7F1EB"), 10));
        prev.setLayoutParams(new LinearLayout.LayoutParams(dp(96), dp(48)));
        prev.setOnClickListener(v -> {
            int idx = Math.max(0, current[0] - 1);
            current[0] = idx;
            updateDots.run();
            carousel.smoothScrollTo(idx * step, 0);
        });
        nav.addView(prev);
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(dots);
        mid.addView(counter);
        nav.addView(mid, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button next = new Button(this);
        next.setText("Next ›");
        next.setAllCaps(false);
        next.setTextColor(Color.WHITE);
        next.setTypeface(Typeface.DEFAULT_BOLD);
        next.setBackground(rounded(GREEN, 10));
        next.setLayoutParams(new LinearLayout.LayoutParams(dp(96), dp(48)));
        next.setOnClickListener(v -> {
            int idx = Math.min(routes.size() - 1, current[0] + 1);
            current[0] = idx;
            updateDots.run();
            carousel.smoothScrollTo(idx * step, 0);
        });
        nav.addView(next);
        resultsBox.addView(nav);
        resultsBox.post(() -> { if (currentPage == 0) pages[0].smoothScrollTo(0, resultsBox.getTop()); });
    }

    private String mapHtml(Route r) {
        StringBuilder coords = new StringBuilder();
        for (Logic.Pt p : r.shapePts) {
            if (coords.length() > 0) coords.append(",");
            coords.append("[").append(Logic.fmtCoord(p.lat)).append(",").append(Logic.fmtCoord(p.lon)).append("]");
        }
        Logic.Pt routeStart = r.shapePts.isEmpty() ? start : r.shapePts.get(0);
        String startCoord = "[" + Logic.fmtCoord(routeStart.lat) + "," + Logic.fmtCoord(routeStart.lon) + "]";
        return "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<link rel='stylesheet' href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css'>"
                + "<script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js'></script>"
                + "<style>html,body,#m{height:100%;margin:0;background:#e8efe6}</style></head>"
                + "<body><div id='m'></div><script>"
                + "var pts=[" + coords + "];var s=" + startCoord + ";"
                + "var map=L.map('m',{scrollWheelZoom:false,dragging:false,touchZoom:false,doubleClickZoom:false,zoomControl:false});"
                + "L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(map);"
                + "var line=L.polyline(pts,{color:'#BF421D',weight:5}).addTo(map);"
                + "L.circleMarker(s,{radius:8,color:'#fff',weight:2,fillColor:'#B3261E',fillOpacity:1}).addTo(map).bindTooltip('Start / finish');"
                + "map.fitBounds(line.getBounds(),{padding:[18,18]});"
                + "</script></body></html>";
    }

    private String trimKm(double km) {
        return km == Math.floor(km) ? String.valueOf((int) km)
                : String.format(Locale.US, "%.1f", km);
    }


    // ---------- Updates from GitHub Releases ----------

    private String installedVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : Logic.CURRENT_VERSION;
        } catch (Exception e) {
            return Logic.CURRENT_VERSION;
        }
    }

    private void checkForUpdates() {
        updateBtn.setEnabled(false);
        updateStatus.setText("Checking GitHub for a new version…");
        new Thread(() -> {
            try {
                JSONObject rel = new JSONObject(httpGet(Logic.LATEST_RELEASE_URL));
                String tag = rel.optString("tag_name", "");
                String notes = rel.optString("body", "").trim();
                String apkUrl = null, apkName = "WalkLoop.apk";
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a != null && Logic.isApkAsset(a.optString("name", ""))) {
                            apkName = a.optString("name", apkName);
                            apkUrl = a.optString("browser_download_url", null);
                            break;
                        }
                    }
                }
                final String fTag = tag, fNotes = notes, fUrl = apkUrl, fName = apkName;
                runOnUiThread(() -> {
                    updateBtn.setEnabled(true);
                    if (!Logic.isNewerVersion(fTag, installedVersion())) {
                        updateStatus.setText("✅ You have the latest version (v"
                                + installedVersion() + ").");
                        return;
                    }
                    updateStatus.setText("⬆ New version " + fTag + " is available.");
                    String msg = "WalkLoop " + fTag + " is available on GitHub.\n"
                            + "You have v" + installedVersion() + "."
                            + (fNotes.isEmpty() ? "" : "\n\n" + fNotes)
                            + (fUrl == null ? "\n\nNo APK was attached to that release yet."
                                    : "\n\nDownload it now? Android will ask you to confirm the install.");
                    AlertDialog.Builder b = new AlertDialog.Builder(this)
                            .setTitle("Update available")
                            .setMessage(msg)
                            .setNegativeButton("Later", null);
                    if (fUrl != null) {
                        b.setPositiveButton("Download & install",
                                (d, w) -> downloadAndInstall(fUrl, fName));
                    }
                    b.show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updateBtn.setEnabled(true);
                    updateStatus.setText("Could not check for updates. "
                            + "Check your internet connection and try again.");
                });
            }
        }).start();
    }

    private void downloadAndInstall(String url, String name) {
        updateBtn.setEnabled(false);
        updateStatus.setText("Downloading the new version…");
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                File apk = new File(dir, name);
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", "WalkLoop/1.2 (personal app)");
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                try (InputStream in = c.getInputStream();
                     FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                runOnUiThread(() -> {
                    updateBtn.setEnabled(true);
                    updateStatus.setText("Downloaded. Confirm the install to update WalkLoop.");
                    Uri uri = UpdateFileProvider.uriFor(this, apk);
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(uri, "application/vnd.android.package-archive");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(intent);
                    } catch (Exception e) {
                        // Fallback: open the release download in the browser.
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updateBtn.setEnabled(true);
                    updateStatus.setText("Download failed. Check your connection and try again, "
                            + "or get the APK from GitHub Releases in your browser.");
                });
            }
        }).start();
    }

    // ---------- HTTP ----------

    private String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "WalkLoop/1.2 (personal app)");
        return readAll(c);
    }

    private String httpPost(String url, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("User-Agent", "WalkLoop/1.2 (personal app)");
        try (OutputStream os = c.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return readAll(c);
    }

    private String readAll(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        if (in == null) throw new Exception("HTTP " + code);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
        return sb.toString();
    }
}
