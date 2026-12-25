package app.radiopoisk;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.radiopoisk.core.Frame;
import app.radiopoisk.core.Opt;
import app.radiopoisk.core.ToneTest;

import java.util.LinkedHashMap;
import java.util.Map;

/** Паспорт сигнала, созвездие и статистика посылок. */
final class AnalyzeScreen extends MainActivity.Screen {
    final GraphView graph;
    final ScatterView scatter;
    private final LinearLayout params, signal, stats;
    private final TextView[] tabs = new TextView[3];
    private final TextView measure, test;
    private int tab;

    AnalyzeScreen(MainActivity a) {
        super(a);
        header(Glyph.BARS, "Анализ сигнала", false);
        String[] n = {"Параметры", "Сигнал", "Статистика"};
        for (int i = 0; i < 3; i++) { final int k = i; tabs[i] = Ui.chip(a, n[i], v -> { tab = k; refresh(); }); }
        Ui.add(view, Ui.row(a, tabs), 0, 8);
        ScrollView sv = new ScrollView(a);
        LinearLayout c = Ui.column(a);
        sv.addView(c);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.MATCH, 0, 1);
        p.topMargin = Ui.dp(a, 8);
        view.addView(sv, p);
        params = Ui.card(a);
        Ui.add(c, params, 0, 0);
        signal = Ui.column(a);
        graph = new GraphView(a, 0.42f);
        Ui.add(signal, graph, 300, 0);
        Ui.add(signal, Ui.text(a, "Созвездие и уровни частоты", 14, Ui.CYAN), 0, 10);
        scatter = new ScatterView(a);
        Ui.add(signal, scatter, 170, 6);
        Ui.add(signal, Ui.text(a, "Кольцо слева: частотная модуляция или чистая несущая. Горбы справа: 2 у 2-FSK, 4 у 4-FSK, сплошной холм у голоса.", 13, Ui.MUTED), 0, 6);
        Ui.add(c, signal, 0, 0);
        stats = Ui.card(a);
        Ui.add(c, stats, 0, 0);
        measure = Ui.action(a, "", Ui.BLUE, v -> { if (a.runner != null && a.connected && a.freq > 0 && !a.replaying) a.runner.measure(); else a.toast("Сначала откройте частоту"); });
        test = Ui.chip(a, "Слышит ли он комнату?", v -> a.askTest());
        TextView share = Ui.chip(a, "Поделиться", v -> { if (a.report != null) a.share(MainActivity.mhz(a.freq) + " МГц\n" + a.report.text()); });
        Ui.add(view, measure, 0, 8);
        Ui.add(view, Ui.row(a, test, share), 0, 6);
        Ui.add(view, new View(a), 8, 0);
        reset();
    }

    void reset() {
        graph.reset();
        graph.labels(MainActivity.mhz(a.freq - 128000), MainActivity.mhz(a.freq), MainActivity.mhz(a.freq + 128000));
        scatter.reset();
        progress(-1);
        test.setText("Слышит ли он комнату?");
        refresh();
    }

    @Override void shown() { refresh(); if (a.report == null) progress(-1); }

    void progress(int p) { measure.setText(p < 0 || p >= 99 ? "Измерить (" + Opt.MEASURE.label(a.cfg.get(Opt.MEASURE)) + ")" : "Измеряю… " + p + " %"); }

    void test(int p, ToneTest r) {
        test.setText(r != null ? r.confirmed ? "ДА, слышит комнату" : "Писк не обнаружен" : p < 0 ? "Слышит ли он комнату?" : "Проверяю… " + p + " %");
    }

    void refresh() {
        View[] v = {params, signal, stats};
        for (int i = 0; i < 3; i++) { Ui.select(tabs[i], i == tab); v[i].setVisibility(i == tab ? View.VISIBLE : View.GONE); }
        Frame r = a.report;
        params.removeAllViews();
        stats.removeAllViews();
        if (r == null) {
            String t = a.freq == 0 ? "Откройте частоту на экране «Сканер»" : "Жду первый замер…";
            params.addView(Ui.text(a, t, 14, Ui.MUTED));
            stats.addView(Ui.text(a, t, 14, Ui.MUTED));
            return;
        }
        params.addView(Ui.pair(a, "Частота", MainActivity.mhz(a.freq) + " МГц"));
        params.addView(Ui.pair(a, "Устройство", r.title));
        for (String[] f : r.fields) {
            boolean s = f[0].equals("характер") || f[0].equals("повторяемость") || f[0].equals("передатчики") || f[0].equals("расшифровано");
            (s ? stats : params).addView(Ui.pair(a, Character.toUpperCase(f[0].charAt(0)) + f[0].substring(1), f[1]));
        }
        Map<String, Integer> n = new LinkedHashMap<>();
        for (Frame f : a.frames) n.merge(f.title, 1, Integer::sum);
        for (Map.Entry<String, Integer> e : n.entrySet()) stats.addView(Ui.pair(a, "В журнале", e.getKey() + ": " + e.getValue()));
    }
}
