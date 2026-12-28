package com.shiva.datadiary;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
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
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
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

    private DataRepository repo;
    private Theme theme;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger loadGen = new AtomicInteger(0);
    private final AtomicInteger appsGen = new AtomicInteger(0);

    // State
    private int currentTab = TAB_OVERVIEW;
    private int chartDays = 7;
    private int chartMode = BarChartView.MODE_MOBILE;
    private int appsRange = DataRepository.RANGE_TODAY;
    private int appsNetFilter = 0; // 0=All, 1=Mobile, 2=Wi-Fi
    private String appsQuery = "";

    // Cached loaded data
    private DataRepository.OverviewStats stats;
    private List<DataRepository.DayEntry> allHistory = Collections.emptyList();
    private List<DataRepository.AppUsage> todayApps = Collections.emptyList();
    private List<DataRepository.AppUsage> filteredAppsCache = Collections.emptyList();

    // Persistent shell views
    private LinearLayout shell;
    private FrameLayout contentHost;
    private LinearLayout bottomNav;
    private ImageView refreshIcon;
    private TextView headerSubtitle;
    private final LinearLayout[] navItems = new LinearLayout[3];
    private final View[] navPills = new View[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];
    private ObjectAnimator refreshSpin;

    // Tab views (for fast in-place updates)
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
            if (savedInstanceState != null) {
                currentTab = savedInstanceState.getInt("tab", TAB_OVERVIEW);
                chartDays = savedInstanceState.getInt("chartDays", 7);
                chartMode = savedInstanceState.getInt("chartMode", BarChartView.MODE_MOBILE);
                appsRange = savedInstanceState.getInt("appsRange", DataRepository.RANGE_TODAY);
                appsNetFilter = savedInstanceState.getInt("appsNetFilter", 0);
            }
            buildShell();
            applySystemBars();

            // If previous run crashed, display diagnostic screen instead of looping crashes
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
        out.putInt("appsRange", appsRange);
        out.putInt("appsNetFilter", appsNetFilter);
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

        // Top App Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(16), dp(12));

        // Brand emblem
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

        // Header action buttons
        refreshIcon = addHeaderIconButton(header, R.drawable.ic_refresh, "Refresh", new View.OnClickListener() {
            @Override public void onClick(View v) {
                refreshAll(true);
            }
        });
        addHeaderIconButton(header, theme.dark ? R.drawable.ic_sun : R.drawable.ic_moon, "Toggle theme", new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean nextDark = !repo.isDarkTheme();
                repo.setDarkTheme(nextDark);
                theme = Theme.of(nextDark);
                buildShell();
                applySystemBars();
                if (!permissionGranted) {
                    renderPermissionScreen();
                } else {
                    renderCurrentTab(false);
                }
            }
        });
        addHeaderIconButton(header, R.drawable.ic_tune, "Daily limit", new View.OnClickListener() {
            @Override public void onClick(View v) {
                showLimitDialog();
            }
        });

        shell.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Subtle header divider
        View headerDiv = new View(this);
        headerDiv.setBackgroundColor(Theme.withAlpha(theme.border, theme.dark ? 110 : 140));
        shell.addView(headerDiv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));

        // Main content container
        contentHost = new FrameLayout(this);
        shell.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Navigation Bar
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
        FrameLayout.LayoutParams ivLp = new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER);
        holder.addView(iv, ivLp);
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

            navItems[i] = item;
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

    private void refreshAll(boolean showToast) {
        permissionGranted = repo.isUsageAccessAllowed();
        if (!permissionGranted) {
            bottomNav.setVisibility(View.GONE);
            headerSubtitle.setText("Permission needed");
            renderPermissionScreen();
            return;
        }
        bottomNav.setVisibility(View.VISIBLE);
        if (stats == null) {
            renderLoadingState();
        }
        startRefreshSpin();
        final int gen = loadGen.incrementAndGet();
        final boolean toastOnFinish = showToast;
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    repo.sync90Days();
                    final DataRepository.OverviewStats newStats = repo.computeStats();
                    final List<DataRepository.DayEntry> hist = repo.getAllHistoryDesc();
                    final List<DataRepository.AppUsage> apps = repo.queryAppUsage(appsRange);
                    final List<DataRepository.AppUsage> tApps = (appsRange == DataRepository.RANGE_TODAY)
                            ? apps : repo.queryAppUsage(DataRepository.RANGE_TODAY);

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone() || gen != loadGen.get()) return;
                            stopRefreshSpin();
                            stats = newStats;
                            allHistory = hist;
                            todayApps = tApps;
                            filteredAppsCache = apps;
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

    private void swapContent(View v, boolean fadeIn) {
        contentHost.removeAllViews();
        contentHost.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (fadeIn) {
            v.setAlpha(0f);
            v.setTranslationY(dp(8));
            v.animate().alpha(1f).translationY(0f).setDuration(220).start();
        }
    }

    private void renderLoadingState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));

        ImageView icon = Icons.icon(this, R.drawable.ic_diary, theme.mobile, 36);
        box.addView(icon);
        TextView t = new TextView(this);
        t.setText("Reading network telemetry…");
        t.setPadding(0, dp(14), 0, 0);
        Theme.styleText(t, 15, theme.textSecondary, Theme.FONT_MEDIUM, false);
        box.addView(t);
        swapContent(box, false);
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
        ImageView shield = Icons.icon(this, R.drawable.ic_shield, theme.mobile, 34);
        badge.addView(shield, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        card.addView(badge, new LinearLayout.LayoutParams(dp(74), dp(74)));

        TextView heading = new TextView(this);
        heading.setText("Enable Usage Access");
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(18), 0, dp(8));
        Theme.styleText(heading, 22, theme.textPrimary, Theme.FONT_BOLD, false);
        card.addView(heading);

        TextView desc = new TextView(this);
        desc.setText("Data Diary needs Android's Usage Access permission to read your daily mobile & Wi-Fi data counters.");
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(2), 1.0f);
        Theme.styleText(desc, 14, theme.textSecondary, Theme.FONT_REGULAR, false);
        card.addView(desc);

        LinearLayout bullets = new LinearLayout(this);
        bullets.setOrientation(LinearLayout.VERTICAL);
        bullets.setPadding(dp(14), dp(14), dp(14), dp(14));
        bullets.setBackground(theme.rounded(this, theme.surfaceAlt, 14));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(20);
        bLp.bottomMargin = dp(22);

        addPermissionBullet(bullets, "100% Private & Offline", "No INTERNET permission requested. Nothing leaves your device.");
        addPermissionBullet(bullets, "Permanent 90-Day History", "Saves daily totals so Android never forgets older stats.");
        addPermissionBullet(bullets, "One-Tap Setup", "Find \"Data Diary\" in Settings, toggle it on, and return.");
        card.addView(bullets, bLp);

        TextView cta = makePrimaryButton("Open Usage Access Settings", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Open Settings > Usage Access", Toast.LENGTH_LONG).show();
                }
            }
        });
        card.addView(cta, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        outer.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.addView(outer);
        swapContent(sv, true);
    }

    private void addPermissionBullet(LinearLayout parent, String title, String sub) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        if (parent.getChildCount() > 0) {
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.topMargin = dp(12);
            row.setLayoutParams(rp);
        }

        FrameLayout dot = new FrameLayout(this);
        dot.setBackground(theme.circle(theme.successSoft));
        ImageView chk = Icons.icon(this, R.drawable.ic_check, theme.success, 13);
        dot.addView(chk, new FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER));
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
        Theme.styleText(s, 12.2f, theme.textSecondary, Theme.FONT_REGULAR, false);
        s.setPadding(0, dp(2), 0, 0);
        texts.addView(t);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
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
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        cLp.topMargin = dp(14);
        card.addView(copyBtn, cLp);

        TextView retryBtn = makePrimaryButton("Retry", new View.OnClickListener() {
            @Override public void onClick(View v) {
                refreshAll(false);
            }
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        rLp.topMargin = dp(10);
        card.addView(retryBtn, rLp);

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

    // ==================== TAB 1: OVERVIEW ====================
    private View buildOverviewTab(boolean animate) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(24));

        // 1. Hero Telemetry Card
        root.addView(buildHeroCard(animate));

        // 2. Smart Metrics 2x2 Grid
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = matchWrapMarginTop(12);
        row1.addView(buildMetricCard(
                "STREAK",
                stats.streakDays + (stats.streakDays == 1 ? " day" : " days"),
                "Best: " + stats.bestStreakDays + "d under limit",
                theme.success,
                theme.successSoft,
                R.drawable.ic_flame
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        addGapW(row1, 10);
        row1.addView(buildMetricCard(
                monthShortFmt.format(new Date()).toUpperCase(Locale.US),
                DataRepository.formatBytes(stats.monthMobile),
                "Day " + stats.dayOfMonth + " of " + stats.daysInMonth + " • Mobile",
                theme.mobile,
                theme.mobileSoft,
                R.drawable.ic_diary
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(row1, r1Lp);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = matchWrapMarginTop(10);
        long monthBudget = stats.limitBytes * stats.daysInMonth;
        boolean highPace = stats.forecastMobile > monthBudget;
        row2.addView(buildMetricCard(
                "FORECAST",
                DataRepository.formatBytes(stats.forecastMobile),
                highPace ? "Above monthly pace" : "On pace this month",
                highPace ? theme.danger : theme.wifi,
                highPace ? theme.dangerSoft : theme.wifiSoft,
                R.drawable.ic_home
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        addGapW(row2, 10);
        int avgPct = stats.limitBytes > 0 ? Math.round(stats.avg7DayMobile * 100f / stats.limitBytes) : 0;
        row2.addView(buildMetricCard(
                "7-DAY AVG",
                DataRepository.formatBytes(stats.avg7DayMobile),
                avgPct + "% of daily limit",
                avgPct > 100 ? theme.warning : theme.textSecondary,
                avgPct > 100 ? theme.warningSoft : theme.surfaceAlt,
                R.drawable.ic_apps
        ), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(row2, r2Lp);

        // 3. Interactive Trend Chart Card
        root.addView(buildChartCard(animate), matchWrapMarginTop(14));

        // 4. Top Apps Today Card
        root.addView(buildTopAppsPreviewCard(), matchWrapMarginTop(14));

        sv.addView(root);
        return sv;
    }

    private View buildHeroCard(boolean animate) {
        LinearLayout card = makeCard(22, 18);
        int warnPct = repo.getWarnPercent();
        float ratio = stats.limitBytes > 0 ? (float) ((double) stats.todayMobile / stats.limitBytes) : 0f;
        int pct = Math.round(ratio * 100f);

        // Top meta row
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = new TextView(this);
        label.setText("TODAY'S MOBILE DATA");
        Theme.styleText(label, 11f, theme.textMuted, Theme.FONT_BOLD, false);
        label.setLetterSpacing(0.08f);
        topRow.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Percentage pill
        TextView pctPill = new TextView(this);
        pctPill.setText(pct + "% used");
        pctPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pctPill.setBackground(theme.rounded(this, theme.statusSoftColor(ratio, warnPct), 20));
        Theme.styleText(pctPill, 11.5f, theme.statusBadgeTextColor(ratio, warnPct), Theme.FONT_BOLD, true);
        topRow.addView(pctPill);
        card.addView(topRow);

        // Animated Radial Ring Gauge
        UsageRingView ring = new UsageRingView(this, theme);
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(212));
        ringLp.topMargin = dp(2);
        ring.setData(theme, stats.todayMobile, stats.limitBytes, warnPct, animate);
        card.addView(ring, ringLp);

        // Remaining / over status pill
        long diff = stats.limitBytes - stats.todayMobile;
        String statusStr = diff >= 0
                ? DataRepository.formatBytes(diff) + " remaining today"
                : DataRepository.formatBytes(-diff) + " over your daily limit";
        TextView statusPill = new TextView(this);
        statusPill.setText(statusStr);
        statusPill.setGravity(Gravity.CENTER);
        statusPill.setPadding(dp(14), dp(6), dp(14), dp(6));
        statusPill.setBackground(theme.rounded(this, theme.statusSoftColor(ratio, warnPct), 20));
        Theme.styleText(statusPill, 12.5f, theme.statusBadgeTextColor(ratio, warnPct), Theme.FONT_BOLD, true);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.gravity = Gravity.CENTER_HORIZONTAL;
        spLp.bottomMargin = dp(16);
        card.addView(statusPill, spLp);

        // Split footer: Mobile vs Wi-Fi + Set Limit shortcut
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(dp(14), dp(12), dp(14), dp(12));
        footer.setBackground(theme.rounded(this, theme.surfaceAlt, 14));

        footer.addView(buildHeroFooterCol("Mobile", DataRepository.formatBytes(stats.todayMobile), theme.mobile),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View vDiv = new View(this);
        vDiv.setBackgroundColor(theme.border);
        LinearLayout.LayoutParams vdLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(32));
        vdLp.gravity = Gravity.CENTER_VERTICAL;
        vdLp.leftMargin = dp(8);
        vdLp.rightMargin = dp(8);
        footer.addView(vDiv, vdLp);

        footer.addView(buildHeroFooterCol("Wi-Fi", DataRepository.formatBytes(stats.todayWifi), theme.wifi),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View vDiv2 = new View(this);
        vDiv2.setBackgroundColor(theme.border);
        footer.addView(vDiv2, new LinearLayout.LayoutParams(vdLp));

        footer.addView(buildHeroFooterCol("Combined", DataRepository.formatBytes(stats.todayMobile + stats.todayWifi), theme.textPrimary),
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
        LinearLayout.LayoutParams lrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lrLp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(lblRow, lrLp);

        TextView val = new TextView(this);
        val.setText(value);
        val.setGravity(Gravity.CENTER);
        val.setPadding(0, dp(3), 0, 0);
        Theme.styleText(val, 14.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valLp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(val, valLp);
        return col;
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
        ImageView iv = Icons.icon(this, iconRes, accent, 14);
        icWrap.addView(iv, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        top.addView(icWrap, new LinearLayout.LayoutParams(dp(26), dp(26)));
        card.addView(top);

        TextView val = new TextView(this);
        val.setText(value);
        val.setPadding(0, dp(8), 0, dp(2));
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        Theme.styleText(val, 20, theme.textPrimary, Theme.FONT_BOLD, true);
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

        // Header + Range toggle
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

        // Selected day readout bar
        final TextView inspector = new TextView(this);
        inspector.setPadding(dp(11), dp(7), dp(11), dp(7));
        inspector.setBackground(theme.rounded(this, theme.surfaceAlt, 10));
        Theme.styleText(inspector, 12f, theme.textSecondary, Theme.FONT_MEDIUM, true);
        LinearLayout.LayoutParams inspLp = matchWrapMarginTop(10);
        card.addView(inspector, inspLp);

        // Bar chart view
        final BarChartView chart = new BarChartView(this, theme);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(176));
        cLp.topMargin = dp(8);
        card.addView(chart, cLp);

        // Mode chips (Mobile / Wi-Fi / Both)
        final LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = matchWrapMarginTop(10);
        card.addView(modeRow, mrLp);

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
                if (!recent.isEmpty()) {
                    inspector.setText(formatInspector(recent.get(recent.size() - 1)));
                }
                rebuildRangeChips(rangeGroup, refreshChartRef[0]);
                rebuildModeChips(modeRow, refreshChartRef[0]);
            }
        };

        List<DataRepository.DayEntry> recent = repo.getRecentDays(chartDays);
        chart.setData(theme, recent, stats.limitBytes, chartMode, animate);
        if (!recent.isEmpty()) inspector.setText(formatInspector(recent.get(recent.size() - 1)));
        rebuildRangeChips(rangeGroup, refreshChartRef[0]);
        rebuildModeChips(modeRow, refreshChartRef[0]);

        return card;
    }

    private void rebuildRangeChips(LinearLayout group, final Runnable onChange) {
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
        return date + "  —  M: " + DataRepository.formatBytes(e.mobileBytes)
                + "  •  W: " + DataRepository.formatBytes(e.wifiBytes) + status;
    }

    private View buildTopAppsPreviewCard() {
        LinearLayout card = makeCard(20, 16);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Top Apps Today");
        Theme.styleText(title, 16, theme.textPrimary, Theme.FONT_BOLD, false);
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
        ImageView ch = Icons.icon(this, R.drawable.ic_chevron_right, theme.mobile, 15);
        seeAll.addView(ch);
        head.addView(seeAll);
        card.addView(head);

        if (todayApps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No per-app network activity recorded yet today.");
            empty.setPadding(0, dp(12), 0, dp(4));
            Theme.styleText(empty, 13, theme.textSecondary, Theme.FONT_REGULAR, false);
            card.addView(empty);
            return card;
        }

        long maxTotal = 1L;
        for (DataRepository.AppUsage a : todayApps) {
            if (a.totalBytes() > maxTotal) maxTotal = a.totalBytes();
        }
        int limit = Math.min(3, todayApps.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) addDivider(card, 10, 10);
            else {
                View sp = new View(this);
                card.addView(sp, new LinearLayout.LayoutParams(1, dp(12)));
            }
            card.addView(buildAppRow(todayApps.get(i), maxTotal, 0));
        }
        return card;
    }

    // ==================== TAB 2: APPS ====================
    private View buildAppsTab() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(24));

        // Segmented range control
        final LinearLayout rangeBar = new LinearLayout(this);
        rangeBar.setOrientation(LinearLayout.HORIZONTAL);
        rangeBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        rangeBar.setBackground(theme.rounded(this, theme.surfaceAlt, 14));
        root.addView(rangeBar);

        // Network filter pills + search
        final LinearLayout netRow = new LinearLayout(this);
        netRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(netRow, matchWrapMarginTop(10));

        // Search input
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
            @Override public void onClick(View v) {
                search.setText("");
            }
        });
        searchWrap.addView(clearBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));
        root.addView(searchWrap, matchWrapMarginTop(10));

        // Summary banner card
        LinearLayout banner = makeCard(18, 14);
        appsSummaryText = new TextView(this);
        Theme.styleText(appsSummaryText, 13.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        banner.addView(appsSummaryText);
        appsProportionBar = new LinearLayout(this);
        appsProportionBar.setOrientation(LinearLayout.HORIZONTAL);
        appsProportionBar.setBackground(theme.rounded(this, theme.trackBg, 5));
        appsProportionBar.setClipToOutline(true);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        pbLp.topMargin = dp(10);
        banner.addView(appsProportionBar, pbLp);
        root.addView(banner, matchWrapMarginTop(12));

        // App list card
        appsListContainer = makeCard(20, 14);
        root.addView(appsListContainer, matchWrapMarginTop(12));

        final Runnable rebuildFilters = new Runnable() {
            @Override public void run() {
                buildAppRangeButtons(rangeBar, this);
                buildAppNetButtons(netRow, this);
                populateAppsList();
            }
        };

        buildAppRangeButtons(rangeBar, rebuildFilters);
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
        container.addView(sv);
        return container;
    }

    private void buildAppRangeButtons(final LinearLayout bar, final Runnable onUiRefresh) {
        bar.removeAllViews();
        String[] labels = {"Today", "7 Days", "This Month"};
        for (int i = 0; i < 3; i++) {
            final int r = i;
            boolean active = (appsRange == r);
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(8), dp(8), dp(8), dp(8));
            tv.setBackground(active ? theme.rounded(this, theme.surface, 10) : null);
            Theme.styleText(tv, 12.5f, active ? theme.textPrimary : theme.textSecondary,
                    active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, false);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (appsRange == r) return;
                    appsRange = r;
                    buildAppRangeButtons(bar, onUiRefresh);
                    reloadAppsForRange();
                }
            });
            bar.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    private void buildAppNetButtons(final LinearLayout row, final Runnable onUiRefresh) {
        row.removeAllViews();
        String[] labels = {"All traffic", "Mobile only", "Wi-Fi only"};
        int[] accents = {theme.textPrimary, theme.mobile, theme.wifi};
        int[] softs = {theme.surfaceHighlight, theme.mobileSoft, theme.wifiSoft};
        for (int i = 0; i < 3; i++) {
            final int f = i;
            boolean active = (appsNetFilter == f);
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setPadding(dp(12), dp(6), dp(12), dp(6));
            tv.setBackground(active
                    ? theme.rounded(this, softs[i], 20)
                    : theme.roundedBorder(this, theme.surface, theme.border, 20, 1));
            Theme.styleText(tv, 12f, active ? accents[i] : theme.textSecondary,
                    active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, false);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (appsNetFilter == f) return;
                    appsNetFilter = f;
                    onUiRefresh.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            row.addView(tv, lp);
        }
    }

    private void reloadAppsForRange() {
        if (appsSummaryText != null) appsSummaryText.setText("Loading app usage…");
        final int gen = appsGen.incrementAndGet();
        final int reqRange = appsRange;
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<DataRepository.AppUsage> list = repo.queryAppUsage(reqRange);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone() || gen != appsGen.get()) return;
                            filteredAppsCache = list;
                            if (reqRange == DataRepository.RANGE_TODAY) todayApps = list;
                            populateAppsList();
                        }
                    });
                } catch (Throwable ignored) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isGone() || gen != appsGen.get()) return;
                            if (appsSummaryText != null) appsSummaryText.setText("Could not load apps for this range.");
                        }
                    });
                }
            }
        });
    }

    private void populateAppsList() {
        if (appsListContainer == null || appsSummaryText == null) return;
        appsListContainer.removeAllViews();
        appsProportionBar.removeAllViews();

        String q = appsQuery.trim().toLowerCase(Locale.US);
        List<DataRepository.AppUsage> display = new ArrayList<DataRepository.AppUsage>();
        long totalSum = 0L;
        for (DataRepository.AppUsage a : filteredAppsCache) {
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
        appsSummaryText.setText(display.size() + " apps  •  " + DataRepository.formatBytes(totalSum) + " " + netLabel);

        // Proportion bar for top 5 slices
        if (totalSum > 0) {
            int[] sliceColors = {theme.mobile, theme.wifi, 0xFF8B5CF6, theme.warning, 0xFFEC4899, theme.textMuted};
            int slices = Math.min(5, display.size());
            long used = 0L;
            for (int i = 0; i < slices; i++) {
                long b = display.get(i).bytesFor(appsNetFilter);
                used += b;
                View seg = new View(this);
                seg.setBackgroundColor(sliceColors[i]);
                float w = Math.max(0.02f, b / (float) totalSum);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w);
                if (i > 0) slp.leftMargin = dp(2);
                appsProportionBar.addView(seg, slp);
            }
            if (totalSum > used) {
                View rest = new View(this);
                rest.setBackgroundColor(theme.textMuted);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                        (totalSum - used) / (float) totalSum);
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
        int cap = Math.min(40, display.size());
        for (int i = 0; i < cap; i++) {
            if (i > 0) addDivider(appsListContainer, 9, 9);
            appsListContainer.addView(buildAppRow(display.get(i), maxVal, appsNetFilter));
        }
    }

    private View buildAppRow(DataRepository.AppUsage a, long maxVal, int filterMode) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        if (a.icon != null) {
            icon.setImageDrawable(a.icon);
        } else {
            icon.setImageDrawable(Icons.letterAvatar(this, a.name, a.uid));
        }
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

        TextView total = new TextView(this);
        long primaryBytes = a.bytesFor(filterMode);
        total.setText(DataRepository.formatBytes(primaryBytes));
        Theme.styleText(total, 13.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        LinearLayout.LayoutParams totLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        totLp.leftMargin = dp(8);
        topLine.addView(total, totLp);
        mid.addView(topLine);

        // Micro stacked bar
        LinearLayout barTrack = new LinearLayout(this);
        barTrack.setOrientation(LinearLayout.HORIZONTAL);
        barTrack.setBackground(theme.rounded(this, theme.trackBg, 4));
        barTrack.setClipToOutline(true);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        btLp.topMargin = dp(6);
        btLp.bottomMargin = dp(4);

        float frac = Math.max(0.03f, Math.min(1f, primaryBytes / (float) Math.max(1L, maxVal)));
        if (filterMode == 0 && primaryBytes > 0) {
            float mPart = frac * (a.mobileBytes / (float) primaryBytes);
            float wPart = frac * (a.wifiBytes / (float) primaryBytes);
            if (mPart > 0.005f) {
                View mv = new View(this);
                mv.setBackground(theme.rounded(this, theme.mobile, 4));
                barTrack.addView(mv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, mPart));
            }
            if (wPart > 0.005f) {
                View wv = new View(this);
                wv.setBackground(theme.rounded(this, theme.wifi, 4));
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wPart);
                if (mPart > 0.005f) wlp.leftMargin = dp(1);
                barTrack.addView(wv, wlp);
            }
            float rem = Math.max(0f, 1f - mPart - wPart);
            if (rem > 0.005f) barTrack.addView(new View(this), new LinearLayout.LayoutParams(0, 1, rem));
        } else {
            View fv = new View(this);
            fv.setBackground(theme.rounded(this, filterMode == 2 ? theme.wifi : theme.mobile, 4));
            barTrack.addView(fv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, frac));
            float rem = Math.max(0f, 1f - frac);
            if (rem > 0.005f) barTrack.addView(new View(this), new LinearLayout.LayoutParams(0, 1, rem));
        }
        mid.addView(barTrack, btLp);

        TextView sub = new TextView(this);
        if (filterMode == 0) {
            sub.setText("Mobile " + DataRepository.formatBytes(a.mobileBytes)
                    + "  •  Wi-Fi " + DataRepository.formatBytes(a.wifiBytes));
        } else if (filterMode == 1) {
            sub.setText(a.isSystem ? "System service • Mobile" : "Mobile data");
        } else {
            sub.setText(a.isSystem ? "System service • Wi-Fi" : "Wi-Fi data");
        }
        Theme.styleText(sub, 11.2f, theme.textMuted, Theme.FONT_MEDIUM, true);
        mid.addView(sub);

        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    // ==================== TAB 3: DIARY (HISTORY & EXPORT) ====================
    private View buildDiaryTab() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));

        // 1. Lifetime Summary Card
        LinearLayout sumCard = makeCard(20, 16);
        TextView sumTitle = new TextView(this);
        sumTitle.setText("DIARY SUMMARY");
        sumTitle.setLetterSpacing(0.08f);
        Theme.styleText(sumTitle, 11f, theme.textMuted, Theme.FONT_BOLD, false);
        sumCard.addView(sumTitle);

        LinearLayout sumGrid = new LinearLayout(this);
        sumGrid.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sgLp = matchWrapMarginTop(12);
        int underPct = stats.recordedDays > 0 ? Math.round(stats.daysUnderLimit * 100f / stats.recordedDays) : 100;
        sumGrid.addView(buildSummaryStat(String.valueOf(stats.recordedDays), "Days saved"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumGrid.addView(buildSummaryStat(underPct + "%", "Under limit"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumGrid.addView(buildSummaryStat(DataRepository.formatBytes(stats.totalRecordedMobile), "All mobile"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumGrid.addView(buildSummaryStat(DataRepository.formatBytes(stats.totalRecordedWifi), "All Wi-Fi"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumCard.addView(sumGrid, sgLp);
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

        // Color legend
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

        // 3. Controls & Export Card
        LinearLayout ctrlCard = makeCard(20, 16);
        TextView ctrlTitle = new TextView(this);
        ctrlTitle.setText("Controls & Export");
        Theme.styleText(ctrlTitle, 16, theme.textPrimary, Theme.FONT_BOLD, false);
        ctrlCard.addView(ctrlTitle);

        // Daily Limit row
        LinearLayout limitRow = new LinearLayout(this);
        limitRow.setOrientation(LinearLayout.HORIZONTAL);
        limitRow.setGravity(Gravity.CENTER_VERTICAL);
        limitRow.setPadding(dp(12), dp(12), dp(12), dp(12));
        limitRow.setBackground(theme.rippleSurface(this, theme.surfaceAlt, 0, 14));
        limitRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showLimitDialog(); }
        });
        LinearLayout lText = new LinearLayout(this);
        lText.setOrientation(LinearLayout.VERTICAL);
        TextView lt = new TextView(this);
        lt.setText("Daily mobile data limit");
        Theme.styleText(lt, 13.5f, theme.textPrimary, Theme.FONT_BOLD, false);
        TextView ls = new TextView(this);
        ls.setText("Current: " + DataRepository.formatBytes(stats.limitBytes));
        Theme.styleText(ls, 12f, theme.textSecondary, Theme.FONT_MEDIUM, true);
        lText.addView(lt);
        lText.addView(ls);
        limitRow.addView(lText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView editBadge = new TextView(this);
        editBadge.setText("Edit");
        editBadge.setPadding(dp(12), dp(5), dp(12), dp(5));
        editBadge.setBackground(theme.rounded(this, theme.mobileSoft, 16));
        Theme.styleText(editBadge, 12f, theme.mobile, Theme.FONT_BOLD, false);
        limitRow.addView(editBadge);
        ctrlCard.addView(limitRow, matchWrapMarginTop(12));

        // Warning threshold chips
        LinearLayout warnRow = new LinearLayout(this);
        warnRow.setOrientation(LinearLayout.HORIZONTAL);
        warnRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView wt = new TextView(this);
        wt.setText("Alert color at");
        Theme.styleText(wt, 13f, theme.textSecondary, Theme.FONT_MEDIUM, false);
        warnRow.addView(wt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout warnChips = new LinearLayout(this);
        warnChips.setOrientation(LinearLayout.HORIZONTAL);
        buildWarnChips(warnChips);
        warnRow.addView(warnChips);
        ctrlCard.addView(warnRow, matchWrapMarginTop(12));

        // Export CSV button
        LinearLayout exportBtn = new LinearLayout(this);
        exportBtn.setOrientation(LinearLayout.HORIZONTAL);
        exportBtn.setGravity(Gravity.CENTER);
        exportBtn.setBackground(theme.rippleSurface(this, theme.mobile, 0, 14));
        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String csv = repo.buildCsv();
                Intent share = new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Data Diary Export")
                        .putExtra(Intent.EXTRA_TEXT, csv);
                startActivity(Intent.createChooser(share, "Export Data Diary CSV"));
            }
        });
        ImageView sIc = Icons.icon(this, R.drawable.ic_share, 0xFFFFFFFF, 18);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        sLp.rightMargin = dp(8);
        exportBtn.addView(sIc, sLp);
        TextView exTv = new TextView(this);
        exTv.setText("Export History as CSV");
        Theme.styleText(exTv, 14f, 0xFFFFFFFF, Theme.FONT_BOLD, false);
        exportBtn.addView(exTv);
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        exLp.topMargin = dp(14);
        ctrlCard.addView(exportBtn, exLp);

        // Offline privacy note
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
        ctrlCard.addView(priv, matchWrapMarginTop(12));
        root.addView(ctrlCard, matchWrapMarginTop(12));

        // 4. Daily Log Entries Grouped by Month
        Map<String, List<DataRepository.DayEntry>> grouped = new LinkedHashMap<String, List<DataRepository.DayEntry>>();
        for (DataRepository.DayEntry e : allHistory) {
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
            et.setText("No daily entries saved yet.");
            et.setGravity(Gravity.CENTER);
            Theme.styleText(et, 14, theme.textSecondary, Theme.FONT_MEDIUM, false);
            emptyCard.addView(et);
            root.addView(emptyCard, matchWrapMarginTop(12));
        } else {
            for (Map.Entry<String, List<DataRepository.DayEntry>> grp : grouped.entrySet()) {
                long mSum = 0L, wSum = 0L;
                long maxDay = 1L;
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
                ms.setText("M: " + DataRepository.formatBytes(mSum) + " • W: " + DataRepository.formatBytes(wSum));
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

    private void buildWarnChips(final LinearLayout holder) {
        holder.removeAllViews();
        int current = repo.getWarnPercent();
        int[] opts = {75, 80, 90};
        for (int i = 0; i < opts.length; i++) {
            final int p = opts[i];
            boolean active = (current == p);
            TextView tv = new TextView(this);
            tv.setText(p + "%");
            tv.setPadding(dp(11), dp(5), dp(11), dp(5));
            tv.setBackground(active
                    ? theme.rounded(this, theme.warningSoft, 16)
                    : theme.roundedBorder(this, theme.surface, theme.border, 16, 1));
            Theme.styleText(tv, 12f, active ? theme.warning : theme.textSecondary,
                    active ? Theme.FONT_BOLD : Theme.FONT_MEDIUM, true);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    repo.setWarnPercent(p);
                    buildWarnChips(holder);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            holder.addView(tv, lp);
        }
    }

    private LinearLayout buildSummaryStat(String val, String lbl) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView v = new TextView(this);
        v.setText(val);
        v.setSingleLine(true);
        Theme.styleText(v, 14.5f, theme.textPrimary, Theme.FONT_BOLD, true);
        TextView l = new TextView(this);
        l.setText(lbl);
        l.setPadding(0, dp(2), 0, 0);
        Theme.styleText(l, 11f, theme.textMuted, Theme.FONT_MEDIUM, false);
        col.addView(v);
        col.addView(l);
        return col;
    }

    private String formatHeatInfo(DataRepository.DayEntry e) {
        String date = fullDateFmt.format(new Date(e.millis));
        if (!e.hasRecord || e.totalBytes() == 0) {
            return date + "  •  No data recorded";
        }
        String st = e.mobileBytes > stats.limitBytes ? "Over limit" : "Under limit";
        return date + "  •  M: " + DataRepository.formatBytes(e.mobileBytes)
                + "  •  W: " + DataRepository.formatBytes(e.wifiBytes) + " (" + st + ")";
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

    private View buildHistoryRow(DataRepository.DayEntry e, long maxDay) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // Date badge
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
        LinearLayout.LayoutParams badgeTextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeTextLp.gravity = Gravity.CENTER_HORIZONTAL;
        badge.addView(dow, badgeTextLp);
        badge.addView(dnum, new LinearLayout.LayoutParams(badgeTextLp));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(42), dp(42));
        blp.rightMargin = dp(12);
        row.addView(badge, blp);

        // Middle stacked bar + labels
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
        mTxt.setText(DataRepository.formatBytes(e.mobileBytes));
        Theme.styleText(mTxt, 13.5f, over ? theme.danger : theme.textPrimary, Theme.FONT_BOLD, true);
        top.addView(mTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView wTxt = new TextView(this);
        wTxt.setText("Wi-Fi " + DataRepository.formatBytes(e.wifiBytes));
        Theme.styleText(wTxt, 12f, theme.wifi, Theme.FONT_MEDIUM, true);
        top.addView(wTxt);
        mid.addView(top);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(theme.rounded(this, theme.trackBg, 4));
        bar.setClipToOutline(true);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        barLp.topMargin = dp(6);
        float tot = Math.max(1f, (float) maxDay);
        float mf = Math.min(1f, e.mobileBytes / tot);
        float wf = Math.min(1f - mf, e.wifiBytes / tot);
        if (mf > 0.01f) {
            View mv = new View(this);
            mv.setBackground(theme.rounded(this, over ? theme.danger : theme.mobile, 4));
            bar.addView(mv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, mf));
        }
        if (wf > 0.01f) {
            View wv = new View(this);
            wv.setBackground(theme.rounded(this, theme.wifi, 4));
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

    // ==================== CUSTOM LIMIT DIALOG ====================
    private void showLimitDialog() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        LinearLayout box = makeCard(24, 20);
        box.setBackground(theme.roundedBorder(this, theme.surface, theme.border, 24, 1));

        TextView title = new TextView(this);
        title.setText("Daily Mobile Data Limit");
        Theme.styleText(title, 18, theme.textPrimary, Theme.FONT_BOLD, false);
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Choose a quick preset or enter a custom daily budget in MB.");
        sub.setPadding(0, dp(4), 0, dp(14));
        Theme.styleText(sub, 12.5f, theme.textSecondary, Theme.FONT_REGULAR, false);
        box.addView(sub);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(repo.getLimitMb()));
        input.setSelection(input.getText().length());
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(theme.roundedBorder(this, theme.surfaceAlt, theme.border, 12, 1));
        Theme.styleText(input, 17, theme.textPrimary, Theme.FONT_BOLD, true);
        box.addView(input);

        // Quick preset chips
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        long[] pVals = {512, 1024, 1536, 2048, 3072, 5120};
        String[] pLbls = {"500 MB", "1 GB", "1.5 GB", "2 GB", "3 GB", "5 GB"};
        for (int i = 0; i < pVals.length; i++) {
            final long mb = pVals[i];
            TextView chip = new TextView(this);
            chip.setText(pLbls[i]);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(theme.rounded(this, theme.mobileSoft, 18));
            Theme.styleText(chip, 12f, theme.mobile, Theme.FONT_BOLD, true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    input.setText(String.valueOf(mb));
                    input.setSelection(input.getText().length());
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(8);
            presets.addView(chip, clp);
        }
        hsv.addView(presets);
        box.addView(hsv, matchWrapMarginTop(12));

        // Action row
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = new TextView(this);
        cancel.setText("Cancel");
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(theme.rippleSurface(this, theme.surfaceAlt, 0, 12));
        Theme.styleText(cancel, 14f, theme.textSecondary, Theme.FONT_BOLD, false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        btns.addView(cancel, new LinearLayout.LayoutParams(0, dp(46), 1f));
        addGapW(btns, 10);

        TextView save = makePrimaryButton("Save Limit", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    long mb = Long.parseLong(input.getText().toString().trim());
                    if (mb >= 10 && mb <= 1024000) {
                        repo.setLimitMb(mb);
                        dialog.dismiss();
                        if (permissionGranted) {
                            stats = repo.computeStats();
                            renderCurrentTab(false);
                        }
                        Toast.makeText(MainActivity.this,
                                "Daily limit set to " + DataRepository.formatBytes(mb * DataRepository.MB),
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this, "Enter a value between 10 MB and 1 TB", Toast.LENGTH_SHORT).show();
                    }
                } catch (NumberFormatException ignored) {
                    Toast.makeText(MainActivity.this, "Please enter a valid number", Toast.LENGTH_SHORT).show();
                }
            }
        });
        btns.addView(save, new LinearLayout.LayoutParams(0, dp(46), 1.3f));
        box.addView(btns, matchWrapMarginTop(18));

        dialog.setContentView(box);
        if (dialog.getWindow() != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.90f);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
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
        View g = new View(this);
        row.addView(g, new LinearLayout.LayoutParams(dp(dp), 1));
    }

    private LinearLayout.LayoutParams matchWrapMarginTop(float topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int dp(float val) {
        return Theme.dp(this, val);
    }
}
