package com.nonnorounet.twinscreen;

import android.app.Activity;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Tiny view helpers. Everything uses the system (DeviceDefault, day/night, Material You) look. */
final class Ui {
    private Ui() {}

    static int dp(android.content.Context a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    static int attrColor(Activity a, int attr, int fallback) {
        TypedArray t = a.obtainStyledAttributes(new int[]{attr});
        int c = t.getColor(0, fallback);
        t.recycle();
        return c;
    }

    static boolean night(android.content.Context a) {
        return (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    static TextView text(Activity a, String s, float sp, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(a, 4), 0, dp(a, 4));
        return t;
    }

    static TextView small(Activity a, String s) {
        TextView t = text(a, s, 14, false);
        t.setTextColor(attrColor(a, android.R.attr.textColorSecondary, 0xFF888888));
        return t;
    }

    static Button button(Activity a, String s, View.OnClickListener l) {
        Button b = new Button(a);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinHeight(dp(a, 56));
        b.setOnClickListener(l);
        return b;
    }

    static Button bigButton(Activity a, String s, View.OnClickListener l) {
        Button b = button(a, s, l);
        b.setTextSize(18);
        b.setMinHeight(dp(a, 88));
        return b;
    }

    static LinearLayout.LayoutParams full(Activity a, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, topDp);
        return lp;
    }

    /** Pads a root view so content stays clear of the status / navigation bars and keyboard. */
    static void fitInsets(View root, int basePad) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                        | WindowInsets.Type.displayCutout());
                l = i.left; t = i.top; r = i.right; b = i.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(basePad + l, basePad + t, basePad + r, basePad + b);
            return insets;
        });
    }
}
