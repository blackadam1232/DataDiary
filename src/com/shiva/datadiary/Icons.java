package com.shiva.datadiary;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.graphics.drawable.shapes.Shape;
import android.widget.ImageView;
import java.util.Locale;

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
        iv.setImageTintList(ColorStateList.valueOf(tintColor));
    }

    static Drawable letterAvatar(Context ctx, String label, int uid) {
        String letter = "S";
        if (label != null && label.trim().length() > 0) {
            letter = label.trim().substring(0, 1).toUpperCase(Locale.US);
        }
        int bgColor = AVATAR_PALETTE[((uid + labelHash(label)) & 0x7FFFFFFF) % AVATAR_PALETTE.length];
        float r = Theme.dpf(ctx, 10);
        int sizePx = Theme.dp(ctx, 38);
        return new LetterAvatarDrawable(letter, bgColor, r, sizePx);
    }

    private static int labelHash(String s) {
        return s == null ? 0 : s.hashCode();
    }

    private static final class LetterAvatarDrawable extends ShapeDrawable {
        private final String letter;
        private final int sizePx;
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        LetterAvatarDrawable(String letter, int bgColor, float cornerRadius, int sizePx) {
            super(new RoundRectShape(
                    new float[]{cornerRadius, cornerRadius, cornerRadius, cornerRadius,
                            cornerRadius, cornerRadius, cornerRadius, cornerRadius},
                    null, null));
            this.letter = letter;
            this.sizePx = sizePx;
            getPaint().setAntiAlias(true);
            getPaint().setColor(bgColor);
            textPaint.setColor(0xFFFFFFFF);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Theme.FONT_BOLD);
        }

        @Override public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override public int getIntrinsicHeight() {
            return sizePx;
        }

        @Override protected void onDraw(Shape shape, Canvas canvas, Paint paint) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            shape.draw(canvas, paint);
            textPaint.setTextSize(Math.min(bounds.width(), bounds.height()) * 0.46f);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float cy = bounds.exactCenterY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(letter, bounds.exactCenterX(), cy, textPaint);
        }
    }
}
