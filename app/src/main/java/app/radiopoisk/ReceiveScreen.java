package app.radiopoisk;

import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import app.radiopoisk.core.Frame;
import app.radiopoisk.core.Opt;

import java.util.Locale;

/** Приём одной частоты: спектр, водопад, режим, звук. */
final class ReceiveScreen extends MainActivity.Screen {
    final GraphView graph;
    private final TextView number, step, channel, gain, why, info, level, hint, last;
    private final Glyph star;
    private final TextView[] modes = new TextView[6], sounds = new TextView[3];
    private float best = -200;

    ReceiveScreen(MainActivity a) {
        super(a);
        header(Glyph.RADIO, "Приёмник", true);
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout c = Ui.column(a);
        sv.addView(c);
        view.addView(sv, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        LinearLayout f = new LinearLayout(a);
        f.setGravity(Gravity.CENTER_VERTICAL);
        int b = Ui.dp(a, 44);
        f.addView(Ui.chip(a, "‹", v -> a.shift(-a.cfg.get(Opt.STEP))), new LinearLayout.LayoutParams(b, b));
        number = Ui.text(a, "", 30, Ui.CYAN);
        number.setTypeface(null, android.graphics.Typeface.BOLD);
        number.setGravity(Gravity.CENTER);
        number.setMaxLines(1);
        number.setOnClickListener(v -> a.scan.askFrequency());
        f.addView(number, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        star = new Glyph(a, Glyph.STAR, Ui.MUTED);
        star.setOnClickListener(v -> { if (a.freq > 0) a.star(a.freq); });
        f.addView(star, new LinearLayout.LayoutParams(Ui.dp(a, 34), b));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(b, b);
        rp.leftMargin = Ui.dp(a, 6);
        f.addView(Ui.chip(a, "›", v -> a.shift(a.cfg.get(Opt.STEP))), rp);
        Ui.add(c, f, 0, 8);

        step = Ui.chip(a, "", v -> a.more.choose(Opt.STEP));
        channel = Ui.chip(a, "", v -> a.more.choose(Opt.CHANNEL));
        gain = Ui.chip(a, "", v -> a.more.choose(Opt.GAIN));
        for (TextView t : new TextView[] {step, channel, gain}) t.setTextSize(13);
        Ui.add(c, Ui.row(a, step, channel, gain), 0, 8);
        why = Ui.text(a, "", 14, Ui.MUTED);
        Ui.add(c, why, 0, 8);
        info = Ui.text(a, "", 14, Ui.GREEN);
        Ui.add(c, info, 0, 4);
        graph = new GraphView(a, 0.55f);
        graph.onTap(x -> { if (!a.replaying) a.shift(Math.rint((x - 0.5) * 256000 / 500) * 500); });
        Ui.add(c, graph, 270, 8);
        level = Ui.text(a, "", 15, Ui.INK);
        Ui.add(c, level, 0, 8);
        hint = Ui.text(a, "", 13, Ui.WARN);
        Ui.add(c, hint, 0, 2);
        for (int i = 0; i < 6; i++) { final int k = i; modes[i] = Ui.chip(a, Opt.MODES[i], v -> a.setMode(k)); modes[i].setTextSize(13); modes[i].setPadding(0, 0, 0, 0); }
        Ui.add(c, Ui.row(a, modes), 0, 8);
        String[] n = {"Без звука", "Слушать", "Близость"};
        for (int i = 0; i < 3; i++) { final int k = i; sounds[i] = Ui.chip(a, n[i], v -> setSound(k)); }
        Ui.add(c, Ui.row(a, sounds), 0, 8);
        TextView vol = Ui.text(a, "Громкость: " + a.prefs.getInt("volume", 70) + " %", 14, Ui.MUTED);
        Ui.add(c, vol, 0, 10);
        SeekBar s = new SeekBar(a);
        s.setMax(100);
        s.setProgress(a.prefs.getInt("volume", 70));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar x, int v, boolean user) { a.sound.volume = v / 100f; vol.setText("Громкость: " + v + " %"); }
            @Override public void onStartTrackingTouch(SeekBar x) { }
            @Override public void onStopTrackingTouch(SeekBar x) { a.prefs.edit().putInt("volume", x.getProgress()).apply(); }
        });
        Ui.add(c, s, 36, 0);
        LinearLayout box = Ui.card(a);
        last = Ui.text(a, "", 14, Ui.INK);
        box.addView(last);
        box.setOnClickListener(v -> a.show(MainActivity.DECODE));
        Ui.add(c, box, 0, 8);
        Ui.add(c, Ui.text(a, "", 6, Ui.MUTED), 0, 0);
        setSound(Sound.LISTEN);
        tuned();
    }

    private void setSound(int k) {
        a.sound.mode = k;
        for (int i = 0; i < 3; i++) Ui.select(sounds[i], i == k);
    }

    void why(String s) { why.setText(s); }

    void settings() {
        step.setText("Шаг: " + Opt.STEP.label(a.cfg.get(Opt.STEP)));
        channel.setText("Канал: " + Opt.CHANNEL.label(a.cfg.get(Opt.CHANNEL)));
        gain.setText("Усил.: " + Opt.GAIN.label(a.cfg.get(Opt.GAIN)));
    }

    void tuned() {
        number.setText(a.freq == 0 ? "Выберите" : String.format(Locale.US, "%.6f", a.freq / 1e6));
        boolean fav = a.freq > 0 && a.favorite(a.freq);
        star.set(fav ? Glyph.STAR_ON : Glyph.STAR, fav ? Ui.WARN : Ui.MUTED);
        for (int i = 0; i < 6; i++) Ui.select(modes[i], i == (a.auto ? 0 : a.mode.ordinal() + 1));
        if (a.report != null) return;
        graph.reset();
        graph.labels(MainActivity.mhz(a.freq - 128000), MainActivity.mhz(a.freq), MainActivity.mhz(a.freq + 128000));
        best = -200;
        info.setText(a.freq == 0 ? "Выберите сигнал на экране «Сканер» или введите частоту" : "Определяю, что передаётся…");
        level.setText("");
        hint.setText("");
        last.setText("Расшифровка появится здесь, подробно на экране «Декодер»");
    }

    void level(float db, float overload, int g) {
        best = Math.max(best, db);
        String u = a.runner != null && !a.runner.listens() ? "дБм" : "дБ";
        level.setText(String.format(Locale.US, "Уровень %.0f %s, максимум %.0f", db, u, best));
        hint.setText(overload > 0.01f ? "Перегрузка: уменьшите усиление"
            : g >= 0 && g < a.cfg.get(Opt.GAIN) ? "Сильный сигнал: усиление временно снижено до " + Opt.GAIN.label(g) : "");
    }

    void passport() {
        Frame r = a.report;
        String s = r.title;
        for (String[] f : r.fields) if (f[0].equals("модуляция") || f[0].equals("уверенность")) s += "\n" + Character.toUpperCase(f[0].charAt(0)) + f[0].substring(1) + ": " + f[1];
        if (a.reportMode != null) s += "\nПриём: " + a.reportMode;
        info.setText(s);
    }

    void last(Frame f) {
        StringBuilder b = new StringBuilder(f.title);
        for (int i = 0; i < Math.min(4, f.fields.size()); i++) b.append("\n").append(f.fields.get(i)[0]).append(": ").append(f.fields.get(i)[1]);
        last.setText(b);
    }
}
