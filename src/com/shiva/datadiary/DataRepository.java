package com.shiva.datadiary;

import android.app.AppOpsManager;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Process;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persistence, date-range analytics, plan cycle, backup/restore, and NetworkStatsManager layer.
 * Preserves exact v1.1/v2.2 SharedPreferences keys ("history", "prefs", "limit")
 * so upgrading keeps all existing saved usage history.
 */
final class DataRepository {
    static final long MB = 1024L * 1024L;
    static final long GB = 1024L * MB;
    static final long DEFAULT_LIMIT_MB = 1536L;
    static final int DEFAULT_WARN_PERCENT = 80;

    static final int UNIT_AUTO = 0;
    static final int UNIT_MB = 1;
    static final int UNIT_GB = 2;

    static final int PRESET_TODAY = 0;
    static final int PRESET_YESTERDAY = 1;
    static final int PRESET_7D = 2;
    static final int PRESET_14D = 3;
    static final int PRESET_28D = 4;
    static final int PRESET_30D = 5;
    static final int PRESET_THIS_MONTH = 6;
    static final int PRESET_LAST_MONTH = 7;
    static final int PRESET_PLAN = 8;
    static final int PRESET_CUSTOM = 9;

    private static final long ONE_DAY_MS = 24L * 3600_000L;

