package com.shiva.datadiary;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Lightweight offline threshold alert helper (no background service, zero internet).
 * Fires at most once per level per day (warning % and 100% daily limit).
 */
final class UsageAlerts {
    private static final String CHANNEL_ID = "data_diary_alerts";
    private static final int NOTIF_ID = 1001;

    private UsageAlerts() {}

    static boolean hasPermission(Context ctx) {
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    @SuppressWarnings("deprecation")
    static void checkAndNotify(Context ctx, DataRepository repo, DataRepository.OverviewStats stats) {
        try {
            if (!repo.isAlertsEnabled() || stats == null || !hasPermission(ctx)) return;
            if (stats.limitBytes <= 0L) return;

            int pct = Math.round(stats.todayMobile * 100f / stats.limitBytes);
            int warnPct = repo.getWarnPercent();
            int level = pct >= 100 ? 2 : (pct >= warnPct ? 1 : 0);
            if (level == 0) return;

            String todayKey = DataRepository.formatKey(repo.day(0).getTimeInMillis());
            if (todayKey.equals(repo.getLastAlertKey()) && repo.getLastAlertLevel() >= level) {
                return;
            }

            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Daily Data Alerts", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Offline alerts when daily mobile data crosses your warning or limit.");
                nm.createNotificationChannel(ch);
            }

            int unit = repo.getDisplayUnit();
            String title = level == 2
                    ? "Daily mobile limit reached (" + pct + "%)"
                    : "Data usage approaching limit (" + pct + "%)";
            String body = level == 2
                    ? DataRepository.formatBytes(stats.todayMobile, unit) + " used of "
                            + DataRepository.formatBytes(stats.limitBytes, unit) + " today."
                    : DataRepository.formatBytes(stats.limitBytes - stats.todayMobile, unit)
                            + " remaining today of " + DataRepository.formatBytes(stats.limitBytes, unit) + ".";

            Intent open = new Intent(ctx, MainActivity.class);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(ctx, 0, open, piFlags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CHANNEL_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setContentIntent(pi)
                    .setAutoCancel(true);

            nm.notify(NOTIF_ID, b.build());
            repo.recordAlertSent(todayKey, level);
        } catch (Throwable ignored) {}
    }
}
