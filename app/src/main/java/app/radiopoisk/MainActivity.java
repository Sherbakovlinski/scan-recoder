package app.radiopoisk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import app.radiopoisk.core.Band;
import app.radiopoisk.core.Config;
import app.radiopoisk.core.Demod;
import app.radiopoisk.core.Engine;
import app.radiopoisk.core.Frame;
import app.radiopoisk.core.Opt;
import app.radiopoisk.core.Radio;
import app.radiopoisk.core.Replay;
import app.radiopoisk.core.Runner;
import app.radiopoisk.core.SaEngine;
import app.radiopoisk.core.Signal;
import app.radiopoisk.core.SignalStore;
import app.radiopoisk.core.ToneTest;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Общее состояние, подключение приёмника и нижнее меню. Экраны лежат в отдельных классах. */
public final class MainActivity extends Activity implements Engine.Listener {
    private static final int DRIVER = 1234, PORT = 14423;
    static final int SCAN = 0, RECEIVE = 1, ANALYZE = 2, DECODE = 3, RECORD = 4, MORE = 5;

    SharedPreferences prefs;
    final Config cfg = new Config();
    final SignalStore store = new SignalStore();
    Sound sound;
    Runner runner;
    boolean connected, replaying;
    String statusText = "Не подключено";
    Radio radio = Radio.RTL;
    List<Band> bands;
    Band band;
    int sweeps;
    String doneText = "";
    long session;

    double freq, width;
    boolean auto = true;
    Demod.Mode mode = Demod.Mode.NFM;
    Frame report;
    Demod.Mode reportMode;
    final List<Frame> frames = new ArrayList<>();
    final List<String> frameTimes = new ArrayList<>();
    final Set<String> favorites = new HashSet<>();

    private final Screen[] screens = new Screen[6];
    private final Glyph[] icons = new Glyph[6];
    private final TextView[] names = new TextView[6];
    private final LinearLayout[] tabs = new LinearLayout[6];
    int tab;
    ScanScreen scan;
    ReceiveScreen receive;
    AnalyzeScreen analyze;
    DecodeScreen decode;
    RecordScreen record;
    MoreScreen more;

    private volatile long signalsAt, levelAt, scatterAt, alarmAt;

    /** Экран: верхняя полоса с состоянием и содержимое. */
    abstract static class Screen {
        final MainActivity a;
        final LinearLayout view;
        TextView state, connect;

        Screen(MainActivity a) {
            this.a = a;
            view = Ui.column(a);
            int p = Ui.dp(a, 12);
            view.setPadding(p, Ui.dp(a, 8), p, 0);
        }

        /** button: показывать ли «Старт/Стоп». */
        void header(int icon, String title, boolean button) {
            LinearLayout h = new LinearLayout(a);
            h.setGravity(Gravity.CENTER_VERTICAL);
            h.addView(new Glyph(a, icon, Ui.CYAN), new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));
            LinearLayout t = Ui.column(a);
            TextView n = Ui.text(a, title, 18, Ui.INK);
            n.setTypeface(null, android.graphics.Typeface.BOLD);
            t.addView(n);
            state = Ui.text(a, "", 13, Ui.MUTED);
            state.setMaxLines(2);
            t.addView(state);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
            p.leftMargin = Ui.dp(a, 10);
            h.addView(t, p);
            if (button) {
                connect = Ui.chip(a, "Старт", v -> a.toggle());
                h.addView(connect, new LinearLayout.LayoutParams(Ui.dp(a, 84), Ui.WRAP));
            }
            Ui.add(view, h, 0, 0);
        }

        void state() {
            if (state != null) {
                state.setText("● " + a.statusText);
                state.setTextColor(a.connected ? Ui.GREEN : Ui.MUTED);
            }
            if (connect != null) {
                connect.setText(a.runner == null ? "Старт" : "Стоп");
                Ui.select(connect, a.runner == null);
            }
        }

