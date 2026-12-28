package com.shiva.datadiary;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

/**
 * Helper utilities for crisp tinted vector icons and clean fallback app avatars.
 */
final class Icons {
    private static final int[] AVATAR_PALETTE = {
            0xFF2563EB, 0xFF0D9488, 0xFF7C3AED, 0xFFDB2777,
            0xFFEA580C, 0xFF0284C7, 0xFF059669, 0xFF4F46E5
    };

    private Icons() {}

    static ImageView icon(Context ctx, int resId, int tintColor, int sizeDp) {
        ImageView iv = new ImageView(ctx);
        setTinted(iv, resId, tintColor);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int s = Theme.dp(ctx, sizeDp);
        iv.setLayoutParams(new android.view.ViewGroup.LayoutParams(s, s));
        return iv;
    }

    static void setTinted(ImageView iv, int resId, int tintColor) {
        iv.setImageResource(resId);
        Drawable d = iv.getDrawable();
        if (d != null) {
            d.mutate().setColorFilter(tintColor, PorterDuff.Mode.SRC_IN);
        }
    }

    static Drawable letterAvatar(Context ctx, String label, int uid) {
        final String letter;
        if (label != null && label.trim().length() > 0) {
            letter = label.trim().substring(0, 1).toUpperCase(java.util.Locale.US);
        } else {
            letter = "S";
        }
        final int bg = AVATAR_PALETTE[Math.abs(uid + labelHash(label)) % AVATAR_PALETTE.length];
        final float r = Theme.dpf(ctx, 10);
        return new Drawable() {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas c) {
                RectF rect = new RectF(getBounds());
                p.setColor(bg);
                c.drawRoundRect(rect, r, r, p);
                p.setColor(0xFFFFFFFF);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTypeface(Theme.FONT_BOLD);
                p.setTextSize(rect.height() * 0.44f);
                Paint.FontMetrics fm = p.getFontMetrics();
                float cy = rect.centerY() - (fm.ascent + fm.descent) / 2f;
                c.drawText(letter, rect.centerX(), cy, p);
            }
            @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    private static int labelHash(String s) {
        return s == null ? 0 : s.hashCode();
    }
}
