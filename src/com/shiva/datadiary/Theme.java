package com.shiva.datadiary;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.widget.TextView;

/**
 * Clean fintech/telemetry design system supporting both Dark and Light modes.
 */
final class Theme {
    final boolean dark;
    final int bg;
    final int surface;
    final int surfaceAlt;
    final int surfaceHighlight;
    final int border;
    final int divider;
    final int textPrimary;
    final int textSecondary;
    final int textMuted;
    final int mobile;
    final int mobileSoft;
    final int wifi;
    final int wifiSoft;
    final int success;
    final int successSoft;
    final int warning;
    final int warningSoft;
    final int danger;
    final int dangerSoft;
    final int navBg;
    final int ripple;
    final int trackBg;
    final int heatEmpty;

    static final Typeface FONT_REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface FONT_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface FONT_BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    private Theme(boolean dark) {
        this.dark = dark;
        if (dark) {
            bg = 0xFF0A0E17;
            surface = 0xFF121826;
            surfaceAlt = 0xFF1A2235;
            surfaceHighlight = 0xFF232E47;
            border = 0xFF1F2B42;
            divider = 0xFF1B2436;
            textPrimary = 0xFFF1F5F9;
            textSecondary = 0xFF94A3B8;
            textMuted = 0xFF64748B;
            mobile = 0xFF3B82F6;
            mobileSoft = 0xFF152645;
            wifi = 0xFF14B8A6;
            wifiSoft = 0xFF102C2C;
            success = 0xFF22C55E;
            successSoft = 0xFF112D1F;
            warning = 0xFFFBBF24;
            warningSoft = 0xFF33260F;
            danger = 0xFFF87171;
            dangerSoft = 0xFF38181D;
            navBg = 0xFF0F1522;
            ripple = 0x26FFFFFF;
            trackBg = 0xFF1D273B;
            heatEmpty = 0xFF1A2235;
        } else {
            bg = 0xFFF3F6FB;
            surface = 0xFFFFFFFF;
            surfaceAlt = 0xFFEDF1F8;
            surfaceHighlight = 0xFFE2E8F3;
            border = 0xFFE2E8F0;
            divider = 0xFFEDF2F7;
            textPrimary = 0xFF0D1321;
            textSecondary = 0xFF536079;
            textMuted = 0xFF8A95A8;
            mobile = 0xFF2563EB;
            mobileSoft = 0xFFE8F0FE;
            wifi = 0xFF0D9488;
            wifiSoft = 0xFFE4F7F5;
            success = 0xFF059669;
            successSoft = 0xFFE3F8F0;
            warning = 0xFFD97706;
            warningSoft = 0xFFFEF3DC;
            danger = 0xFFDC2626;
            dangerSoft = 0xFFFEECEC;
            navBg = 0xFFFFFFFF;
            ripple = 0x18000000;
            trackBg = 0xFFE5EAF3;
            heatEmpty = 0xFFE8EDF5;
        }
    }

    static Theme of(boolean dark) {
        return new Theme(dark);
    }

    static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    static float dpf(Context ctx, float dp) {
        return dp * ctx.getResources().getDisplayMetrics().density;
    }

    int statusColor(float ratio, int warnPercent) {
        if (ratio > 1.0f) return danger;
        if (ratio * 100f >= warnPercent) return warning;
        return mobile;
    }

    int statusSoftColor(float ratio, int warnPercent) {
        if (ratio > 1.0f) return dangerSoft;
        if (ratio * 100f >= warnPercent) return warningSoft;
        return successSoft;
    }

    int statusBadgeTextColor(float ratio, int warnPercent) {
        if (ratio > 1.0f) return danger;
        if (ratio * 100f >= warnPercent) return warning;
        return success;
    }

    GradientDrawable card(Context ctx, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(surface);
        gd.setCornerRadius(dpf(ctx, radiusDp));
        gd.setStroke(Math.max(1, dp(ctx, 1)), border);
        return gd;
    }

    GradientDrawable rounded(Context ctx, int fill, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dpf(ctx, radiusDp));
        return gd;
    }

    GradientDrawable roundedBorder(Context ctx, int fill, int stroke, float radiusDp, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dpf(ctx, radiusDp));
        gd.setStroke(Math.max(1, dp(ctx, strokeDp)), stroke);
        return gd;
    }

    GradientDrawable circle(int fill) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fill);
        return gd;
    }

    Drawable rippleSurface(Context ctx, int fill, int stroke, float radiusDp) {
        GradientDrawable content = stroke != 0
                ? roundedBorder(ctx, fill, stroke, radiusDp, 1)
                : rounded(ctx, fill, radiusDp);
        GradientDrawable mask = rounded(ctx, Color.WHITE, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    Drawable rippleCircle(int fill) {
        GradientDrawable content = circle(fill);
        GradientDrawable mask = circle(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    Drawable rippleBorderless(Context ctx, float radiusDp) {
        GradientDrawable mask = rounded(ctx, Color.WHITE, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(ripple), null, mask);
    }

    static void styleText(TextView tv, float sp, int color, Typeface tf, boolean tabular) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (tf != null) tv.setTypeface(tf);
        if (tabular && Build.VERSION.SDK_INT >= 21) {
            tv.setFontFeatureSettings("tnum");
        }
    }

    static int blend(int c1, int c2, float t) {
        float clamped = Math.max(0f, Math.min(1f, t));
        int a = Math.round(Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * clamped);
        int r = Math.round(Color.red(c1) + (Color.red(c2) - Color.red(c1)) * clamped);
        int g = Math.round(Color.green(c1) + (Color.green(c2) - Color.green(c1)) * clamped);
        int b = Math.round(Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * clamped);
        return Color.argb(a, r, g, b);
    }

    static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)), Color.red(color), Color.green(color), Color.blue(color));
    }
}
