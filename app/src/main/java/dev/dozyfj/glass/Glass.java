package dev.dozyfj.glass;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * Дизайн: Material You (цвета из обоев через системную палитру Android 12+) + «жидкое стекло» —
 * полупрозрачные панели с бликом сверху, светлой кромкой и размытием за окном.
 */
final class Glass {
    final Context context;
    final boolean dark;
    final float density;
    /** 0..100 — насколько плотное стекло (настройка). */
    int strength;

    Glass(Context context, int strength) {
        this.context = context;
        this.density = context.getResources().getDisplayMetrics().density;
        this.dark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        this.strength = strength;
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    int sys(int id) {
        return context.getColor(id);
    }

    /** Акцент Material You. */
    int accent() {
        return sys(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
    }

    int onAccent() {
        return sys(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
    }

    int accentContainer() {
        return sys(dark ? android.R.color.system_accent1_700 : android.R.color.system_accent1_100);
    }

    int onAccentContainer() {
        return sys(dark ? android.R.color.system_accent1_100 : android.R.color.system_accent1_900);
    }

    /** Текст поверх обоев всегда светлый с тенью — как в лаунчерах Pixel. */
    int onWallpaper() {
        return Color.WHITE;
    }

    int ink() {
        return dark ? sys(android.R.color.system_neutral1_50) : sys(android.R.color.system_neutral1_900);
    }

    int muted() {
        return dark ? sys(android.R.color.system_neutral2_200) : sys(android.R.color.system_neutral2_700);
    }

    /** Тонированная заливка стекла: цвет поверхности Material You с прозрачностью по силе стекла. */
    private int tint(int alphaBase) {
        int base = dark ? sys(android.R.color.system_neutral1_900) : sys(android.R.color.system_neutral1_10);
        int alpha = Math.max(24, Math.min(235, alphaBase + strength));
        return (base & 0x00FFFFFF) | (alpha << 24);
    }

    /** Панель «жидкого стекла»: заливка + блик в верхней части + светлая кромка. */
    Drawable panel(float radius) {
        return panel(radius, false);
    }

    private Drawable panel(float radius, boolean fullHeightGloss) {
        GradientDrawable body = new GradientDrawable();
        body.setColor(tint(40));
        body.setCornerRadius(dp(radius));
        body.setStroke(Math.max(1, dp(1f)), dark ? 0x40FFFFFF : 0x99FFFFFF);
        GradientDrawable gloss = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{dark ? 0x2EFFFFFF : 0x66FFFFFF, 0x00FFFFFF});
        gloss.setCornerRadii(new float[]{dp(radius), dp(radius), dp(radius), dp(radius), 0, 0, 0, 0});
        LayerDrawable layers = new LayerDrawable(new Drawable[]{body, gloss});
        layers.setLayerGravity(1, Gravity.TOP | Gravity.FILL_HORIZONTAL);
        if (fullHeightGloss) {
            gloss.setCornerRadius(dp(radius));
        } else {
            layers.setLayerHeight(1, dp(Math.max(18f, radius * 1.2f)));
        }
        return layers;
    }

    /** Стеклянная «пилюля» на обоях (поиск, чипы). */
    Drawable pill() {
        return panel(100, true);
    }

    Drawable accentPill() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(accentContainer());
        d.setCornerRadius(dp(100));
        return d;
    }

    Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, content == null ? new GradientDrawable() : content);
    }

    TextView text(String value, float size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    /** Подпись на обоях: белая с мягкой тенью, чтобы читалась на любой картинке. */
    TextView onWall(String value, float size, boolean bold) {
        TextView view = text(value, size, onWallpaper(), bold);
        view.setShadowLayer(dp(4), 0, dp(1), 0x99000000);
        return view;
    }
}
