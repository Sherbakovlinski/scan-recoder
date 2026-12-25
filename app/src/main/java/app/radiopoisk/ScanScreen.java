package app.radiopoisk;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import app.radiopoisk.core.Band;
import app.radiopoisk.core.Engine;
import app.radiopoisk.core.Group;
import app.radiopoisk.core.Opt;
import app.radiopoisk.core.Signal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Сканер и каталог найденных частот. */
final class ScanScreen extends MainActivity.Screen {
    private static final String[] FILTERS = {"Все", "Новые", "Дроны", "Жучки", "Рации", "Датчики", "Данные", "★"};
    final GraphView graph;
    private final TextView bandChip, summary;
    private final TextView[] chips = new TextView[FILTERS.length];
    private final SignalList list;
    private int filter;
    private String query = "";

    ScanScreen(MainActivity a) {
        super(a);
        header(Glyph.SCAN, "Радиопоиск", true);
        bandChip = Ui.chip(a, "", v -> chooseBand());
        Ui.add(view, bandChip, 0, 8);
        graph = new GraphView(a, 1);
        graph.onTap(x -> { double hz = Math.rint(Engine.overviewFreq(a.band, x) / 5000) * 5000; a.open(hz, 12000, Band.guess(hz, 12000)); });
        Ui.add(view, graph, 104, 8);
        Ui.add(view, Ui.row(a, Ui.chip(a, "Запомнить фон", v -> learn()), Ui.chip(a, "Ввести частоту", v -> askFrequency())), 0, 8);
        HorizontalScrollView h = new HorizontalScrollView(a);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout f = new LinearLayout(a);
        for (int i = 0; i < FILTERS.length; i++) {
            final int k = i;
            chips[i] = Ui.chip(a, FILTERS[i], v -> { filter = k; refresh(); });
            chips[i].setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
            p.rightMargin = Ui.dp(a, 6);
            f.addView(chips[i], p);
        }
        h.addView(f);
        Ui.add(view, h, 0, 8);
        EditText q = new EditText(a);
        q.setHint("Поиск по частоте или типу…");
        q.setTextSize(15);
        q.setTextColor(Ui.INK);
        q.setHintTextColor(Ui.MUTED);
        q.setSingleLine(true);
        q.setBackground(Ui.box(a, Ui.CARD, Ui.LINE));
        q.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0);
        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(Locale.ROOT).replace(',', '.'); refresh(); }
        });
        Ui.add(view, q, 42, 8);
        summary = Ui.text(a, "", 13, Ui.MUTED);
        Ui.add(view, summary, 0, 6);
        ListView v = new ListView(a);
        list = new SignalList(a, v, true);
        view.addView(v, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        view.setFocusableInTouchMode(true); // чтобы клавиатура не открывалась сама
        bandChanged();
    }

    void bandChanged() {
        bandChip.setText(a.band.name + "  ›");
        graph.reset();
        graph.unit(a.radio.listens() ? "дБ" : "дБм");
        String[] l = new String[4];
        for (int i = 0; i < 4; i++) l[i] = String.format(Locale.US, i == 3 ? "%.1f МГц" : "%.1f", Engine.overviewFreq(a.band, i / 3.0) / 1e6);
        graph.labels(l);
        refresh();
    }

    private boolean passes(Signal s) {
        Group g = s.group();
        if (a.cfg.on(Opt.HIDE_SPUR) && g == Group.SPUR || a.cfg.on(Opt.HIDE_CELL) && g == Group.CELL || a.cfg.on(Opt.HIDE_FM) && g == Group.BROADCAST) return false;
        if (!query.isEmpty() && !MainActivity.mhz(s.freq).contains(query) && !(s.type() + s.sub() + s.mod + Band.range(s.freq)).toLowerCase(Locale.ROOT).contains(query)) return false;
        switch (filter) {
            case 1: return a.store.hasBaseline() && !s.known && !s.spur;
            case 2: return g == Group.DRONE;
            case 3: return g == Group.CHECK;
            case 4: return g == Group.VOICE;
            case 5: return g == Group.REMOTE;
            case 6: return g == Group.DATA;
            case 7: return a.favorite(s.freq);
            default: return true;
        }
    }

    void refresh() {
        for (int i = 0; i < chips.length; i++) Ui.select(chips[i], i == filter);
        List<Signal> all = a.store.snapshot(), l = new ArrayList<>();
        int fresh = 0;
        boolean base = a.store.hasBaseline();
        for (Signal s : all) {
            if (base && !s.known && !s.spur) fresh++;
            if (passes(s)) l.add(s);
        }
        list.set(l, base);
        String t = a.doneText.isEmpty() ? "" : a.doneText + " ";
        summary.setText(all.isEmpty() ? "Сигналов пока нет. Подключите приёмник и нажмите «Старт»."
            : t + "Сигналов: " + all.size() + (base ? ", новых: " + fresh : "; фон не запомнен") + (l.size() < all.size() ? "; показано: " + l.size() : ""));
    }

    @Override void shown() { refresh(); }

    private void chooseBand() {
        String[] n = new String[a.bands.size() + 1];
        for (int i = 0; i < a.bands.size(); i++) n[i] = a.bands.get(i).name;
        n[n.length - 1] = "Свой диапазон…";
        new AlertDialog.Builder(a).setTitle("Что сканировать").setItems(n, (d, i) -> { if (i < a.bands.size()) a.setBand(i); else customBand(); }).show();
    }

    private EditText number(String hint) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return e;
    }

    private static double parse(EditText e) {
        try { return Double.parseDouble(e.getText().toString().replace(',', '.')) * 1e6; } catch (NumberFormatException x) { return -1; }
    }

    private void customBand() {
        EditText from = number("от, МГц"), to = number("до, МГц");
        LinearLayout c = Ui.column(a);
        c.setPadding(Ui.dp(a, 20), 0, Ui.dp(a, 20), 0);
        c.addView(from);
        c.addView(to);
        new AlertDialog.Builder(a).setTitle("Свой диапазон, " + a.radio.span()).setView(c).setPositiveButton("Сканировать", (d, i) -> {
            double x = parse(from), y = parse(to);
            if (!a.radio.covers(x) || !a.radio.covers(y) || y - x < 1e5) a.toast("Нужны числа в пределах " + a.radio.span() + ", второе больше первого");
            else a.setBand(new Band(String.format(Locale.US, "%.1f–%.1f МГц", x / 1e6, y / 1e6), x / 1e6, y / 1e6));
        }).setNegativeButton("Отмена", null).show();
    }

    void askFrequency() {
        EditText f = number("частота, МГц");
        new AlertDialog.Builder(a).setTitle("Открыть частоту").setView(Ui.inset(f)).setPositiveButton("Открыть", (d, i) -> { double v = parse(f); a.open(v, 12000, Band.guess(v, 12000)); })
            .setNegativeButton("Отмена", null).show();
    }

    private void learn() {
        if (a.runner != null && a.sweeps < 2) { a.toast("Дождитесь двух полных проходов, сейчас " + a.sweeps); return; }
        if (a.store.snapshot().isEmpty()) { a.toast("Запоминать пока нечего"); return; }
        new AlertDialog.Builder(a).setTitle("Запомнить фон?")
            .setMessage("Все найденные сигналы станут обычными, а новые будут отмечаться. Делайте это в другом месте неподалёку, а не в проверяемой комнате: иначе жучок тоже попадёт в фон.")
            .setPositiveButton("Запомнить", (d, i) -> { int n = a.store.learn(); a.saveBaseline(); refresh(); a.toast("Запомнено сигналов: " + n); })
            .setNegativeButton("Отмена", null).show();
    }
}
