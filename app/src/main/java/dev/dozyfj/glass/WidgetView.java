package dev.dozyfj.glass;

import android.appwidget.AppWidgetHostView;
import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

/** Виджет на рабочем столе: перехватывает долгое нажатие, чтобы его можно было убрать или перенести. */
final class WidgetView extends AppWidgetHostView {
    interface LongPress {
        void onLongPress(WidgetView view);
    }

    LongPress listener;
    private final Runnable longPress = () -> {
        if (listener != null) {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            listener.onLongPress(this);
            pressed = true;
        }
    };
    private boolean pressed;
    private float downX;
    private float downY;

    WidgetView(Context context) {
        super(context);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = false;
                downX = event.getX();
                downY = event.getY();
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(event.getX() - downX, event.getY() - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    removeCallbacks(longPress);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                break;
            default:
                break;
        }
        return pressed;
    }
}
