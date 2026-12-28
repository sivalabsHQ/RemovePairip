package com.sivalabs.rmpairip;

import android.app.Activity;
import android.content.Context;
import android.util.TypedValue;

/** Dark / light theme switch (persisted) + theme attribute colour resolver. */
public final class Theme {

    private static final String PREFS = "ui_theme";
    private static final String KEY = "mode";

    private Theme() {}

    public static boolean isLight(Context ctx) {
        return "light".equals(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "dark"));
    }

    /** Call before setContentView(). */
    public static void apply(Activity a) {
        a.setTheme(isLight(a) ? R.style.AppTheme_Light : R.style.AppTheme);
    }

    public static void toggle(Activity a) {
        boolean light = isLight(a);
        a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, light ? "dark" : "light").apply();
        a.recreate();
    }

    public static int color(Context ctx, int attr) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) return tv.data;
        return 0xFF8B7CF6;
    }
}
