package com.shiva.datadiary;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.util.Collections;
import java.util.List;

/**
 * 10-week (70-day) activity heatmap showing daily mobile budget adherence.
 */
final class UsageHeatmapView extends View {
    interface OnCellClickListener {
        void onCellSelected(DataRepository.DayEntry entry);
    }

    private Theme theme;
    private List<DataRepository.DayEntry> entries = Collections.emptyList();
    private long limitBytes = 1536L * DataRepository.MB;
    private int selectedIndex = -1;
    private OnCellClickListener listener;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cell = new RectF();
    private final int cols = 10;
    private final int rows = 7;

    UsageHeatmapView(Context ctx, Theme theme) {
        super(ctx);
        this.theme = theme;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Theme.dpf(ctx, 2));
    }

    void setOnCellClickListener(OnCellClickListener l) {
        this.listener = l;
    }

    void setData(Theme theme, List<DataRepository.DayEntry> entries, long limitBytes) {
        this.theme = theme;
        this.entries = entries != null ? entries : Collections.<DataRepository.DayEntry>emptyList();
        this.limitBytes = Math.max(DataRepository.MB, limitBytes);
        this.selectedIndex = this.entries.isEmpty() ? -1 : this.entries.size() - 1;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (entries.isEmpty()) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float gap = Theme.dpf(getContext(), 5);
            float cellW = (getWidth() - gap * (cols - 1)) / cols;
            float cellH = (getHeight() - gap * (rows - 1)) / rows;
            float size = Math.min(cellW, cellH);
            float startX = (getWidth() - (size * cols + gap * (cols - 1))) / 2f;
            float startY = (getHeight() - (size * rows + gap * (rows - 1))) / 2f;
            int col = (int) ((event.getX() - startX) / (size + gap));
            int row = (int) ((event.getY() - startY) / (size + gap));
            if (col >= 0 && col < cols && row >= 0 && row < rows) {
                int idx = col * rows + row;
                if (idx >= 0 && idx < entries.size()) {
                    selectedIndex = idx;
                    invalidate();
                    if (listener != null) listener.onCellSelected(entries.get(idx));
                    return true;
                }
            }
        }
        return super.onTouchEvent(event);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (entries.isEmpty() || getWidth() <= 0 || getHeight() <= 0) return;
        float gap = Theme.dpf(getContext(), 5);
        float cellW = (getWidth() - gap * (cols - 1)) / cols;
        float cellH = (getHeight() - gap * (rows - 1)) / rows;
        float size = Math.min(cellW, cellH);
        float totalW = size * cols + gap * (cols - 1);
        float totalH = size * rows + gap * (rows - 1);
        float startX = (getWidth() - totalW) / 2f;
        float startY = (getHeight() - totalH) / 2f;
        float radius = Theme.dpf(getContext(), 5.5f);

        for (int c = 0; c < cols; c++) {
            for (int r = 0; r < rows; r++) {
                int idx = c * rows + r;
                if (idx >= entries.size()) continue;
                DataRepository.DayEntry e = entries.get(idx);
                float x = startX + c * (size + gap);
                float y = startY + r * (size + gap);
                cell.set(x, y, x + size, y + size);

                int color;
                if (!e.hasRecord || (e.mobileBytes == 0 && e.wifiBytes == 0)) {
                    color = theme.heatEmpty;
                } else {
                    float ratio = (float) ((double) e.mobileBytes / limitBytes);
                    if (ratio > 1.0f) {
                        color = theme.danger;
                    } else if (ratio >= 0.8f) {
                        color = theme.warning;
                    } else if (ratio >= 0.45f) {
                        color = theme.mobile;
                    } else {
                        color = theme.success;
                    }
                }
                paint.setColor(color);
                canvas.drawRoundRect(cell, radius, radius, paint);

                if (idx == selectedIndex) {
                    strokePaint.setColor(theme.textPrimary);
                    canvas.drawRoundRect(cell, radius, radius, strokePaint);
                }
            }
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize(Theme.dp(getContext(), 320), widthMeasureSpec);
        float gap = Theme.dpf(getContext(), 5);
        float cellSize = Math.min(Theme.dpf(getContext(), 28), (w - gap * (cols - 1)) / cols);
        int h = Math.round(cellSize * rows + gap * (rows - 1));
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec));
    }
}