        void shown() { }
        boolean back() { return false; }
    }

    static File records(Context c) { File d = new File(c.getFilesDir(), "iq"); d.mkdirs(); return d; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("radiopoisk", MODE_PRIVATE);
        loadSettings();
        favorites.addAll(prefs.getStringSet("favorites", new HashSet<>()));
        sound = new Sound();
        sound.volume = prefs.getInt("volume", 70) / 100f;
        screens[SCAN] = scan = new ScanScreen(this);
        screens[RECEIVE] = receive = new ReceiveScreen(this);
        screens[ANALYZE] = analyze = new AnalyzeScreen(this);
        screens[DECODE] = decode = new DecodeScreen(this);
        screens[RECORD] = record = new RecordScreen(this);
        screens[MORE] = more = new MoreScreen(this);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        FrameLayout pages = new FrameLayout(this);
        for (Screen s : screens) pages.addView(s.view);
        root.addView(pages, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        root.addView(navigation(), new LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(this, 60)));
        setContentView(root);
        apply();
        show(SCAN);
    }

    private View navigation() {
        LinearLayout n = new LinearLayout(this);
        n.setBackgroundColor(0xFF081120);
        n.setPadding(Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4));
        String[] titles = {"Сканер", "Приёмник", "Анализ", "Декодер", "Запись", "Ещё"};
        int[] glyphs = {Glyph.SCAN, Glyph.RADIO, Glyph.BARS, Glyph.DECODE, Glyph.REC, Glyph.MORE};
        for (int i = 0; i < 6; i++) {
            final int k = i;
            LinearLayout t = tabs[i] = Ui.column(this);
            t.setGravity(Gravity.CENTER);
            t.addView(icons[i] = new Glyph(this, glyphs[i], Ui.MUTED), new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
            names[i] = Ui.text(this, titles[i], 11, Ui.MUTED);
            names[i].setMaxLines(1);
            names[i].setGravity(Gravity.CENTER);
            t.addView(names[i], new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
            t.setOnClickListener(v -> show(k));
            n.addView(t, new LinearLayout.LayoutParams(0, Ui.MATCH, 1));
        }
        return n;
    }

    void show(int k) {
        boolean leftScan = tab == SCAN, changed = k != tab;
        tab = k;
        int[] glyphs = {Glyph.SCAN, Glyph.RADIO, Glyph.BARS, Glyph.DECODE, Glyph.REC, Glyph.MORE};
        for (int i = 0; i < 6; i++) {
            screens[i].view.setVisibility(i == k ? View.VISIBLE : View.GONE);
            icons[i].set(glyphs[i], i == k ? 0xFFFFFFFF : Ui.MUTED);
            names[i].setTextColor(i == k ? 0xFFFFFFFF : Ui.MUTED);
            tabs[i].setBackground(i == k ? Ui.box(this, 0xFF0F4C96, 0) : null);
        }
        // Приёмник один: на экране сканера он ищет, на остальных слушает выбранную частоту
        if (changed && runner != null && connected && !replaying) {
            if (k == SCAN) { sweeps = 0; listening = false; status0("Сканирую"); runner.scan(band); }
            else if (leftScan && k != MORE && freq > 0) retune();
        }
        screens[k].state();
        screens[k].shown();
    }

    void states() { for (Screen s : screens) s.state(); }

    @Override public void onBackPressed() {
        if (screens[tab].back()) return;
        if (tab != SCAN) show(SCAN); else super.onBackPressed();
    }

    // ---------- настройки ----------

    private void loadSettings() {
        for (Opt o : Opt.values()) if (prefs.contains("opt_" + o.name())) cfg.set(o, prefs.getInt("opt_" + o.name(), o.def));
        if (!prefs.contains("opt_PPM") && prefs.contains("ppm")) cfg.set(Opt.PPM, prefs.getInt("ppm", 0)); // из версии 0.2
        if (!prefs.contains("opt_GAIN") && prefs.contains("gain")) cfg.set(Opt.GAIN, prefs.getInt("gain", 297));
        try { radio = Radio.valueOf(prefs.getString("radio", "RTL")); } catch (IllegalArgumentException e) { radio = Radio.RTL; }
        bands = Band.forRadio(radio);
        band = bands.get(Math.min(bands.size() - 1, Math.max(0, prefs.getInt("band2", radio == Radio.RTL ? 1 : 0))));
        loadBaseline();
    }

    void set(Opt o, int v) {
        cfg.set(o, v);
        prefs.edit().putInt("opt_" + o.name(), v).apply();
        apply();
        if (runner != null && !o.section.equals("Интерфейс") && !o.section.equals("Список") && o != Opt.GAIN && o != Opt.SQUELCH && o != Opt.STEP) runner.restart();
    }

    void profile(int p) {
        cfg.profile(p);
        SharedPreferences.Editor e = prefs.edit();
        for (Opt o : Opt.values()) e.putInt("opt_" + o.name(), cfg.get(o));
        e.apply();
        apply();
        if (runner != null) runner.restart();
    }

    /** Настройки, которые действуют на экран и звук сразу. */
    private void apply() {
        GraphView.palette = cfg.get(Opt.PALETTE);
        GraphView.gridOn = cfg.on(Opt.SHOW_GRID);
        sound.squelch = cfg.get(Opt.SQUELCH);
        if (cfg.on(Opt.HOLD_SCREEN)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        scan.refresh();
        receive.settings();
    }

    /** Уровни tinySA и донгла в разных единицах, поэтому фон у них раздельный. */
    private String baseKey() { return radio.link == Radio.Link.TINYSA ? "baseline_sa" : "baseline2"; }

    private void loadBaseline() {
        store.clearAll();
        String s = prefs.getString(baseKey(), "");
        if (s.isEmpty() && radio.link != Radio.Link.TINYSA) store.load(prefs.getString("baseline", ""), (297 - prefs.getInt("gain", 297)) / 10f);
        else store.load(s);
    }

    void saveBaseline() { prefs.edit().putString(baseKey(), store.save()).apply(); }

    void setRadio(Radio r) {
        disconnect();
        radio = r;
        bands = Band.forRadio(r);
        prefs.edit().putString("radio", r.name()).apply();
        loadBaseline();
        setBand(0); // весь диапазон прибора
        statusText = "Не подключено";
        states();
        toast(r.title + "\nДиапазон " + r.span());
    }

    void setBand(int i) { prefs.edit().putInt("band2", i).apply(); setBand(bands.get(i)); }

    void setBand(Band b) {
        band = b;
        sweeps = 0;
        doneText = "";
        session = System.currentTimeMillis();
        scan.bandChanged();
        if (runner != null && !replaying && tab == SCAN) runner.scan(b);
    }

    // ---------- частота ----------

    void open(double hz, double bw, String why) {
        if (runner == null || !connected || replaying) { toast("Сначала нажмите «Старт»"); return; }
        if (!radio.covers(hz)) { toast(radio.title + " принимает " + radio.span()); return; }
        freq = Math.rint(hz / 100) * 100; // точнее измерить нельзя
        width = bw;
        int m = cfg.get(Opt.MODE);
        auto = m == 0;
        mode = m == 0 ? Band.suggestMode(hz, bw) : Demod.Mode.values()[m - 1];
        receive.why(why);
        tab = RECEIVE; // чтобы show не перестраивал приёмник второй раз
        show(RECEIVE);
        retune();
    }

    void retune() {
        report = null;
        frames.clear();
        frameTimes.clear();
        receive.tuned();
        analyze.reset();
        decode.refresh();
        if (runner == null) return;
        status0((runner.listens() ? "Слушаю " : "Измеряю ") + mhz(freq) + " МГц");
        listening = true;
        if (auto) runner.tuneAuto(freq, width); else runner.tune(freq, mode);
    }

    /** Приёмник занят одной частотой, сообщения о проходах уже не к месту. */
    private boolean listening;

    void shift(double d) {
        if (freq == 0 || replaying) return;
        double f = freq + d;
        if (!radio.covers(f)) { toast("Граница прибора: " + radio.span()); return; }
        freq = f;
        retune();
    }

    void setMode(int k) { // 0 авто, дальше по порядку режимов
        auto = k == 0;
        if (k > 0) mode = Demod.Mode.values()[k - 1];
        if (freq > 0) retune(); else receive.tuned();
    }

    // ---------- подключение ----------

    void toggle() { if (runner == null) connect(); else disconnect(); }

    private void connect() {
        if (radio.link == Radio.Link.DRIVER) driver();
        else if (radio.link == Radio.Link.NETWORK) network();
        else {
            status0("Ищу tinySA…");
            UsbSerial.open(this, (in, out, error) -> { if (error != null) status0(error); else tiny(in, out); });
        }
    }

    private void status0(String s) { statusText = s; states(); }

    private void tiny(InputStream in, OutputStream out) { start(new SaEngine(this, store, cfg, radio, band, in, out)); }

    private void network() {
        String host = prefs.getString("host", "");
        EditText e = new EditText(this);
        e.setHint("192.168.1.10:1234");
        e.setText(host);
        new AlertDialog.Builder(this).setTitle("Адрес rtl_tcp").setMessage("На компьютере с донглом запустите: rtl_tcp -a 0.0.0.0").setView(Ui.inset(e))
            .setPositiveButton("Подключить", (d, i) -> {
                String[] p = e.getText().toString().trim().split(":");
                int port = 1234;
                try { if (p.length > 1) port = Integer.parseInt(p[1]); } catch (NumberFormatException x) { toast("Порт должен быть числом"); return; }
                if (p[0].isEmpty()) return;
                prefs.edit().putString("host", p[0] + ":" + port).apply();
                start(new Engine(this, store, cfg, radio, band, p[0], port));
            }).setNegativeButton("Отмена", null).show();
    }

    private void driver() {
        status0("Запускаю драйвер…");
        Intent i = new Intent(Intent.ACTION_VIEW).setData(Uri.parse("iqsrc://-a 127.0.0.1 -p " + PORT + " -s " + Engine.FS + " -f 100000000"));
        try { startActivityForResult(i, DRIVER); }
        catch (ActivityNotFoundException e) {
            status0("Не установлен драйвер");
            boolean play = radio == Radio.SDRPLAY;
            new AlertDialog.Builder(this).setTitle("Нужен драйвер")
                .setMessage(play ? "Установите приложение-драйвер SDRplay для Android и снова нажмите «Старт»."
                    : "Установите бесплатное приложение «SDR driver» (Martin Marinov) и снова нажмите «Старт».")
                .setPositiveButton("Открыть магазин", (d, k) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(play ? "market://search?q=SDRplay driver" : "market://details?id=marto.rtl_tcp_andro"))); }
                    catch (ActivityNotFoundException x) { toast("Магазин приложений не найден"); }
                }).setNegativeButton("Позже", null).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != DRIVER) return;
        if (result != RESULT_OK) {
            String why = data == null ? null : data.getStringExtra("detailed_exception_message");
            status0("Приёмник не запустился: " + (why == null ? "проверьте кабель OTG и разрешение на USB" : why));
            return;
        }
        start(new Engine(this, store, cfg, radio, band, "127.0.0.1", PORT));
    }

    private void start(Runner r) {
        if (runner != null) disconnect();
        runner = r;
        replaying = false;
        sweeps = 0;
        doneText = "";
        session = System.currentTimeMillis();
        listening = tab != SCAN && freq > 0;
        if (listening) { if (auto) r.tuneAuto(freq, width); else r.tune(freq, mode); }
        status0("Подключаюсь…");
        worker = new Thread(r, "radio");
        worker.start();
    }

    void replay(File f) {
        disconnect();
        Replay r = new Replay(this, cfg, f);
        runner = r;
        replaying = true;
        freq = Replay.frequency(f.getName());
        width = 0;
        auto = true;
        mode = Band.suggestMode(freq, 0);
        receive.why("Запись " + f.getName());
        receive.tuned();
        analyze.reset();
        frames.clear();
        frameTimes.clear();
        decode.refresh();
        tab = RECEIVE;
        show(RECEIVE);
        worker = new Thread(r, "replay");
        worker.start();
    }

    void disconnect() {
        Runner r = runner;
        runner = null;
        connected = false;
        replaying = false;
        statusText = "Остановлено";
        states();
        if (r != null) new Thread(r::close).start();
    }

    @Override protected void onDestroy() {
        Runner r = runner;
        runner = null;
        if (r != null) new Thread(r::close).start();
        sound.mode = Sound.OFF;
        super.onDestroy();
    }

    // ---------- действия экранов ----------

    boolean canListen() {
        if (runner == null || !connected) { toast("Сначала нажмите «Старт»"); return false; }
        if (freq == 0) { toast("Сначала выберите частоту"); return false; }
        if (!runner.listens()) { toast("tinySA передаёт только уровень. Для этого нужен SDR-приёмник"); return false; }
        return true;
    }

    void askTest() {
        if (!canListen() || replaying) return;
        new AlertDialog.Builder(this).setTitle("Проверка на микрофон")
            .setMessage("Телефон 11 секунд будет прерывисто пищать и слушать, появляется ли писк на этой частоте. Отключите наушники и прибавьте громкость.\n\nТот, кто слушает жучок, тоже услышит писк.")
            .setPositiveButton("Начать", (d, i) -> { if (runner != null) runner.startTest(); })
            .setNegativeButton("Отмена", null).show();
    }

    File recording;

    void startRecord() {
        if (!canListen()) return;
        if (replaying) { toast("Сейчас идёт воспроизведение"); return; }
        File f = new File(records(this), String.format(Locale.US, "iq_%.4fM_256k_%s.cu8", freq / 1e6, new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date())));
        try {
            runner.record(new BufferedOutputStream(new FileOutputStream(f), 1 << 16));
            recording = f;
        } catch (IOException e) { toast("Не удалось создать файл: " + e.getMessage()); }
        record.shown();
    }

    void share(File f) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, FileShare.uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri(f.getName(), FileShare.uri(f)));
        startActivity(Intent.createChooser(i, "Отправить запись"));
    }

    void share(String text) { startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Отправить")); }

    void copy(String text) {
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Радиопоиск", text));
        toast("Скопировано");
    }

    boolean favorite(double hz) { return favorites.contains(key(hz)); }

    void star(double hz) {
        String k = key(hz);
        if (!favorites.remove(k)) favorites.add(k);
        prefs.edit().putStringSet("favorites", new HashSet<>(favorites)).apply();
        scan.refresh();
        receive.tuned();
    }

    /** Округление до 1 кГц: та же станция при новом проходе может сместиться на десятки герц. */
    private static String key(double hz) { return String.valueOf(Math.round(hz / 1000)); }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    static String mhz(double f) { return String.format(Locale.US, "%.4f", f / 1e6); }
    static String width(double bw) {
        return bw >= 1e6 ? String.format(Locale.US, "%.1f МГц", bw / 1e6) : String.format(Locale.US, "%.0f кГц", Math.max(1, bw / 1e3));
    }

    // ---------- история ----------

    File history() { File d = new File(getFilesDir(), "history"); d.mkdirs(); return d; }

    private void saveHistory() {
        StringBuilder b = new StringBuilder(radio.title + ": " + band.name + "\n");
        for (Signal s : store.snapshot()) if (s.lastSeen >= session) b.append(s.save()).append('\n');
        File f = new File(history(), session + ".txt");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b.toString().getBytes("UTF-8")); } catch (IOException ignored) { }
        File[] all = history().listFiles();
        if (all != null && all.length > 40) {
            java.util.Arrays.sort(all);
            for (int i = 0; i < all.length - 40; i++) all[i].delete();
        }
    }

    // ---------- события рабочего потока ----------

    @Override public void status(String s, boolean on) {
        final Thread from = Thread.currentThread();
        runOnUiThread(() -> {
            if (runner == null) return; // отключились сами, текст уже стоит
            if (from != worker) return; // прощание прежнего потока
            connected = on;
            statusText = s;
            if (!on) { runner = null; replaying = false; toast(s); }
            states();
            if (on && !replaying && tab == SCAN) scan.refresh();
        });
    }

    private Thread worker;

    @Override public void overview(float[] db, float progress, int n) {
        runOnUiThread(() -> {
            scan.graph.set(db, progress);
            sweeps = progress >= 1 ? n + 1 : n;
            if (connected && !listening) status0("Проход " + (n + 1) + ", " + Math.round(progress * 100) + " %");
        });
    }

    @Override public void checking(int i, int n, double f) {
        runOnUiThread(() -> { if (connected && !listening) status0("Проверяю " + i + (n > 0 ? " из " + n : "") + ": " + mhz(f) + " МГц"); });
    }

    @Override public void scanDone(String s) {
        String time = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
        runOnUiThread(() -> {
            if (runner == null) return;
            boolean first = doneText.isEmpty();
            doneText = "Сканирование завершено в " + time + ". Слежу дальше.";
            saveHistory();
            scan.refresh();
            if (first && tab == SCAN) new AlertDialog.Builder(this).setTitle("Сканирование завершено").setMessage(s).setPositiveButton("К списку", null).show();
        });
    }

    @Override public void signals() {
        long now = System.currentTimeMillis();
        if (now - signalsAt < 700) return;
        signalsAt = now;
        runOnUiThread(() -> scan.refresh());
    }

    @Override public void drone(String what) {
        runOnUiThread(() -> {
            long now = System.currentTimeMillis();
            if (runner == null || !cfg.on(Opt.ALARM) || now - alarmAt < 60000) return;
            alarmAt = now;
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) {
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(new long[] {0, 400, 200, 400, 200, 400}, -1)); else v.vibrate(1000);
            }
            new AlertDialog.Builder(this).setTitle("Возможен дрон").setMessage(what + "\n\nЭто признак, а не доказательство: похоже выглядят беспроводные камеры и некоторые датчики. Отсутствие находки не значит, что дронов нет.").setPositiveButton("Понятно", null).show();
        });
    }

    @Override public void zoom(float[] db, double centre, double span) {
        runOnUiThread(() -> { if (Math.abs(centre - freq) < 1) { receive.graph.set(db, -1); if (tab == ANALYZE) analyze.graph.set(db, -1); } });
    }

    @Override public void scatter(float[] iq, float[] hz) {
        long now = System.currentTimeMillis();
        if (tab != ANALYZE || now - scatterAt < 80) return;
        scatterAt = now;
        runOnUiThread(() -> analyze.scatter.set(iq, hz));
    }

    @Override public void level(float db, float overload, int gain) {
        sound.level(db);
        long now = System.currentTimeMillis();
        if (now - levelAt < 100) return;
        levelAt = now;
        runOnUiThread(() -> receive.level(db, overload, gain));
    }

    @Override public void decoded(Frame f) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        runOnUiThread(() -> {
            if (decode.paused) return;
            frames.add(0, f);
            frameTimes.add(0, t);
            if (frames.size() > 200) { frames.remove(200); frameTimes.remove(200); }
            receive.last(f);
            if (tab == DECODE) decode.refresh();
        });
    }

    @Override public void passport(Frame r, Demod.Mode m) {
        runOnUiThread(() -> {
            report = r;
            reportMode = m;
            receive.passport();
            if (tab == ANALYZE) analyze.refresh();
            if (tab == DECODE) decode.refresh();
        });
    }

    @Override public void measured(int p, Frame r) {
        runOnUiThread(() -> {
            analyze.progress(p);
            if (r == null) return;
            String text = mhz(freq) + " МГц\n" + r.text();
            new AlertDialog.Builder(this).setTitle("Результат измерения").setMessage(text)
                .setPositiveButton("Понятно", null).setNeutralButton("Поделиться", (d, i) -> share(text)).show();
        });
    }

    @Override public void recorded(int p) {
        runOnUiThread(() -> {
            record.progress(p);
            if (p == 100) { recording = null; toast("Запись сохранена"); }
            if (p < 0) { recording = null; toast("Запись прервана"); }
        });
    }

    @Override public void audio(float[] x, int n) { sound.play(x, n); }
    @Override public void tone(boolean on) { sound.tone(on); }

    @Override public void test(int progress, ToneTest r) {
        runOnUiThread(() -> {
            analyze.test(progress, r);
            if (r == null) return;
            new AlertDialog.Builder(this).setTitle(r.confirmed ? "Это работающий микрофон" : "Писк не обнаружен")
                .setMessage(r.confirmed
                    ? "Писк телефона появлялся в эфире в такт. На экране «Приёмник» включите «Близость»: чем чаще щелчки, тем ближе передатчик."
                    : "Аналоговый микрофон на этой частоте не подтвердился. Цифровой, шифрованный или молчащий жучок этой проверкой не выявить. Попробуйте также другой режим: NFM или WFM.")
                .setPositiveButton("Понятно", null).show();
        });
    }
}
