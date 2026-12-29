package com.shiva.datadiary;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Generates a polished, multi-page A4 executive telemetry PDF report using Android's native PdfDocument.
 * Zero external dependencies — 100% offline on-device generation.
 */
final class PdfReportGenerator {
    private static final int PAGE_W = 595; // A4 width in pt
    private static final int PAGE_H = 842; // A4 height in pt
    private static final float M = 32f;    // Horizontal margin
    private static final float CW = PAGE_W - M * 2f;

    // Cohesive print-ready editorial fintech palette
    private static final int C_INK = 0xFF0F172A;
    private static final int C_SUB = 0xFF475569;
    private static final int C_MUTED = 0xFF94A3B8;
    private static final int C_CARD_BG = 0xFFF8FAFC;
    private static final int C_BORDER = 0xFFE2E8F0;
    private static final int C_ZEBRA = 0xFFF1F5F9;
    private static final int C_MOBILE = 0xFF2563EB;
    private static final int C_MOBILE_SOFT = 0xFFEFF6FF;
    private static final int C_WIFI = 0xFF0D9488;
    private static final int C_SUCCESS = 0xFF059669;
    private static final int C_SUCCESS_SOFT = 0xFFECFDF5;
    private static final int C_WARN = 0xFFD97706;
    private static final int C_DANGER = 0xFFDC2626;
    private static final int C_DANGER_SOFT = 0xFFFEF2F2;
    private static final int C_MANUAL = 0xFF7C3AED;
    private static final int C_MANUAL_SOFT = 0xFFF5F3FF;
    private static final int C_TRACK = 0xFFE2E8F0;

    private static final Typeface TF_REG = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface TF_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface TF_BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    private PdfReportGenerator() {}

