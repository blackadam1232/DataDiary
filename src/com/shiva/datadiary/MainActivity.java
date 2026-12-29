package com.shiva.datadiary;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends Activity {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_APPS = 1;

    private static final int REQ_CREATE_PDF = 201;
    private static final int REQ_CREATE_JSON = 202;
    private static final int REQ_OPEN_JSON = 203;
    private static final int REQ_CREATE_CSV = 204;
    private static final int REQ_NOTIF_PERM = 301;

    private DataRepository repo;
    private Theme theme;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger loadGen = new AtomicInteger(0);
    private final AtomicInteger appsGen = new AtomicInteger(0);

    // State
    private int currentTab = TAB_OVERVIEW;
    private int chartDays = 7;
    private int chartMode = BarChartView.MODE_MOBILE;
    private DataRepository.DateRange activeRange;
    private int appsNetFilter = 0; // 0=All, 1=Mobile, 2=Wi-Fi
    private boolean hideSystemApps = false;
    private boolean diaryFilterByRange = false;
    private String appsQuery = "";

    // Cached loaded data
    private DataRepository.OverviewStats stats;
    private DataRepository.RangeStats rangeStats;
    private DataRepository.PlanStatus planStatus;
    private List<DataRepository.DayEntry> allHistory = Collections.emptyList();
    private List<DataRepository.AppUsage> rangeApps = Collections.emptyList();

    // Persistent shell views
    private LinearLayout shell;
    private FrameLayout contentHost;
    private LinearLayout bottomNav;
    private ImageView refreshIcon;
    private TextView headerSubtitle;
    private final View[] navPills = new View[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];
    private ObjectAnimator refreshSpin;

    // Dynamic tab refs
    private LinearLayout appsListContainer;
    private TextView appsSummaryText;
    private LinearLayout appsProportionBar;
    private boolean permissionGranted = false;
    private boolean initialAnimated = false;

    private final SimpleDateFormat headerDateFmt = new SimpleDateFormat("EEE, MMM d", Locale.US);
    private final SimpleDateFormat fullDateFmt = new SimpleDateFormat("EEE, MMM d, yyyy", Locale.US);
    private final SimpleDateFormat shortDateFmt = new SimpleDateFormat("MMM d", Locale.US);
    private final SimpleDateFormat monthHeaderFmt = new SimpleDateFormat("MMMM yyyy", Locale.US);
    private final SimpleDateFormat monthShortFmt = new SimpleDateFormat("MMMM", Locale.US);
    private final SimpleDateFormat dowShortFmt = new SimpleDateFormat("EEE", Locale.US);
    private final SimpleDateFormat dayNumFmt = new SimpleDateFormat("dd", Locale.US);
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm a", Locale.US);

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashRecorder();
        try {
            repo = new DataRepository(this);
            theme = Theme.of(repo.isDarkTheme());
            activeRange = repo.buildPresetRange(DataRepository.PRESET_7D);
            if (savedInstanceState != null) {
                currentTab = savedInstanceState.getInt("tab", TAB_OVERVIEW);
                chartDays = savedInstanceState.getInt("chartDays", 7);
                chartMode = savedInstanceState.getInt("chartMode", BarChartView.MODE_MOBILE);
                appsNetFilter = savedInstanceState.getInt("appsNetFilter", 0);
                hideSystemApps = savedInstanceState.getBoolean("hideSys", false);
                diaryFilterByRange = savedInstanceState.getBoolean("diaryFilter", false);
                int preset = savedInstanceState.getInt("rangePreset", DataRepository.PRESET_7D);
                if (preset == DataRepository.PRESET_CUSTOM) {
                    long f = savedInstanceState.getLong("rangeFrom", repo.day(6).getTimeInMillis());
                    long t = savedInstanceState.getLong("rangeTo", System.currentTimeMillis());
                    activeRange = repo.buildCustomRange(f, t);
                } else {
                    activeRange = repo.buildPresetRange(preset);
                }
            }
            buildShell();
            applySystemBars();

            SharedPreferences crashPrefs = getSharedPreferences("crash", 0);
            String lastCrash = crashPrefs.getString("last", null);
            if (lastCrash != null && !lastCrash.isEmpty()) {
                crashPrefs.edit().remove("last").apply();
                showErrorScreen("Recovered from a previous error", lastCrash);
                return;
            }
        } catch (Throwable t) {
            showFallbackCrashScreen(Log.getStackTraceString(t));
        }
    }

    private void installCrashRecorder() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread thread, Throwable throwable) {
                try {
                    String trace = Log.getStackTraceString(throwable);
                    getSharedPreferences("crash", 0).edit().putString("last", trace).commit();
                } catch (Throwable ignored) {}
                if (prev != null) prev.uncaughtException(thread, throwable);
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", currentTab);
        out.putInt("chartDays", chartDays);
        out.putInt("chartMode", chartMode);
        out.putInt("appsNetFilter", appsNetFilter);
        out.putBoolean("hideSys", hideSystemApps);
        out.putBoolean("diaryFilter", diaryFilterByRange);
        if (activeRange != null) {
            out.putInt("rangePreset", activeRange.preset);
            out.putLong("rangeFrom", activeRange.fromMillis);
            out.putLong("rangeTo", activeRange.toMillisInclusive);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (shell == null || contentHost == null || repo == null) return;
        try {
            refreshAll(false);
        } catch (Throwable t) {
            showErrorScreen("Could not load screen", Log.getStackTraceString(t));
        }
    }

    @Override protected void onDestroy() {
        stopRefreshSpin();
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (requestCode == REQ_CREATE_PDF) {
            exportPdfToUri(uri);
        } else if (requestCode == REQ_CREATE_JSON) {
            exportJsonToUri(uri);
        } else if (requestCode == REQ_OPEN_JSON) {
            readJsonForRestore(uri);
        } else if (requestCode == REQ_CREATE_CSV) {
            exportCsvToUri(uri);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF_PERM) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            repo.setAlertsEnabled(granted);
            if (granted && stats != null) UsageAlerts.checkAndNotify(this, repo, stats);
            Toast.makeText(this,
                    granted ? "Offline threshold alerts enabled" : "Notification permission denied",
                    Toast.LENGTH_SHORT).show();
            renderCurrentTab(false);
        }
    }

    @SuppressWarnings("deprecation")
    private void applySystemBars() {
        try {
            Window w = getWindow();
            if (w == null) return;
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(theme.bg);
            w.setNavigationBarColor(theme.navBg);
            View decor = w.peekDecorView();
            if (decor == null) return;
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = w.getInsetsController();
                if (ctrl != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
                }
            } else if (Build.VERSION.SDK_INT >= 23) {
                int flags = decor.getSystemUiVisibility();
                if (!theme.dark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
            w.setBackgroundDrawable(new ColorDrawable(theme.bg));
        } catch (Throwable ignored) {}
    }

    private void buildShell() {
        shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(theme.bg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(16), dp(12));

        ImageView emblem = new ImageView(this);
        emblem.setImageResource(R.drawable.ic);
        LinearLayout.LayoutParams embLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        embLp.rightMargin = dp(11);
        header.addView(emblem, embLp);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText("Data Diary");
        Theme.styleText(title, 20, theme.textPrimary, Theme.FONT_BOLD, false);
        title.setLetterSpacing(-0.02f);
        titleBox.addView(title);

        headerSubtitle = new TextView(this);
        headerSubtitle.setText(headerDateFmt.format(new Date()) + " • On-device");
        Theme.styleText(headerSubtitle, 11.5f, theme.textSecondary, Theme.FONT_MEDIUM, false);
        titleBox.addView(headerSubtitle);

        header.addView(titleBox);

        refreshIcon = addHeaderIconButton(header, R.drawable.ic_refresh, "Refresh", new View.OnClickListener() {
            @Override public void onClick(View v) { refreshAll(true); }
        });
        addHeaderIconButton(header, theme.dark ? R.drawable.ic_sun : R.drawable.ic_moon, "Toggle theme", new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean nextDark = !repo.isDarkTheme();
                repo.setDarkTheme(nextDark);
                theme = Theme.of(nextDark);
                buildShell();
                applySystemBars();
                if (!permissionGranted) renderPermissionScreen();
                else renderCurrentTab(false);
            }
        });
        addHeaderIconButton(header, R.drawable.ic_tune, "Daily limit", new View.OnClickListener() {
            @Override public void onClick(View v) { showLimitDialog(); }
        });

        shell.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View headerDiv = new View(this);
        headerDiv.setBackgroundColor(Theme.withAlpha(theme.border, theme.dark ? 110 : 140));
        shell.addView(headerDiv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));

        contentHost = new FrameLayout(this);
        shell.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottomNav = buildBottomNav();
        shell.addView(bottomNav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(shell);
        updateNavSelection();
    }

    private ImageView addHeaderIconButton(LinearLayout parent, int iconRes, String desc, View.OnClickListener click) {
        FrameLayout holder = new FrameLayout(this);
        holder.setBackground(theme.rippleCircle(theme.surfaceAlt));
        holder.setContentDescription(desc);
        holder.setOnClickListener(click);
        ImageView iv = Icons.icon(this, iconRes, theme.textPrimary, 19);
        holder.addView(iv, new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
        lp.leftMargin = dp(8);
        parent.addView(holder, lp);
        return iv;
    }

    private LinearLayout buildBottomNav() {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setBackgroundColor(theme.navBg);

        View topLine = new View(this);
        topLine.setBackgroundColor(theme.border);
        wrapper.addView(topLine, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(12), dp(8), dp(12), dp(12));

        String[] labels = {"Overview", "Apps", "Diary"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_apps, R.drawable.ic_diary};

        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(2), dp(4), dp(2));
            item.setBackground(theme.rippleBorderless(this, 14));
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (currentTab != tabIdx) {
                        currentTab = tabIdx;
                        updateNavSelection();
                        if (permissionGranted) renderCurrentTab(true);
                    }
                }
            });

            FrameLayout pill = new FrameLayout(this);
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(dp(64), dp(32));
            pillLp.gravity = Gravity.CENTER_HORIZONTAL;
            pillLp.bottomMargin = dp(4);
            ImageView iv = Icons.icon(this, icons[i], theme.textMuted, 20);
            pill.addView(iv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
            item.addView(pill, pillLp);

            TextView lbl = new TextView(this);
            lbl.setText(labels[i]);
            lbl.setGravity(Gravity.CENTER);
            Theme.styleText(lbl, 11.5f, theme.textMuted, Theme.FONT_MEDIUM, false);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lblLp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(lbl, lblLp);

            navPills[i] = pill;
            navIcons[i] = iv;
            navLabels[i] = lbl;

            bar.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        wrapper.addView(bar);
        return wrapper;
    }

    private void updateNavSelection() {
        int[] icons = {R.drawable.ic_home, R.drawable.ic_apps, R.drawable.ic_diary};
        for (int i = 0; i < 3; i++) {
            boolean active = (i == currentTab);
            navPills[i].setBackground(active ? theme.rounded(this, theme.mobileSoft, 16) : null);
            Icons.setTinted(navIcons[i], icons[i], active ? theme.mobile : theme.textMuted);
            Theme.styleText(navLabels[i], 11.5f, active ? theme.mobile : theme.textMuted,
                    active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, false);
        }
    }

    // ==================== DATA LOADING ====================
    private void refreshAll(boolean showToast) {
        permissionGranted = repo.isUsageAccessAllowed();
        if (!permissionGranted) {
            bottomNav.setVisibility(View.GONE);
            headerSubtitle.setText("Permission needed");
            renderPermissionScreen();
            return;
        }
        bottomNav.setVisibility(View.VISIBLE);
        if (stats == null) renderLoadingState();
        startRefreshSpin();
        final int gen = loadGen.incrementAndGet();
        final boolean toastOnFinish = showToast;
        final DataRepository.DateRange reqRange = activeRange;
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    repo.sync90Days();
                    final DataRepository.OverviewStats newStats = repo.computeStats();
                    final DataRepository.RangeStats newRs = repo.computeRangeStats(reqRange);
                    final DataRepository.PlanStatus newPlan = repo.computePlanStatus();
                    final List<DataRepository.DayEntry> hist = repo.getAllHistoryDesc();
                    final List<DataRepository.AppUsage> apps = repo.queryAppUsage(
                            reqRange.fromMillis, reqRange.toMillisInclusive);

                    UsageAlerts.checkAndNotify(MainActivity.this, repo, newStats);
                    DataDiaryWidget.refreshAll(MainActivity.this);

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone() || gen != loadGen.get()) return;
                            stopRefreshSpin();
                            stats = newStats;
                            rangeStats = newRs;
                            planStatus = newPlan;
                            allHistory = hist;
                            rangeApps = apps;
                            updateHeaderSubtitle();
                            boolean animate = !initialAnimated;
                            initialAnimated = true;
                            renderCurrentTab(animate);
                            if (toastOnFinish) {
                                Toast.makeText(MainActivity.this, "Usage updated", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone() || gen != loadGen.get()) return;
                            stopRefreshSpin();
                            showErrorScreen("Could not read usage stats", Log.getStackTraceString(t));
                        }
                    });
                }
            }
        });
    }

    private void onActiveRangeChanged(DataRepository.DateRange newRange) {
        activeRange = newRange;
        if (activeRange.preset == DataRepository.PRESET_CUSTOM) {
            diaryFilterByRange = true;
        }
        startRefreshSpin();
        final int gen = appsGen.incrementAndGet();
        final DataRepository.DateRange req = activeRange;
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final DataRepository.RangeStats rs = repo.computeRangeStats(req);
                    final List<DataRepository.AppUsage> list = repo.queryAppUsage(req.fromMillis, req.toMillisInclusive);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone() || gen != appsGen.get()) return;
                            stopRefreshSpin();
                            rangeStats = rs;
                            rangeApps = list;
                            renderCurrentTab(false);
                        }
                    });
                } catch (Throwable ignored) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) stopRefreshSpin();
                        }
                    });
                }
            }
        });
    }

    private void updateHeaderSubtitle() {
        String datePart = headerDateFmt.format(new Date());
        if (stats != null && stats.lastSyncedMillis > 0) {
            headerSubtitle.setText(datePart + " • Synced " + timeFmt.format(new Date(stats.lastSyncedMillis)));
        } else {
            headerSubtitle.setText(datePart + " • On-device");
        }
    }

    private void startRefreshSpin() {
        if (refreshIcon == null) return;
        stopRefreshSpin();
        refreshSpin = ObjectAnimator.ofFloat(refreshIcon, "rotation", 0f, 360f);
        refreshSpin.setDuration(750);
        refreshSpin.setRepeatCount(ObjectAnimator.INFINITE);
        refreshSpin.setInterpolator(new LinearInterpolator());
        refreshSpin.start();
    }

    private void stopRefreshSpin() {
        if (refreshSpin != null) {
            refreshSpin.cancel();
            refreshSpin = null;
        }
        if (refreshIcon != null) refreshIcon.setRotation(0f);
    }

    private boolean isGone() {
        return isFinishing() || (Build.VERSION.SDK_INT >= 17 && isDestroyed());
    }

    private String fmt(long bytes) {
        return repo.formatBytesPref(bytes);
    }

    private void swapContent(View v, boolean fadeIn) {
        contentHost.removeAllViews();
        contentHost.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (fadeIn) {
            v.setAlpha(0f);
            v.setTranslationY(dp(8));
            v.animate().alpha(1f).translationY(0f).setDuration(200).start();
        }
    }

    private void renderLoadingState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));
        box.addView(Icons.icon(this, R.drawable.ic_diary, theme.mobile, 36));
        TextView t = new TextView(this);
        t.setText("Reading network telemetry…");
        t.setPadding(0, dp(14), 0, 0);
        Theme.styleText(t, 15, theme.textSecondary, Theme.FONT_MEDIUM, false);
        box.addView(t);
        swapContent(box, false);
    }

    private void showErrorScreen(String heading, final String details) {
        if (contentHost == null) {
            showFallbackCrashScreen(details);
            return;
        }
        ScrollView sv = new ScrollView(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(20), dp(24), dp(20), dp(24));

        LinearLayout card = makeCard(20, 18);
        TextView title = new TextView(this);
        title.setText(heading);
        Theme.styleText(title, 18, theme.danger, Theme.FONT_BOLD, false);
        card.addView(title);

        TextView msg = new TextView(this);
        msg.setText(details);
        msg.setPadding(dp(10), dp(10), dp(10), dp(10));
        msg.setBackground(theme.rounded(this, theme.surfaceAlt, 10));
        msg.setTextIsSelectable(true);
        Theme.styleText(msg, 11.5f, theme.textSecondary, Theme.FONT_REGULAR, true);
        card.addView(msg, matchWrapMarginTop(12));

        TextView copyBtn = makePrimaryButton("Copy Error Details", new View.OnClickListener() {
            @Override public void onClick(View v) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Data Diary Error", details));
                    Toast.makeText(MainActivity.this, "Copied", Toast.LENGTH_SHORT).show();
                }
            }
        });
        card.addView(copyBtn, buttonLpTop(14, 46));

        TextView retryBtn = makePrimaryButton("Retry", new View.OnClickListener() {
            @Override public void onClick(View v) { refreshAll(false); }
        });
        card.addView(retryBtn, buttonLpTop(10, 46));

        outer.addView(card);
        sv.addView(outer);
        swapContent(sv, false);
    }

    private void showFallbackCrashScreen(String details) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0A0E17);
        TextView tv = new TextView(this);
        tv.setPadding(48, 72, 48, 72);
        tv.setTextColor(0xFFF1F5F9);
        tv.setTextSize(12);
        tv.setTextIsSelectable(true);
        tv.setText("Data Diary startup error:\n\n" + details);
        sv.addView(tv);
        setContentView(sv);
    }

    private void renderPermissionScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER);
        outer.setPadding(dp(22), dp(24), dp(22), dp(36));

        LinearLayout card = makeCard(24, 24);
        card.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(theme.circle(theme.mobileSoft));
        badge.addView(Icons.icon(this, R.drawable.ic_shield, theme.mobile, 34),
                new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        card.addView(badge, new LinearLayout.LayoutParams(dp(74), dp(74)));

        TextView heading = new TextView(this);
        heading.setText("Enable Usage Access");
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(18), 0, dp(8));
        Theme.styleText(heading, 22, theme.textPrimary, Theme.FONT_BOLD, false);
        card.addView(heading, wrapCentered());

        TextView desc = new TextView(this);
        desc.setText("Data Diary needs Android's Usage Access permission to read your daily mobile & Wi-Fi data counters.");
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(2), 1.0f);
        Theme.styleText(desc, 14, theme.textSecondary, Theme.FONT_REGULAR, false);
        card.addView(desc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout bullets = new LinearLayout(this);
        bullets.setOrientation(LinearLayout.VERTICAL);
        bullets.setPadding(dp(14), dp(14), dp(14), dp(14));
        bullets.setBackground(theme.rounded(this, theme.surfaceAlt, 14));
        LinearLayout.LayoutParams bLp = matchWrapMarginTop(20);
        bLp.bottomMargin = dp(22);

        addPermissionBullet(bullets, "100% Private & Offline", "No INTERNET permission requested. Nothing leaves your device.");
        addPermissionBullet(bullets, "Permanent History & Backup", "Export executive PDF reports, CSV sheets, and lossless JSON backups.");
        addPermissionBullet(bullets, "Android 13+ Restricted Tip", "If the toggle is greyed out, open App info → ⋮ → Allow restricted settings.");
        card.addView(bullets, bLp);

        card.addView(makePrimaryButton("Open Usage Access Settings", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Open Settings > Usage Access", Toast.LENGTH_LONG).show();
                }
            }
        }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        outer.addView(card);
        sv.addView(outer);
        swapContent(sv, true);
    }

    private void addPermissionBullet(LinearLayout parent, String title, String sub) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        if (parent.getChildCount() > 0) {
            row.setLayoutParams(matchWrapMarginTop(12));
        }

        FrameLayout dot = new FrameLayout(this);
        dot.setBackground(theme.circle(theme.successSoft));
        dot.addView(Icons.icon(this, R.drawable.ic_check, theme.success, 13),
                new FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(22), dp(22));
        dlp.topMargin = dp(1);
        dlp.rightMargin = dp(10);
        row.addView(dot, dlp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        Theme.styleText(t, 13.5f, theme.textPrimary, Theme.FONT_BOLD, false);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setPadding(0, dp(2), 0, 0);
        Theme.styleText(s, 12.2f, theme.textSecondary, Theme.FONT_REGULAR, false);
        texts.addView(t);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
    }

    private void renderCurrentTab(boolean animate) {
        if (stats == null) return;
        try {
            if (currentTab == TAB_OVERVIEW) {
                swapContent(buildOverviewTab(animate), animate);
            } else if (currentTab == TAB_APPS) {
                swapContent(buildAppsTab(), animate);
            } else {
                swapContent(buildDiaryTab(), animate);
            }
        } catch (Throwable t) {
            showErrorScreen("Could not render screen", Log.getStackTraceString(t));
        }
    }

    // ==================== SHARED PERIOD PICKER STRIP ====================
    private View buildPeriodChipStrip() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, dp(2));

        boolean planOn = planStatus != null && planStatus.config.enabled;
        List<int[]> items = new ArrayList<int[]>();
        items.add(new int[]{DataRepository.PRESET_TODAY, 0});
        items.add(new int[]{DataRepository.PRESET_YESTERDAY, 1});
        items.add(new int[]{DataRepository.PRESET_7D, 2});
        items.add(new int[]{DataRepository.PRESET_14D, 3});
        items.add(new int[]{DataRepository.PRESET_28D, 4});
        items.add(new int[]{DataRepository.PRESET_30D, 5});
        items.add(new int[]{DataRepository.PRESET_THIS_MONTH, 6});
        items.add(new int[]{DataRepository.PRESET_LAST_MONTH, 7});
        if (planOn) items.add(new int[]{DataRepository.PRESET_PLAN, 8});
        String[] names = {"Today", "Yesterday", "7D", "14D", "28D", "30D", "This Mo", "Last Mo", "Plan"};

        for (int i = 0; i < items.size(); i++) {
            final int preset = items.get(i)[0];
            String lbl = names[items.get(i)[1]];
            boolean active = activeRange != null && activeRange.preset == preset;
            TextView chip = makeFilterChip(lbl, active, theme.mobile, theme.mobileSoft, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (activeRange.preset != preset) {
                        onActiveRangeChanged(repo.buildPresetRange(preset));
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(7);
            row.addView(chip, lp);
        }

        // Custom From → To Date Picker chip
        boolean customActive = activeRange != null && activeRange.preset == DataRepository.PRESET_CUSTOM;
        String customLabel = customActive ? ("📅 " + activeRange.label) : "Custom dates";
        TextView customChip = makeFilterChip(customLabel, customActive, theme.wifi, theme.wifiSoft, new View.OnClickListener() {
            @Override public void onClick(View v) {
                showCustomDateRangePicker();
            }
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.leftMargin = dp(7);
        row.addView(customChip, cLp);

        hsv.addView(row);
        return hsv;
    }

    private TextView makeFilterChip(String label, boolean active, int accent, int soft, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setPadding(dp(12), dp(6.5f), dp(12), dp(6.5f));
        tv.setBackground(active
                ? theme.rounded(this, soft, 18)
                : theme.roundedBorder(this, theme.surface, theme.border, 18, 1));
        Theme.styleText(tv, 12f, active ? accent : theme.textSecondary,
                active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, true);
        tv.setOnClickListener(click);
        return tv;
    }

    private void showCustomDateRangePicker() {
        final Calendar fromCal = Calendar.getInstance();
        fromCal.setTimeInMillis(activeRange != null ? activeRange.fromMillis : repo.day(6).getTimeInMillis());
        final long maxNow = System.currentTimeMillis();

        DatePickerDialog startDlg = new DatePickerDialog(this, new DatePickerDialog.OnDateSetListener() {
            @Override public void onDateSet(DatePicker view, int y, int m, int d) {
                final Calendar chosenStart = Calendar.getInstance();
                chosenStart.set(y, m, d, 0, 0, 0);
                chosenStart.set(Calendar.MILLISECOND, 0);

                final Calendar toCal = Calendar.getInstance();
                long defEnd = activeRange != null ? activeRange.toMillisInclusive : maxNow;
                toCal.setTimeInMillis(Math.max(chosenStart.getTimeInMillis(), defEnd));

                DatePickerDialog endDlg = new DatePickerDialog(MainActivity.this, new DatePickerDialog.OnDateSetListener() {
                    @Override public void onDateSet(DatePicker view2, int ey, int em, int ed) {
                        Calendar chosenEnd = Calendar.getInstance();
                        chosenEnd.set(ey, em, ed, 0, 0, 0);
                        chosenEnd.set(Calendar.MILLISECOND, 0);
                        onActiveRangeChanged(repo.buildCustomRange(
                                chosenStart.getTimeInMillis(), chosenEnd.getTimeInMillis()));
                    }
                }, toCal.get(Calendar.YEAR), toCal.get(Calendar.MONTH), toCal.get(Calendar.DAY_OF_MONTH));
                endDlg.setTitle("Select End Date (To)");
                endDlg.getDatePicker().setMinDate(chosenStart.getTimeInMillis());
                endDlg.getDatePicker().setMaxDate(maxNow);
                endDlg.show();
            }
        }, fromCal.get(Calendar.YEAR), fromCal.get(Calendar.MONTH), fromCal.get(Calendar.DAY_OF_MONTH));
        startDlg.setTitle("Select Start Date (From)");
        startDlg.getDatePicker().setMaxDate(maxNow);
        startDlg.show();
    }

    // ==================== TAB 1: OVERVIEW ====================
    private View buildOverviewTab(boolean animate) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(28));

        // 1. Hero Telemetry Card
        root.addView(buildHeroCard(animate));

        // 2. Plan / Recharge Cycle Card
        root.addView(buildPlanCard(), matchWrapMarginTop(12));

        // 3. Selected Period Strip + Comparison Summary Card
        root.addView(buildPeriodChipStrip(), matchWrapMarginTop(14));
        if (rangeStats != null) {
            root.addView(buildRangeSummaryCard(), matchWrapMarginTop(8));
        }

        // 4. Hotspot vs Apps Split Card (when tethering > 0)
        View hotspotCard = buildHotspotSplitCard();
        if (hotspotCard != null) {
            root.addView(hotspotCard, matchWrapMarginTop(12));
        }

        // 5. Smart Metrics 2x2 Grid
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(buildMetricCard(
                "STREAK",
                stats.streakDays + (stats.streakDays == 1 ? " day" : " days"),
                "Best: " + stats.bestStreakDays + "d under limit",
                theme.success, theme.successSoft, R.drawable.ic_flame
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        addGapW(row1, 10);
        row1.addView(buildMetricCard(
                monthShortFmt.format(new Date()).toUpperCase(Locale.US),
                fmt(stats.monthMobile),
                "Day " + stats.dayOfMonth + " of " + stats.daysInMonth + " • Mobile",
                theme.mobile, theme.mobileSoft, R.drawable.ic_diary
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(row1, matchWrapMarginTop(12));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        long monthBudget = stats.limitBytes * stats.daysInMonth;
        boolean highPace = stats.forecastMobile > monthBudget;
        row2.addView(buildMetricCard(
                "FORECAST",
                fmt(stats.forecastMobile),
                highPace ? "Above monthly pace" : "On pace this month",
                highPace ? theme.danger : theme.wifi,
                highPace ? theme.dangerSoft : theme.wifiSoft, R.drawable.ic_home
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        addGapW(row2, 10);
        int avgPct = stats.limitBytes > 0 ? Math.round(stats.avg7DayMobile * 100f / stats.limitBytes) : 0;
        row2.addView(buildMetricCard(
                "7-DAY AVG",
                fmt(stats.avg7DayMobile),
                avgPct + "% of daily limit",
                avgPct > 100 ? theme.warning : theme.textSecondary,
                avgPct > 100 ? theme.warningSoft : theme.surfaceAlt, R.drawable.ic_apps
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(row2, matchWrapMarginTop(10));

        // 6. Interactive Trend Chart Card
        root.addView(buildChartCard(animate), matchWrapMarginTop(14));

        // 7. Peak & Usage Records Card
        if (rangeStats != null && rangeStats.peakDay != null) {
            root.addView(buildRecordsCard(), matchWrapMarginTop(12));
        }

        // 8. Top Apps Preview Card
        root.addView(buildTopAppsPreviewCard(), matchWrapMarginTop(14));

        sv.addView(root);
        return sv;
    }

    private View buildHeroCard(boolean animate) {
        LinearLayout card = makeCard(22, 18);
        int warnPct = repo.getWarnPercent();
        float ratio = stats.limitBytes > 0 ? (float) ((double) stats.todayMobile / stats.limitBytes) : 0f;
        int pct = Math.round(ratio * 100f);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = new TextView(this);
        label.setText("TODAY'S MOBILE DATA");
        label.setLetterSpacing(0.08f);
        Theme.styleText(label, 11f, theme.textMuted, Theme.FONT_BOLD, false);
        topRow.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pctPill = new TextView(this);
        pctPill.setText(pct + "% used");
        pctPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pctPill.setBackground(theme.rounded(this, theme.statusSoftColor(ratio, warnPct), 20));
        Theme.styleText(pctPill, 11.5f, theme.statusBadgeTextColor(ratio, warnPct), Theme.FONT_BOLD, true);
        topRow.addView(pctPill);
        card.addView(topRow);

        UsageRingView ring = new UsageRingView(this, theme);
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(208));
        ringLp.topMargin = dp(2);
        ring.setData(theme, stats.todayMobile, stats.limitBytes, warnPct, repo.getDisplayUnit(), animate);
        card.addView(ring, ringLp);

        long diff = stats.limitBytes - stats.todayMobile;
        String statusStr = diff >= 0
                ? fmt(diff) + " remaining today"
                : fmt(-diff) + " over your daily limit";
        TextView statusPill = new TextView(this);
        statusPill.setText(statusStr);
        statusPill.setGravity(Gravity.CENTER);
        statusPill.setPadding(dp(14), dp(6), dp(14), dp(6));
        statusPill.setBackground(theme.rounded(this, theme.statusSoftColor(ratio, warnPct), 20));
        Theme.styleText(statusPill, 12.5f, theme.statusBadgeTextColor(ratio, warnPct), Theme.FONT_BOLD, true);
        LinearLayout.LayoutParams spLp = wrapCentered();
        spLp.bottomMargin = dp(14);
        card.addView(statusPill, spLp);

        // Optional Wi-Fi daily cap progress strip
        if (stats.wifiLimitBytes > 0L) {
            LinearLayout wWrap = new LinearLayout(this);
            wWrap.setOrientation(LinearLayout.VERTICAL);
            LinearLayout wHead = new LinearLayout(this);
            wHead.setOrientation(LinearLayout.HORIZONTAL);
            TextView wl = new TextView(this);
            wl.setText("Wi-Fi daily cap");
            Theme.styleText(wl, 11f, theme.textSecondary, Theme.FONT_MEDIUM, false);
            wHead.addView(wl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            boolean wOver = stats.todayWifi > stats.wifiLimitBytes;
            TextView wr = new TextView(this);
            wr.setText(fmt(stats.todayWifi) + " / " + fmt(stats.wifiLimitBytes));
            Theme.styleText(wr, 11f, wOver ? theme.danger : theme.wifi, Theme.FONT_BOLD, true);
            wHead.addView(wr);
            wWrap.addView(wHead);

            LinearLayout wBar = new LinearLayout(this);
            wBar.setOrientation(LinearLayout.HORIZONTAL);
            wBar.setBackground(theme.rounded(this, theme.trackBg, 4));
            wBar.setClipToOutline(true);
            float wf = Math.max(0.01f, Math.min(1f, stats.todayWifi / (float) stats.wifiLimitBytes));
            View fill = new View(this);
            fill.setBackground(theme.rounded(this, wOver ? theme.danger : theme.wifi, 4));
            wBar.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wf));
            if (1f - wf > 0.005f) wBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f - wf));
            LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
            wbLp.topMargin = dp(4);
            wWrap.addView(wBar, wbLp);

            LinearLayout.LayoutParams wwLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wwLp.bottomMargin = dp(12);
            card.addView(wWrap, wwLp);
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(dp(14), dp(12), dp(14), dp(12));
        footer.setBackground(theme.rounded(this, theme.surfaceAlt, 14));

        footer.addView(buildHeroFooterCol("Mobile", fmt(stats.todayMobile), theme.mobile),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View vDiv = new View(this);
        vDiv.setBackgroundColor(theme.border);
        LinearLayout.LayoutParams vdLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(32));
        vdLp.gravity = Gravity.CENTER_VERTICAL;
        vdLp.leftMargin = dp(8);
        vdLp.rightMargin = dp(8);
        footer.addView(vDiv, vdLp);
        footer.addView(buildHeroFooterCol("Wi-Fi", fmt(stats.todayWifi), theme.wifi),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View vDiv2 = new View(this);
        vDiv2.setBackgroundColor(theme.border);
        footer.addView(vDiv2, new LinearLayout.LayoutParams(vdLp));
        footer.addView(buildHeroFooterCol("Combined", fmt(stats.todayMobile + stats.todayWifi), theme.textPrimary),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(footer);
        return card;
    }

    private LinearLayout buildHeroFooterCol(String label, String value, int dotColor) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout lblRow = new LinearLayout(this);
        lblRow.setOrientation(LinearLayout.HORIZONTAL);
        lblRow.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        dot.setBackground(theme.circle(dotColor));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dLp.rightMargin = dp(5);
        lblRow.addView(dot, dLp);
        TextView lbl = new TextView(this);
        lbl.setText(label);
        Theme.styleText(lbl, 11.5f, theme.textSecondary, Theme.FONT_MEDIUM, false);
        lblRow.addView(lbl);
        col.addView(lblRow, wrapCentered());

        TextView val = new TextView(this);
        val.setText(value);
        val.setGravity(Gravity.CENTER);
        val.setPadding(0, dp(3), 0, 0);
        Theme.styleText(val, 14f, theme.textPrimary, Theme.FONT_BOLD, true);
        col.addView(val, wrapCentered());
        return col;
    }

    private View buildPlanCard() {
        if (planStatus == null || !planStatus.config.enabled) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            row.setBackground(theme.rippleSurface(this, theme.surface, theme.border, 16));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showPlanDialog(); }
            });
            FrameLayout icWrap = new FrameLayout(this);
            icWrap.setBackground(theme.circle(theme.wifiSoft));
            icWrap.addView(Icons.icon(this, R.drawable.ic_cycle, theme.wifi, 16),
                    new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(32), dp(32));
            ilp.rightMargin = dp(10);
            row.addView(icWrap, ilp);

            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText("Track a recharge / plan cycle");
            Theme.styleText(t, 13.5f, theme.textPrimary, Theme.FONT_BOLD, false);
            TextView s = new TextView(this);
            s.setText("e.g., 42 GB / 28 days • Shows remaining GB & safe daily pace");
            Theme.styleText(s, 11.5f, theme.textSecondary, Theme.FONT_REGULAR, false);
            tx.addView(t);
            tx.addView(s);
            row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(Icons.icon(this, R.drawable.ic_chevron_right, theme.textMuted, 18));
            return row;
        }

        LinearLayout card = makeCard(18, 15);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView lbl = new TextView(this);
        lbl.setText("PLAN CYCLE • " + planStatus.config.startKey + " → " + planStatus.endKey);
        lbl.setLetterSpacing(0.04f);
        Theme.styleText(lbl, 10.2f, theme.textMuted, Theme.FONT_BOLD, true);
        head.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView edit = new TextView(this);
        edit.setText("Edit");
        edit.setPadding(dp(10), dp(3), dp(10), dp(3));
        edit.setBackground(theme.rounded(this, theme.mobileSoft, 14));
        Theme.styleText(edit, 11f, theme.mobile, Theme.FONT_BOLD, false);
        edit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPlanDialog(); }
        });
        head.addView(edit);
        card.addView(head);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.HORIZONTAL);
        main.setGravity(Gravity.CENTER_VERTICAL);
        TextView used = new TextView(this);
        used.setText(fmt(planStatus.usedBytes) + " / " + fmt(planStatus.config.totalBytes));
        Theme.styleText(used, 16.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        main.addView(used, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean over = planStatus.remainingBytes < 0L;
        TextView daysBadge = new TextView(this);
        daysBadge.setText(planStatus.daysLeft + "d left");
        daysBadge.setPadding(dp(9), dp(3), dp(9), dp(3));
        daysBadge.setBackground(theme.rounded(this, over ? theme.dangerSoft : theme.wifiSoft, 14));
        Theme.styleText(daysBadge, 11.5f, over ? theme.danger : theme.wifi, Theme.FONT_BOLD, true);
        main.addView(daysBadge);
        card.addView(main, matchWrapMarginTop(8));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(theme.rounded(this, theme.trackBg, 5));
        bar.setClipToOutline(true);
        float frac = Math.max(0.01f, Math.min(1f, planStatus.usedBytes / (float) Math.max(1L, planStatus.config.totalBytes)));
        View fill = new View(this);
        fill.setBackground(theme.rounded(this, over ? theme.danger : (frac >= 0.85f ? theme.warning : theme.mobile), 5));
        bar.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, frac));
        if (1f - frac > 0.005f) bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f - frac));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        bLp.topMargin = dp(8);
        card.addView(bar, bLp);

        TextView sub = new TextView(this);
        if (over) {
            sub.setText(fmt(-planStatus.remainingBytes) + " over pack limit");
        } else {
            sub.setText(fmt(planStatus.remainingBytes) + " left  •  Safe budget: " + fmt(planStatus.safePerDayBytes) + "/day");
        }
        Theme.styleText(sub, 12f, over ? theme.danger : theme.textSecondary, Theme.FONT_MEDIUM, true);
        card.addView(sub, matchWrapMarginTop(7));
        return card;
    }

    private View buildRangeSummaryCard() {
        LinearLayout card = makeCard(18, 14);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView t = new TextView(this);
        t.setText(rangeStats.range.label + " Summary");
        Theme.styleText(t, 14f, theme.textPrimary, Theme.FONT_BOLD, false);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (rangeStats.hasPriorData) {
            int d = rangeStats.deltaPercent();
            String txt = d == 0 ? "Same vs prior" : ((d > 0 ? "↑ +" : "↓ ") + d + "% vs prior");
            int fg = d > 0 ? theme.danger : theme.success;
            int bg = d > 0 ? theme.dangerSoft : theme.successSoft;
            TextView pill = new TextView(this);
            pill.setText(txt);
            pill.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
            pill.setBackground(theme.rounded(this, bg, 14));
            Theme.styleText(pill, 11f, fg, Theme.FONT_BOLD, true);
            head.addView(pill);
        }
        card.addView(head);

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        grid.addView(buildSummaryStat(fmt(rangeStats.mobileBytes), "Mobile"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        grid.addView(buildSummaryStat(fmt(rangeStats.wifiBytes), "Wi-Fi"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        grid.addView(buildSummaryStat(fmt(rangeStats.avgMobilePerDay), "Avg/day"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        grid.addView(buildSummaryStat(rangeStats.underDays + "/" + (rangeStats.underDays + rangeStats.overDays), "OK days"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(grid, matchWrapMarginTop(10));

        // Quick PDF report trigger
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        View pdfChip = makeSmallActionChip("Export PDF", R.drawable.ic_pdf, theme.mobile, theme.mobileSoft, new View.OnClickListener() {
            @Override public void onClick(View v) { launchCreatePdf(); }
        });
        actions.addView(pdfChip);
        addGapW(actions, 8);
        View dateChip = makeSmallActionChip(
                rangeStats.range.fromKey + " → " + rangeStats.range.toKey,
                0, theme.textSecondary, theme.surfaceAlt,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { showCustomDateRangePicker(); }
                });
        actions.addView(dateChip);
        card.addView(actions, matchWrapMarginTop(10));
        return card;
    }

    private View makeSmallActionChip(String label, int iconRes, int fg, int bg, View.OnClickListener click) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), dp(5.5f), dp(10), dp(5.5f));
        chip.setBackground(theme.rounded(this, bg, 12));
        chip.setOnClickListener(click);
        if (iconRes != 0) {
            ImageView ic = Icons.icon(this, iconRes, fg, 13);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(13), dp(13));
            ilp.rightMargin = dp(5);
            chip.addView(ic, ilp);
        }
        TextView tv = new TextView(this);
        tv.setText(label);
        Theme.styleText(tv, 11.2f, fg, Theme.FONT_BOLD, true);
        chip.addView(tv);
        return chip;
    }

    private View buildHotspotSplitCard() {
        long hotspotM = 0L, hotspotW = 0L, appsM = 0L, appsW = 0L;
        for (DataRepository.AppUsage a : rangeApps) {
            if (a.isTethering) {
                hotspotM += a.mobileBytes;
                hotspotW += a.wifiBytes;
            } else {
                appsM += a.mobileBytes;
                appsW += a.wifiBytes;
            }
        }
        long hotspotTot = hotspotM + hotspotW;
        long appsTot = appsM + appsW;
        long sum = hotspotTot + appsTot;
        if (hotspotTot <= 0L || sum <= 0L) return null;

        LinearLayout card = makeCard(18, 14);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText("Hotspot vs Your Apps");
        Theme.styleText(t, 14.5f, theme.textPrimary, Theme.FONT_BOLD, false);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pct = new TextView(this);
        pct.setText(Math.round(hotspotTot * 100f / sum) + "% hotspot");
        Theme.styleText(pct, 11.5f, theme.warning, Theme.FONT_BOLD, true);
        head.addView(pct);
        card.addView(head);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(theme.rounded(this, theme.trackBg, 5));
        bar.setClipToOutline(true);
        float hFrac = Math.max(0.02f, hotspotTot / (float) sum);
        float aFrac = Math.max(0.02f, appsTot / (float) sum);
        View hv = new View(this);
        hv.setBackgroundColor(theme.warning);
        bar.addView(hv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, hFrac));
        View av = new View(this);
        av.setBackgroundColor(theme.mobile);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, aFrac);
        alp.leftMargin = dp(2);
        bar.addView(av, alp);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        bLp.topMargin = dp(9);
        card.addView(bar, bLp);

        LinearLayout legend = new LinearLayout(this);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        addLegendItem(legend, theme.warning, "Hotspot: " + fmt(hotspotTot));
        addLegendItem(legend, theme.mobile, "Your apps: " + fmt(appsTot));
        card.addView(legend, matchWrapMarginTop(9));
        return card;
    }

    private View buildRecordsCard() {
        LinearLayout card = makeCard(18, 14);
        TextView title = new TextView(this);
        title.setText("RECORDS & PATTERNS (" + rangeStats.range.label.toUpperCase(Locale.US) + ")");
        title.setLetterSpacing(0.06f);
        Theme.styleText(title, 10.2f, theme.textMuted, Theme.FONT_BOLD, false);
        card.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(buildSummaryStat(
                fmt(rangeStats.peakDay.mobileBytes),
                "Peak • " + shortDateFmt.format(new Date(rangeStats.peakDay.millis))),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(buildSummaryStat(
                rangeStats.lowActiveDay != null ? fmt(rangeStats.lowActiveDay.mobileBytes) : "—",
                rangeStats.lowActiveDay != null
                        ? "Low • " + shortDateFmt.format(new Date(rangeStats.lowActiveDay.millis))
                        : "Lowest"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(buildSummaryStat(fmt(rangeStats.weekdayAvg), "Weekday avg"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(buildSummaryStat(fmt(rangeStats.weekendAvg), "Weekend avg"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row, matchWrapMarginTop(10));
        return card;
    }

    private View buildMetricCard(String label, String value, String sub, int accent, int soft, int iconRes) {
        LinearLayout card = makeCard(18, 14);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setLetterSpacing(0.06f);
        Theme.styleText(lbl, 10.5f, theme.textMuted, Theme.FONT_BOLD, false);
        top.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout icWrap = new FrameLayout(this);
        icWrap.setBackground(theme.circle(soft));
        icWrap.addView(Icons.icon(this, iconRes, accent, 14),
                new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        top.addView(icWrap, new LinearLayout.LayoutParams(dp(26), dp(26)));
        card.addView(top);

        TextView val = new TextView(this);
        val.setText(value);
        val.setPadding(0, dp(8), 0, dp(2));
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(val, 19.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        card.addView(val);

        TextView s = new TextView(this);
        s.setText(sub);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(s, 11.5f, theme.textSecondary, Theme.FONT_MEDIUM, false);
        card.addView(s);
        return card;
    }

    private View buildChartCard(boolean animate) {
        LinearLayout card = makeCard(20, 16);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Usage Trend");
        Theme.styleText(title, 16, theme.textPrimary, Theme.FONT_BOLD, false);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout rangeGroup = new LinearLayout(this);
        rangeGroup.setOrientation(LinearLayout.HORIZONTAL);
        rangeGroup.setPadding(dp(3), dp(3), dp(3), dp(3));
        rangeGroup.setBackground(theme.rounded(this, theme.surfaceAlt, 10));
        head.addView(rangeGroup);
        card.addView(head);

        final TextView inspector = new TextView(this);
        inspector.setPadding(dp(11), dp(7), dp(11), dp(7));
        inspector.setBackground(theme.rounded(this, theme.surfaceAlt, 10));
        Theme.styleText(inspector, 12f, theme.textSecondary, Theme.FONT_MEDIUM, true);
        card.addView(inspector, matchWrapMarginTop(10));

        final BarChartView chart = new BarChartView(this, theme);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(176));
        cLp.topMargin = dp(8);
        card.addView(chart, cLp);

        final LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(modeRow, matchWrapMarginTop(10));

        final Runnable[] refreshChartRef = new Runnable[1];
        chart.setOnDaySelectedListener(new BarChartView.OnDaySelectedListener() {
            @Override public void onDaySelected(DataRepository.DayEntry entry, int index) {
                inspector.setText(formatInspector(entry));
            }
        });

        refreshChartRef[0] = new Runnable() {
            @Override public void run() {
                List<DataRepository.DayEntry> recent = repo.getRecentDays(chartDays);
                chart.setData(theme, recent, stats.limitBytes, chartMode, true);
                if (!recent.isEmpty()) inspector.setText(formatInspector(recent.get(recent.size() - 1)));
                rebuildChartRangeChips(rangeGroup, refreshChartRef[0]);
                rebuildModeChips(modeRow, refreshChartRef[0]);
            }
        };

        List<DataRepository.DayEntry> recent = repo.getRecentDays(chartDays);
        chart.setData(theme, recent, stats.limitBytes, chartMode, animate);
        if (!recent.isEmpty()) inspector.setText(formatInspector(recent.get(recent.size() - 1)));
        rebuildChartRangeChips(rangeGroup, refreshChartRef[0]);
        rebuildModeChips(modeRow, refreshChartRef[0]);
        return card;
    }

    private void rebuildChartRangeChips(LinearLayout group, final Runnable onChange) {
        group.removeAllViews();
        int[] options = {7, 14, 30};
        for (final int d : options) {
            boolean active = (chartDays == d);
            TextView tv = new TextView(this);
            tv.setText(d + "D");
            tv.setPadding(dp(10), dp(4), dp(10), dp(4));
            tv.setBackground(active ? theme.rounded(this, theme.surface, 7) : null);
            Theme.styleText(tv, 11.5f, active ? theme.textPrimary : theme.textMuted,
                    active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, true);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (chartDays != d) {
                        chartDays = d;
                        onChange.run();
                    }
                }
            });
            group.addView(tv);
        }
    }

    private void rebuildModeChips(LinearLayout row, final Runnable onChange) {
        row.removeAllViews();
        String[] labels = {"Mobile", "Wi-Fi", "Both"};
        int[] colors = {theme.mobile, theme.wifi, theme.textPrimary};
        int[] softs = {theme.mobileSoft, theme.wifiSoft, theme.surfaceHighlight};
        for (int i = 0; i < 3; i++) {
            final int mode = i;
            boolean active = (chartMode == mode);
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setBackground(active
                    ? theme.rounded(this, softs[i], 20)
                    : theme.roundedBorder(this, theme.surface, theme.border, 20, 1));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (chartMode != mode) {
                        chartMode = mode;
                        onChange.run();
                    }
                }
            });

            View dot = new View(this);
            dot.setBackground(theme.circle(active ? colors[i] : theme.textMuted));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
            dlp.rightMargin = dp(6);
            chip.addView(dot, dlp);

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            Theme.styleText(tv, 12f, active ? colors[i] : theme.textSecondary,
                    active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, false);
            chip.addView(tv);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(8);
            row.addView(chip, clp);
        }
    }

    private String formatInspector(DataRepository.DayEntry e) {
        String date = shortDateFmt.format(new Date(e.millis));
        String status = e.mobileBytes > stats.limitBytes ? " • Over limit" : " • Tap any bar";
        return date + "  —  M: " + fmt(e.mobileBytes) + "  •  W: " + fmt(e.wifiBytes) + status;
    }

    private View buildTopAppsPreviewCard() {
        LinearLayout card = makeCard(20, 16);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Top Apps • " + activeRange.label);
        Theme.styleText(title, 15.5f, theme.textPrimary, Theme.FONT_BOLD, false);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout seeAll = new LinearLayout(this);
        seeAll.setOrientation(LinearLayout.HORIZONTAL);
        seeAll.setGravity(Gravity.CENTER_VERTICAL);
        seeAll.setPadding(dp(8), dp(4), dp(4), dp(4));
        seeAll.setBackground(theme.rippleBorderless(this, 8));
        seeAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                currentTab = TAB_APPS;
                updateNavSelection();
                renderCurrentTab(true);
            }
        });
        TextView sa = new TextView(this);
        sa.setText("See all");
        Theme.styleText(sa, 12.5f, theme.mobile, Theme.FONT_BOLD, false);
        seeAll.addView(sa);
        seeAll.addView(Icons.icon(this, R.drawable.ic_chevron_right, theme.mobile, 15));
        head.addView(seeAll);
        card.addView(head);

        if (rangeApps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No per-app network activity recorded for this range.");
            empty.setPadding(0, dp(12), 0, dp(4));
            Theme.styleText(empty, 13, theme.textSecondary, Theme.FONT_REGULAR, false);
            card.addView(empty);
            return card;
        }

        long maxTotal = Math.max(1L, rangeApps.get(0).totalBytes());
        long sumAll = 0L;
        for (DataRepository.AppUsage a : rangeApps) sumAll += a.totalBytes();
        int limit = Math.min(3, rangeApps.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) addDivider(card, 10, 10);
            else card.addView(new View(this), new LinearLayout.LayoutParams(1, dp(12)));
            card.addView(buildAppRow(rangeApps.get(i), maxTotal, Math.max(1L, sumAll), 0));
        }
        return card;
    }

    // ==================== TAB 2: APPS ====================
    private View buildAppsTab() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(28));

        // 1. Period Chip Strip (incl. Custom From → To)
        root.addView(buildPeriodChipStrip());

        // 2. Network filter pills + Hide system/hotspot toggle
        HorizontalScrollView fhsv = new HorizontalScrollView(this);
        fhsv.setHorizontalScrollBarEnabled(false);
        final LinearLayout netRow = new LinearLayout(this);
        netRow.setOrientation(LinearLayout.HORIZONTAL);
        fhsv.addView(netRow);
        root.addView(fhsv, matchWrapMarginTop(10));

        // 3. Search input
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setPadding(dp(12), dp(2), dp(8), dp(2));
        searchWrap.setBackground(theme.roundedBorder(this, theme.surface, theme.border, 14, 1));
        ImageView sIc = Icons.icon(this, R.drawable.ic_search, theme.textMuted, 17);
        LinearLayout.LayoutParams sIcLp = new LinearLayout.LayoutParams(dp(17), dp(17));
        sIcLp.rightMargin = dp(8);
        searchWrap.addView(sIc, sIcLp);

        final EditText search = new EditText(this);
        search.setHint("Search apps…");
        search.setHintTextColor(theme.textMuted);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setText(appsQuery);
        search.setPadding(0, dp(9), 0, dp(9));
        Theme.styleText(search, 14, theme.textPrimary, Theme.FONT_REGULAR, false);
        searchWrap.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ImageView clearBtn = Icons.icon(this, R.drawable.ic_close, theme.textMuted, 17);
        clearBtn.setPadding(dp(6), dp(6), dp(6), dp(6));
        clearBtn.setVisibility(appsQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { search.setText(""); }
        });
        searchWrap.addView(clearBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));
        root.addView(searchWrap, matchWrapMarginTop(10));

        // 4. Summary banner
        LinearLayout banner = makeCard(18, 14);
        appsSummaryText = new TextView(this);
        Theme.styleText(appsSummaryText, 13.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        banner.addView(appsSummaryText);
        appsProportionBar = new LinearLayout(this);
        appsProportionBar.setOrientation(LinearLayout.HORIZONTAL);
        appsProportionBar.setBackground(theme.rounded(this, theme.trackBg, 5));
        appsProportionBar.setClipToOutline(true);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        pbLp.topMargin = dp(10);
        banner.addView(appsProportionBar, pbLp);
        TextView hint = new TextView(this);
        hint.setText("Tap any app to view its daily trend chart");
        Theme.styleText(hint, 11f, theme.textMuted, Theme.FONT_MEDIUM, false);
        banner.addView(hint, matchWrapMarginTop(8));
        root.addView(banner, matchWrapMarginTop(12));

        // 5. App list card
        appsListContainer = makeCard(20, 14);
        root.addView(appsListContainer, matchWrapMarginTop(12));

        final Runnable rebuildFilters = new Runnable() {
            @Override public void run() {
                buildAppNetButtons(netRow, this);
                populateAppsList();
            }
        };

        buildAppNetButtons(netRow, rebuildFilters);
        populateAppsList();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                appsQuery = s == null ? "" : s.toString();
                clearBtn.setVisibility(appsQuery.isEmpty() ? View.GONE : View.VISIBLE);
                populateAppsList();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        sv.addView(root);
        return sv;
    }

    private void buildAppNetButtons(final LinearLayout row, final Runnable onUiRefresh) {
        row.removeAllViews();
        String[] labels = {"All traffic", "Mobile only", "Wi-Fi only"};
        int[] accents = {theme.textPrimary, theme.mobile, theme.wifi};
        int[] softs = {theme.surfaceHighlight, theme.mobileSoft, theme.wifiSoft};
        for (int i = 0; i < 3; i++) {
            final int f = i;
            TextView tv = makeFilterChip(labels[i], appsNetFilter == f, accents[i], softs[i], new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (appsNetFilter != f) {
                        appsNetFilter = f;
                        onUiRefresh.run();
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(7);
            row.addView(tv, lp);
        }

        // Toggle to hide Hotspot / System services
        TextView hideSys = makeFilterChip(
                hideSystemApps ? "✓ Apps only" : "Hide system/hotspot",
                hideSystemApps, theme.warning, theme.warningSoft,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        hideSystemApps = !hideSystemApps;
                        onUiRefresh.run();
                    }
                });
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.leftMargin = dp(7);
        row.addView(hideSys, hLp);
    }

    private void populateAppsList() {
        if (appsListContainer == null || appsSummaryText == null) return;
        appsListContainer.removeAllViews();
        appsProportionBar.removeAllViews();

        String q = appsQuery.trim().toLowerCase(Locale.US);
        List<DataRepository.AppUsage> display = new ArrayList<DataRepository.AppUsage>();
        long totalSum = 0L;
        for (DataRepository.AppUsage a : rangeApps) {
            if (hideSystemApps && (a.isSystem || a.isTethering)) continue;
            long b = a.bytesFor(appsNetFilter);
            if (b <= 0L) continue;
            if (!q.isEmpty() && !a.name.toLowerCase(Locale.US).contains(q)) continue;
            display.add(a);
            totalSum += b;
        }
        Collections.sort(display, new Comparator<DataRepository.AppUsage>() {
            @Override public int compare(DataRepository.AppUsage a, DataRepository.AppUsage b) {
                return Long.compare(b.bytesFor(appsNetFilter), a.bytesFor(appsNetFilter));
            }
        });

        String netLabel = appsNetFilter == 1 ? "mobile" : (appsNetFilter == 2 ? "Wi-Fi" : "total");
        appsSummaryText.setText(display.size() + " apps  •  " + fmt(totalSum) + " " + netLabel
                + "  (" + activeRange.label + ")");

        if (totalSum > 0) {
            int[] sliceColors = {theme.mobile, theme.wifi, 0xFF8B5CF6, theme.warning, 0xFFEC4899, theme.textMuted};
            int slices = Math.min(5, display.size());
            long used = 0L;
            for (int i = 0; i < slices; i++) {
                long b = display.get(i).bytesFor(appsNetFilter);
                used += b;
                View seg = new View(this);
                seg.setBackgroundColor(sliceColors[i]);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(0.02f, b / (float) totalSum));
                if (i > 0) slp.leftMargin = dp(2);
                appsProportionBar.addView(seg, slp);
            }
            if (totalSum > used) {
                View rest = new View(this);
                rest.setBackgroundColor(theme.textMuted);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, (totalSum - used) / (float) totalSum);
                rlp.leftMargin = dp(2);
                appsProportionBar.addView(rest, rlp);
            }
        }

        if (display.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(q.isEmpty() ? "No app data recorded for this period." : "No apps match \"" + appsQuery + "\".");
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(24), dp(12), dp(24));
            Theme.styleText(empty, 13.5f, theme.textSecondary, Theme.FONT_REGULAR, false);
            appsListContainer.addView(empty);
            return;
        }

        long maxVal = Math.max(1L, display.get(0).bytesFor(appsNetFilter));
        int cap = Math.min(50, display.size());
        for (int i = 0; i < cap; i++) {
            if (i > 0) addDivider(appsListContainer, 9, 9);
            appsListContainer.addView(buildAppRow(display.get(i), maxVal, Math.max(1L, totalSum), appsNetFilter));
        }
    }

    private View buildAppRow(final DataRepository.AppUsage a, long maxVal, final long sumTotal, int filterMode) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(3), dp(2), dp(3));
        row.setBackground(theme.rippleBorderless(this, 10));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showAppDetailDialog(a, sumTotal);
            }
        });

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(a.icon != null ? a.icon : Icons.letterAvatar(this, a.name, a.uid));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        icLp.rightMargin = dp(12);
        row.addView(icon, icLp);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topLine = new LinearLayout(this);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(a.name);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(name, 14f, theme.textPrimary, Theme.FONT_BOLD, false);
        topLine.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        long primaryBytes = a.bytesFor(filterMode);
        TextView total = new TextView(this);
        total.setText(fmt(primaryBytes));
        Theme.styleText(total, 13.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        LinearLayout.LayoutParams totLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        totLp.leftMargin = dp(8);
        topLine.addView(total, totLp);
        mid.addView(topLine);

        LinearLayout barTrack = new LinearLayout(this);
        barTrack.setOrientation(LinearLayout.HORIZONTAL);
        barTrack.setBackground(theme.rounded(this, theme.trackBg, 4));
        barTrack.setClipToOutline(true);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        btLp.topMargin = dp(6);
        btLp.bottomMargin = dp(4);

        float frac = Math.max(0.03f, Math.min(1f, primaryBytes / (float) Math.max(1L, maxVal)));
        if (filterMode == 0 && primaryBytes > 0) {
            float mPart = frac * (a.mobileBytes / (float) primaryBytes);
            float wPart = frac * (a.wifiBytes / (float) primaryBytes);
            if (mPart > 0.005f) {
                View mv = new View(this);
                mv.setBackgroundColor(theme.mobile);
                barTrack.addView(mv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, mPart));
            }
            if (wPart > 0.005f) {
                View wv = new View(this);
                wv.setBackgroundColor(theme.wifi);
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wPart);
                if (mPart > 0.005f) wlp.leftMargin = dp(1);
                barTrack.addView(wv, wlp);
            }
            float rem = Math.max(0f, 1f - mPart - wPart);
            if (rem > 0.005f) barTrack.addView(new View(this), new LinearLayout.LayoutParams(0, 1, rem));
        } else {
            View fv = new View(this);
            fv.setBackgroundColor(filterMode == 2 ? theme.wifi : theme.mobile);
            barTrack.addView(fv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, frac));
            float rem = Math.max(0f, 1f - frac);
            if (rem > 0.005f) barTrack.addView(new View(this), new LinearLayout.LayoutParams(0, 1, rem));
        }
        mid.addView(barTrack, btLp);

        int pctShare = Math.round(primaryBytes * 100f / Math.max(1L, sumTotal));
        TextView sub = new TextView(this);
        sub.setText(pctShare + "% share  •  M: " + fmt(a.mobileBytes) + "  •  W: " + fmt(a.wifiBytes));
        Theme.styleText(sub, 11.2f, theme.textMuted, Theme.FONT_MEDIUM, true);
        mid.addView(sub);

        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    // ==================== TAB 3: DIARY (HISTORY, PDF, BACKUP & SETTINGS) ====================
    private View buildDiaryTab() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(28));

        // 1. Lifetime Summary Card
        LinearLayout sumCard = makeCard(20, 16);
        TextView sumTitle = new TextView(this);
        sumTitle.setText("DIARY SUMMARY");
        sumTitle.setLetterSpacing(0.08f);
        Theme.styleText(sumTitle, 11f, theme.textMuted, Theme.FONT_BOLD, false);
        sumCard.addView(sumTitle);

        LinearLayout sumGrid = new LinearLayout(this);
        sumGrid.setOrientation(LinearLayout.HORIZONTAL);
        int underPct = stats.recordedDays > 0 ? Math.round(stats.daysUnderLimit * 100f / stats.recordedDays) : 100;
        sumGrid.addView(buildSummaryStat(String.valueOf(stats.recordedDays), "Days saved"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumGrid.addView(buildSummaryStat(underPct + "%", "Under limit"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumGrid.addView(buildSummaryStat(fmt(stats.totalRecordedMobile), "All mobile"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumGrid.addView(buildSummaryStat(fmt(stats.totalRecordedWifi), "All Wi-Fi"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumCard.addView(sumGrid, matchWrapMarginTop(12));
        root.addView(sumCard);

        // 2. 70-Day Adherence Heatmap Card
        LinearLayout heatCard = makeCard(20, 16);
        LinearLayout hHead = new LinearLayout(this);
        hHead.setOrientation(LinearLayout.HORIZONTAL);
        hHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView hTitle = new TextView(this);
        hTitle.setText("70-Day Adherence");
        Theme.styleText(hTitle, 16, theme.textPrimary, Theme.FONT_BOLD, false);
        hHead.addView(hTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hSub = new TextView(this);
        hSub.setText("Last 10 weeks");
        Theme.styleText(hSub, 11.5f, theme.textMuted, Theme.FONT_MEDIUM, false);
        hHead.addView(hSub);
        heatCard.addView(hHead);

        final TextView heatInfo = new TextView(this);
        heatInfo.setPadding(dp(11), dp(7), dp(11), dp(7));
        heatInfo.setBackground(theme.rounded(this, theme.surfaceAlt, 10));
        Theme.styleText(heatInfo, 12f, theme.textSecondary, Theme.FONT_MEDIUM, true);
        heatCard.addView(heatInfo, matchWrapMarginTop(10));

        List<DataRepository.DayEntry> last70 = repo.getRecentDays(70);
        UsageHeatmapView heat = new UsageHeatmapView(this, theme);
        heat.setData(theme, last70, stats.limitBytes);
        if (!last70.isEmpty()) heatInfo.setText(formatHeatInfo(last70.get(last70.size() - 1)));
        heat.setOnCellClickListener(new UsageHeatmapView.OnCellClickListener() {
            @Override public void onCellSelected(DataRepository.DayEntry entry) {
                heatInfo.setText(formatHeatInfo(entry));
            }
        });
        LinearLayout.LayoutParams heatLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heatLp.topMargin = dp(12);
        heatCard.addView(heat, heatLp);

        LinearLayout legend = new LinearLayout(this);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setGravity(Gravity.CENTER_VERTICAL);
        addLegendItem(legend, theme.heatEmpty, "None");
        addLegendItem(legend, theme.success, "Light");
        addLegendItem(legend, theme.mobile, "Mid");
        addLegendItem(legend, theme.warning, "Near");
        addLegendItem(legend, theme.danger, "Over");
        heatCard.addView(legend, matchWrapMarginTop(12));
        root.addView(heatCard, matchWrapMarginTop(12));

        // 3. Reports, Backup & Restore Card
        LinearLayout expCard = makeCard(20, 16);
        TextView expTitle = new TextView(this);
        expTitle.setText("Reports & Backup");
        Theme.styleText(expTitle, 16, theme.textPrimary, Theme.FONT_BOLD, false);
        expCard.addView(expTitle);

        TextView expSub = new TextView(this);
        expSub.setText("Export a print-ready PDF report for " + activeRange.label + ", or save/restore a full lossless backup anytime.");
        expSub.setPadding(0, dp(3), 0, 0);
        Theme.styleText(expSub, 12f, theme.textSecondary, Theme.FONT_REGULAR, false);
        expCard.addView(expSub);

        // Primary PDF button
        expCard.addView(makeIconButton("Export PDF Report (" + activeRange.label + ")", R.drawable.ic_pdf, theme.mobile, 0xFFFFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { launchCreatePdf(); }
        }), buttonLpTop(12, 48));

        // Backup & Restore row
        LinearLayout brRow = new LinearLayout(this);
        brRow.setOrientation(LinearLayout.HORIZONTAL);
        brRow.addView(makeIconButton("Backup JSON", R.drawable.ic_share, theme.surfaceAlt, theme.textPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { launchBackupJson(); }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        addGapW(brRow, 10);
        brRow.addView(makeIconButton("Restore JSON", R.drawable.ic_restore, theme.wifiSoft, theme.wifi, new View.OnClickListener() {
            @Override public void onClick(View v) { launchRestoreJson(); }
        }), new LinearLayout.LayoutParams(0, dp(44), 1f));
        expCard.addView(brRow, matchWrapMarginTop(10));

        // CSV Export row
        LinearLayout csvRow = new LinearLayout(this);
        csvRow.setOrientation(LinearLayout.HORIZONTAL);
        csvRow.addView(makeIconButton("Save CSV", R.drawable.ic_diary, theme.surfaceAlt, theme.textPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { launchSaveCsv(); }
        }), new LinearLayout.LayoutParams(0, dp(42), 1f));
        addGapW(csvRow, 10);
        csvRow.addView(makeIconButton("Share CSV", R.drawable.ic_share, theme.surfaceAlt, theme.textPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                List<DataRepository.DayEntry> list = diaryFilterByRange
                        ? repo.getEntriesInRange(activeRange, true) : allHistory;
                String csv = repo.buildCsv(list);
                Intent share = new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Data Diary Export")
                        .putExtra(Intent.EXTRA_TEXT, csv);
                startActivity(Intent.createChooser(share, "Share Data Diary CSV"));
            }
        }), new LinearLayout.LayoutParams(0, dp(42), 1f));
        expCard.addView(csvRow, matchWrapMarginTop(10));

        LinearLayout priv = new LinearLayout(this);
        priv.setOrientation(LinearLayout.HORIZONTAL);
        priv.setGravity(Gravity.CENTER);
        ImageView sh = Icons.icon(this, R.drawable.ic_shield, theme.success, 14);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        shLp.rightMargin = dp(6);
        priv.addView(sh, shLp);
        TextView pv = new TextView(this);
        pv.setText("100% offline • No internet permission requested");
        Theme.styleText(pv, 11.5f, theme.textMuted, Theme.FONT_MEDIUM, false);
        priv.addView(pv);
        expCard.addView(priv, matchWrapMarginTop(12));
        root.addView(expCard, matchWrapMarginTop(12));

        // 4. Limits, Plan & Preferences Card
        LinearLayout ctrlCard = makeCard(20, 16);
        TextView ctrlTitle = new TextView(this);
        ctrlTitle.setText("Limits & Preferences");
        Theme.styleText(ctrlTitle, 16, theme.textPrimary, Theme.FONT_BOLD, false);
        ctrlCard.addView(ctrlTitle);

        ctrlCard.addView(makeSettingRow(
                "Daily mobile & Wi-Fi limits",
                "Mobile: " + fmt(stats.limitBytes) + "  •  Wi-Fi: "
                        + (stats.wifiLimitBytes > 0 ? fmt(stats.wifiLimitBytes) : "No cap"),
                "Edit",
                new View.OnClickListener() { @Override public void onClick(View v) { showLimitDialog(); } }
        ), matchWrapMarginTop(12));

        ctrlCard.addView(makeSettingRow(
                "Recharge / plan cycle",
                planStatus != null && planStatus.config.enabled
                        ? (fmt(planStatus.config.totalBytes) + " / " + planStatus.config.days + "d • " + planStatus.daysLeft + "d left")
                        : "Off — tap to configure",
                planStatus != null && planStatus.config.enabled ? "Edit" : "Set up",
                new View.OnClickListener() { @Override public void onClick(View v) { showPlanDialog(); } }
        ), matchWrapMarginTop(8));

        // Display unit selector
        ctrlCard.addView(makeChipPrefRow("Display unit",
                new String[]{"Auto", "MB", "GB"},
                new int[]{DataRepository.UNIT_AUTO, DataRepository.UNIT_MB, DataRepository.UNIT_GB},
                repo.getDisplayUnit(), theme.mobile, theme.mobileSoft,
                new IntChoice() {
                    @Override public void onPick(int v) {
                        repo.setDisplayUnit(v);
                        DataDiaryWidget.refreshAll(MainActivity.this);
                        renderCurrentTab(false);
                    }
                }), matchWrapMarginTop(12));

        // Warning % selector
        ctrlCard.addView(makeChipPrefRow("Alert color at",
                new String[]{"75%", "80%", "90%"},
                new int[]{75, 80, 90},
                repo.getWarnPercent(), theme.warning, theme.warningSoft,
                new IntChoice() {
                    @Override public void onPick(int v) {
                        repo.setWarnPercent(v);
                        renderCurrentTab(false);
                    }
                }), matchWrapMarginTop(10));

        // Retention selector
        ctrlCard.addView(makeChipPrefRow("Keep history",
                new String[]{"90d", "1y", "Forever"},
                new int[]{90, 365, 0},
                repo.getRetentionDays(), theme.wifi, theme.wifiSoft,
                new IntChoice() {
                    @Override public void onPick(int v) {
                        repo.setRetentionDays(v);
                        repo.pruneHistoryIfNeeded();
                        allHistory = repo.getAllHistoryDesc();
                        renderCurrentTab(false);
                    }
                }), matchWrapMarginTop(10));

        // Offline notifications toggle
        boolean alertsOn = repo.isAlertsEnabled() && UsageAlerts.hasPermission(this);
        ctrlCard.addView(makeSettingRow(
                "Offline threshold alerts",
                alertsOn ? "Notifies at " + repo.getWarnPercent() + "% and 100% on sync" : "Off — optional local alerts",
                alertsOn ? "On" : "Off",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (repo.isAlertsEnabled() && UsageAlerts.hasPermission(MainActivity.this)) {
                            repo.setAlertsEnabled(false);
                            renderCurrentTab(false);
                        } else if (Build.VERSION.SDK_INT >= 33 && !UsageAlerts.hasPermission(MainActivity.this)) {
                            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF_PERM);
                        } else {
                            repo.setAlertsEnabled(true);
                            if (stats != null) UsageAlerts.checkAndNotify(MainActivity.this, repo, stats);
                            Toast.makeText(MainActivity.this, "Offline threshold alerts enabled", Toast.LENGTH_SHORT).show();
                            renderCurrentTab(false);
                        }
                    }
                }
        ), matchWrapMarginTop(12));
        root.addView(ctrlCard, matchWrapMarginTop(12));

        // 5. History Header + Period Filter + Manual Add Button
        LinearLayout logHead = new LinearLayout(this);
        logHead.setOrientation(LinearLayout.HORIZONTAL);
        logHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView lhTitle = new TextView(this);
        lhTitle.setText("Daily Log");
        Theme.styleText(lhTitle, 17, theme.textPrimary, Theme.FONT_BOLD, false);
        logHead.addView(lhTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View addDayBtn = makeSmallActionChip("Add / Edit Day", R.drawable.ic_plus, theme.mobile, theme.mobileSoft,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showManualDayDialog(repo.day(0).getTimeInMillis());
                    }
                });
        logHead.addView(addDayBtn);
        root.addView(logHead, matchWrapMarginTop(18));

        // Filter chips: All history vs Selected period
        LinearLayout filtRow = new LinearLayout(this);
        filtRow.setOrientation(LinearLayout.HORIZONTAL);
        filtRow.addView(makeFilterChip("All history (" + allHistory.size() + ")", !diaryFilterByRange,
                theme.textPrimary, theme.surfaceHighlight, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        diaryFilterByRange = false;
                        renderCurrentTab(false);
                    }
                }));
        addGapW(filtRow, 8);
        filtRow.addView(makeFilterChip("Period: " + activeRange.label, diaryFilterByRange,
                theme.mobile, theme.mobileSoft, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        diaryFilterByRange = true;
                        renderCurrentTab(false);
                    }
                }));
        root.addView(filtRow, matchWrapMarginTop(8));

        if (diaryFilterByRange) {
            root.addView(buildPeriodChipStrip(), matchWrapMarginTop(8));
        }

        List<DataRepository.DayEntry> logList = diaryFilterByRange
                ? repo.getEntriesInRange(activeRange, true) : allHistory;

        Map<String, List<DataRepository.DayEntry>> grouped = new LinkedHashMap<String, List<DataRepository.DayEntry>>();
        for (DataRepository.DayEntry e : logList) {
            if (!e.hasRecord && e.totalBytes() == 0L && !e.isManual) continue;
            String mKey = e.millis > 0 ? monthHeaderFmt.format(new Date(e.millis)) : "Earlier";
            List<DataRepository.DayEntry> list = grouped.get(mKey);
            if (list == null) {
                list = new ArrayList<DataRepository.DayEntry>();
                grouped.put(mKey, list);
            }
            list.add(e);
        }

        if (grouped.isEmpty()) {
            LinearLayout emptyCard = makeCard(18, 20);
            TextView et = new TextView(this);
            et.setText("No daily entries for this filter.");
            et.setGravity(Gravity.CENTER);
            Theme.styleText(et, 14, theme.textSecondary, Theme.FONT_MEDIUM, false);
            emptyCard.addView(et);
            root.addView(emptyCard, matchWrapMarginTop(12));
        } else {
            for (Map.Entry<String, List<DataRepository.DayEntry>> grp : grouped.entrySet()) {
                long mSum = 0L, wSum = 0L, maxDay = 1L;
                for (DataRepository.DayEntry e : grp.getValue()) {
                    mSum += e.mobileBytes;
                    wSum += e.wifiBytes;
                    if (e.totalBytes() > maxDay) maxDay = e.totalBytes();
                }

                LinearLayout mHead = new LinearLayout(this);
                mHead.setOrientation(LinearLayout.HORIZONTAL);
                mHead.setGravity(Gravity.CENTER_VERTICAL);
                mHead.setPadding(dp(4), dp(14), dp(4), dp(6));
                TextView mt = new TextView(this);
                mt.setText(grp.getKey());
                Theme.styleText(mt, 14.5f, theme.textPrimary, Theme.FONT_BOLD, false);
                mHead.addView(mt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView ms = new TextView(this);
                ms.setText("M: " + fmt(mSum) + " • W: " + fmt(wSum));
                Theme.styleText(ms, 11.5f, theme.textMuted, Theme.FONT_MEDIUM, true);
                mHead.addView(ms);
                root.addView(mHead);

                LinearLayout mCard = makeCard(18, 12);
                List<DataRepository.DayEntry> items = grp.getValue();
                for (int i = 0; i < items.size(); i++) {
                    if (i > 0) addDivider(mCard, 8, 8);
                    mCard.addView(buildHistoryRow(items.get(i), maxDay));
                }
                root.addView(mCard);
            }
        }

        sv.addView(root);
        return sv;
    }

    private interface IntChoice {
        void onPick(int value);
    }

    private LinearLayout makeSettingRow(String title, String sub, String badge, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        row.setBackground(theme.rippleSurface(this, theme.surfaceAlt, 0, 14));
        row.setOnClickListener(click);

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView lt = new TextView(this);
        lt.setText(title);
        Theme.styleText(lt, 13.5f, theme.textPrimary, Theme.FONT_BOLD, false);
        TextView ls = new TextView(this);
        ls.setText(sub);
        Theme.styleText(ls, 11.8f, theme.textSecondary, Theme.FONT_MEDIUM, true);
        tx.addView(lt);
        tx.addView(ls);
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView b = new TextView(this);
        b.setText(badge);
        b.setPadding(dp(11), dp(5), dp(11), dp(5));
        b.setBackground(theme.rounded(this, theme.mobileSoft, 14));
        Theme.styleText(b, 11.8f, theme.mobile, Theme.FONT_BOLD, false);
        row.addView(b);
        return row;
    }

    private LinearLayout makeChipPrefRow(String label, String[] names, int[] values, int selected,
                                         int accent, int soft, final IntChoice onPick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView wt = new TextView(this);
        wt.setText(label);
        Theme.styleText(wt, 13f, theme.textSecondary, Theme.FONT_MEDIUM, false);
        row.addView(wt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < values.length; i++) {
            final int val = values[i];
            TextView chip = makeFilterChip(names[i], val == selected, accent, soft, new View.OnClickListener() {
                @Override public void onClick(View v) { onPick.onPick(val); }
            });
            chip.setPadding(dp(10), dp(4.5f), dp(10), dp(4.5f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            holder.addView(chip, lp);
        }
        row.addView(holder);
        return row;
    }

    private LinearLayout makeIconButton(String label, int iconRes, int bg, int fg, View.OnClickListener click) {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(theme.rippleSurface(this, bg, 0, 14));
        btn.setOnClickListener(click);
        ImageView ic = Icons.icon(this, iconRes, fg, 17);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(17), dp(17));
        ilp.rightMargin = dp(7);
        btn.addView(ic, ilp);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(tv, 13f, fg, Theme.FONT_BOLD, false);
        btn.addView(tv);
        return btn;
    }

    private LinearLayout buildSummaryStat(String val, String lbl) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView v = new TextView(this);
        v.setText(val);
        v.setSingleLine(true);
        Theme.styleText(v, 14f, theme.textPrimary, Theme.FONT_BOLD, true);
        TextView l = new TextView(this);
        l.setText(lbl);
        l.setPadding(0, dp(2), 0, 0);
        Theme.styleText(l, 10.8f, theme.textMuted, Theme.FONT_MEDIUM, false);
        col.addView(v);
        col.addView(l);
        return col;
    }

    private String formatHeatInfo(DataRepository.DayEntry e) {
        String date = fullDateFmt.format(new Date(e.millis));
        if (!e.hasRecord || (e.totalBytes() == 0 && !e.isManual)) {
            return date + "  •  No data recorded";
        }
        String st = e.mobileBytes > stats.limitBytes ? "Over limit" : "Under limit";
        return date + "  •  M: " + fmt(e.mobileBytes) + "  •  W: " + fmt(e.wifiBytes)
                + (e.isManual ? " (Manual • " : " (") + st + ")";
    }

    private void addLegendItem(LinearLayout parent, int color, String label) {
        View sw = new View(this);
        sw.setBackground(theme.rounded(this, color, 3));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(11), dp(11));
        slp.rightMargin = dp(4);
        if (parent.getChildCount() > 0) slp.leftMargin = dp(12);
        parent.addView(sw, slp);
        TextView tv = new TextView(this);
        tv.setText(label);
        Theme.styleText(tv, 11f, theme.textMuted, Theme.FONT_MEDIUM, false);
        parent.addView(tv);
    }

    private View buildHistoryRow(final DataRepository.DayEntry e, long maxDay) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(2), dp(2), dp(2));
        row.setBackground(theme.rippleBorderless(this, 10));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showManualDayDialog(e.millis > 0 ? e.millis : repo.day(0).getTimeInMillis());
            }
        });

        LinearLayout badge = new LinearLayout(this);
        badge.setOrientation(LinearLayout.VERTICAL);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(theme.rounded(this, theme.surfaceAlt, 10));
        TextView dow = new TextView(this);
        dow.setText(e.millis > 0 ? dowShortFmt.format(new Date(e.millis)).toUpperCase(Locale.US) : "---");
        dow.setGravity(Gravity.CENTER);
        Theme.styleText(dow, 9.5f, theme.textMuted, Theme.FONT_BOLD, false);
        TextView dnum = new TextView(this);
        dnum.setText(e.millis > 0 ? dayNumFmt.format(new Date(e.millis)) : "--");
        dnum.setGravity(Gravity.CENTER);
        Theme.styleText(dnum, 14f, theme.textPrimary, Theme.FONT_BOLD, true);
        badge.addView(dow, wrapCentered());
        badge.addView(dnum, wrapCentered());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(42), dp(42));
        blp.rightMargin = dp(12);
        row.addView(badge, blp);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        boolean over = e.mobileBytes > stats.limitBytes;
        View dot = new View(this);
        dot.setBackground(theme.circle(over ? theme.danger : theme.success));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.rightMargin = dp(6);
        top.addView(dot, dlp);

        TextView mTxt = new TextView(this);
        mTxt.setText(fmt(e.mobileBytes));
        Theme.styleText(mTxt, 13.5f, over ? theme.danger : theme.textPrimary, Theme.FONT_BOLD, true);
        top.addView(mTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (e.isManual) {
            TextView mb = new TextView(this);
            mb.setText("MANUAL");
            mb.setPadding(dp(6), dp(1.5f), dp(6), dp(1.5f));
            mb.setBackground(theme.rounded(this, theme.surfaceHighlight, 8));
            Theme.styleText(mb, 8.8f, theme.mobile, Theme.FONT_BOLD, false);
            LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mbLp.rightMargin = dp(6);
            top.addView(mb, mbLp);
        }

        TextView wTxt = new TextView(this);
        wTxt.setText("Wi-Fi " + fmt(e.wifiBytes));
        Theme.styleText(wTxt, 12f, theme.wifi, Theme.FONT_MEDIUM, true);
        top.addView(wTxt);
        mid.addView(top);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(theme.rounded(this, theme.trackBg, 4));
        bar.setClipToOutline(true);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        barLp.topMargin = dp(6);
        float tot = Math.max(1f, (float) maxDay);
        float mf = Math.min(1f, e.mobileBytes / tot);
        float wf = Math.min(1f - mf, e.wifiBytes / tot);
        if (mf > 0.01f) {
            View mv = new View(this);
            mv.setBackgroundColor(over ? theme.danger : theme.mobile);
            bar.addView(mv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, mf));
        }
        if (wf > 0.01f) {
            View wv = new View(this);
            wv.setBackgroundColor(theme.wifi);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wf);
            if (mf > 0.01f) wlp.leftMargin = dp(1.5f);
            bar.addView(wv, wlp);
        }
        float rem = Math.max(0f, 1f - mf - wf);
        if (rem > 0.01f) bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, rem));
        mid.addView(bar, barLp);

        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    // ==================== PDF / JSON / CSV FILE PICKERS ====================
    private void launchCreatePdf() {
        String fname = "DataDiary_" + activeRange.fromKey + "_to_" + activeRange.toKey + ".pdf";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, fname);
        try {
            startActivityForResult(intent, REQ_CREATE_PDF);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_LONG).show();
        }
    }

    private void launchBackupJson() {
        String fname = "DataDiary_Backup_" + DataRepository.formatKey(System.currentTimeMillis()) + ".json";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, fname);
        try {
            startActivityForResult(intent, REQ_CREATE_JSON);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_LONG).show();
        }
    }

    private void launchRestoreJson() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_OPEN_JSON);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_LONG).show();
        }
    }

    private void launchSaveCsv() {
        String fname = "DataDiary_" + activeRange.fromKey + "_to_" + activeRange.toKey + ".csv";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/csv");
        intent.putExtra(Intent.EXTRA_TITLE, fname);
        try {
            startActivityForResult(intent, REQ_CREATE_CSV);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_LONG).show();
        }
    }

    private void exportPdfToUri(final Uri uri) {
        Toast.makeText(this, "Generating PDF report…", Toast.LENGTH_SHORT).show();
        final DataRepository.DateRange range = activeRange;
        final boolean excludeSys = hideSystemApps;
        executor.execute(new Runnable() {
            @Override public void run() {
                OutputStream os = null;
                try {
                    DataRepository.RangeStats rs = repo.computeRangeStats(range);
                    DataRepository.PlanStatus ps = repo.computePlanStatus();
                    List<DataRepository.DayEntry> entries = repo.getEntriesInRange(range, true);
                    List<DataRepository.AppUsage> apps = new ArrayList<DataRepository.AppUsage>();
                    for (DataRepository.AppUsage a : repo.queryAppUsage(range.fromMillis, range.toMillisInclusive)) {
                        if (excludeSys && (a.isSystem || a.isTethering)) continue;
                        apps.add(a);
                    }
                    os = getContentResolver().openOutputStream(uri);
                    if (os == null) throw new IllegalStateException("Could not open destination file");
                    PdfReportGenerator.generate(os, repo, rs, ps, entries, apps);

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone()) return;
                            showPdfDoneDialog(uri);
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone()) return;
                            Toast.makeText(MainActivity.this, "PDF export failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    if (os != null) {
                        try { os.close(); } catch (Throwable ignored) {}
                    }
                }
            }
        });
    }

    private void showPdfDoneDialog(final Uri uri) {
        final Dialog d = makeDialog();
        LinearLayout box = makeCard(24, 20);
        TextView t = new TextView(this);
        t.setText("PDF Report Saved");
        Theme.styleText(t, 18, theme.textPrimary, Theme.FONT_BOLD, false);
        box.addView(t);

        TextView s = new TextView(this);
        s.setText("Your formatted Data Diary report for " + activeRange.label + " is ready to open or share.");
        s.setPadding(0, dp(6), 0, dp(16));
        Theme.styleText(s, 13, theme.textSecondary, Theme.FONT_REGULAR, false);
        box.addView(s);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView done = makeSecondaryButton("Done", new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        btns.addView(done, new LinearLayout.LayoutParams(0, dp(44), 1f));
        addGapW(btns, 10);
        TextView open = makePrimaryButton("Open PDF", new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                try {
                    Intent view = new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/pdf")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(view);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "No PDF viewer installed", Toast.LENGTH_SHORT).show();
                }
            }
        });
        btns.addView(open, new LinearLayout.LayoutParams(0, dp(44), 1.3f));
        box.addView(btns);
        showDialog(d, box);
    }

    private void exportJsonToUri(final Uri uri) {
        executor.execute(new Runnable() {
            @Override public void run() {
                OutputStream os = null;
                try {
                    String json = repo.exportJson();
                    os = getContentResolver().openOutputStream(uri);
                    if (os == null) throw new IllegalStateException("Could not open file");
                    os.write(json.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) Toast.makeText(MainActivity.this, "Backup saved successfully", Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) Toast.makeText(MainActivity.this, "Backup failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    if (os != null) try { os.close(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private void exportCsvToUri(final Uri uri) {
        final List<DataRepository.DayEntry> list = diaryFilterByRange
                ? repo.getEntriesInRange(activeRange, true) : allHistory;
        executor.execute(new Runnable() {
            @Override public void run() {
                OutputStream os = null;
                try {
                    String csv = repo.buildCsv(list);
                    os = getContentResolver().openOutputStream(uri);
                    if (os == null) throw new IllegalStateException("Could not open file");
                    os.write(csv.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) Toast.makeText(MainActivity.this, "CSV saved successfully", Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) Toast.makeText(MainActivity.this, "CSV save failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    if (os != null) try { os.close(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private void readJsonForRestore(final Uri uri) {
        executor.execute(new Runnable() {
            @Override public void run() {
                InputStream is = null;
                try {
                    is = getContentResolver().openInputStream(uri);
                    if (is == null) throw new IllegalStateException("Could not read file");
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] tmp = new byte[4096];
                    int r;
                    while ((r = is.read(tmp)) != -1) buf.write(tmp, 0, r);
                    final String json = new String(buf.toByteArray(), StandardCharsets.UTF_8);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) showRestoreConfirmDialog(json);
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) Toast.makeText(MainActivity.this, "Could not read backup: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    if (is != null) try { is.close(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private void showRestoreConfirmDialog(final String json) {
        final Dialog d = makeDialog();
        LinearLayout box = makeCard(24, 20);
        TextView t = new TextView(this);
        t.setText("Restore Backup");
        Theme.styleText(t, 18, theme.textPrimary, Theme.FONT_BOLD, false);
        box.addView(t);

        TextView s = new TextView(this);
        s.setText("Merge keeps your current data and fills in missing/higher days. Replace clears existing history first.");
        s.setPadding(0, dp(6), 0, dp(16));
        Theme.styleText(s, 13, theme.textSecondary, Theme.FONT_REGULAR, false);
        box.addView(s);

        box.addView(makePrimaryButton("Merge Backup (Recommended)", new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); applyRestore(json, false); }
        }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        TextView rep = makeSecondaryButton("Replace All Existing Data", new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); applyRestore(json, true); }
        });
        rep.setTextColor(theme.danger);
        box.addView(rep, buttonLpTop(10, 44));

        TextView cancel = makeSecondaryButton("Cancel", new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(cancel, buttonLpTop(8, 42));
        showDialog(d, box);
    }

    private void applyRestore(final String json, final boolean replace) {
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final DataRepository.RestoreResult res = repo.importJson(json, replace);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone()) return;
                            theme = Theme.of(repo.isDarkTheme());
                            buildShell();
                            applySystemBars();
                            Toast.makeText(MainActivity.this,
                                    "Restored: " + res.daysAdded + " added, " + res.daysUpdated + " updated",
                                    Toast.LENGTH_LONG).show();
                            refreshAll(false);
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isGone()) Toast.makeText(MainActivity.this, "Restore failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        });
    }

    // ==================== DIALOGS: LIMIT (GB/MB DECIMAL), PLAN, APP DETAIL, MANUAL DAY ====================
    private void showLimitDialog() {
        final Dialog dialog = makeDialog();
        final boolean[] isGb = new boolean[]{repo.isLimitInputGb()};

        ScrollView sv = new ScrollView(this);
        LinearLayout box = makeCard(24, 20);

        TextView title = new TextView(this);
        title.setText("Daily Data Limits");
        Theme.styleText(title, 18, theme.textPrimary, Theme.FONT_BOLD, false);
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Choose GB or MB and enter any manual decimal value (e.g., 1.75 GB or 750 MB).");
        sub.setPadding(0, dp(4), 0, dp(12));
        Theme.styleText(sub, 12.5f, theme.textSecondary, Theme.FONT_REGULAR, false);
        box.addView(sub);

        // Unit toggle segmented bar
        final LinearLayout unitToggle = new LinearLayout(this);
        unitToggle.setOrientation(LinearLayout.HORIZONTAL);
        unitToggle.setPadding(dp(3), dp(3), dp(3), dp(3));
        unitToggle.setBackground(theme.rounded(this, theme.surfaceAlt, 12));
        box.addView(unitToggle);

        TextView mLbl = new TextView(this);
        mLbl.setText("Mobile daily limit");
        Theme.styleText(mLbl, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(mLbl, matchWrapMarginTop(12));

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setPadding(dp(14), dp(11), dp(14), dp(11));
        input.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(input, 17, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(input, matchWrapMarginTop(6));

        final TextView preview = new TextView(this);
        Theme.styleText(preview, 11.5f, theme.mobile, Theme.FONT_MEDIUM, true);
        box.addView(preview, matchWrapMarginTop(5));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        final LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(presets);
        box.addView(hsv, matchWrapMarginTop(10));

        TextView wLbl = new TextView(this);
        wLbl.setText("Wi-Fi daily cap (optional — 0 for no limit)");
        Theme.styleText(wLbl, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(wLbl, matchWrapMarginTop(14));

        final EditText wifiIn = new EditText(this);
        wifiIn.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        wifiIn.setPadding(dp(14), dp(11), dp(14), dp(11));
        wifiIn.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(wifiIn, 15.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(wifiIn, matchWrapMarginTop(6));

        final Runnable updatePreview = new Runnable() {
            @Override public void run() {
                long b = DataRepository.parseBytesFromInput(input.getText().toString(), isGb[0]);
                if (b > 0) {
                    String other = isGb[0]
                            ? String.format(Locale.US, "%.0f MB", b / (double) DataRepository.MB)
                            : String.format(Locale.US, "%.2f GB", b / (double) DataRepository.GB);
                    preview.setText("= " + other + " per day");
                    preview.setTextColor(theme.mobile);
                } else {
                    preview.setText("Enter a positive number");
                    preview.setTextColor(theme.danger);
                }
            }
        };

        final Runnable[] rebuildUnitUi = new Runnable[1];
        rebuildUnitUi[0] = new Runnable() {
            @Override public void run() {
                unitToggle.removeAllViews();
                String[] uLbls = {"Gigabytes (GB)", "Megabytes (MB)"};
                for (int i = 0; i < 2; i++) {
                    final boolean pickGb = (i == 0);
                    boolean active = isGb[0] == pickGb;
                    TextView tv = new TextView(MainActivity.this);
                    tv.setText(uLbls[i]);
                    tv.setGravity(Gravity.CENTER);
                    tv.setPadding(dp(8), dp(8), dp(8), dp(8));
                    tv.setBackground(active ? theme.rounded(MainActivity.this, theme.surface, 9) : null);
                    Theme.styleText(tv, 12.5f, active ? theme.textPrimary : theme.textSecondary,
                            active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, false);
                    tv.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (isGb[0] == pickGb) return;
                            long mBytes = DataRepository.parseBytesFromInput(input.getText().toString(), isGb[0]);
                            long wBytes = DataRepository.parseBytesFromInput(wifiIn.getText().toString(), isGb[0]);
                            isGb[0] = pickGb;
                            if (mBytes > 0) input.setText(formatEditable(mBytes, pickGb));
                            if (wBytes > 0) wifiIn.setText(formatEditable(wBytes, pickGb));
                            input.setSelection(input.getText().length());
                            rebuildUnitUi[0].run();
                        }
                    });
                    unitToggle.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }

                presets.removeAllViews();
                String[] pLbls = isGb[0]
                        ? new String[]{"0.5 GB", "1 GB", "1.5 GB", "2 GB", "2.5 GB", "3 GB", "5 GB", "10 GB"}
                        : new String[]{"250 MB", "500 MB", "750 MB", "1024 MB", "1536 MB", "2048 MB"};
                double[] pVals = isGb[0]
                        ? new double[]{0.5, 1, 1.5, 2, 2.5, 3, 5, 10}
                        : new double[]{250, 500, 750, 1024, 1536, 2048};
                for (int i = 0; i < pLbls.length; i++) {
                    final String valStr = (pVals[i] == Math.rint(pVals[i]))
                            ? String.valueOf((long) pVals[i]) : String.valueOf(pVals[i]);
                    TextView chip = new TextView(MainActivity.this);
                    chip.setText(pLbls[i]);
                    chip.setPadding(dp(11), dp(6.5f), dp(11), dp(6.5f));
                    chip.setBackground(theme.rounded(MainActivity.this, theme.mobileSoft, 16));
                    Theme.styleText(chip, 11.8f, theme.mobile, Theme.FONT_BOLD, true);
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            input.setText(valStr);
                            input.setSelection(input.getText().length());
                        }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) lp.leftMargin = dp(7);
                    presets.addView(chip, lp);
                }
                updatePreview.run();
            }
        };

        input.setText(formatEditable(repo.getLimitBytes(), isGb[0]));
        input.setSelection(input.getText().length());
        long curWifi = repo.getWifiLimitBytes();
        wifiIn.setText(curWifi > 0 ? formatEditable(curWifi, isGb[0]) : "0");
        rebuildUnitUi[0].run();

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updatePreview.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.addView(makeSecondaryButton("Cancel", new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        }), new LinearLayout.LayoutParams(0, dp(46), 1f));
        addGapW(btns, 10);
        btns.addView(makePrimaryButton("Save Limits", new View.OnClickListener() {
            @Override public void onClick(View v) {
                long mBytes = DataRepository.parseBytesFromInput(input.getText().toString(), isGb[0]);
                if (mBytes < 10L * DataRepository.MB || mBytes > 1000L * DataRepository.GB) {
                    Toast.makeText(MainActivity.this, "Enter a mobile limit between 10 MB and 1000 GB", Toast.LENGTH_SHORT).show();
                    return;
                }
                String wRaw = wifiIn.getText().toString().trim();
                long wBytes = 0L;
                if (!wRaw.isEmpty() && !"0".equals(wRaw) && !"0.0".equals(wRaw)) {
                    long parsed = DataRepository.parseBytesFromInput(wRaw, isGb[0]);
                    if (parsed < 0L) {
                        Toast.makeText(MainActivity.this, "Invalid Wi-Fi cap value", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    wBytes = parsed;
                }
                repo.setLimitInputGb(isGb[0]);
                repo.setLimitBytes(mBytes);
                repo.setWifiLimitBytes(wBytes);
                dialog.dismiss();
                DataDiaryWidget.refreshAll(MainActivity.this);
                if (permissionGranted) {
                    stats = repo.computeStats();
                    rangeStats = repo.computeRangeStats(activeRange);
                    renderCurrentTab(false);
                }
                Toast.makeText(MainActivity.this, "Saved: " + fmt(mBytes) + "/day", Toast.LENGTH_SHORT).show();
            }
        }), new LinearLayout.LayoutParams(0, dp(46), 1.3f));
        box.addView(btns, matchWrapMarginTop(16));

        sv.addView(box);
        showDialog(dialog, sv);
    }

    private void showPlanDialog() {
        final Dialog dialog = makeDialog();
        final DataRepository.PlanConfig cur = repo.getPlanConfig();
        final boolean[] enabled = new boolean[]{cur.enabled};
        final String[] startKey = new String[]{cur.startKey};

        LinearLayout box = makeCard(24, 20);
        TextView title = new TextView(this);
        title.setText("Recharge / Plan Cycle");
        Theme.styleText(title, 18, theme.textPrimary, Theme.FONT_BOLD, false);
        box.addView(title);

        final TextView toggleBtn = makeFilterChip(
                enabled[0] ? "✓ Plan tracking ON" : "Plan tracking OFF (tap to enable)",
                enabled[0], theme.success, theme.successSoft, null);
        toggleBtn.setGravity(Gravity.CENTER);
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                enabled[0] = !enabled[0];
                toggleBtn.setText(enabled[0] ? "✓ Plan tracking ON" : "Plan tracking OFF (tap to enable)");
                toggleBtn.setBackground(enabled[0]
                        ? theme.rounded(MainActivity.this, theme.successSoft, 14)
                        : theme.roundedBorder(MainActivity.this, theme.surfaceAlt, theme.border, 14, 1));
                toggleBtn.setTextColor(enabled[0] ? theme.success : theme.textSecondary);
            }
        });
        box.addView(toggleBtn, matchWrapMarginTop(12));

        TextView sLbl = new TextView(this);
        sLbl.setText("Start date");
        Theme.styleText(sLbl, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(sLbl, matchWrapMarginTop(12));

        final TextView startBtn = makeSecondaryButton(startKey[0], null);
        startBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                long ms = DataRepository.parseKeyMillis(startKey[0]);
                if (ms > 0) c.setTimeInMillis(ms);
                DatePickerDialog dpDlg = new DatePickerDialog(MainActivity.this, new DatePickerDialog.OnDateSetListener() {
                    @Override public void onDateSet(DatePicker view, int y, int m, int d) {
                        Calendar ch = Calendar.getInstance();
                        ch.set(y, m, d, 0, 0, 0);
                        startKey[0] = DataRepository.formatKey(ch.getTimeInMillis());
                        startBtn.setText(startKey[0]);
                    }
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
                dpDlg.show();
            }
        });
        box.addView(startBtn, buttonLpTop(6, 44));

        TextView dLbl = new TextView(this);
        dLbl.setText("Validity (days)");
        Theme.styleText(dLbl, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(dLbl, matchWrapMarginTop(12));

        final EditText daysIn = new EditText(this);
        daysIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        daysIn.setText(String.valueOf(cur.days));
        daysIn.setPadding(dp(12), dp(10), dp(12), dp(10));
        daysIn.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(daysIn, 15, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(daysIn, matchWrapMarginTop(6));

        LinearLayout vChips = new LinearLayout(this);
        vChips.setOrientation(LinearLayout.HORIZONTAL);
        int[] vOpts = {28, 30, 56, 84};
        for (int i = 0; i < vOpts.length; i++) {
            final int d = vOpts[i];
            TextView ch = makeFilterChip(d + "d", false, theme.mobile, theme.mobileSoft, new View.OnClickListener() {
                @Override public void onClick(View v) { daysIn.setText(String.valueOf(d)); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(7);
            vChips.addView(ch, lp);
        }
        box.addView(vChips, matchWrapMarginTop(8));

        TextView tLbl = new TextView(this);
        tLbl.setText("Total pack data (GB)");
        Theme.styleText(tLbl, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(tLbl, matchWrapMarginTop(12));

        final EditText totalGbIn = new EditText(this);
        totalGbIn.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        totalGbIn.setText(formatEditable(cur.totalBytes, true));
        totalGbIn.setPadding(dp(12), dp(10), dp(12), dp(10));
        totalGbIn.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(totalGbIn, 15, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(totalGbIn, matchWrapMarginTop(6));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.addView(makeSecondaryButton("Cancel", new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        }), new LinearLayout.LayoutParams(0, dp(46), 1f));
        addGapW(btns, 10);
        btns.addView(makePrimaryButton("Save Plan", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    int days = Integer.parseInt(daysIn.getText().toString().trim());
                    long totalBytes = DataRepository.parseBytesFromInput(totalGbIn.getText().toString(), true);
                    if (days < 1 || days > 366 || totalBytes < 10L * DataRepository.MB) {
                        Toast.makeText(MainActivity.this, "Check validity (1–366d) and pack GB", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    repo.setPlanConfig(new DataRepository.PlanConfig(enabled[0], startKey[0], days, totalBytes));
                    planStatus = repo.computePlanStatus();
                    if (!enabled[0] && activeRange.preset == DataRepository.PRESET_PLAN) {
                        activeRange = repo.buildPresetRange(DataRepository.PRESET_7D);
                        rangeStats = repo.computeRangeStats(activeRange);
                    }
                    dialog.dismiss();
                    renderCurrentTab(false);
                } catch (NumberFormatException ignored) {
                    Toast.makeText(MainActivity.this, "Enter valid numbers", Toast.LENGTH_SHORT).show();
                }
            }
        }), new LinearLayout.LayoutParams(0, dp(46), 1.3f));
        box.addView(btns, matchWrapMarginTop(16));
        showDialog(dialog, box);
    }

    private void showManualDayDialog(long initialMillis) {
        final Dialog dialog = makeDialog();
        final String[] keyRef = new String[]{DataRepository.formatKey(initialMillis)};
        final boolean[] isGb = new boolean[]{repo.isLimitInputGb()};

        LinearLayout box = makeCard(24, 20);
        TextView title = new TextView(this);
        title.setText("Add / Adjust Day");
        Theme.styleText(title, 18, theme.textPrimary, Theme.FONT_BOLD, false);
        box.addView(title);

        final TextView dateBtn = makeSecondaryButton(keyRef[0], null);
        final EditText mobIn = new EditText(this);
        final EditText wifiIn = new EditText(this);
        final TextView resetBtn = makeSecondaryButton("Reset Day to Auto Sync", null);

        final Runnable loadDayFields = new Runnable() {
            @Override public void run() {
                long[] v = repo.getDayBytes(keyRef[0]);
                mobIn.setText(formatEditable(v[0], isGb[0]));
                wifiIn.setText(formatEditable(v[1], isGb[0]));
                resetBtn.setVisibility(repo.isManualDay(keyRef[0]) ? View.VISIBLE : View.GONE);
            }
        };

        dateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                long ms = DataRepository.parseKeyMillis(keyRef[0]);
                if (ms > 0) c.setTimeInMillis(ms);
                DatePickerDialog dpDlg = new DatePickerDialog(MainActivity.this, new DatePickerDialog.OnDateSetListener() {
                    @Override public void onDateSet(DatePicker view, int y, int m, int d) {
                        Calendar ch = Calendar.getInstance();
                        ch.set(y, m, d, 0, 0, 0);
                        keyRef[0] = DataRepository.formatKey(ch.getTimeInMillis());
                        dateBtn.setText(keyRef[0]);
                        loadDayFields.run();
                    }
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
                dpDlg.getDatePicker().setMaxDate(System.currentTimeMillis());
                dpDlg.show();
            }
        });
        box.addView(dateBtn, buttonLpTop(10, 44));

        // Unit toggle
        final LinearLayout unitRow = new LinearLayout(this);
        unitRow.setOrientation(LinearLayout.HORIZONTAL);
        final Runnable[] refreshUnit = new Runnable[1];
        refreshUnit[0] = new Runnable() {
            @Override public void run() {
                unitRow.removeAllViews();
                unitRow.addView(makeFilterChip("GB", isGb[0], theme.mobile, theme.mobileSoft, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (!isGb[0]) {
                            long mb = DataRepository.parseBytesFromInput(mobIn.getText().toString(), false);
                            long wb = DataRepository.parseBytesFromInput(wifiIn.getText().toString(), false);
                            isGb[0] = true;
                            mobIn.setText(mb > 0 ? formatEditable(mb, true) : "0");
                            wifiIn.setText(wb > 0 ? formatEditable(wb, true) : "0");
                            refreshUnit[0].run();
                        }
                    }
                }));
                addGapW(unitRow, 8);
                unitRow.addView(makeFilterChip("MB", !isGb[0], theme.mobile, theme.mobileSoft, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (isGb[0]) {
                            long mb = DataRepository.parseBytesFromInput(mobIn.getText().toString(), true);
                            long wb = DataRepository.parseBytesFromInput(wifiIn.getText().toString(), true);
                            isGb[0] = false;
                            mobIn.setText(mb > 0 ? formatEditable(mb, false) : "0");
                            wifiIn.setText(wb > 0 ? formatEditable(wb, false) : "0");
                            refreshUnit[0].run();
                        }
                    }
                }));
            }
        };
        refreshUnit[0].run();
        box.addView(unitRow, matchWrapMarginTop(10));

        TextView ml = new TextView(this);
        ml.setText("Mobile data");
        Theme.styleText(ml, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(ml, matchWrapMarginTop(10));
        mobIn.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        mobIn.setPadding(dp(12), dp(10), dp(12), dp(10));
        mobIn.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(mobIn, 15.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(mobIn, matchWrapMarginTop(5));

        TextView wl = new TextView(this);
        wl.setText("Wi-Fi data");
        Theme.styleText(wl, 12f, theme.textSecondary, Theme.FONT_BOLD, false);
        box.addView(wl, matchWrapMarginTop(10));
        wifiIn.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        wifiIn.setPadding(dp(12), dp(10), dp(12), dp(10));
        wifiIn.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(wifiIn, 15.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(wifiIn, matchWrapMarginTop(5));

        loadDayFields.run();

        resetBtn.setTextColor(theme.warning);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                repo.clearManualDay(keyRef[0]);
                dialog.dismiss();
                refreshAll(false);
            }
        });
        box.addView(resetBtn, buttonLpTop(10, 42));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.addView(makeSecondaryButton("Cancel", new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        }), new LinearLayout.LayoutParams(0, dp(46), 1f));
        addGapW(btns, 10);
        btns.addView(makePrimaryButton("Save Day", new View.OnClickListener() {
            @Override public void onClick(View v) {
                long m = parseOrZero(mobIn.getText().toString(), isGb[0]);
                long w = parseOrZero(wifiIn.getText().toString(), isGb[0]);
                if (m < 0 || w < 0) {
                    Toast.makeText(MainActivity.this, "Enter valid numbers", Toast.LENGTH_SHORT).show();
                    return;
                }
                repo.setManualDay(keyRef[0], m, w);
                dialog.dismiss();
                stats = repo.computeStats();
                rangeStats = repo.computeRangeStats(activeRange);
                planStatus = repo.computePlanStatus();
                allHistory = repo.getAllHistoryDesc();
                DataDiaryWidget.refreshAll(MainActivity.this);
                renderCurrentTab(false);
                Toast.makeText(MainActivity.this, "Saved manual entry for " + keyRef[0], Toast.LENGTH_SHORT).show();
            }
        }), new LinearLayout.LayoutParams(0, dp(46), 1.3f));
        box.addView(btns, matchWrapMarginTop(14));
        showDialog(dialog, box);
    }

    private void showAppDetailDialog(final DataRepository.AppUsage app, long sumTotal) {
        final Dialog dialog = makeDialog();
        LinearLayout box = makeCard(24, 18);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(app.icon != null ? app.icon : Icons.letterAvatar(this, app.name, app.uid));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        icLp.rightMargin = dp(12);
        head.addView(icon, icLp);

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(app.name);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(name, 16.5f, theme.textPrimary, Theme.FONT_BOLD, false);
        TextView pkg = new TextView(this);
        pkg.setText(app.packageName);
        pkg.setSingleLine(true);
        pkg.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(pkg, 11f, theme.textMuted, Theme.FONT_MEDIUM, false);
        tx.addView(name);
        tx.addView(pkg);
        head.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(head);

        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statsRow.setPadding(dp(12), dp(10), dp(12), dp(10));
        statsRow.setBackground(theme.rounded(this, theme.surfaceAlt, 14));
        int share = Math.round(app.totalBytes() * 100f / Math.max(1L, sumTotal));
        long avgDay = app.totalBytes() / Math.max(1, activeRange.dayCount());
        statsRow.addView(buildSummaryStat(fmt(app.mobileBytes), "Mobile"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statsRow.addView(buildSummaryStat(fmt(app.wifiBytes), "Wi-Fi"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statsRow.addView(buildSummaryStat(share + "%", "Share"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statsRow.addView(buildSummaryStat(fmt(avgDay), "Avg/day"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(statsRow, matchWrapMarginTop(14));

        final TextView chartLbl = new TextView(this);
        chartLbl.setText("Loading daily breakdown (" + activeRange.label + ")…");
        Theme.styleText(chartLbl, 12f, theme.textSecondary, Theme.FONT_MEDIUM, true);
        box.addView(chartLbl, matchWrapMarginTop(12));

        final BarChartView chart = new BarChartView(this, theme);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(154));
        cLp.topMargin = dp(6);
        box.addView(chart, cLp);

        box.addView(makePrimaryButton("Close", new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        }), buttonLpTop(12, 44));

        showDialog(dialog, box);

        final DataRepository.DateRange reqRange = activeRange;
        executor.execute(new Runnable() {
            @Override public void run() {
                final List<DataRepository.DayEntry> daily = repo.queryAppDailyUsage(app.uid, reqRange);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isGone() || !dialog.isShowing()) return;
                        chartLbl.setText("Daily Mobile + Wi-Fi  •  " + reqRange.label);
                        chart.setData(theme, daily, 0L, BarChartView.MODE_BOTH, true);
                    }
                });
            }
        });
    }

    private long parseOrZero(String raw, boolean isGb) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || "0".equals(s) || "0.0".equals(s) || "0.00".equals(s)) return 0L;
        return DataRepository.parseBytesFromInput(s, isGb);
    }

    private String formatEditable(long bytes, boolean asGb) {
        if (bytes <= 0L) return "0";
        double val = bytes / (double) (asGb ? DataRepository.GB : DataRepository.MB);
        if (val == Math.rint(val)) return String.valueOf((long) val);
        return String.format(Locale.US, asGb ? "%.2f" : "%.1f", val);
    }

    private Dialog makeDialog() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        return d;
    }

    private void showDialog(Dialog d, View content) {
        d.setContentView(content);
        if (d.getWindow() != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            d.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    // ==================== SMALL UI HELPERS ====================
    private LinearLayout makeCard(float radiusDp, float padDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(theme.card(this, radiusDp));
        int p = dp(padDp);
        card.setPadding(p, p, p, p);
        return card;
    }

    private TextView makePrimaryButton(String text, View.OnClickListener click) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(theme.rippleSurface(this, theme.mobile, 0, 14));
        Theme.styleText(btn, 14f, 0xFFFFFFFF, Theme.FONT_BOLD, false);
        btn.setOnClickListener(click);
        return btn;
    }

    private TextView makeSecondaryButton(String text, View.OnClickListener click) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(theme.rippleSurface(this, theme.surfaceAlt, 0, 12));
        Theme.styleText(btn, 13.5f, theme.textSecondary, Theme.FONT_BOLD, false);
        btn.setOnClickListener(click);
        return btn;
    }

    private void addDivider(LinearLayout parent, float topDp, float bottomDp) {
        View d = new View(this);
        d.setBackgroundColor(theme.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.8f)));
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(bottomDp);
        parent.addView(d, lp);
    }

    private void addGapW(LinearLayout row, float dp) {
        row.addView(new View(this), new LinearLayout.LayoutParams(dp(dp), 1));
    }

    private LinearLayout.LayoutParams matchWrapMarginTop(float topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private LinearLayout.LayoutParams buttonLpTop(float topDp, float hDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(hDp));
        lp.topMargin = dp(topDp);
        return lp;
    }

    private LinearLayout.LayoutParams wrapCentered() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        return lp;
    }

    private int dp(float val) {
        return Theme.dp(this, val);
    }
}
