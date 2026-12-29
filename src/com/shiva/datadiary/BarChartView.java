package com.shiva.datadiary;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Interactive rounded bar chart supporting 7D/14D/30D windows and Mobile/Wi-Fi/Both modes.
 */
final class BarChartView extends View {
    static final int MODE_MOBILE = 0;
    static final int MODE_WIFI = 1;
    static final int MODE_BOTH = 2;

    interface OnDaySelectedListener {
        void onDaySelected(DataRepository.DayEntry entry, int index);
    }

    private Theme theme;
    private List<DataRepository.DayEntry> entries = Collections.emptyList();
    private long limitBytes = 1536L * DataRepository.MB;
    private int mode = MODE_MOBILE;
    private int selectedIndex = -1;
    private float animProgress = 1f;
    private ValueAnimator animator;
    private OnDaySelectedListener listener;

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final SimpleDateFormat dowFmt = new SimpleDateFormat("EEE", Locale.US);
    private final SimpleDateFormat dayNumFmt = new SimpleDateFormat("d", Locale.US);

    BarChartView(Context ctx, Theme theme) {
        super(ctx);
        this.theme = theme;
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTypeface(Theme.FONT_MEDIUM);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(Theme.dpf(ctx, 1.3f));
        linePaint.setPathEffect(new DashPathEffect(
                new float[]{Theme.dpf(ctx, 5), Theme.dpf(ctx, 4)}, 0));
        gridPaint.setStrokeWidth(Theme.dpf(ctx, 1));
        pillTextPaint.setTextSize(Theme.dpf(ctx, 9.5f));
        pillTextPaint.setTypeface(Theme.FONT_BOLD);
    }

    void setOnDaySelectedListener(OnDaySelectedListener l) {
        this.listener = l;
    }

