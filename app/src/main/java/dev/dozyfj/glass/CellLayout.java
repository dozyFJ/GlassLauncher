package dev.dozyfj.glass;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.FrameLayout;

/** Страница рабочего стола: сетка columns × rows, элементы занимают ячейки (виджеты — несколько). */
final class CellLayout extends FrameLayout {
    final int page;
    int columns;
    int rows;
    private int highlightX = -1;
    private int highlightY;
    private int highlightW = 1;
    private int highlightH = 1;
    private final Drawable highlight;

    CellLayout(Context context, int page, int columns, int rows, Drawable highlight) {
        super(context);
        this.page = page;
        this.columns = columns;
        this.rows = rows;
        this.highlight = highlight;
        setWillNotDraw(false);
        setClipChildren(false);
    }

    float cellWidth() {
        return (float) getWidth() / columns;
    }

    float cellHeight() {
        return (float) getHeight() / rows;
    }

    int cellX(float x) {
        return Math.max(0, Math.min(columns - 1, (int) (x / cellWidth())));
    }

    int cellY(float y) {
        return Math.max(0, Math.min(rows - 1, (int) (y / cellHeight())));
    }

    void showHighlight(int x, int y, int w, int h) {
        if (x != highlightX || y != highlightY || w != highlightW || h != highlightH) {
            highlightX = x;
            highlightY = y;
            highlightW = w;
            highlightH = h;
            invalidate();
        }
    }

    void clearHighlight() {
        if (highlightX != -1) {
            highlightX = -1;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(width, height);
        float cw = (float) width / columns;
        float ch = (float) height / rows;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            Desktop.Item item = (Desktop.Item) child.getTag();
            int w = Math.round(cw * (item == null ? 1 : item.spanX));
            int h = Math.round(ch * (item == null ? 1 : item.spanY));
            child.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float cw = cellWidth();
        float ch = cellHeight();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            Desktop.Item item = (Desktop.Item) child.getTag();
            int x = item == null ? 0 : item.x;
            int y = item == null ? 0 : item.y;
            int left = Math.round(cw * x);
            int top = Math.round(ch * y);
            child.layout(left, top, left + child.getMeasuredWidth(), top + child.getMeasuredHeight());
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (highlightX >= 0) {
            float cw = cellWidth();
            float ch = cellHeight();
            int pad = Math.round(cw * 0.06f);
            highlight.setBounds(Math.round(highlightX * cw) + pad, Math.round(highlightY * ch) + pad,
                    Math.round((highlightX + highlightW) * cw) - pad, Math.round((highlightY + highlightH) * ch) - pad);
            highlight.draw(canvas);
        }
    }
}
