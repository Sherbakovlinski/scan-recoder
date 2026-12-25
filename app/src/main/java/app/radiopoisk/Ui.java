package app.radiopoisk;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Цвета и детали оформления. */
final class Ui {
    static final int BG = 0xFF050B14, CARD = 0xFF0E1826, HEAD = 0xFF16283F, LINE = 0xFF1B2A3E, INK = 0xFFE9F1FA, MUTED = 0xFF8DA2BA,
        CYAN = 0xFF2FD4F5, BLUE = 0xFF1477E6, GREEN = 0xFF3DDC6E, RED = 0xFFE02636, WARN = 0xFFF5C542, ALERT = 0xFFFF7A59;
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    static GradientDrawable box(Context c, int color, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 9));
        g.setColor(color);
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    static TextView chip(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 14, INK);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 44));
        t.setPadding(dp(c, 8), dp(c, 5), dp(c, 8), dp(c, 5));
        t.setOnClickListener(l);
        select(t, false);
        return t;
    }

    static void select(TextView t, boolean on) {
        t.setBackground(on ? box(t.getContext(), BLUE, 0xFF3FA0FF) : box(t.getContext(), CARD, LINE));
        t.setTextColor(on ? 0xFFFFFFFF : INK);
        t.setSelected(on);
    }

    static TextView action(Context c, String s, int color, View.OnClickListener l) {
        TextView t = chip(c, s, l);
        t.setBackground(box(c, color, 0));
        t.setTextColor(0xFFFFFFFF);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    /** Поле ввода с отступами, как у текста окна. */
    static View inset(View v) {
        LinearLayout l = new LinearLayout(v.getContext());
        l.setPadding(dp(v.getContext(), 20), 0, dp(v.getContext(), 20), 0);
        l.addView(v, new LinearLayout.LayoutParams(MATCH, WRAP));
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(box(c, CARD, LINE));
        l.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        return l;
    }

    /** Ряд равной ширины. */
    static LinearLayout row(Context c, View... v) {
        LinearLayout l = new LinearLayout(c);
        for (int i = 0; i < v.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, MATCH, 1);
            if (i > 0) p.leftMargin = dp(c, 6);
            l.addView(v[i], p);
        }
        return l;
    }

    static void add(LinearLayout parent, View v, int heightDp, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, heightDp <= 0 ? WRAP : dp(parent.getContext(), heightDp));
        p.topMargin = dp(parent.getContext(), topDp);
        parent.addView(v, p);
    }

    static TextView section(Context c, String s) {
        TextView t = text(c, s, 14, CYAN);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setBackground(box(c, HEAD, LINE));
        t.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        return t;
    }

    /** Строка «название — значение». */
    static LinearLayout pair(Context c, String name, String value) {
        LinearLayout l = new LinearLayout(c);
        l.setPadding(0, dp(c, 5), 0, dp(c, 5));
        l.addView(text(c, name, 14, MUTED), new LinearLayout.LayoutParams(dp(c, 118), WRAP));
        TextView v = text(c, value, 14, INK);
        v.setTextIsSelectable(true);
        l.addView(v, new LinearLayout.LayoutParams(0, WRAP, 1));
        return l;
    }
}