    void setData(Theme theme, List<DataRepository.DayEntry> entries, long limitBytes, int mode, boolean animate) {
        this.theme = theme;
        this.entries = entries != null ? entries : Collections.<DataRepository.DayEntry>emptyList();
        this.limitBytes = Math.max(0L, limitBytes);
        this.mode = mode;
        this.selectedIndex = this.entries.isEmpty() ? -1 : this.entries.size() - 1;

        if (animator != null) animator.cancel();
        if (animate) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(480);
            animator.setInterpolator(new DecelerateInterpolator(2.0f));
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator va) {
                    animProgress = (Float) va.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        } else {
            animProgress = 1f;
            invalidate();
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (entries.isEmpty()) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            int n = entries.size();
            float slot = getWidth() / (float) n;
            int idx = Math.max(0, Math.min(n - 1, (int) (event.getX() / slot)));
            if (idx != selectedIndex) {
                selectedIndex = idx;
                invalidate();
                if (listener != null) listener.onDaySelected(entries.get(idx), idx);
            }
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int n = entries.size();
        if (n == 0) return;

        float w = getWidth();
        float topPad = Theme.dpf(getContext(), 20);
        float bottomPad = Theme.dpf(getContext(), 26);
        float chartH = Math.max(1f, getHeight() - topPad - bottomPad);
        float baseline = topPad + chartH;

        long maxVal = (mode == MODE_WIFI || limitBytes <= 0L) ? 0L : limitBytes;
        for (DataRepository.DayEntry e : entries) {
            long v = valueFor(e);
            if (v > maxVal) maxVal = v;
        }
        if (maxVal <= 0L) maxVal = DataRepository.MB * 100L;
        maxVal = (long) (maxVal * 1.14);

        float slotW = w / (float) n;
        float barGap = n <= 7 ? Theme.dpf(getContext(), 10) : (n <= 14 ? Theme.dpf(getContext(), 5) : Theme.dpf(getContext(), 2.5f));
        float barW = Math.max(Theme.dpf(getContext(), 4), slotW - barGap);
        float maxRadius = Math.min(barW / 2f, Theme.dpf(getContext(), 7));

        // Subtle horizontal grid baseline
        gridPaint.setColor(theme.divider);
        canvas.drawLine(0, baseline, w, baseline, gridPaint);

        // Draw bars
        int labelEvery = n <= 7 ? 1 : (n <= 14 ? 2 : 5);
        labelPaint.setTextSize(Theme.dpf(getContext(), n <= 7 ? 11 : 10));

        for (int i = 0; i < n; i++) {
            DataRepository.DayEntry e = entries.get(i);
            float cx = i * slotW + slotW / 2f;
            float left = cx - barW / 2f;
            float right = cx + barW / 2f;
            boolean isSel = (i == selectedIndex);

            if (isSel) {
                selBgPaint.setColor(Theme.withAlpha(theme.mobile, theme.dark ? 28 : 16));
                rect.set(cx - slotW / 2f + 1f, topPad - Theme.dpf(getContext(), 6),
                        cx + slotW / 2f - 1f, baseline + Theme.dpf(getContext(), 22));
                canvas.drawRoundRect(rect, Theme.dpf(getContext(), 8), Theme.dpf(getContext(), 8), selBgPaint);
            }

            // Faint vertical bar slot track
            trackPaint.setColor(Theme.withAlpha(theme.trackBg, theme.dark ? 110 : 90));
            rect.set(left, topPad, right, baseline);
            canvas.drawRoundRect(rect, maxRadius, maxRadius, trackPaint);

            if (mode == MODE_BOTH) {
                float mh = chartH * (e.mobileBytes / (float) maxVal) * animProgress;
                float wh = chartH * (e.wifiBytes / (float) maxVal) * animProgress;
                if (mh > 0.5f) {
                    int mc = (limitBytes > 0L && e.mobileBytes > limitBytes) ? theme.danger : theme.mobile;
                    barPaint.setColor(isSel ? mc : Theme.withAlpha(mc, 215));
                    rect.set(left, baseline - mh, right, baseline);
                    canvas.drawRoundRect(rect, maxRadius, maxRadius, barPaint);
                }
                if (wh > 0.5f) {
                    float gap = mh > 1f ? Theme.dpf(getContext(), 1.5f) : 0f;
                    float yBot = Math.max(topPad, baseline - mh - gap);
                    float yTop = Math.max(topPad, yBot - wh);
                    barPaint.setColor(isSel ? theme.wifi : Theme.withAlpha(theme.wifi, 200));
                    rect.set(left, yTop, right, yBot);
                    canvas.drawRoundRect(rect, maxRadius, maxRadius, barPaint);
                }
            } else {
                long v = valueFor(e);
                float bh = chartH * (v / (float) maxVal) * animProgress;
                if (bh > 0.5f) {
                    int color;
                    if (mode == MODE_WIFI) {
                        color = theme.wifi;
                    } else {
                        color = (limitBytes > 0L && e.mobileBytes > limitBytes) ? theme.danger : theme.mobile;
                    }
                    barPaint.setColor(isSel ? color : Theme.withAlpha(color, 195));
                    float yTop = Math.max(topPad, baseline - Math.max(Theme.dpf(getContext(), 3), bh));
                    rect.set(left, yTop, right, baseline);
                    canvas.drawRoundRect(rect, maxRadius, maxRadius, barPaint);
                }
            }

            // X-axis label
            boolean showLbl = (i % labelEvery == 0) || i == n - 1 || isSel;
            if (showLbl) {
                labelPaint.setColor(isSel ? theme.textPrimary : theme.textMuted);
                labelPaint.setTypeface(isSel ? Theme.FONT_BOLD : Theme.FONT_MEDIUM);
                String lbl = n <= 7
                        ? dowFmt.format(new Date(e.millis))
                        : dayNumFmt.format(new Date(e.millis));
                canvas.drawText(lbl, cx, getHeight() - Theme.dpf(getContext(), 7), labelPaint);
            }
        }

        // Dashed daily limit reference line (for Mobile and Both modes)
        if (mode != MODE_WIFI && limitBytes > 0) {
            float limitY = baseline - chartH * (limitBytes / (float) maxVal);
            if (limitY >= topPad - 2 && limitY <= baseline) {
                linePaint.setColor(Theme.withAlpha(theme.warning, theme.dark ? 190 : 210));
                canvas.drawLine(0, limitY, w, limitY, linePaint);

                pillBgPaint.setColor(theme.warningSoft);
                pillTextPaint.setColor(theme.warning);
                String txt = "Limit " + DataRepository.formatBytes(limitBytes);
                float tw = pillTextPaint.measureText(txt);
                float px = Theme.dpf(getContext(), 6);
                float ph = Theme.dpf(getContext(), 15);
                float bx = w - tw - px * 2f;
                float by = Math.max(0, limitY - ph - Theme.dpf(getContext(), 3));
                rect.set(bx, by, bx + tw + px * 2f, by + ph);
                canvas.drawRoundRect(rect, ph / 2f, ph / 2f, pillBgPaint);
                Paint.FontMetrics fm = pillTextPaint.getFontMetrics();
                canvas.drawText(txt, bx + px, rect.centerY() - (fm.ascent + fm.descent) / 2f, pillTextPaint);
            }
        }
    }

    private long valueFor(DataRepository.DayEntry e) {
        if (mode == MODE_WIFI) return e.wifiBytes;
        if (mode == MODE_BOTH) return e.totalBytes();
        return e.mobileBytes;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize(Theme.dp(getContext(), 320), widthMeasureSpec);
        int h = resolveSize(Theme.dp(getContext(), 178), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }
}