    static void generate(OutputStream out,
                         DataRepository repo,
                         DataRepository.RangeStats rangeStats,
                         DataRepository.PlanStatus planStatus,
                         List<DataRepository.DayEntry> entriesDesc,
                         List<DataRepository.AppUsage> topApps) throws IOException {
        int unit = repo.getDisplayUnit();
        long limitBytes = repo.getLimitBytes();
        long wifiLimit = repo.getWifiLimitBytes();

        // Build chronological list for chart (cap at last 31 days in range for readability)
        List<DataRepository.DayEntry> chrono = new ArrayList<DataRepository.DayEntry>(entriesDesc);
        java.util.Collections.reverse(chrono);
        if (chrono.size() > 31) {
            chrono = new ArrayList<DataRepository.DayEntry>(chrono.subList(chrono.size() - 31, chrono.size()));
        }

        // Filter non-empty rows for daily log table (keep all if manual/recorded)
        List<DataRepository.DayEntry> logRows = new ArrayList<DataRepository.DayEntry>();
        for (DataRepository.DayEntry e : entriesDesc) {
            if (e.hasRecord || e.totalBytes() > 0L || e.isManual) logRows.add(e);
        }

        // Estimate total pages upfront so footer shows "Page X of Y"
        int totalPages = 1;
        int logCursor = 0;
        if (!logRows.isEmpty()) {
            // Continuation pages hold ~28 rows per page cleanly
            int contRowsPerPage = 28;
            totalPages += (int) Math.ceil(logRows.size() / (double) contRowsPerPage);
        }
        String generatedAt = new SimpleDateFormat("MMM d, yyyy 'at' h:mm a", Locale.US).format(new Date());
        String periodText = formatPeriodLabel(rangeStats.range);

        PdfDocument doc = new PdfDocument();
        try {
            // ==================== PAGE 1: EXECUTIVE DASHBOARD ====================
            PdfDocument.PageInfo pi1 = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create();
            PdfDocument.Page page1 = doc.startPage(pi1);
            Canvas c = page1.getCanvas();
            float y = drawHeroBanner(c, periodText, generatedAt);

            // 1. KPI Summary Cards (4 columns)
            y += 16f;
            float gap = 10f;
            float kpiW = (CW - gap * 3f) / 4f;
            float kpiH = 68f;
            int underPct = (rangeStats.underDays + rangeStats.overDays) > 0
                    ? Math.round(rangeStats.underDays * 100f / (rangeStats.underDays + rangeStats.overDays))
                    : 100;
            drawKpiCard(c, M, y, kpiW, kpiH, "TOTAL MOBILE",
                    DataRepository.formatBytes(rangeStats.mobileBytes, unit),
                    rangeStats.dayCount + (rangeStats.dayCount == 1 ? " day" : " days") + " selected", C_MOBILE);
            drawKpiCard(c, M + (kpiW + gap), y, kpiW, kpiH, "TOTAL WI-FI",
                    DataRepository.formatBytes(rangeStats.wifiBytes, unit),
                    "Combined " + DataRepository.formatBytes(rangeStats.mobileBytes + rangeStats.wifiBytes, unit), C_WIFI);
            drawKpiCard(c, M + (kpiW + gap) * 2f, y, kpiW, kpiH, "AVG MOBILE / DAY",
                    DataRepository.formatBytes(rangeStats.avgMobilePerDay, unit),
                    rangeStats.hasPriorData
                            ? formatDeltaText(rangeStats.deltaPercent())
                            : ("Limit " + DataRepository.formatBytes(limitBytes, unit)),
                    C_WARN);
            drawKpiCard(c, M + (kpiW + gap) * 3f, y, kpiW, kpiH, "UNDER LIMIT",
                    underPct + "%",
                    rangeStats.underDays + " under • " + rangeStats.overDays + " over",
                    rangeStats.overDays > 0 ? C_DANGER : C_SUCCESS);
            y += kpiH + 14f;

            // 2. Limits & Plan Cycle Strip
            y = drawPlanAndLimitsCard(c, y, limitBytes, wifiLimit, planStatus, rangeStats, unit);
            y += 14f;

            // 3. Vector Usage Bar Chart
            y = drawChartCard(c, y, chrono, limitBytes, unit);
            y += 14f;

            // 4. Top Apps Table (up to 10 apps cleanly fitted on Page 1)
            drawTopAppsCard(c, y, topApps, unit);

            drawFooter(c, 1, totalPages);
            doc.finishPage(page1);

            // ==================== PAGES 2+: DAILY USAGE LOG ====================
            if (!logRows.isEmpty()) {
                int pageNum = 2;
                int rowsPerPage = 28;
                SimpleDateFormat dowFmt = new SimpleDateFormat("EEE", Locale.US);
                while (logCursor < logRows.size()) {
                    PdfDocument.PageInfo pi = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create();
                    PdfDocument.Page pg = doc.startPage(pi);
                    Canvas pc = pg.getCanvas();
                    float py = drawSlimHeader(pc, "Daily Usage Log", periodText);

                    // Table header bar
                    py += 14f;
                    py = drawLogTableHeader(pc, py);

                    int end = Math.min(logRows.size(), logCursor + rowsPerPage);
                    float rowH = 22.5f;
                    for (int i = logCursor; i < end; i++) {
                        DataRepository.DayEntry e = logRows.get(i);
                        boolean zebra = ((i - logCursor) % 2 == 1);
                        drawLogRow(pc, py, rowH, e, limitBytes, unit, dowFmt, zebra);
                        py += rowH;
                    }
                    logCursor = end;

                    // If final page, draw totals row
                    if (logCursor >= logRows.size()) {
                        drawLogTotalsRow(pc, py + 4f, rangeStats, unit);
                    }

                    drawFooter(pc, pageNum, totalPages);
                    doc.finishPage(pg);
                    pageNum++;
                }
            }

            doc.writeTo(out);
            out.flush();
        } finally {
            doc.close();
        }
    }