    private static final ThreadLocal<SimpleDateFormat> KEY_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        }
    };

    private static final ThreadLocal<SimpleDateFormat> LABEL_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("MMM d", Locale.US);
        }
    };

    private static final ThreadLocal<SimpleDateFormat> FULL_LABEL_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("MMM d, yyyy", Locale.US);
        }
    };

    private static SimpleDateFormat keyFmt() { return KEY_FMT.get(); }
    private static SimpleDateFormat labelFmt() { return LABEL_FMT.get(); }
    private static SimpleDateFormat fullLabelFmt() { return FULL_LABEL_FMT.get(); }

    private final SharedPreferences history;
    private final SharedPreferences prefs;
    private final Context ctx;
    private final Map<Integer, AppMeta> appMetaCache = new HashMap<Integer, AppMeta>();

    static final class DayEntry {
        final String key;
        final long millis;
        final long mobileBytes;
        final long wifiBytes;
        final boolean hasRecord;
        final boolean isManual;

        DayEntry(String key, long millis, long mobileBytes, long wifiBytes, boolean hasRecord, boolean isManual) {
            this.key = key;
            this.millis = millis;
            this.mobileBytes = mobileBytes;
            this.wifiBytes = wifiBytes;
            this.hasRecord = hasRecord;
            this.isManual = isManual;
        }

        long totalBytes() {
            return mobileBytes + wifiBytes;
        }
    }

    static final class AppUsage {
        final int uid;
        final String name;
        final String packageName;
        final Drawable icon;
        final long mobileBytes;
        final long wifiBytes;
        final boolean isSystem;
        final boolean isTethering;

        AppUsage(int uid, String name, String packageName, Drawable icon,
                 long mobileBytes, long wifiBytes, boolean isSystem, boolean isTethering) {
            this.uid = uid;
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
            this.mobileBytes = mobileBytes;
            this.wifiBytes = wifiBytes;
            this.isSystem = isSystem;
            this.isTethering = isTethering;
        }

        long totalBytes() {
            return mobileBytes + wifiBytes;
        }

        long bytesFor(int filterMode) {
            if (filterMode == 1) return mobileBytes;
            if (filterMode == 2) return wifiBytes;
            return mobileBytes + wifiBytes;
        }
    }

    static final class AppMeta {
        final String name;
        final String packageName;
        final Drawable icon;
        final boolean isSystem;
        final boolean isTethering;

        AppMeta(String name, String packageName, Drawable icon, boolean isSystem, boolean isTethering) {
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
            this.isSystem = isSystem;
            this.isTethering = isTethering;
        }
    }

    static final class DateRange {
        final int preset;
        final String label;
        final String fromKey;
        final String toKey;
        final long fromMillis;
        final long toMillisInclusive; // end of day or now if today

        DateRange(int preset, String label, String fromKey, String toKey, long fromMillis, long toMillisInclusive) {
            this.preset = preset;
            this.label = label;
            this.fromKey = fromKey;
            this.toKey = toKey;
            this.fromMillis = fromMillis;
            this.toMillisInclusive = toMillisInclusive;
        }

        int dayCount() {
            long diff = Math.max(0L, toStartOfDay(toMillisInclusive) - toStartOfDay(fromMillis));
            return (int) Math.round(diff / (double) ONE_DAY_MS) + 1;
        }
    }

    static final class PlanConfig {
        final boolean enabled;
        final String startKey;
        final int days;
        final long totalBytes;

        PlanConfig(boolean enabled, String startKey, int days, long totalBytes) {
            this.enabled = enabled;
            this.startKey = startKey;
            this.days = days;
            this.totalBytes = totalBytes;
        }
    }

    static final class PlanStatus {
        final PlanConfig config;
        final String endKey;
        final long usedBytes;
        final long remainingBytes;
        final int daysElapsed;
        final int daysLeft;
        final long safePerDayBytes;

        PlanStatus(PlanConfig config, String endKey, long usedBytes, long remainingBytes,
                   int daysElapsed, int daysLeft, long safePerDayBytes) {
            this.config = config;
            this.endKey = endKey;
            this.usedBytes = usedBytes;
            this.remainingBytes = remainingBytes;
            this.daysElapsed = daysElapsed;
            this.daysLeft = daysLeft;
            this.safePerDayBytes = safePerDayBytes;
        }
    }

    static final class RangeStats {
        final DateRange range;
        final long mobileBytes;
        final long wifiBytes;
        final long priorMobileBytes;
        final int dayCount;
        final int activeDays;
        final long avgMobilePerDay;
        final int underDays;
        final int overDays;
        final DayEntry peakDay;
        final DayEntry lowActiveDay;
        final long weekdayAvg;
        final long weekendAvg;
        final boolean hasPriorData;

        RangeStats(DateRange range, long mobileBytes, long wifiBytes, long priorMobileBytes,
                   boolean hasPriorData, int dayCount, int activeDays, long avgMobilePerDay,
                   int underDays, int overDays, DayEntry peakDay, DayEntry lowActiveDay,
                   long weekdayAvg, long weekendAvg) {
            this.range = range;
            this.mobileBytes = mobileBytes;
            this.wifiBytes = wifiBytes;
            this.priorMobileBytes = priorMobileBytes;
            this.hasPriorData = hasPriorData;
            this.dayCount = dayCount;
            this.activeDays = activeDays;
            this.avgMobilePerDay = avgMobilePerDay;
            this.underDays = underDays;
            this.overDays = overDays;
            this.peakDay = peakDay;
            this.lowActiveDay = lowActiveDay;
            this.weekdayAvg = weekdayAvg;
            this.weekendAvg = weekendAvg;
        }

        int deltaPercent() {
            if (priorMobileBytes <= 0L) return 0;
            return (int) Math.round(((mobileBytes - priorMobileBytes) * 100.0) / priorMobileBytes);
        }
    }

    static final class OverviewStats {
        final long todayMobile;
        final long todayWifi;
        final long limitBytes;
        final long wifiLimitBytes;
        final int streakDays;
        final int bestStreakDays;
        final long monthMobile;
        final long monthWifi;
        final long forecastMobile;
        final long avg7DayMobile;
        final long totalRecordedMobile;
        final long totalRecordedWifi;
        final int recordedDays;
        final int daysUnderLimit;
        final int dayOfMonth;
        final int daysInMonth;
        final long lastSyncedMillis;

        OverviewStats(long todayMobile, long todayWifi, long limitBytes, long wifiLimitBytes,
                      int streakDays, int bestStreakDays,
                      long monthMobile, long monthWifi, long forecastMobile,
                      long avg7DayMobile, long totalRecordedMobile, long totalRecordedWifi,
                      int recordedDays, int daysUnderLimit, int dayOfMonth, int daysInMonth,
                      long lastSyncedMillis) {
            this.todayMobile = todayMobile;
            this.todayWifi = todayWifi;
            this.limitBytes = limitBytes;
            this.wifiLimitBytes = wifiLimitBytes;
            this.streakDays = streakDays;
            this.bestStreakDays = bestStreakDays;
            this.monthMobile = monthMobile;
            this.monthWifi = monthWifi;
            this.forecastMobile = forecastMobile;
            this.avg7DayMobile = avg7DayMobile;
            this.totalRecordedMobile = totalRecordedMobile;
            this.totalRecordedWifi = totalRecordedWifi;
            this.recordedDays = recordedDays;
            this.daysUnderLimit = daysUnderLimit;
            this.dayOfMonth = dayOfMonth;
            this.daysInMonth = daysInMonth;
            this.lastSyncedMillis = lastSyncedMillis;
        }
    }

    static final class RestoreResult {
        final int daysAdded;
        final int daysUpdated;
        final boolean settingsRestored;

        RestoreResult(int daysAdded, int daysUpdated, boolean settingsRestored) {
            this.daysAdded = daysAdded;
            this.daysUpdated = daysUpdated;
            this.settingsRestored = settingsRestored;
        }
    }

    DataRepository(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.history = this.ctx.getSharedPreferences("history", 0);
        this.prefs = this.ctx.getSharedPreferences("prefs", 0);
    }

    @SuppressWarnings("deprecation")
    boolean isUsageAccessAllowed() {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), ctx.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), ctx.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ==================== LIMITS & PREFERENCES ====================
    long getLimitBytes() {
        if (prefs.contains("limit_bytes")) {
            long b = prefs.getLong("limit_bytes", DEFAULT_LIMIT_MB * MB);
            if (b > 0L) return b;
        }
        long mb = prefs.getLong("limit", DEFAULT_LIMIT_MB);
        return (mb > 0L ? mb : DEFAULT_LIMIT_MB) * MB;
    }

    long getLimitMb() {
        return Math.max(1L, Math.round(getLimitBytes() / (double) MB));
    }

    void setLimitBytes(long bytes) {
        if (bytes <= 0L) return;
        long mb = Math.max(1L, Math.round(bytes / (double) MB));
        prefs.edit().putLong("limit_bytes", bytes).putLong("limit", mb).apply();
    }

    long getWifiLimitBytes() {
        long b = prefs.getLong("wifi_limit_bytes", 0L);
        return Math.max(0L, b);
    }

    void setWifiLimitBytes(long bytes) {
        prefs.edit().putLong("wifi_limit_bytes", Math.max(0L, bytes)).apply();
    }

    boolean isLimitInputGb() {
        return prefs.getBoolean("limit_input_gb", true);
    }

    void setLimitInputGb(boolean gb) {
        prefs.edit().putBoolean("limit_input_gb", gb).apply();
    }

    int getDisplayUnit() {
        int u = prefs.getInt("display_unit", UNIT_AUTO);
        return (u >= UNIT_AUTO && u <= UNIT_GB) ? u : UNIT_AUTO;
    }

    void setDisplayUnit(int unit) {
        prefs.edit().putInt("display_unit", unit).apply();
    }

    int getWarnPercent() {
        int p = prefs.getInt("warn_pct", DEFAULT_WARN_PERCENT);
        return (p >= 50 && p <= 99) ? p : DEFAULT_WARN_PERCENT;
    }

    void setWarnPercent(int pct) {
        prefs.edit().putInt("warn_pct", pct).apply();
    }

    int getRetentionDays() {
        return prefs.getInt("retention_days", 0); // 0 = keep forever
    }

    void setRetentionDays(int days) {
        prefs.edit().putInt("retention_days", Math.max(0, days)).apply();
    }

    boolean isAlertsEnabled() {
        return prefs.getBoolean("alerts_enabled", false);
    }

    void setAlertsEnabled(boolean enabled) {
        prefs.edit().putBoolean("alerts_enabled", enabled).apply();
    }

    String getLastAlertKey() {
        return prefs.getString("alert_last_key", "");
    }

    int getLastAlertLevel() {
        return prefs.getInt("alert_last_level", 0);
    }

    void recordAlertSent(String dayKey, int level) {
        prefs.edit().putString("alert_last_key", dayKey).putInt("alert_last_level", level).apply();
    }

    boolean isDarkTheme() {
        if (prefs.contains("dark_theme")) {
            return prefs.getBoolean("dark_theme", true);
        }
        int uiMode = ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return uiMode != android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }

    void setDarkTheme(boolean dark) {
        prefs.edit().putBoolean("dark_theme", dark).apply();
    }

    long getLastSynced() {
        return prefs.getLong("last_synced", 0L);
    }

    // ==================== PLAN / RECHARGE CYCLE ====================
    PlanConfig getPlanConfig() {
        boolean en = prefs.getBoolean("plan_enabled", false);
        String start = prefs.getString("plan_start", keyFmt().format(day(0).getTime()));
        int days = prefs.getInt("plan_days", 28);
        if (days < 1) days = 28;
        long total = prefs.getLong("plan_total_bytes", 42L * GB);
        if (total < MB) total = 42L * GB;
        return new PlanConfig(en, start, days, total);
    }

    void setPlanConfig(PlanConfig cfg) {
        prefs.edit()
                .putBoolean("plan_enabled", cfg.enabled)
                .putString("plan_start", cfg.startKey)
                .putInt("plan_days", Math.max(1, cfg.days))
                .putLong("plan_total_bytes", Math.max(MB, cfg.totalBytes))
                .apply();
    }

    PlanStatus computePlanStatus() {
        PlanConfig cfg = getPlanConfig();
        long startMs = parseKeyMillis(cfg.startKey);
        if (startMs <= 0L) startMs = day(0).getTimeInMillis();
        Calendar endCal = Calendar.getInstance();
        endCal.setTimeInMillis(startMs);
        endCal.add(Calendar.DATE, cfg.days - 1);
        long endMs = endCal.getTimeInMillis();
        String endKey = keyFmt().format(new Date(endMs));

        long todayMs = day(0).getTimeInMillis();
        long used = 0L;
        Calendar iter = Calendar.getInstance();
        iter.setTimeInMillis(startMs);
        for (int i = 0; i < cfg.days; i++) {
            long ms = iter.getTimeInMillis();
            if (ms > todayMs) break;
            used += getDayBytes(keyFmt().format(new Date(ms)))[0];
            iter.add(Calendar.DATE, 1);
        }

        int elapsed = (int) Math.max(0, Math.min(cfg.days,
                Math.round((todayMs - startMs) / (double) ONE_DAY_MS) + 1));
        int left;
        if (todayMs <= endMs) {
            left = (int) Math.max(1, Math.round((endMs - todayMs) / (double) ONE_DAY_MS) + 1);
        } else {
            left = 0;
        }
        long remaining = cfg.totalBytes - used;
        long safePerDay = (left > 0 && remaining > 0) ? remaining / left : 0L;
        return new PlanStatus(cfg, endKey, used, remaining, elapsed, left, safePerDay);
    }

    // ==================== MANUAL DAY OVERRIDES ====================
    private Set<String> getManualDaySet() {
        Set<String> s = prefs.getStringSet("manual_days", null);
        return s == null ? new HashSet<String>() : new HashSet<String>(s);
    }

    boolean isManualDay(String key) {
        return getManualDaySet().contains(key);
    }

    void setManualDay(String key, long mobileBytes, long wifiBytes) {
        long m = Math.max(0L, mobileBytes);
        long w = Math.max(0L, wifiBytes);
        history.edit().putString(key, m + "," + w).apply();
        Set<String> manual = getManualDaySet();
        manual.add(key);
        prefs.edit().putStringSet("manual_days", manual).apply();
    }

    void clearManualDay(String key) {
        Set<String> manual = getManualDaySet();
        manual.remove(key);
        prefs.edit().putStringSet("manual_days", manual).apply();
        history.edit().remove(key).apply();
    }

    // ==================== DATE HELPERS & RANGES ====================
    Calendar day(int ago) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DATE, -ago);
        return c;
    }

    static long toStartOfDay(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    static long toEndOfDay(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        c.set(Calendar.HOUR_OF_DAY, 23);
        c.set(Calendar.MINUTE, 59);
        c.set(Calendar.SECOND, 59);
        c.set(Calendar.MILLISECOND, 999);
        return c.getTimeInMillis();
    }

    static String formatKey(long millis) {
        return keyFmt().format(new Date(millis));
    }

    static String formatShortDate(long millis) {
        return labelFmt().format(new Date(millis));
    }

    static String formatFullDate(long millis) {
        return fullLabelFmt().format(new Date(millis));
    }

    static long parseKeyMillis(String dayKey) {
        if (dayKey == null || dayKey.isEmpty()) return 0L;
        try {
            Date d = keyFmt().parse(dayKey);
            return d != null ? toStartOfDay(d.getTime()) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    DateRange buildPresetRange(int preset) {
        long now = System.currentTimeMillis();
        Calendar c;
        switch (preset) {
            case PRESET_YESTERDAY: {
                long from = day(1).getTimeInMillis();
                long to = toEndOfDay(from);
                String k = formatKey(from);
                return new DateRange(preset, "Yesterday", k, k, from, to);
            }
            case PRESET_7D: {
                long from = day(6).getTimeInMillis();
                return new DateRange(preset, "Last 7 Days", formatKey(from), formatKey(now), from, now);
            }
            case PRESET_14D: {
                long from = day(13).getTimeInMillis();
                return new DateRange(preset, "Last 14 Days", formatKey(from), formatKey(now), from, now);
            }
            case PRESET_28D: {
                long from = day(27).getTimeInMillis();
                return new DateRange(preset, "Last 28 Days", formatKey(from), formatKey(now), from, now);
            }
            case PRESET_30D: {
                long from = day(29).getTimeInMillis();
                return new DateRange(preset, "Last 30 Days", formatKey(from), formatKey(now), from, now);
            }
            case PRESET_THIS_MONTH: {
                c = Calendar.getInstance();
                c.set(Calendar.DAY_OF_MONTH, 1);
                long from = toStartOfDay(c.getTimeInMillis());
                return new DateRange(preset, "This Month", formatKey(from), formatKey(now), from, now);
            }
            case PRESET_LAST_MONTH: {
                c = Calendar.getInstance();
                c.set(Calendar.DAY_OF_MONTH, 1);
                c.add(Calendar.MONTH, -1);
                long from = toStartOfDay(c.getTimeInMillis());
                c.set(Calendar.DAY_OF_MONTH, c.getActualMaximum(Calendar.DAY_OF_MONTH));
                long to = toEndOfDay(c.getTimeInMillis());
                return new DateRange(preset, "Last Month", formatKey(from), formatKey(to), from, to);
            }
            case PRESET_PLAN: {
                PlanConfig cfg = getPlanConfig();
                long from = parseKeyMillis(cfg.startKey);
                if (from <= 0L) from = day(0).getTimeInMillis();
                c = Calendar.getInstance();
                c.setTimeInMillis(from);
                c.add(Calendar.DATE, cfg.days - 1);
                long planEnd = toEndOfDay(c.getTimeInMillis());
                long to = Math.min(planEnd, now);
                if (to < from) to = planEnd;
                return new DateRange(preset, "Plan Cycle", formatKey(from), formatKey(planEnd), from, to);
            }
            case PRESET_TODAY:
            default: {
                long from = day(0).getTimeInMillis();
                String k = formatKey(from);
                return new DateRange(PRESET_TODAY, "Today", k, k, from, now);
            }
        }
    }

    DateRange buildCustomRange(long fromMillis, long toMillis) {
        long start = toStartOfDay(Math.min(fromMillis, toMillis));
        long endDay = toStartOfDay(Math.max(fromMillis, toMillis));
        long now = System.currentTimeMillis();
        long today = day(0).getTimeInMillis();
        long endInclusive = (endDay == today) ? now : toEndOfDay(endDay);
        String fk = formatKey(start);
        String tk = formatKey(endDay);
        String lbl = fk.equals(tk)
                ? formatShortDate(start)
                : formatShortDate(start) + " – " + formatShortDate(endDay);
        return new DateRange(PRESET_CUSTOM, lbl, fk, tk, start, endInclusive);
    }

    // ==================== HISTORY SYNC & STORAGE ====================
    long[] getDayBytes(String dayKey) {
        String raw = history.getString(dayKey, null);
        if (raw == null || raw.isEmpty()) return new long[]{0L, 0L};
        try {
            String[] p = raw.split(",");
            long m = p.length > 0 ? Long.parseLong(p[0]) : 0L;
            long w = p.length > 1 ? Long.parseLong(p[1]) : 0L;
            return new long[]{Math.max(0L, m), Math.max(0L, w)};
        } catch (Exception e) {
            return new long[]{0L, 0L};
        }
    }

    @SuppressWarnings("deprecation")
    private long queryDeviceTotal(NetworkStatsManager nsm, int type, long from, long to) {
        if (nsm == null) return 0L;
        try {
            NetworkStats.Bucket b = nsm.querySummaryForDevice(type, null, from, to);
            return b == null ? 0L : Math.max(0L, b.getRxBytes() + b.getTxBytes());
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /**
     * Syncs the last 90 days from Android NetworkStatsManager.
     * Saved figures are never lowered when Android prunes old stats,
     * and manually overridden days are respected untouched.
     */
    @SuppressWarnings("deprecation")
    void sync90Days() {
        NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
        if (nsm == null) return;
        Set<String> manual = getManualDaySet();
        SharedPreferences.Editor editor = history.edit();
        long now = System.currentTimeMillis();
        for (int i = 0; i < 90; i++) {
            long from = day(i).getTimeInMillis();
            long to = (i == 0) ? now : day(i - 1).getTimeInMillis();
            String k = keyFmt().format(new Date(from));
            if (manual.contains(k)) continue;
            long m = queryDeviceTotal(nsm, ConnectivityManager.TYPE_MOBILE, from, to);
            long w = queryDeviceTotal(nsm, ConnectivityManager.TYPE_WIFI, from, to);
            long[] old = getDayBytes(k);
            if (m + w > 0 || old[0] + old[1] > 0) {
                long nm = Math.max(m, old[0]);
                long nw = Math.max(w, old[1]);
                editor.putString(k, nm + "," + nw);
            }
        }
        editor.apply();
        pruneHistoryIfNeeded();
        prefs.edit().putLong("last_synced", now).apply();
    }

    void pruneHistoryIfNeeded() {
        int keepDays = getRetentionDays();
        if (keepDays <= 0) return;
        long cutoff = day(keepDays).getTimeInMillis();
        SharedPreferences.Editor editor = history.edit();
        boolean changed = false;
        for (String k : new ArrayList<String>(history.getAll().keySet())) {
            long ms = parseKeyMillis(k);
            if (ms > 0L && ms < cutoff) {
                editor.remove(k);
                changed = true;
            }
        }
        if (changed) editor.apply();
    }

    // ==================== STATS & RECORDS ====================
    OverviewStats computeStats() {
        long limitBytes = getLimitBytes();
        long wifiLimitBytes = getWifiLimitBytes();
        String todayKey = keyFmt().format(day(0).getTime());
        long[] today = getDayBytes(todayKey);

        int streak = 0;
        for (int i = 1; i < 365; i++) {
            String k = keyFmt().format(day(i).getTime());
            if (!history.contains(k) || getDayBytes(k)[0] > limitBytes) break;
            streak++;
        }

        List<String> keys = new ArrayList<String>(history.getAll().keySet());
        Collections.sort(keys);
        long totalM = 0L, totalW = 0L;
        int underCount = 0;
        int bestStreak = 0;
        int running = 0;
        String prevKey = null;
        for (String k : keys) {
            long[] v = getDayBytes(k);
            totalM += v[0];
            totalW += v[1];
            boolean under = v[0] <= limitBytes;
            if (under) underCount++;
            if (under) {
                if (prevKey != null && isNextDay(prevKey, k)) {
                    running++;
                } else {
                    running = 1;
                }
                if (running > bestStreak) bestStreak = running;
            } else {
                running = 0;
            }
            prevKey = k;
        }
        if (streak > bestStreak) bestStreak = streak;

        Calendar now = Calendar.getInstance();
        int dom = Math.max(1, now.get(Calendar.DAY_OF_MONTH));
        int dim = now.getActualMaximum(Calendar.DAY_OF_MONTH);
        long monthM = 0L, monthW = 0L;
        for (int i = 0; i < dom; i++) {
            long[] v = getDayBytes(keyFmt().format(day(i).getTime()));
            monthM += v[0];
            monthW += v[1];
        }
        long forecastM = Math.round(((double) monthM / dom) * dim);

        long sum7 = 0L;
        int count7 = 0;
        for (int i = 0; i < 7; i++) {
            String k = keyFmt().format(day(i).getTime());
            if (history.contains(k) || i == 0) {
                sum7 += getDayBytes(k)[0];
                count7++;
            }
        }
        long avg7 = count7 > 0 ? sum7 / count7 : 0L;

        return new OverviewStats(
                today[0], today[1], limitBytes, wifiLimitBytes,
                streak, bestStreak,
                monthM, monthW, forecastM,
                avg7, totalM, totalW,
                keys.size(), underCount, dom, dim,
                getLastSynced()
        );
    }

    RangeStats computeRangeStats(DateRange range) {
        long limitBytes = getLimitBytes();
        List<DayEntry> entries = getEntriesInRange(range, false);
        long mSum = 0L, wSum = 0L;
        int active = 0, under = 0, over = 0;
        DayEntry peak = null;
        DayEntry low = null;
        long wdSum = 0L, weSum = 0L;
        int wdCount = 0, weCount = 0;
        Calendar cal = Calendar.getInstance();

        for (DayEntry e : entries) {
            mSum += e.mobileBytes;
            wSum += e.wifiBytes;
            if (e.hasRecord || e.totalBytes() > 0L) {
                if (e.mobileBytes > 0L) {
                    active++;
                    if (low == null || e.mobileBytes < low.mobileBytes) low = e;
                }
                if (peak == null || e.mobileBytes > peak.mobileBytes) peak = e;
                if (e.mobileBytes > limitBytes) over++;
                else under++;

                cal.setTimeInMillis(e.millis);
                int dow = cal.get(Calendar.DAY_OF_WEEK);
                if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) {
                    weSum += e.mobileBytes;
                    weCount++;
                } else {
                    wdSum += e.mobileBytes;
                    wdCount++;
                }
            }
        }

        int totalDays = Math.max(1, entries.size());
        long avg = mSum / totalDays;
        long wdAvg = wdCount > 0 ? wdSum / wdCount : 0L;
        long weAvg = weCount > 0 ? weSum / weCount : 0L;

        // Equal-length prior period comparison
        Calendar pCal = Calendar.getInstance();
        pCal.setTimeInMillis(toStartOfDay(range.fromMillis));
        pCal.add(Calendar.DATE, -totalDays);
        long priorM = 0L;
        boolean hasPrior = false;
        for (int i = 0; i < totalDays; i++) {
            String pk = formatKey(pCal.getTimeInMillis());
            if (history.contains(pk)) {
                hasPrior = true;
                priorM += getDayBytes(pk)[0];
            }
            pCal.add(Calendar.DATE, 1);
        }

        return new RangeStats(range, mSum, wSum, priorM, hasPrior,
                totalDays, active, avg, under, over, peak, low, wdAvg, weAvg);
    }

    private boolean isNextDay(String a, String b) {
        try {
            Date da = keyFmt().parse(a);
            Date db = keyFmt().parse(b);
            if (da == null || db == null) return false;
            long diff = Math.abs(db.getTime() - da.getTime());
            return diff >= 20L * 3600_000L && diff <= 28L * 3600_000L;
        } catch (Exception e) {
            return false;
        }
    }

    List<DayEntry> getRecentDays(int count) {
        Set<String> manual = getManualDaySet();
        List<DayEntry> out = new ArrayList<DayEntry>(count);
        for (int i = count - 1; i >= 0; i--) {
            long ms = day(i).getTimeInMillis();
            String k = keyFmt().format(new Date(ms));
            boolean exists = history.contains(k);
            long[] v = getDayBytes(k);
            out.add(new DayEntry(k, ms, v[0], v[1], exists, manual.contains(k)));
        }
        return out;
    }

    List<DayEntry> getEntriesInRange(DateRange range, boolean descending) {
        Set<String> manual = getManualDaySet();
        long start = toStartOfDay(range.fromMillis);
        long endDay = toStartOfDay(range.toMillisInclusive);
        long today = day(0).getTimeInMillis();
        if (endDay > today) endDay = today;

        List<DayEntry> out = new ArrayList<DayEntry>();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(start);
        int safety = 0;
        while (c.getTimeInMillis() <= endDay && safety < 400) {
            long ms = c.getTimeInMillis();
            String k = keyFmt().format(new Date(ms));
            boolean exists = history.contains(k);
            long[] v = getDayBytes(k);
            out.add(new DayEntry(k, ms, v[0], v[1], exists, manual.contains(k)));
            c.add(Calendar.DATE, 1);
            safety++;
        }
        if (descending) Collections.reverse(out);
        return out;
    }

    List<DayEntry> getAllHistoryDesc() {
        Set<String> manual = getManualDaySet();
        List<String> keys = new ArrayList<String>(history.getAll().keySet());
        Collections.sort(keys, Collections.reverseOrder());
        List<DayEntry> out = new ArrayList<DayEntry>(keys.size());
        for (String k : keys) {
            long ms = parseKeyMillis(k);
            long[] v = getDayBytes(k);
            out.add(new DayEntry(k, ms, v[0], v[1], true, manual.contains(k)));
        }
        return out;
    }

    // ==================== CSV & JSON BACKUP / RESTORE ====================
    String buildCsv(List<DayEntry> entries) {
        long limitBytes = getLimitBytes();
        StringBuilder csv = new StringBuilder("date,mobile_mb,wifi_mb,total_mb,status,source\n");
        for (DayEntry e : entries) {
            if (!e.hasRecord && e.totalBytes() == 0L) continue;
            String status = e.mobileBytes > limitBytes ? "over_limit" : "under_limit";
            String src = e.isManual ? "manual" : "auto";
            csv.append(e.key)
                    .append(',')
                    .append(String.format(Locale.US, "%.2f", e.mobileBytes / (double) MB))
                    .append(',')
                    .append(String.format(Locale.US, "%.2f", e.wifiBytes / (double) MB))
                    .append(',')
                    .append(String.format(Locale.US, "%.2f", e.totalBytes() / (double) MB))
                    .append(',')
                    .append(status)
                    .append(',')
                    .append(src)
                    .append('\n');
        }
        return csv.toString();
    }

    String exportJson() throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "DataDiary");
        root.put("schemaVersion", 1);
        root.put("exportedAt", System.currentTimeMillis());

        JSONObject settings = new JSONObject();
        settings.put("limitBytes", getLimitBytes());
        settings.put("wifiLimitBytes", getWifiLimitBytes());
        settings.put("limitInputGb", isLimitInputGb());
        settings.put("displayUnit", getDisplayUnit());
        settings.put("warnPercent", getWarnPercent());
        settings.put("retentionDays", getRetentionDays());
        settings.put("darkTheme", isDarkTheme());
        settings.put("alertsEnabled", isAlertsEnabled());
        PlanConfig plan = getPlanConfig();
        JSONObject planObj = new JSONObject();
        planObj.put("enabled", plan.enabled);
        planObj.put("startKey", plan.startKey);
        planObj.put("days", plan.days);
        planObj.put("totalBytes", plan.totalBytes);
        settings.put("plan", planObj);
        root.put("settings", settings);

        JSONArray histArr = new JSONArray();
        List<DayEntry> all = getAllHistoryDesc();
        Collections.reverse(all);
        for (DayEntry e : all) {
            JSONObject obj = new JSONObject();
            obj.put("date", e.key);
            obj.put("mobileBytes", e.mobileBytes);
            obj.put("wifiBytes", e.wifiBytes);
            obj.put("manual", e.isManual);
            histArr.put(obj);
        }
        root.put("history", histArr);
        return root.toString(2);
    }

    RestoreResult importJson(String json, boolean replace) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray histArr = root.optJSONArray("history");
        if (histArr == null) throw new IllegalArgumentException("Invalid Data Diary backup file (missing history).");

        SharedPreferences.Editor he = history.edit();
        Set<String> manual = replace ? new HashSet<String>() : getManualDaySet();
        if (replace) he.clear();

        int added = 0;
        int updated = 0;
        for (int i = 0; i < histArr.length(); i++) {
            JSONObject o = histArr.getJSONObject(i);
            String dateKey = o.optString("date", "").trim();
            if (dateKey.length() != 10) continue;
            long m = Math.max(0L, o.optLong("mobileBytes", 0L));
            long w = Math.max(0L, o.optLong("wifiBytes", 0L));
            boolean isMan = o.optBoolean("manual", false);
            if (replace || !history.contains(dateKey)) {
                he.putString(dateKey, m + "," + w);
                if (isMan) manual.add(dateKey);
                added++;
            } else {
                long[] old = getDayBytes(dateKey);
                long nm = isMan ? m : Math.max(m, old[0]);
                long nw = isMan ? w : Math.max(w, old[1]);
                if (nm != old[0] || nw != old[1] || isMan) {
                    he.putString(dateKey, nm + "," + nw);
                    if (isMan) manual.add(dateKey);
                    updated++;
                }
            }
        }
        he.apply();
        prefs.edit().putStringSet("manual_days", manual).apply();

        boolean settingsRestored = false;
        JSONObject s = root.optJSONObject("settings");
        if (s != null) {
            if (s.has("limitBytes")) setLimitBytes(s.optLong("limitBytes", DEFAULT_LIMIT_MB * MB));
            if (s.has("wifiLimitBytes")) setWifiLimitBytes(s.optLong("wifiLimitBytes", 0L));
            if (s.has("limitInputGb")) setLimitInputGb(s.optBoolean("limitInputGb", true));
            if (s.has("displayUnit")) setDisplayUnit(s.optInt("displayUnit", UNIT_AUTO));
            if (s.has("warnPercent")) setWarnPercent(s.optInt("warnPercent", DEFAULT_WARN_PERCENT));
            if (s.has("retentionDays")) setRetentionDays(s.optInt("retentionDays", 0));
            if (s.has("darkTheme")) setDarkTheme(s.optBoolean("darkTheme", true));
            if (s.has("alertsEnabled")) setAlertsEnabled(s.optBoolean("alertsEnabled", false));
            JSONObject p = s.optJSONObject("plan");
            if (p != null) {
                setPlanConfig(new PlanConfig(
                        p.optBoolean("enabled", false),
                        p.optString("startKey", formatKey(day(0).getTimeInMillis())),
                        p.optInt("days", 28),
                        p.optLong("totalBytes", 42L * GB)
                ));
            }
            settingsRestored = true;
        }
        return new RestoreResult(added, updated, settingsRestored);
    }

    // ==================== PER-APP USAGE QUERIES ====================
    @SuppressWarnings("deprecation")
    List<AppUsage> queryAppUsage(long fromMillis, long toMillis) {
        NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
        if (nsm == null) return Collections.emptyList();

        long from = Math.max(0L, fromMillis);
        long to = Math.max(from + 1L, toMillis);

        Map<Integer, long[]> map = new HashMap<Integer, long[]>();
        accumulateStats(nsm, ConnectivityManager.TYPE_MOBILE, from, to, map, 0);
        accumulateStats(nsm, ConnectivityManager.TYPE_WIFI, from, to, map, 1);

        List<AppUsage> out = new ArrayList<AppUsage>();
        for (Map.Entry<Integer, long[]> entry : map.entrySet()) {
            long[] v = entry.getValue();
            if (v[0] + v[1] < 1024L) continue;
            int uid = entry.getKey();
            AppMeta meta = resolveAppMeta(uid);
            out.add(new AppUsage(uid, meta.name, meta.packageName, meta.icon,
                    v[0], v[1], meta.isSystem, meta.isTethering));
        }

        Collections.sort(out, new Comparator<AppUsage>() {
            @Override public int compare(AppUsage a, AppUsage b) {
                return Long.compare(b.totalBytes(), a.totalBytes());
            }
        });
        return out;
    }

    @SuppressWarnings("deprecation")
    List<DayEntry> queryAppDailyUsage(int uid, DateRange range) {
        NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
        List<DayEntry> days = getEntriesInRange(range, false);
        int maxDays = 31;
        if (days.size() > maxDays) {
            days = new ArrayList<DayEntry>(days.subList(days.size() - maxDays, days.size()));
        }
        if (nsm == null) return days;

        long now = System.currentTimeMillis();
        long today = day(0).getTimeInMillis();
        List<DayEntry> out = new ArrayList<DayEntry>(days.size());
        for (DayEntry d : days) {
            long from = d.millis;
            long to = (d.millis == today) ? now : (d.millis + ONE_DAY_MS - 1L);
            long m = queryUidBytes(nsm, ConnectivityManager.TYPE_MOBILE, uid, from, to);
            long w = queryUidBytes(nsm, ConnectivityManager.TYPE_WIFI, uid, from, to);
            out.add(new DayEntry(d.key, d.millis, m, w, m + w > 0L, false));
        }
        return out;
    }

    private long queryUidBytes(NetworkStatsManager nsm, int type, int uid, long from, long to) {
        NetworkStats stats = null;
        long sum = 0L;
        try {
            stats = nsm.queryDetailsForUid(type, null, from, to, uid);
            if (stats == null) return 0L;
            NetworkStats.Bucket bucket = new NetworkStats.Bucket();
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket);
                sum += Math.max(0L, bucket.getRxBytes() + bucket.getTxBytes());
            }
        } catch (Throwable ignored) {
        } finally {
            if (stats != null) {
                try { stats.close(); } catch (Throwable ignored) {}
            }
        }
        return sum;
    }

    private void accumulateStats(NetworkStatsManager nsm, int type, long from, long to,
                                 Map<Integer, long[]> map, int idx) {
        NetworkStats stats = null;
        try {
            stats = nsm.querySummary(type, null, from, to);
            if (stats == null) return;
            NetworkStats.Bucket bucket = new NetworkStats.Bucket();
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket);
                int uid = bucket.getUid();
                long bytes = Math.max(0L, bucket.getRxBytes() + bucket.getTxBytes());
                if (bytes <= 0L) continue;
                long[] acc = map.get(uid);
                if (acc == null) {
                    acc = new long[2];
                    map.put(uid, acc);
                }
                acc[idx] += bytes;
            }
        } catch (Throwable ignored) {
        } finally {
            if (stats != null) {
                try { stats.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private AppMeta resolveAppMeta(int uid) {
        AppMeta cached = appMetaCache.get(uid);
        if (cached != null) return cached;

        AppMeta meta;
        if (uid == NetworkStats.Bucket.UID_TETHERING) {
            meta = new AppMeta("Hotspot & Tethering", "system.tethering", null, true, true);
        } else if (uid == NetworkStats.Bucket.UID_REMOVED) {
            meta = new AppMeta("Uninstalled Apps", "system.removed", null, true, false);
        } else if (uid < 1000) {
            meta = new AppMeta("Android OS & System", "android.system", null, true, false);
        } else {
            PackageManager pm = ctx.getPackageManager();
            String[] pkgs = pm.getPackagesForUid(uid);
            if (pkgs != null && pkgs.length > 0) {
                String pkg = pkgs[0];
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    CharSequence labelCs = pm.getApplicationLabel(ai);
                    String label = labelCs != null ? labelCs.toString() : pkg;
                    Drawable icon = null;
                    try { icon = pm.getApplicationIcon(ai); } catch (Throwable ignored) {}
                    boolean sys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    meta = new AppMeta(label, pkg, icon, sys, false);
                } catch (Throwable e) {
                    meta = new AppMeta(pkg, pkg, null, false, false);
                }
            } else {
                meta = new AppMeta("System / Other (" + uid + ")", "uid." + uid, null, true, false);
            }
        }
        appMetaCache.put(uid, meta);
        return meta;
    }

    // ==================== PARSING & FORMATTING ====================
    static long parseBytesFromInput(String raw, boolean isGb) {
        if (raw == null) return -1L;
        String clean = raw.trim().replace(",", "");
        if (clean.isEmpty()) return -1L;
        try {
            double val = Double.parseDouble(clean);
            if (val <= 0 || Double.isNaN(val) || Double.isInfinite(val)) return -1L;
            return Math.round(val * (isGb ? GB : MB));
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    String formatBytesPref(long bytes) {
        return formatBytes(bytes, getDisplayUnit());
    }

    static String formatBytes(long bytes) {
        return formatBytes(bytes, UNIT_AUTO);
    }

    static String formatBytes(long bytes, int unitMode) {
        if (bytes < 0) bytes = 0;
        if (unitMode == UNIT_GB) {
            return String.format(Locale.US, "%.2f GB", bytes / (double) GB);
        }
        if (unitMode == UNIT_MB) {
            double mb = bytes / (double) MB;
            return mb >= 100 ? String.format(Locale.US, "%.0f MB", mb)
                    : String.format(Locale.US, "%.1f MB", mb);
        }
        if (bytes >= GB) {
            return String.format(Locale.US, "%.2f GB", bytes / (double) GB);
        }
        if (bytes >= 100 * MB) {
            return String.format(Locale.US, "%.0f MB", bytes / (double) MB);
        }
        if (bytes >= MB) {
            return String.format(Locale.US, "%.1f MB", bytes / (double) MB);
        }
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
    }

    static String formatNumberOnly(long bytes) {
        return formatNumberOnly(bytes, UNIT_AUTO);
    }

    static String formatNumberOnly(long bytes, int unitMode) {
        if (bytes < 0) bytes = 0;
        if (unitMode == UNIT_GB) return String.format(Locale.US, "%.2f", bytes / (double) GB);
        if (unitMode == UNIT_MB) {
            double mb = bytes / (double) MB;
            return mb >= 10 ? String.format(Locale.US, "%.0f", mb) : String.format(Locale.US, "%.1f", mb);
        }
        if (bytes >= GB) return String.format(Locale.US, "%.2f", bytes / (double) GB);
        if (bytes >= 10 * MB) return String.format(Locale.US, "%.0f", bytes / (double) MB);
        if (bytes >= MB) return String.format(Locale.US, "%.1f", bytes / (double) MB);
        return String.format(Locale.US, "%.0f", bytes / 1024.0);
    }

    static String formatUnitOnly(long bytes, int unitMode) {
        if (unitMode == UNIT_GB) return "GB";
        if (unitMode == UNIT_MB) return "MB";
        if (bytes >= GB) return "GB";
        if (bytes >= MB) return "MB";
        return "KB";
    }
}
