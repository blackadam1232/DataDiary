package com.shiva.datadiary;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

/**
 * Compact 4x1 home screen widget displaying today's mobile data, Wi-Fi total, and budget progress.
 */
public class DataDiaryWidget extends AppWidgetProvider {

    @Override public void onUpdate(Context context, AppWidgetManager mgr, int[] widgetIds) {
        updateWidgets(context, mgr, widgetIds);
    }

    static void refreshAll(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            if (mgr == null) return;
            ComponentName cn = new ComponentName(context, DataDiaryWidget.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                updateWidgets(context, mgr, ids);
            }
        } catch (Throwable ignored) {}
    }

    private static void updateWidgets(Context context, AppWidgetManager mgr, int[] widgetIds) {
        try {
            DataRepository repo = new DataRepository(context);
            int unit = repo.getDisplayUnit();
            long limit = repo.getLimitBytes();
            String todayKey = DataRepository.formatKey(repo.day(0).getTimeInMillis());
            long[] today = repo.getDayBytes(todayKey);
            int progress = limit > 0L ? (int) Math.min(100L, Math.round(today[0] * 100.0 / limit)) : 0;
            long diff = limit - today[0];
            String status = diff >= 0
                    ? DataRepository.formatBytes(diff, unit) + " left"
                    : DataRepository.formatBytes(-diff, unit) + " over";
            int statusColor = diff < 0 ? 0xFFF87171 : (progress >= repo.getWarnPercent() ? 0xFFFBBF24 : 0xFF22C55E);

            Intent open = new Intent(context, MainActivity.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(context, 0, open, flags);

            for (int id : widgetIds) {
                RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_data_diary);
                rv.setTextViewText(R.id.widget_mobile, DataRepository.formatBytes(today[0], unit));
                rv.setTextViewText(R.id.widget_wifi, "Wi-Fi " + DataRepository.formatBytes(today[1], unit));
                rv.setTextViewText(R.id.widget_status, status);
                rv.setTextColor(R.id.widget_status, statusColor);
                rv.setProgressBar(R.id.widget_bar, 100, progress, false);
                rv.setOnClickPendingIntent(R.id.widget_root, pi);
                mgr.updateAppWidget(id, rv);
            }
        } catch (Throwable ignored) {}
    }
}
