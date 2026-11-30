package dev.dozyfj.glass;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

/** Горизонтальные страницы рабочего стола с «доводкой» до целой страницы, как в MIUI/One UI. */
final class Pager extends HorizontalScrollView {
    interface Listener {
        void onPage(int page, float offset);
    }

    final LinearLayout row;
    Listener listener;
    private int page;

    Pager(Context context) {
        super(context);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFillViewport(true);
        row = new LinearLayout(context);
        addView(row, new LayoutParams(-2, -1));
    }

    int page() {
        return page;
    }

    int count() {
        return row.getChildCount();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            child.getLayoutParams().width = w;
            child.requestLayout();
        }
        post(() -> scrollTo(page * w, 0));
    }

    void addPage(View view) {
        row.addView(view, new LinearLayout.LayoutParams(getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels, -1));
    }

    void setPage(int target, boolean animate) {
        page = Math.max(0, Math.min(count() - 1, target));
        int x = page * getWidth();
        if (animate) {
            smoothScrollTo(x, 0);
        } else {
            scrollTo(x, 0);
        }
        if (listener != null) {
            listener.onPage(page, 0);
        }
    }

    @Override
    public void fling(int velocityX) {
        int width = getWidth();
        if (width == 0) {
            return;
        }
        int current = Math.round((float) getScrollX() / width);
        if (velocityX > 800) {
            current = (int) Math.floor((float) getScrollX() / width) + 1;
        } else if (velocityX < -800) {
            current = (int) Math.ceil((float) getScrollX() / width) - 1;
        }
        setPage(current, true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        boolean handled = super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            // Если не было «броска» — доводим до ближайшей страницы.
            postDelayed(() -> {
                int width = getWidth();
                if (width > 0 && getScrollX() % width != 0) {
                    setPage(Math.round((float) getScrollX() / width), true);
                }
            }, 60);
        }
        return handled;
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (listener != null && getWidth() > 0) {
            float position = (float) l / getWidth();
            listener.onPage(Math.round(position), position - (int) position);
        }
    }
}