    private static float drawHeroBanner(Canvas c, String periodText, String generatedAt) {
        float h = 96f;
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(0, 0, PAGE_W, h,
                new int[]{0xFF1D4ED8, 0xFF1E3A8A, 0xFF0F172A},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, PAGE_W, h, bg);

        // Subtle decorative translucent circles
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setColor(0x18FFFFFF);
        c.drawCircle(PAGE_W - 60f, 14f, 64f, glow);
        glow.setColor(0x165EEAD4);
        c.drawCircle(PAGE_W - 140f, h + 10f, 52f, glow);

        // Brand emblem (rounded square + 3 telemetry bars)
        float bx = M, by = 22f, bs = 40f;
        Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        box.setColor(0x28FFFFFF);
        c.drawRoundRect(new RectF(bx, by, bx + bs, by + bs), 10f, 10f, box);
        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        bar.setColor(0xCCFFFFFF);
        c.drawRoundRect(new RectF(bx + 9, by + 21, bx + 14.5f, by + 31), 2.5f, 2.5f, bar);
        bar.setColor(0xE6FFFFFF);
        c.drawRoundRect(new RectF(bx + 17.2f, by + 15, bx + 22.8f, by + 31), 2.5f, 2.5f, bar);
        bar.setColor(0xFFFFFFFF);
        c.drawRoundRect(new RectF(bx + 25.5f, by + 10, bx + 31, by + 31), 2.5f, 2.5f, bar);
        bar.setColor(0xFF5EEAD4);
        c.drawCircle(bx + 28.2f, by + 7f, 2.3f, bar);

        // Title & Subtitle
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(TF_BOLD);
        p.setTextSize(22f);
        c.drawText("Data Diary", bx + bs + 12f, 40f, p);

        p.setColor(0xFFCBD5E1);
        p.setTypeface(TF_MED);
        p.setTextSize(10.5f);
        c.drawText("Mobile & Wi-Fi Telemetry Report  •  Generated " + generatedAt, bx + bs + 12f, 56f, p);

        // Period pill + offline badge
        float pillY = 67f;
        drawPill(c, M, pillY, periodText, 0x26FFFFFF, 0xFFFFFFFF, 8.8f);
        float offW = 104f;
        drawPill(c, PAGE_W - M - offW, pillY, "100% ON-DEVICE", 0x3022C55E, 0xFF86EFAC, 8.0f);
        return h;
    }

    private static float drawSlimHeader(Canvas c, String title, String periodText) {
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0xFF0F172A);
        c.drawRect(0, 0, PAGE_W, 46f, bg);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(TF_BOLD);
        p.setTextSize(13.5f);
        c.drawText("Data Diary  —  " + title, M, 28f, p);

