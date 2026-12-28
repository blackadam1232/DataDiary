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
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Persistence and NetworkStatsManager query layer.
 * Preserves exact v1.1 SharedPreferences keys ("history", "prefs", "limit")
 * so upgrading keeps all existing saved usage history.
 */
final class DataRepository {
    static final long MB = 1024L * 1024L;
    static final long GB = 1024L * MB;
    static final long DEFAULT_LIMIT_MB = 1536L;
    static final int DEFAULT_WARN_PERCENT = 80;
    static final int RANGE_TODAY = 0;
    static final int RANGE_7D = 1;
    static final int RANGE_MONTH = 2;

    private static final ThreadLocal<SimpleDateFormat> KEY_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        }
    };

    private static SimpleDateFormat keyFmt() {
        return KEY_FMT.get();
    }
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

        DayEntry(String key, long millis, long mobileBytes, long wifiBytes, boolean hasRecord) {
            this.key = key;
            this.millis = millis;
            this.mobileBytes = mobileBytes;
            this.wifiBytes = wifiBytes;
            this.hasRecord = hasRecord;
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

        AppUsage(int uid, String name, String packageName, Drawable icon,
                 long mobileBytes, long wifiBytes, boolean isSystem) {
            this.uid = uid;
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
            this.mobileBytes = mobileBytes;
            this.wifiBytes = wifiBytes;
            this.isSystem = isSystem;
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

        AppMeta(String name, String packageName, Drawable icon, boolean isSystem) {
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
            this.isSystem = isSystem;
        }
    }

    static final class OverviewStats {
        final long todayMobile;
        final long todayWifi;
        final long limitBytes;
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

        OverviewStats(long todayMobile, long todayWifi, long limitBytes,
                      int streakDays, int bestStreakDays,
                      long monthMobile, long monthWifi, long forecastMobile,
                      long avg7DayMobile, long totalRecordedMobile, long totalRecordedWifi,
                      int recordedDays, int daysUnderLimit, int dayOfMonth, int daysInMonth,
                      long lastSyncedMillis) {
            this.todayMobile = todayMobile;
            this.todayWifi = todayWifi;
            this.limitBytes = limitBytes;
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

    long getLimitMb() {
        long v = prefs.getLong("limit", DEFAULT_LIMIT_MB);
        return v > 0 ? v : DEFAULT_LIMIT_MB;
    }

    void setLimitMb(long mb) {
        if (mb > 0) prefs.edit().putLong("limit", mb).apply();
    }

    int getWarnPercent() {
        int p = prefs.getInt("warn_pct", DEFAULT_WARN_PERCENT);
        return (p >= 50 && p <= 99) ? p : DEFAULT_WARN_PERCENT;
    }

    void setWarnPercent(int pct) {
        prefs.edit().putInt("warn_pct", pct).apply();
    }

    boolean isDarkTheme() {
        if (prefs.contains("dark_theme")) {
            return prefs.getBoolean("dark_theme", true);
        }
        int uiMode = ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        if (uiMode == android.content.res.Configuration.UI_MODE_NIGHT_NO) {
            return false;
        }
        return true;
    }

    void setDarkTheme(boolean dark) {
        prefs.edit().putBoolean("dark_theme", dark).apply();
    }

    long getLastSynced() {
        return prefs.getLong("last_synced", 0L);
    }

    Calendar day(int ago) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DATE, -ago);
        return c;
    }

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
     * Saved figures are never lowered when Android prunes old system stats.
     */
    @SuppressWarnings("deprecation")
    void sync90Days() {
        NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
        if (nsm == null) return;
        SharedPreferences.Editor editor = history.edit();
        long now = System.currentTimeMillis();
        for (int i = 0; i < 90; i++) {
            long from = day(i).getTimeInMillis();
            long to = (i == 0) ? now : day(i - 1).getTimeInMillis();
            long m = queryDeviceTotal(nsm, ConnectivityManager.TYPE_MOBILE, from, to);
            long w = queryDeviceTotal(nsm, ConnectivityManager.TYPE_WIFI, from, to);
            String k = keyFmt().format(new Date(from));
            long[] old = getDayBytes(k);
            if (m + w > 0 || old[0] + old[1] > 0) {
                long nm = Math.max(m, old[0]);
                long nw = Math.max(w, old[1]);
                editor.putString(k, nm + "," + nw);
            }
        }
        editor.apply();
        prefs.edit().putLong("last_synced", now).apply();
    }

    OverviewStats computeStats() {
        long limitBytes = getLimitMb() * MB;
        String todayKey = keyFmt().format(day(0).getTime());
        long[] today = getDayBytes(todayKey);

        // Current streak (ending yesterday, plus today counts if under limit? Keep v1.1 semantics: completed days prior to today)
        int streak = 0;
        for (int i = 1; i < 365; i++) {
            String k = keyFmt().format(day(i).getTime());
            if (!history.contains(k) || getDayBytes(k)[0] > limitBytes) break;
            streak++;
        }

        // Historical entries sorted chronologically for best streak & totals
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

        // Current month mobile & Wi-Fi + accurate forecast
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

        // 7-day rolling mobile average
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
                today[0], today[1], limitBytes,
                streak, bestStreak,
                monthM, monthW, forecastM,
                avg7, totalM, totalW,
                keys.size(), underCount, dom, dim,
                getLastSynced()
        );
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
        List<DayEntry> out = new ArrayList<DayEntry>(count);
        for (int i = count - 1; i >= 0; i--) {
            long ms = day(i).getTimeInMillis();
            String k = keyFmt().format(new Date(ms));
            boolean exists = history.contains(k);
            long[] v = getDayBytes(k);
            out.add(new DayEntry(k, ms, v[0], v[1], exists));
        }
        return out;
    }

    List<DayEntry> getAllHistoryDesc() {
        List<String> keys = new ArrayList<String>(history.getAll().keySet());
        Collections.sort(keys, Collections.reverseOrder());
        List<DayEntry> out = new ArrayList<DayEntry>(keys.size());
        for (String k : keys) {
            long ms;
            try {
                Date d = keyFmt().parse(k);
                ms = d != null ? d.getTime() : 0L;
            } catch (Exception e) {
                ms = 0L;
            }
            long[] v = getDayBytes(k);
            out.add(new DayEntry(k, ms, v[0], v[1], true));
        }
        return out;
    }

    String buildCsv() {
        long limitBytes = getLimitMb() * MB;
        StringBuilder csv = new StringBuilder("date,mobile_mb,wifi_mb,total_mb,status\n");
        for (DayEntry e : getAllHistoryDesc()) {
            String status = e.mobileBytes > limitBytes ? "over_limit" : "under_limit";
            csv.append(e.key)
                    .append(',')
                    .append(String.format(Locale.US, "%.2f", e.mobileBytes / (double) MB))
                    .append(',')
                    .append(String.format(Locale.US, "%.2f", e.wifiBytes / (double) MB))
                    .append(',')
                    .append(String.format(Locale.US, "%.2f", e.totalBytes() / (double) MB))
                    .append(',')
                    .append(status)
                    .append('\n');
        }
        return csv.toString();
    }

    @SuppressWarnings("deprecation")
    List<AppUsage> queryAppUsage(int range) {
        NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
        if (nsm == null) return Collections.emptyList();

        long from;
        long to = System.currentTimeMillis();
        if (range == RANGE_7D) {
            from = day(6).getTimeInMillis();
        } else if (range == RANGE_MONTH) {
            Calendar c = Calendar.getInstance();
            c.set(Calendar.DAY_OF_MONTH, 1);
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            from = c.getTimeInMillis();
        } else {
            from = day(0).getTimeInMillis();
        }

        Map<Integer, long[]> map = new HashMap<Integer, long[]>();
        accumulateStats(nsm, ConnectivityManager.TYPE_MOBILE, from, to, map, 0);
        accumulateStats(nsm, ConnectivityManager.TYPE_WIFI, from, to, map, 1);

        List<AppUsage> out = new ArrayList<AppUsage>();
        for (Map.Entry<Integer, long[]> entry : map.entrySet()) {
            long[] v = entry.getValue();
            if (v[0] + v[1] < 1024L) continue;
            int uid = entry.getKey();
            AppMeta meta = resolveAppMeta(uid);
            out.add(new AppUsage(uid, meta.name, meta.packageName, meta.icon, v[0], v[1], meta.isSystem));
        }

        Collections.sort(out, new Comparator<AppUsage>() {
            @Override public int compare(AppUsage a, AppUsage b) {
                return Long.compare(b.totalBytes(), a.totalBytes());
            }
        });
        return out;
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
            meta = new AppMeta("Hotspot & Tethering", "system.tethering", null, true);
        } else if (uid == NetworkStats.Bucket.UID_REMOVED) {
            meta = new AppMeta("Uninstalled Apps", "system.removed", null, true);
        } else if (uid < 1000) {
            meta = new AppMeta("Android OS & System", "android.system", null, true);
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
                    meta = new AppMeta(label, pkg, icon, sys);
                } catch (Throwable e) {
                    meta = new AppMeta(pkg, pkg, null, false);
                }
            } else {
                meta = new AppMeta("System / Other (" + uid + ")", "uid." + uid, null, true);
            }
        }
        appMetaCache.put(uid, meta);
        return meta;
    }

    static String formatBytes(long bytes) {
        if (bytes < 0) bytes = 0;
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
        if (bytes < 0) bytes = 0;
        if (bytes >= GB) return String.format(Locale.US, "%.2f", bytes / (double) GB);
        if (bytes >= 10 * MB) return String.format(Locale.US, "%.0f", bytes / (double) MB);
        if (bytes >= MB) return String.format(Locale.US, "%.1f", bytes / (double) MB);
        return String.format(Locale.US, "%.0f", bytes / 1024.0);
    }

    static String formatUnitOnly(long bytes) {
        if (bytes >= GB) return "GB";
        if (bytes >= MB) return "MB";
        return "KB";
    }
}
