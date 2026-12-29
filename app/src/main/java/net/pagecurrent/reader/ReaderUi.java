package net.pagecurrent.reader;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.widget.TextView;

/** Shared roles for the catalogue and the dimmed reading workspace. */
final class ReaderUi {
    enum Appearance {
        DARK("深色"), LIGHT("浅色"), SYSTEM("跟随系统");

        final String label;

        Appearance(String label) { this.label = label; }

        boolean isDark(Configuration config) {
            return this == DARK || (this == SYSTEM
                    && (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        }
    }

    record Palette(int paper, int surface, int tonal, int outline, int text,
                   int secondary, int accent, int selected, int onAccent, int inputOutline) {}

    private static final Palette DARK = new Palette(0xff161518, 0xff201e22, 0xff29262a, 0xff403a42,
            0xfff3eeeb, 0xffbab0b7, 0xffdfbc91, 0xff352b27, 0xff23180f, 0xff736772);
    private static final Palette LIGHT = new Palette(0xfff7f3ee, 0xfffcf9f5, 0xffeee7e4, 0xffded4d2,
            0xff241e24, 0xff655b64, 0xff754b58, 0xffefe1e7, 0xfffffbf7, 0xff958590);
    static final int BANNER = 0xff2c232b;
    static final int BANNER_INK = 0xfffff7ef;
    static final int BANNER_SECONDARY = 0xffe2ced5;
    static final int NIGHT = 0xff121114;
    static final int NIGHT_SURFACE = 0xff1b191d;
    static final int NIGHT_TONAL = 0xff29252b;
    static final int NIGHT_OUTLINE = 0xff403940;
    static final int NIGHT_TEXT = 0xfff1ebe9;
    static final int NIGHT_SECONDARY = 0xffbfb3bc;
    static final int NIGHT_ACCENT = 0xffdfbc91;
    static final int RADIUS = 6;
    static final int TARGET = 48;

    private ReaderUi() {}

    static Palette palette(Context context) {
        TypedValue value = new TypedValue();
        return context.getTheme().resolveAttribute(R.attr.tpcDarkPalette, value, true) && value.data != 0
                ? DARK : LIGHT;
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(Context context, int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        if (stroke != 0) drawable.setStroke(dp(context, 1), stroke);
        return drawable;
    }

    static StateListDrawable input(Context context, int fill) {
        Palette palette = palette(context);
        StateListDrawable outline = new StateListDrawable();
        GradientDrawable focused = shape(context, fill, RADIUS, 0);
        focused.setStroke(dp(context, 2), palette.accent());
        outline.addState(new int[]{android.R.attr.state_focused}, focused);
        outline.addState(new int[0], shape(context, fill, RADIUS, palette.inputOutline()));
        return outline;
    }

    static RippleDrawable ripple(Context context, int color, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(36, Color.red(palette(context).accent()),
                        Color.green(palette(context).accent()), Color.blue(palette(context).accent()))),
                shape(context, color, radius, stroke), shape(context, Color.WHITE, radius, 0));
    }

    static TextView text(Context context, String value, int size, int color, boolean emphasized) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(emphasized ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }
}