        p.setColor(0xFF94A3B8);
        p.setTypeface(TF_MED);
        p.setTextSize(9.5f);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText(periodText, PAGE_W - M, 28f, p);
        return 46f;
    }

    private static void drawKpiCard(Canvas c, float x, float y, float w, float h,
                                    String label, String value, String sub, int accent) {
        RectF r = new RectF(x, y, x + w, y + h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(C_CARD_BG);
        c.drawRoundRect(r, 9f, 9f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.9f);
        p.setColor(C_BORDER);
        c.drawRoundRect(r, 9f, 9f, p);

        // Top accent bar
        p.setStyle(Paint.Style.FILL);
        p.setColor(accent);
        c.drawRoundRect(new RectF(x + 10f, y, x + w - 10f, y + 3f), 1.5f, 1.5f, p);

        p.setColor(C_MUTED);
        p.setTypeface(TF_BOLD);
        p.setTextSize(7.2f);
        c.drawText(label, x + 10f, y + 18f, p);

        p.setColor(C_INK);
        p.setTypeface(TF_BOLD);
        p.setTextSize(15.5f);
        c.drawText(fitText(p, value, w - 18f), x + 10f, y + 40f, p);

        p.setColor(C_SUB);
        p.setTypeface(TF_MED);
        p.setTextSize(7.8f);
        c.drawText(fitText(p, sub, w - 18f), x + 10f, y + 56f, p);
    }

    private static float drawPlanAndLimitsCard(Canvas c, float y, long limitBytes, long wifiLimit,
                                               DataRepository.PlanStatus plan,
                                               DataRepository.RangeStats rs, int unit) {
        boolean showPlan = plan != null && plan.config.enabled;
        float h = showPlan ? 104f : 62f;
        RectF card = new RectF(M, y, M + CW, y + h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(card, 9f, 9f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.9f);
        p.setColor(C_BORDER);
        c.drawRoundRect(card, 9f, 9f, p);
        p.setStyle(Paint.Style.FILL);

        // Top 4 mini metrics: Daily Limit | Wi-Fi Limit | Peak Day | Weekday / Weekend
        float colW = CW / 4f;
        drawMiniStat(c, M + 12f, y + 14f, colW - 14f, "DAILY MOBILE LIMIT",
                DataRepository.formatBytes(limitBytes, unit), C_MOBILE);
        drawMiniStat(c, M + colW + 8f, y + 14f, colW - 14f, "DAILY WI-FI LIMIT",
                wifiLimit > 0 ? DataRepository.formatBytes(wifiLimit, unit) : "No cap", C_WIFI);
        drawMiniStat(c, M + colW * 2f + 8f, y + 14f, colW - 14f, "PEAK MOBILE DAY",
                rs.peakDay != null
                        ? DataRepository.formatBytes(rs.peakDay.mobileBytes, unit) + " (" + DataRepository.formatShortDate(rs.peakDay.millis) + ")"
                        : "—", C_DANGER);
        drawMiniStat(c, M + colW * 3f + 8f, y + 14f, colW - 14f, "WEEKDAY / WEEKEND",
                DataRepository.formatBytes(rs.weekdayAvg, unit) + " / " + DataRepository.formatBytes(rs.weekendAvg, unit), C_INK);

        if (showPlan) {
            p.setColor(C_BORDER);
            c.drawRect(M + 12f, y + 54f, M + CW - 12f, y + 54.8f, p);

            p.setColor(C_SUB);
            p.setTypeface(TF_BOLD);
            p.setTextSize(8.0f);
            String planTitle = "ACTIVE PLAN CYCLE (" + plan.config.startKey + " → " + plan.endKey + ")";
            c.drawText(planTitle, M + 12f, y + 70f, p);

            p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(plan.remainingBytes < 0 ? C_DANGER : C_MOBILE);
            String rightTxt = DataRepository.formatBytes(plan.usedBytes, unit) + " / "
                    + DataRepository.formatBytes(plan.config.totalBytes, unit)
                    + "  •  " + plan.daysLeft + "d left (Safe "
                    + DataRepository.formatBytes(plan.safePerDayBytes, unit) + "/d)";
            c.drawText(rightTxt, M + CW - 12f, y + 70f, p);
            p.setTextAlign(Paint.Align.LEFT);

            float bx = M + 12f, by = y + 80f, bw = CW - 24f, bh = 10f;
            p.setColor(C_TRACK);
            c.drawRoundRect(new RectF(bx, by, bx + bw, by + bh), 5f, 5f, p);
            float frac = Math.max(0f, Math.min(1f, plan.usedBytes / (float) Math.max(1L, plan.config.totalBytes)));
            if (frac > 0.005f) {
                p.setColor(plan.remainingBytes < 0 ? C_DANGER : (frac >= 0.85f ? C_WARN : C_MOBILE));
                c.drawRoundRect(new RectF(bx, by, bx + bw * frac, by + bh), 5f, 5f, p);
            }
        }
        return y + h;
    }

    private static void drawMiniStat(Canvas c, float x, float y, float maxW, String lbl, String val, int valColor) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(C_MUTED);
        p.setTypeface(TF_BOLD);
        p.setTextSize(6.8f);
        c.drawText(lbl, x, y + 8f, p);

        p.setColor(valColor);
        p.setTypeface(TF_BOLD);
        p.setTextSize(10.0f);
        c.drawText(fitText(p, val, maxW), x, y + 25f, p);
    }

    private static float drawChartCard(Canvas c, float y, List<DataRepository.DayEntry> chrono,
                                       long limitBytes, int unit) {
        float h = 186f;
        RectF card = new RectF(M, y, M + CW, y + h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(card, 9f, 9f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.9f);
        p.setColor(C_BORDER);
        c.drawRoundRect(card, 9f, 9f, p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(C_INK);
        p.setTypeface(TF_BOLD);
        p.setTextSize(11.5f);
        c.drawText("Daily Usage Trend (Mobile + Wi-Fi)", M + 14f, y + 22f, p);

        // Legend dots
        float lx = M + CW - 14f;
        p.setTextAlign(Paint.Align.RIGHT);
        p.setTypeface(TF_MED);
        p.setTextSize(8f);
        p.setColor(C_SUB);
        c.drawText("Over Limit", lx, y + 21f, p);
        p.setColor(C_DANGER);
        c.drawCircle(lx - 43f, y + 18.2f, 3f, p);
        p.setColor(C_SUB);
        c.drawText("Wi-Fi", lx - 60f, y + 21f, p);
        p.setColor(C_WIFI);
        c.drawCircle(lx - 84f, y + 18.2f, 3f, p);
        p.setColor(C_SUB);
        c.drawText("Mobile", lx - 101f, y + 21f, p);
        p.setColor(C_MOBILE);
        c.drawCircle(lx - 130f, y + 18.2f, 3f, p);
        p.setTextAlign(Paint.Align.LEFT);

        if (chrono.isEmpty()) {
            p.setColor(C_MUTED);
            p.setTextSize(10f);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("No usage data recorded for this period.", M + CW / 2f, y + 100f, p);
            return y + h;
        }

        float cx0 = M + 42f;
        float cx1 = M + CW - 14f;
        float chartW = cx1 - cx0;
        float cy0 = y + 38f;
        float cy1 = y + h - 28f;
        float chartH = cy1 - cy0;

        long maxVal = Math.max(limitBytes, DataRepository.MB * 100L);
        for (DataRepository.DayEntry e : chrono) {
            if (e.totalBytes() > maxVal) maxVal = e.totalBytes();
        }
        maxVal = (long) (maxVal * 1.15);

        // Horizontal gridlines & Y-axis labels
        p.setStrokeWidth(0.6f);
        p.setTextSize(7f);
        p.setTextAlign(Paint.Align.RIGHT);
        p.setTypeface(TF_MED);
        for (int g = 0; g <= 3; g++) {
            float gy = cy1 - chartH * (g / 3f);
            p.setColor(C_BORDER);
            c.drawLine(cx0, gy, cx1, gy, p);
            p.setColor(C_MUTED);
            long gVal = Math.round(maxVal * (g / 3.0));
            c.drawText(DataRepository.formatBytes(gVal, unit), cx0 - 6f, gy + 2.5f, p);
        }

        // Stacked bars
        int n = chrono.size();
        float slot = chartW / n;
        float barW = Math.max(4f, Math.min(24f, slot * 0.62f));
        float rad = Math.min(3.5f, barW / 2f);
        int labelEvery = n <= 8 ? 1 : (n <= 16 ? 2 : 5);
        SimpleDateFormat df = new SimpleDateFormat(n <= 8 ? "EEE d" : "d", Locale.US);

        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(7f);
        for (int i = 0; i < n; i++) {
            DataRepository.DayEntry e = chrono.get(i);
            float centerX = cx0 + i * slot + slot / 2f;
            float left = centerX - barW / 2f;
            float right = centerX + barW / 2f;

            float mh = chartH * (e.mobileBytes / (float) maxVal);
            float wh = chartH * (e.wifiBytes / (float) maxVal);
            if (mh > 0.5f) {
                p.setColor(e.mobileBytes > limitBytes ? C_DANGER : C_MOBILE);
                c.drawRoundRect(new RectF(left, cy1 - mh, right, cy1), rad, rad, p);
            }
            if (wh > 0.5f) {
                float gap = mh > 0.8f ? 1.2f : 0f;
                float yb = Math.max(cy0, cy1 - mh - gap);
                float yt = Math.max(cy0, yb - wh);
                p.setColor(C_WIFI);
                c.drawRoundRect(new RectF(left, yt, right, yb), rad, rad, p);
            }
            if (i % labelEvery == 0 || i == n - 1) {
                p.setColor(C_SUB);
                c.drawText(df.format(new Date(e.millis)), centerX, cy1 + 13f, p);
            }
        }

        // Dashed daily limit line
        float limitY = cy1 - chartH * (limitBytes / (float) maxVal);
        if (limitY >= cy0 && limitY <= cy1) {
            Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
            dash.setStyle(Paint.Style.STROKE);
            dash.setStrokeWidth(1.0f);
            dash.setColor(C_WARN);
            dash.setPathEffect(new DashPathEffect(new float[]{4f, 3f}, 0));
            c.drawLine(cx0, limitY, cx1, limitY, dash);
        }
        return y + h;
    }

    private static void drawTopAppsCard(Canvas c, float y, List<DataRepository.AppUsage> apps, int unit) {
        float availH = PAGE_H - 42f - y;
        RectF card = new RectF(M, y, M + CW, y + availH);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(card, 9f, 9f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.9f);
        p.setColor(C_BORDER);
        c.drawRoundRect(card, 9f, 9f, p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(C_INK);
        p.setTypeface(TF_BOLD);
        p.setTextSize(11.5f);
        c.drawText("Top Apps Breakdown", M + 14f, y + 22f, p);

        if (apps == null || apps.isEmpty()) {
            p.setColor(C_MUTED);
            p.setTypeface(TF_MED);
            p.setTextSize(9.5f);
            c.drawText("No per-app network activity recorded for this range.", M + 14f, y + 54f, p);
            return;
        }

        long sumTotal = 0L;
        for (DataRepository.AppUsage a : apps) sumTotal += a.totalBytes();
        if (sumTotal <= 0L) sumTotal = 1L;

        // Column headers
        float hy = y + 36f;
        p.setColor(C_ZEBRA);
        c.drawRect(M + 1f, hy, M + CW - 1f, hy + 18f, p);
        p.setColor(C_SUB);
        p.setTypeface(TF_BOLD);
        p.setTextSize(7.5f);
        c.drawText("#", M + 12f, hy + 12f, p);
        c.drawText("APPLICATION", M + 32f, hy + 12f, p);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("MOBILE", M + CW - 150f, hy + 12f, p);
        c.drawText("WI-FI", M + CW - 92f, hy + 12f, p);
        c.drawText("TOTAL", M + CW - 38f, hy + 12f, p);
        c.drawText("%", M + CW - 12f, hy + 12f, p);
        p.setTextAlign(Paint.Align.LEFT);

        float rowY = hy + 18f;
        float rowH = 26f;
        int maxRows = Math.min(apps.size(), (int) ((availH - 60f) / rowH));
        long maxApp = Math.max(1L, apps.get(0).totalBytes());

        for (int i = 0; i < maxRows; i++) {
            DataRepository.AppUsage a = apps.get(i);
            if (i % 2 == 1) {
                p.setColor(0xFFF8FAFC);
                c.drawRect(M + 1f, rowY, M + CW - 1f, rowY + rowH, p);
            }
            // Rank badge
            p.setColor(i < 3 ? C_MOBILE_SOFT : C_ZEBRA);
            c.drawRoundRect(new RectF(M + 9f, rowY + 5f, M + 25f, rowY + 21f), 4f, 4f, p);
            p.setColor(i < 3 ? C_MOBILE : C_SUB);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(TF_BOLD);
            p.setTextSize(7.8f);
            c.drawText(String.valueOf(i + 1), M + 17f, rowY + 15.8f, p);
            p.setTextAlign(Paint.Align.LEFT);

            // Name + inline proportion bar
            p.setColor(C_INK);
            p.setTypeface(TF_BOLD);
            p.setTextSize(8.8f);
            c.drawText(fitText(p, a.name, 200f), M + 32f, rowY + 12.2f, p);

            float bx = M + 32f, by = rowY + 16.5f, bw = 180f, bh = 3.8f;
            p.setColor(C_TRACK);
            c.drawRoundRect(new RectF(bx, by, bx + bw, by + bh), 2f, 2f, p);
            float frac = Math.max(0.02f, Math.min(1f, a.totalBytes() / (float) maxApp));
            float mPart = frac * (a.mobileBytes / (float) Math.max(1L, a.totalBytes()));
            float wPart = frac * (a.wifiBytes / (float) Math.max(1L, a.totalBytes()));
            if (mPart > 0.005f) {
                p.setColor(C_MOBILE);
                c.drawRoundRect(new RectF(bx, by, bx + bw * mPart, by + bh), 2f, 2f, p);
            }
            if (wPart > 0.005f) {
                p.setColor(C_WIFI);
                c.drawRoundRect(new RectF(bx + bw * mPart, by, bx + bw * (mPart + wPart), by + bh), 2f, 2f, p);
            }

            // Tabular numeric columns
            p.setTextAlign(Paint.Align.RIGHT);
            p.setTypeface(TF_MED);
            p.setTextSize(8.0f);
            p.setColor(C_MOBILE);
            c.drawText(DataRepository.formatBytes(a.mobileBytes, unit), M + CW - 150f, rowY + 15.8f, p);
            p.setColor(C_WIFI);
            c.drawText(DataRepository.formatBytes(a.wifiBytes, unit), M + CW - 92f, rowY + 15.8f, p);
            p.setTypeface(TF_BOLD);
            p.setColor(C_INK);
            c.drawText(DataRepository.formatBytes(a.totalBytes(), unit), M + CW - 38f, rowY + 15.8f, p);
            p.setColor(C_SUB);
            int pct = Math.round(a.totalBytes() * 100f / sumTotal);
            c.drawText(pct + "%", M + CW - 12f, rowY + 15.8f, p);
            p.setTextAlign(Paint.Align.LEFT);

            rowY += rowH;
        }
    }

    private static float drawLogTableHeader(Canvas c, float y) {
        float h = 24f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF1E293B);
        c.drawRoundRect(new RectF(M, y, M + CW, y + h), 5f, 5f, p);

        p.setColor(0xFFFFFFFF);
        p.setTypeface(TF_BOLD);
        p.setTextSize(8.0f);
        c.drawText("DATE", M + 12f, y + 15f, p);
        c.drawText("DAY", M + 96f, y + 15f, p);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("MOBILE", M + 224f, y + 15f, p);
        c.drawText("WI-FI", M + 306f, y + 15f, p);
        c.drawText("TOTAL", M + 390f, y + 15f, p);
        c.drawText("STATUS", M + CW - 12f, y + 15f, p);
        p.setTextAlign(Paint.Align.LEFT);
        return y + h;
    }

    private static void drawLogRow(Canvas c, float y, float h, DataRepository.DayEntry e,
                                   long limitBytes, int unit, SimpleDateFormat dowFmt, boolean zebra) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (zebra) {
            p.setColor(ZEBRA_ROW);
            c.drawRect(M, y, M + CW, y + h, p);
        }
        p.setColor(C_BORDER);
        c.drawRect(M, y + h - 0.6f, M + CW, y + h, p);

        boolean over = e.mobileBytes > limitBytes;
        p.setTypeface(TF_BOLD);
        p.setTextSize(8.5f);
        p.setColor(C_INK);
        c.drawText(e.key, M + 12f, y + 14.5f, p);

        p.setTypeface(TF_MED);
        p.setColor(C_SUB);
        c.drawText(e.millis > 0 ? dowFmt.format(new Date(e.millis)) : "—", M + 96f, y + 14.5f, p);

        p.setTextAlign(Paint.Align.RIGHT);
        p.setTypeface(TF_BOLD);
        p.setColor(over ? C_DANGER : C_MOBILE);
        c.drawText(DataRepository.formatBytes(e.mobileBytes, unit), M + 224f, y + 14.5f, p);
        p.setTypeface(TF_MED);
        p.setColor(C_WIFI);
        c.drawText(DataRepository.formatBytes(e.wifiBytes, unit), M + 306f, y + 14.5f, p);
        p.setTypeface(TF_BOLD);
        p.setColor(C_INK);
        c.drawText(DataRepository.formatBytes(e.totalBytes(), unit), M + 390f, y + 14.5f, p);
        p.setTextAlign(Paint.Align.LEFT);

        if (e.isManual) {
            drawPill(c, M + CW - 102f, y + 4.5f, "MANUAL", C_MANUAL_SOFT, C_MANUAL, 6.8f);
        }
        drawPill(c, M + CW - 54f, y + 4.5f,
                over ? "OVER" : "UNDER",
                over ? C_DANGER_SOFT : C_SUCCESS_SOFT,
                over ? C_DANGER : C_SUCCESS, 6.8f);
    }

    private static final int ZEBRA_ROW = 0xFFF8FAFC;

    private static void drawLogTotalsRow(Canvas c, float y, DataRepository.RangeStats rs, int unit) {
        float h = 28f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(C_MOBILE_SOFT);
        c.drawRoundRect(new RectF(M, y, M + CW, y + h), 5f, 5f, p);

        p.setColor(C_INK);
        p.setTypeface(TF_BOLD);
        p.setTextSize(9.0f);
        c.drawText("TOTAL (" + rs.dayCount + " days)", M + 12f, y + 17.5f, p);

        p.setTextAlign(Paint.Align.RIGHT);
        p.setColor(C_MOBILE);
        c.drawText(DataRepository.formatBytes(rs.mobileBytes, unit), M + 224f, y + 17.5f, p);
        p.setColor(C_WIFI);
        c.drawText(DataRepository.formatBytes(rs.wifiBytes, unit), M + 306f, y + 17.5f, p);
        p.setColor(C_INK);
        c.drawText(DataRepository.formatBytes(rs.mobileBytes + rs.wifiBytes, unit), M + 390f, y + 17.5f, p);
        p.setColor(rs.overDays > 0 ? C_DANGER : C_SUCCESS);
        c.drawText(rs.underDays + "/" + (rs.underDays + rs.overDays) + " OK", M + CW - 12f, y + 17.5f, p);
    }

    private static void drawFooter(Canvas c, int page, int totalPages) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(C_BORDER);
        c.drawRect(M, PAGE_H - 32f, PAGE_W - M, PAGE_H - 31.3f, p);

        p.setColor(C_MUTED);
        p.setTypeface(TF_MED);
        p.setTextSize(7.6f);
        c.drawText("Data Diary  •  100% Private & Offline Report (No Internet Permission)", M, PAGE_H - 18f, p);

        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("Page " + page + " of " + totalPages, PAGE_W - M, PAGE_H - 18f, p);
    }

    private static void drawPill(Canvas c, float x, float y, String text, int bg, int fg, float textSize) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(TF_BOLD);
        p.setTextSize(textSize);
        float tw = p.measureText(text);
        float px = 7f;
        float h = textSize + 6.5f;
        RectF r = new RectF(x, y, x + tw + px * 2f, y + h);
        p.setColor(bg);
        c.drawRoundRect(r, h / 2f, h / 2f, p);
        p.setColor(fg);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(text, x + px, r.centerY() - (fm.ascent + fm.descent) / 2f, p);
    }

    private static String fitText(Paint p, String text, float maxW) {
        if (text == null) return "";
        if (p.measureText(text) <= maxW) return text;
        String ell = "…";
        int end = text.length();
        while (end > 1 && p.measureText(text.substring(0, end) + ell) > maxW) {
            end--;
        }
        return text.substring(0, end) + ell;
    }

    private static String formatDeltaText(int pct) {
        if (pct == 0) return "Same as prior period";
        return (pct > 0 ? "↑ +" : "↓ ") + pct + "% vs prior period";
    }

    private static String formatPeriodLabel(DataRepository.DateRange r) {
        if (r.fromKey.equals(r.toKey)) return r.label + " (" + r.fromKey + ")";
        return r.label + "  (" + r.fromKey + " → " + r.toKey + ")";
    }
}
