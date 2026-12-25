package app.radiopoisk;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Мелкие помощники для разметки в коде. */
final class Ui {
    static final int BG = 0xFF11161B, CARD = 0xFF1B232B, INK = 0xFFE8EDF1, MUTED = 0xFF93A1AD,
        ACCENT = 0xFF4FC3A1, ALERT = 0xFFFF7A59, WARN = 0xFFF2C14E;

    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    static TextView button(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 15, INK);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
        t.setOnClickListener(l);
        t.setFocusable(true);
        select(t, false);
        return t;
    }

    static void select(TextView t, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(t.getContext(), 8));
        g.setColor(on ? ACCENT : CARD);
        t.setBackground(g);
        t.setTextColor(on ? 0xFF08130F : INK);
        t.setSelected(on);
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Ряд кнопок равной ширины. */
    static LinearLayout row(Context c, View... v) {
        LinearLayout l = new LinearLayout(c);
        for (int i = 0; i < v.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            if (i > 0) p.leftMargin = dp(c, 8);
            l.addView(v[i], p);
        }
        return l;
    }

    static void add(LinearLayout parent, View v, int heightDp, int topDp) {
        int h = heightDp <= 0 ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(parent.getContext(), heightDp);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h);
        p.topMargin = dp(parent.getContext(), topDp);
        parent.addView(v, p);
    }
}
