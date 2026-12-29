package net.pagecurrent.reader;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.TextView;

/** Shared roles for the catalogue and the dimmed reading workspace. */
final class ReaderUi {
    static final int PAPER = 0xfff0f3f8;
    static final int SURFACE = Color.WHITE;
    static final int TONAL = 0xffe6edf8;
    static final int OUTLINE = 0xffc7d2e4;
    static final int TEXT = 0xff17223b;
    static final int SECONDARY = 0xff495971;
    static final int PRIMARY = 0xff2146bd;
    static final int ACTIVE = 0xffdce7ff;
    static final int ON_PRIMARY = Color.WHITE;
    static final int ON_PRIMARY_SECONDARY = 0xffe4edff;
    static final int NIGHT = 0xff0e1420;
    static final int NIGHT_SURFACE = 0xff192335;
    static final int NIGHT_TONAL = 0xff273653;
    static final int NIGHT_OUTLINE = 0xff42516c;
    static final int NIGHT_TEXT = 0xfff4f7ff;
    static final int NIGHT_SECONDARY = 0xffb7c6df;
    static final int NIGHT_ACCENT = 0xffc1d3ff;
    static final int RADIUS = 12;
    static final int TARGET = 48;

    private ReaderUi() {}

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

    static RippleDrawable ripple(Context context, int color, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(0x331f4ac8),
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
