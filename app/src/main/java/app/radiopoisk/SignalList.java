package app.radiopoisk;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import app.radiopoisk.core.Analyzer;
import app.radiopoisk.core.Band;
import app.radiopoisk.core.Group;
import app.radiopoisk.core.Signal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Список сигналов: блоки, внутри подкатегории. Блок сворачивается нажатием. */
final class SignalList extends BaseAdapter {
    private static final int[] COLORS = {0xFFFF3B5C, 0xFFFF7A59, 0xFF2FD4F5, 0xFF3DDC6E, 0xFFE061E8, 0xFF8FB8FF, 0xFFF5C542, 0xFF7D8CFF, 0xFF8DA2BA, 0xFF4A5B70};

    private static final class Row {
        String key, text;
        boolean block;
        int color;
        Signal signal;
    }

    private final MainActivity a;
    private final boolean live;
    private final List<Row> rows = new ArrayList<>();
    private final Set<String> closed = new HashSet<>();
    private List<Signal> all = new ArrayList<>();
    private boolean base;

    SignalList(MainActivity a, ListView v, boolean live) {
        this.a = a;
        this.live = live;
        closed.add(Group.SPUR.title);
        closed.add(Group.CELL.title);
        v.setDivider(null);
        v.setAdapter(this);
        v.setOnItemClickListener((p, x, i, id) -> {
            Row r = rows.get(i);
            if (r.signal != null) a.open(r.signal.freq, r.signal.bw, r.signal.type() + "\n" + Band.range(r.signal.freq));
            else if (r.block) { if (!closed.remove(r.key)) closed.add(r.key); build(); }
        });
    }

    void set(List<Signal> l, boolean base) { all = l; this.base = base; build(); }

    private void build() {
        rows.clear();
        String block = "", sub = "";
        Row head = null, subHead = null;
        int n = 0, m = 0;
        for (Signal s : all) {
            boolean fresh = base && !s.known && !s.spur;
            String b = fresh ? "Новые: не было в фоне" : s.group().title, c = fresh ? s.group().title : s.sub();
            if (!b.equals(block)) {
                block = b;
                sub = "";
                n = 0;
                head = new Row();
                head.key = b;
                head.block = true;
                head.color = fresh ? Ui.ALERT : COLORS[s.group().ordinal()];
                rows.add(head);
            }
            boolean open = !closed.contains(b);
            head.text = (open ? "▾  " : "▸  ") + b + "  ·  " + ++n;
            if (!open) continue;
            if (!c.equals(sub)) {
                sub = c;
                m = 0;
                subHead = new Row();
                subHead.key = b + "/" + c;
                rows.add(subHead);
            }
            subHead.text = c + "  ·  " + ++m;
            Row r = new Row();
            r.signal = s;
            r.color = COLORS[s.group().ordinal()];
            rows.add(r);
        }
        notifyDataSetChanged();
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Object getItem(int i) { return rows.get(i); }
    @Override public long getItemId(int i) { return i; }
    @Override public int getViewTypeCount() { return 3; }
    @Override public int getItemViewType(int i) { Row r = rows.get(i); return r.signal != null ? 0 : r.block ? 1 : 2; }
    @Override public boolean isEnabled(int i) { return rows.get(i).signal != null || rows.get(i).block; }

    @Override public View getView(int i, View old, ViewGroup parent) {
        Row r = rows.get(i);
        if (r.signal == null) {
            LinearLayout w = (LinearLayout) old;
            if (w == null) {
                w = new LinearLayout(a);
                w.setPadding(0, Ui.dp(a, r.block ? 12 : 8), 0, Ui.dp(a, 4));
                TextView t = r.block ? Ui.section(a, "") : Ui.text(a, "", 13, Ui.MUTED);
                if (!r.block) t.setPadding(Ui.dp(a, 6), 0, 0, 0);
                w.addView(t, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
            }
            TextView t = (TextView) w.getChildAt(0);
            t.setText(r.text);
            if (r.block) t.setTextColor(r.color);
            return w;
        }
        LinearLayout w = (LinearLayout) old;
        if (w == null) w = item();
        LinearLayout c = (LinearLayout) w.getChildAt(0);
        LinearLayout t = (LinearLayout) c.getChildAt(1);
        Signal s = r.signal;
        c.getChildAt(0).setBackground(Ui.box(a, r.color, 0));
        boolean louder = base && s.louder();
        TextView f = (TextView) t.getChildAt(0), k = (TextView) t.getChildAt(1), d = (TextView) t.getChildAt(2);
        f.setText(String.format(Locale.US, "%.6f MHz", s.freq / 1e6) + (louder ? "  ↑ сильнее" : ""));
        f.setTextColor(louder ? Ui.WARN : Ui.INK);
        k.setText(s.type());
        String mod = s.kind == null ? s.mod.isEmpty() ? "" : s.mod + "\n" : s.kind == Analyzer.Kind.SILENT ? "при проверке молчал, тип по частоте\n"
            : s.mod + "\n" + s.code + "\n";
        d.setText(Band.range(s.freq) + " · " + MainActivity.width(s.bw) + "\n" + mod + "Уверенность: " + s.confidence()
            + (s.lastSeen == 0 ? "" : String.format(Locale.US, " · +%.0f дБ", s.snr)) + (live ? " · " + ago(s) : ""));
        Glyph star = (Glyph) c.getChildAt(2);
        boolean on = a.favorite(s.freq);
        star.set(on ? Glyph.STAR_ON : Glyph.STAR, on ? Ui.WARN : Ui.MUTED);
        star.setOnClickListener(v -> a.star(s.freq));
        return w;
    }

    private static String ago(Signal s) {
        if (s.lastSeen == 0) return "сейчас не слышен";
        long t = (System.currentTimeMillis() - s.lastSeen) / 1000;
        return t < 5 ? "только что" : t < 60 ? t + " с назад" : t / 60 + " мин назад";
    }

    private LinearLayout item() {
        LinearLayout w = new LinearLayout(a);
        w.setPadding(0, Ui.dp(a, 3), 0, Ui.dp(a, 3));
        LinearLayout c = new LinearLayout(a);
        c.setBackground(Ui.box(a, Ui.CARD, Ui.LINE));
        c.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(a, 9);
        c.setPadding(p, p, p, p);
        c.addView(new View(a), new LinearLayout.LayoutParams(Ui.dp(a, 4), Ui.MATCH));
        LinearLayout t = Ui.column(a);
        TextView f = Ui.text(a, "", 17, Ui.INK);
        f.setTypeface(null, android.graphics.Typeface.BOLD);
        t.addView(f);
        t.addView(Ui.text(a, "", 14, Ui.INK));
        t.addView(Ui.text(a, "", 13, Ui.MUTED));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        tp.leftMargin = p;
        c.addView(t, tp);
        Glyph g = new Glyph(a, Glyph.STAR, Ui.MUTED);
        g.setPadding(p, p, p, p);
        g.setFocusable(false); // иначе звезда перехватит нажатие по всей строке
        c.addView(g, new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 44)));
        w.addView(c, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return w;
    }
}
