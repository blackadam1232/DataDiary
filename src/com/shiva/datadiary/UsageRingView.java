package com.shiva.datadiary;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Matrix;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Animated radial telemetry progress gauge for today's mobile data usage.
 */
final class UsageRingView extends View {
    private Theme theme;
    private float targetFraction = 0f;
    private float currentFraction = 0f;
    private float rawRatio = 0f;
    private int warnPercent = 80;
    private String valueText = "0";
    private String unitText = "MB";
    private String subText = "of 1.50 GB limit";

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private ValueAnimator animator;

    UsageRingView(Context ctx, Theme theme) {
        super(ctx);
        this.theme = theme;
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);

        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTypeface(Theme.FONT_BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            valuePaint.setFontFeatureSettings("tnum");
        }
        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTypeface(Theme.FONT_MEDIUM);
        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTypeface(Theme.FONT_MEDIUM);
    }

    void setData(Theme theme, long usedBytes, long limitBytes, int warnPercent, int unitMode, boolean animate) {
        this.theme = theme;
        this.warnPercent = warnPercent;
        this.rawRatio = limitBytes > 0 ? (float) ((double) usedBytes / limitBytes) : 0f;
        this.targetFraction = Math.max(0f, Math.min(1f, rawRatio));
        this.valueText = DataRepository.formatNumberOnly(usedBytes, unitMode);
        this.unitText = DataRepository.formatUnitOnly(usedBytes, unitMode);
        this.subText = "of " + DataRepository.formatBytes(limitBytes, unitMode) + " limit";

        if (animator != null) animator.cancel();
        if (animate) {
            animator = ValueAnimator.ofFloat(0f, targetFraction);
            animator.setDuration(820);
            animator.setInterpolator(new DecelerateInterpolator(2.2f));
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator va) {
                    currentFraction = (Float) va.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        } else {
            currentFraction = targetFraction;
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

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float stroke = Theme.dpf(getContext(), 15);
        float pad = stroke + Theme.dpf(getContext(), 14);
        float size = Math.min(w, h) - pad * 2f;
        float cx = w / 2f;
        float cy = h / 2f + Theme.dpf(getContext(), 4);
        oval.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);

        float startAngle = 140f;
        float fullSweep = 260f;

        // Subtle outer radial ticks
        float rOuter = size / 2f + stroke * 0.92f;
        float rInner = size / 2f + stroke * 0.72f;
        tickPaint.setStrokeWidth(Theme.dpf(getContext(), 1.5f));
        int tickCount = 26;
        int accent = theme.statusColor(rawRatio, warnPercent);
        for (int i = 0; i <= tickCount; i++) {
            float frac = i / (float) tickCount;
            double rad = Math.toRadians(startAngle + fullSweep * frac);
            float sx = cx + (float) Math.cos(rad) * rInner;
            float sy = cy + (float) Math.sin(rad) * rInner;
            float ex = cx + (float) Math.cos(rad) * rOuter;
            float ey = cy + (float) Math.sin(rad) * rOuter;
            boolean active = frac <= currentFraction && currentFraction > 0.005f;
            tickPaint.setColor(active
                    ? Theme.withAlpha(accent, theme.dark ? 180 : 150)
                    : Theme.withAlpha(theme.textMuted, theme.dark ? 55 : 48));
            canvas.drawLine(sx, sy, ex, ey, tickPaint);
        }

        // Background track
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(theme.trackBg);
        canvas.drawArc(oval, startAngle, fullSweep, false, trackPaint);

        // Active arc with subtle glow + gradient
        if (currentFraction > 0.002f) {
            float sweep = Math.max(2f, fullSweep * currentFraction);
            glowPaint.setStrokeWidth(stroke + Theme.dpf(getContext(), 10));
            glowPaint.setColor(Theme.withAlpha(accent, theme.dark ? 38 : 26));
            canvas.drawArc(oval, startAngle, sweep, false, glowPaint);

            int startColor;
            int endColor;
            if (rawRatio > 1.0f) {
                startColor = 0xFFF59E0B;
                endColor = theme.danger;
            } else if (rawRatio * 100f >= warnPercent) {
                startColor = theme.mobile;
                endColor = theme.warning;
            } else {
                startColor = theme.wifi;
                endColor = theme.mobile;
            }
            SweepGradient sg = new SweepGradient(cx, cy,
                    new int[]{startColor, endColor, endColor},
                    new float[]{0f, 0.72f, 1f});
            Matrix m = new Matrix();
            m.postRotate(startAngle - 6f, cx, cy);
            sg.setLocalMatrix(m);

            arcPaint.setStrokeWidth(stroke);
            arcPaint.setShader(sg);
            canvas.drawArc(oval, startAngle, sweep, false, arcPaint);
            arcPaint.setShader(null);
        }

        // Center hero readout
        float valSp = size * 0.27f;
        valuePaint.setTextSize(valSp);
        valuePaint.setColor(theme.textPrimary);
        canvas.drawText(valueText, cx, cy + valSp * 0.14f, valuePaint);

        unitPaint.setTextSize(Theme.dpf(getContext(), 13));
        unitPaint.setColor(accent);
        canvas.drawText(unitText, cx, cy + valSp * 0.14f + Theme.dpf(getContext(), 22), unitPaint);

        subPaint.setTextSize(Theme.dpf(getContext(), 12.5f));
        subPaint.setColor(theme.textSecondary);
        canvas.drawText(subText, cx, cy - valSp * 0.72f, subPaint);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desired = Theme.dp(getContext(), 228);
        int w = resolveSize(desired, widthMeasureSpec);
        int h = resolveSize(Theme.dp(getContext(), 218), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }
}
