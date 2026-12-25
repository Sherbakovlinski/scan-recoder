package app.radiopoisk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import app.radiopoisk.core.Analyzer;
import app.radiopoisk.core.Band;
import app.radiopoisk.core.Demod;
import app.radiopoisk.core.Engine;
import app.radiopoisk.core.Frame;
import app.radiopoisk.core.Signal;
import app.radiopoisk.core.SignalStore;
import app.radiopoisk.core.ToneTest;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity implements Engine.Listener {
    private static final int DRIVER = 1234, PORT = 14423;
    private static final String DRIVER_PACKAGE = "marto.rtl_tcp_andro", BASE_KEY = "baseline";

    private SharedPreferences prefs;
    private final SignalStore store = new SignalStore();
    private Engine engine;
    private Sound sound;
    private boolean connected;
    private Band band = Band.PRESETS[0];

    private View scanScreen, signalScreen;
    // сканер
    private TextView status, connect, bandButton, summary;
    private GraphView overview;
    private List<Signal> rows = new ArrayList<>();
    private final List<Object> items = new ArrayList<>(); // заголовки групп и сигналы
    private String doneText = "";
    private Rows adapter;
    private int sweeps;
    private volatile long signalsAt;
    // сигнал
    private double freq;
    private Demod.Mode mode = Demod.Mode.NFM;
    private boolean auto = true;
    private double width;
    private TextView title, kind, now, levelText, levelHint, testButton, log;
    private final TextView[] modeButtons = new TextView[4], soundButtons = new TextView[3];
    private ProgressBar levelBar;
    private GraphView zoom;
    private float best = -200;
    private volatile long levelAt;
    private final StringBuilder logText = new StringBuilder();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("radiopoisk", MODE_PRIVATE);
        store.load(prefs.getString(BASE_KEY, ""));
        int saved = prefs.getInt("band", 0);
        if (saved >= 0 && saved < Band.PRESETS.length) band = Band.PRESETS[saved];
        sound = new Sound();
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        root.addView(scanScreen = buildScan());
        root.addView(signalScreen = buildSignal());
        signalScreen.setVisibility(View.GONE);
        setContentView(root);
        refresh();
    }

    // ---------- экран сканера ----------

    private View buildScan() {
        LinearLayout c = page();
        status = Ui.text(this, "Подключите донгл кабелем OTG и нажмите «Старт»", 14, Ui.MUTED);
        Ui.add(c, status, 0, 0);
        bandButton = Ui.button(this, band.name, v -> chooseBand());
        connect = Ui.button(this, "Старт", v -> { if (engine == null) startDriver(); else disconnect(); });
        Ui.select(connect, true);
        LinearLayout top = new LinearLayout(this);
        top.addView(bandButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(this, 96), ViewGroup.LayoutParams.MATCH_PARENT);
        p.leftMargin = Ui.dp(this, 8);
        top.addView(connect, p);
        Ui.add(c, top, 0, 8);
        overview = new GraphView(this, false);
        overview.onTap(x -> open(Math.rint(Engine.overviewFreq(band, x) / 5000) * 5000, 12000));
        Ui.add(c, overview, 130, 8);
        Ui.add(c, Ui.row(this,
            Ui.button(this, "Запомнить фон", v -> learn()),
            Ui.button(this, "Частота", v -> askFrequency()),
            Ui.button(this, "Ещё", v -> more())), 0, 8);
        summary = Ui.text(this, "", 14, Ui.MUTED);
        Ui.add(c, summary, 0, 10);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter = new Rows());
        list.setOnItemClickListener((a, v, i, id) -> { if (items.get(i) instanceof Signal) openSignal((Signal) items.get(i)); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        lp.topMargin = Ui.dp(this, 6);
        c.addView(list, lp);
        bandLabels();
        return c;
    }

    private LinearLayout page() {
        LinearLayout c = Ui.column(this);
        int p = Ui.dp(this, 12);
        c.setPadding(p, p, p, p);
        return c;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { Object o = items.get(i); return o instanceof Signal ? ((Signal) o).id : -1 - o.hashCode() % 1000000L; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return items.get(i) instanceof Signal ? 0 : 1; }
        @Override public boolean isEnabled(int i) { return items.get(i) instanceof Signal; }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int i, View old, ViewGroup parent) {
            if (!(items.get(i) instanceof Signal)) {
                TextView h = old != null ? (TextView) old : Ui.text(MainActivity.this, "", 15, Ui.ACCENT);
                h.setPadding(Ui.dp(MainActivity.this, 4), Ui.dp(MainActivity.this, 16), 0, Ui.dp(MainActivity.this, 4));
                h.setText((String) items.get(i));
                return h;
            }
            LinearLayout c = (LinearLayout) old;
            if (c == null) {
                c = Ui.column(MainActivity.this);
                int v = Ui.dp(MainActivity.this, 9);
                c.setPadding(Ui.dp(MainActivity.this, 4), v, 0, v);
                c.addView(Ui.text(MainActivity.this, "", 18, Ui.INK));
                c.addView(Ui.text(MainActivity.this, "", 14, Ui.INK));
                c.addView(Ui.text(MainActivity.this, "", 13, Ui.MUTED));
            }
            Signal s = (Signal) items.get(i);
            boolean base = store.hasBaseline(), fresh = base && !s.known && !s.spur;
            String mark = fresh ? "   НОВЫЙ" : base && s.louder() ? "   СИЛЬНЕЕ, ЧЕМ БЫЛ" : "";
            TextView a = (TextView) c.getChildAt(0), k = (TextView) c.getChildAt(1), b = (TextView) c.getChildAt(2);
            a.setText(mhz(s.freq) + " МГц" + mark);
            a.setTextColor(fresh ? Ui.ALERT : !mark.isEmpty() ? Ui.WARN : s.spur ? Ui.MUTED : Ui.INK);
            String when = s.lastSeen == 0 ? "сейчас не слышен" : ago(System.currentTimeMillis() - s.lastSeen);
            k.setText(s.type());
            String mod = s.kind == null ? "ещё не проверен" : s.kind == Analyzer.Kind.SILENT ? "при проверке молчал, тип по частоте"
                : "Модуляция: " + s.mod + "\nКодировка: " + s.code;
            b.setText("Диапазон: " + Band.range(s.freq) + "\n" + mod + "\nШирина " + width(s.bw)
                + (s.lastSeen == 0 ? "" : String.format(Locale.US, " · +%.0f дБ над шумом", s.snr)) + " · " + when);
            return c;
        }
    }

    private static String mhz(double f) { return String.format(Locale.US, "%.4f", f / 1e6); }
    private static String width(double bw) {
        return bw >= 1e6 ? String.format(Locale.US, "%.1f МГц", bw / 1e6) : String.format(Locale.US, "%.0f кГц", Math.max(1, bw / 1e3));
    }
    private static String ago(long ms) {
        long s = ms / 1000;
        return s < 5 ? "только что" : s < 60 ? s + " с назад" : s / 60 + " мин назад";
    }

    private void refresh() {
        rows = store.snapshot();
        boolean base = store.hasBaseline();
        int fresh = 0;
        items.clear();
        String open = "";
        int at = 0, n = 0;
        for (Signal s : rows) {
            boolean isNew = base && !s.known && !s.spur;
            if (isNew) fresh++;
            String g = isNew ? "НОВЫЕ: не было в фоне" : s.group().title;
            if (!g.equals(open)) { open = g; at = items.size(); n = 0; items.add(g); }
            n++;
            items.set(at, g + " (" + n + ")");
            items.add(s);
        }
        adapter.notifyDataSetChanged();
        summary.setText(doneText + (rows.isEmpty() ? "Сигналов пока нет"
            : store.hasBaseline() ? "Сигналов: " + rows.size() + ", новых: " + fresh
            : "Сигналов: " + rows.size() + ". Фон ещё не запомнен"));
    }

    private void bandLabels() {
        long[] r = band.ranges;
        overview.labels(String.format(Locale.US, "%.1f", r[0] / 1e6), String.format(Locale.US, "%.1f МГц", r[r.length - 1] / 1e6));
    }

    private void chooseBand() {
        String[] names = new String[Band.PRESETS.length + 1];
        for (int i = 0; i < Band.PRESETS.length; i++) names[i] = Band.PRESETS[i].name;
        names[names.length - 1] = "Свой диапазон…";
        new AlertDialog.Builder(this).setTitle("Что сканировать").setItems(names, (d, i) -> {
            if (i < Band.PRESETS.length) { prefs.edit().putInt("band", i).apply(); setBand(Band.PRESETS[i]); }
            else customBand();
        }).show();
    }

    private void setBand(Band b) {
        band = b;
        bandButton.setText(b.name);
        overview.reset();
        bandLabels();
        doneText = "";
        refresh();
        sweeps = 0;
        if (engine != null) engine.scan(b);
    }

    private void customBand() {
        EditText from = number("от, МГц"), to = number("до, МГц");
        LinearLayout c = page();
        c.addView(from);
        c.addView(to);
        new AlertDialog.Builder(this).setTitle("Свой диапазон, 24–1766 МГц").setView(c).setPositiveButton("Сканировать", (d, i) -> {
            double a = parse(from), b = parse(to);
            if (a < 24 || b > 1766 || b - a < 0.1) toast("Нужны числа от 24 до 1766, второе больше первого");
            else setBand(new Band(String.format(Locale.US, "%.1f–%.1f МГц", a, b), a, b));
        }).setNegativeButton("Отмена", null).show();
    }

    private void askFrequency() {
        EditText f = number("частота, МГц");
        new AlertDialog.Builder(this).setTitle("Открыть частоту").setView(f).setPositiveButton("Открыть", (d, i) -> {
            double v = parse(f);
            if (v < 24.5 || v > 1766) toast("Донгл принимает от 24 до 1766 МГц");
            else open(v * 1e6, 12000);
        }).setNegativeButton("Отмена", null).show();
    }

    private EditText number(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return e;
    }

    private static double parse(EditText e) {
        try { return Double.parseDouble(e.getText().toString().replace(',', '.')); } catch (NumberFormatException x) { return -1; }
    }

    private void learn() {
        if (engine != null && sweeps < 2) {
            toast("Дождитесь хотя бы двух полных проходов, сейчас " + sweeps);
            return;
        }
        if (rows.isEmpty()) { toast("Запоминать пока нечего"); return; }
        new AlertDialog.Builder(this).setTitle("Запомнить фон?")
            .setMessage("Все найденные сигналы станут обычными, а новые будут отмечаться. Делайте это в другом месте неподалёку, а не в проверяемой комнате: иначе жучок тоже попадёт в фон.")
            .setPositiveButton("Запомнить", (d, i) -> {
                int n = store.learn();
                prefs.edit().putString(BASE_KEY, store.save()).apply();
                refresh();
                toast("Запомнено сигналов: " + n);
            }).setNegativeButton("Отмена", null).show();
    }

    private void more() {
        String[] items = {"Настройки приёма", "Очистить найденные", "Стереть фон", "Чего донгл не увидит"};
        new AlertDialog.Builder(this).setItems(items, (d, i) -> {
            if (i == 0) settings();
            else if (i == 1) { store.clearFound(); refresh(); }
            else if (i == 2) new AlertDialog.Builder(this).setMessage("Стереть запомненный фон и весь список?")
                .setPositiveButton("Стереть", (x, k) -> { store.clearAll(); prefs.edit().remove(BASE_KEY).apply(); refresh(); })
                .setNegativeButton("Отмена", null).show();
            else new AlertDialog.Builder(this).setTitle("Чего донгл не увидит").setMessage(
                "• Wi-Fi, Bluetooth и камеры на 2,4 и 5 ГГц\n• 3G, LTE и 5G выше 1766 МГц\n• диктофоны и устройства, которые сейчас молчат\n"
                + "• передачу по проводам\n\nЕсли ничего не найдено, это не доказывает, что жучка нет.").setPositiveButton("Понятно", null).show();
        }).show();
    }

    private void settings() {
        LinearLayout c = page();
        final int[] gains = {0, 90, 166, 207, 254, 297, 338, 386, 421, 496};
        int now = prefs.getInt("gain", 297), at = 5;
        for (int i = 0; i < gains.length; i++) if (gains[i] == now) at = i;
        slider(c, gains.length - 1, at, v -> "Усиление: " + gains[v] / 10.0 + " дБ", v -> {
            prefs.edit().putInt("gain", gains[v]).apply();
            if (engine != null) engine.gain = gains[v];
        });
        slider(c, 12, prefs.getInt("threshold", 8) - 5, v -> "Порог поиска: " + (v + 5) + " дБ над шумом", v -> {
            prefs.edit().putInt("threshold", v + 5).apply();
            if (engine != null) engine.threshold = v + 5;
        });
        slider(c, 200, prefs.getInt("ppm", 0) + 100, v -> "Поправка частоты: " + (v - 100) + " ppm", v -> {
            prefs.edit().putInt("ppm", v - 100).apply();
            if (engine != null) engine.ppm = v - 100;
        });
        slider(c, 27, (prefs.getInt("settle", 130) - 30) / 10, v -> "Пауза после смены частоты: " + (v * 10 + 30) + " мс", v -> {
            prefs.edit().putInt("settle", v * 10 + 30).apply();
            if (engine != null) engine.settleMs = v * 10 + 30;
        });
        Ui.add(c, Ui.text(this, "После смены усиления запомните фон заново. Меньше пауза, быстрее проход; если сигналы появляются не на своих частотах, увеличьте её.", 13, Ui.MUTED), 0, 8);
        new AlertDialog.Builder(this).setTitle("Настройки приёма").setView(c).setPositiveButton("Готово", null).show();
    }

    private interface Label { String of(int v); }
    private interface Change { void to(int v); }

    private void slider(LinearLayout c, int max, int value, Label label, Change change) {
        TextView t = new TextView(this);
        t.setText(label.of(value));
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(value);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { t.setText(label.of(v)); if (user) change.to(v); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        Ui.add(c, t, 0, 8);
        Ui.add(c, s, 40, 0);
    }

    // ---------- экран сигнала ----------

    private View buildSignal() {
        LinearLayout c = page();
        c.setBackgroundColor(Ui.BG);
        LinearLayout head = new LinearLayout(this);
        TextView back = Ui.button(this, "‹ Список", v -> closeSignal());
        head.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 100), ViewGroup.LayoutParams.WRAP_CONTENT));
        title = Ui.text(this, "", 22, Ui.INK);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        tp.leftMargin = Ui.dp(this, 12);
        tp.topMargin = Ui.dp(this, 8);
        head.addView(title, tp);
        Ui.add(c, head, 0, 0);
        kind = Ui.text(this, "", 14, Ui.MUTED);
        Ui.add(c, kind, 0, 6);
        now = Ui.text(this, "", 15, Ui.ACCENT);
        Ui.add(c, now, 0, 6);
        zoom = new GraphView(this, true);
        zoom.onTap(x -> shift((x - 0.5) * 512 * Engine.FS / Engine.N));
        Ui.add(c, zoom, 190, 8);
        Ui.add(c, Ui.row(this,
            Ui.button(this, "−12.5", v -> shift(-12500)), Ui.button(this, "−1", v -> shift(-1000)),
            Ui.button(this, "+1", v -> shift(1000)), Ui.button(this, "+12.5", v -> shift(12500))), 0, 8);
        levelText = Ui.text(this, "", 18, Ui.INK);
        Ui.add(c, levelText, 0, 10);
        levelBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        levelBar.setMax(90);
        Ui.add(c, levelBar, 14, 2);
        levelHint = Ui.text(this, "", 13, Ui.WARN);
        Ui.add(c, levelHint, 0, 2);
        String[] modes = {"Авто", "Узкая FM", "Шир. FM", "AM"}, sounds = {"Без звука", "Слушать", "Близость"};
        final Demod.Mode[] mv = {Demod.Mode.NFM, Demod.Mode.WFM, Demod.Mode.AM};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            soundButtons[i] = Ui.button(this, sounds[i], v -> setSound(k));
        }
        for (int i = 0; i < 4; i++) {
            final int k = i;
            modeButtons[i] = Ui.button(this, modes[i], v -> { auto = k == 0; if (k > 0) mode = mv[k - 1]; retune(); });
        }
        Ui.add(c, Ui.row(this, modeButtons[0], modeButtons[1], modeButtons[2], modeButtons[3]), 0, 8);
        Ui.add(c, Ui.row(this, soundButtons[0], soundButtons[1], soundButtons[2]), 0, 8);
        slider(c, 91, 0, v -> v == 0 ? "Шумодав выключен" : "Шумодав: " + (v - 91) + " дБ", v -> sound.squelch = v == 0 ? -200 : v - 91);
        testButton = Ui.button(this, "Слышит ли он комнату?", v -> askTest());
        Ui.add(c, testButton, 0, 8);
        Ui.add(c, Ui.text(this, "Расшифровка и раскадровка", 15, Ui.INK), 0, 14);
        log = Ui.text(this, "", 14, Ui.MUTED);
        log.setTextIsSelectable(true);
        Ui.add(c, log, 0, 4);
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BG);
        s.setFillViewport(true);
        s.addView(c);
        setSound(Sound.LISTEN);
        return s;
    }

    private void setSound(int k) {
        sound.mode = k;
        for (int i = 0; i < 3; i++) Ui.select(soundButtons[i], i == k);
    }

    private void openSignal(Signal s) {
        open(s.freq, s.bw);
        if (engine != null && connected) kind.setText(s.type() + "\nДиапазон: " + Band.range(s.freq) + " · ширина " + width(s.bw));
    }

    private void open(double hz, double bw) {
        if (engine == null || !connected) { toast("Сначала подключите донгл"); return; }
        freq = hz;
        width = bw;
        auto = true;
        mode = Band.suggestMode(hz, bw);
        kind.setText("Вероятно: " + Band.guess(hz, bw) + "\nДиапазон: " + Band.range(hz));
        logText.setLength(0);
        log.setText("Жду данные. Как только пройдёт посылка, здесь появятся её тип, кодировка и содержимое по полям.");
        signalScreen.setVisibility(View.VISIBLE);
        scanScreen.setVisibility(View.GONE);
        retune();
    }

    private void shift(double d) { freq = Math.rint((freq + d) / 500) * 500; retune(); }

    private void retune() {
        title.setText(mhz(freq) + " МГц");
        zoom.reset();
        double half = 256.0 * Engine.FS / Engine.N;
        zoom.labels(mhz(freq - half), mhz(freq + half));
        best = -200;
        testButton.setText("Слышит ли он комнату?");
        for (int i = 0; i < 4; i++) Ui.select(modeButtons[i], i == (auto ? 0 : mode.ordinal() + 1));
        now.setText("Определяю, что передаётся…");
        if (engine == null) return;
        if (auto) engine.tuneAuto(freq, width); else engine.tune(freq, mode);
    }

    private void closeSignal() {
        signalScreen.setVisibility(View.GONE);
        scanScreen.setVisibility(View.VISIBLE);
        sweeps = 0;
        if (engine != null) engine.scan(band);
        refresh();
    }

    @Override public void onBackPressed() {
        if (signalScreen.getVisibility() == View.VISIBLE) closeSignal(); else super.onBackPressed();
    }

    private void askTest() {
        if (engine == null) return;
        new AlertDialog.Builder(this).setTitle("Проверка на микрофон")
            .setMessage("Телефон 11 секунд будет прерывисто пищать и слушать, появляется ли писк на этой частоте. Отключите наушники и прибавьте громкость.\n\nТот, кто слушает жучок, тоже услышит писк.")
            .setPositiveButton("Начать", (d, i) -> { if (engine != null) { engine.startTest(); testButton.setText("Проверяю…"); } })
            .setNegativeButton("Отмена", null).show();
    }

    // ---------- драйвер ----------

    private void startDriver() {
        status.setText("Запускаю драйвер…");
        Intent i = new Intent(Intent.ACTION_VIEW).setData(Uri.parse("iqsrc://-a 127.0.0.1 -p " + PORT + " -s " + Engine.FS + " -f 100000000"));
        try {
            startActivityForResult(i, DRIVER);
        } catch (ActivityNotFoundException e) {
            status.setText("Не установлен драйвер донгла");
            new AlertDialog.Builder(this).setTitle("Нужен драйвер")
                .setMessage("Установите бесплатное приложение «SDR driver» (Martin Marinov) и снова нажмите «Старт».")
                .setPositiveButton("Открыть магазин", (d, k) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + DRIVER_PACKAGE))); }
                    catch (ActivityNotFoundException x) { toast("Магазин приложений не найден"); }
                }).setNegativeButton("Позже", null).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != DRIVER) return;
        if (result != RESULT_OK) {
            String why = data == null ? null : data.getStringExtra("detailed_exception_message");
            status.setText("Донгл не запустился: " + (why == null ? "проверьте кабель OTG и разрешение на USB" : why));
            return;
        }
        if (engine != null) engine.close();
        engine = new Engine(this, store, "127.0.0.1", PORT);
        engine.gain = prefs.getInt("gain", 297);
        engine.ppm = prefs.getInt("ppm", 0);
        engine.threshold = prefs.getInt("threshold", 8);
        engine.settleMs = prefs.getInt("settle", 130);
        engine.scan(band);
        sweeps = 0;
        doneText = "";
        connect.setText("Стоп");
        status.setText("Подключаюсь к драйверу…");
        new Thread(engine, "radio").start();
    }

    private void disconnect() {
        Engine e = engine;
        engine = null;
        connected = false;
        connect.setText("Старт");
        status.setText("Остановлено");
        if (e != null) new Thread(e::close).start();
    }

    @Override protected void onDestroy() {
        Engine e = engine;
        engine = null;
        if (e != null) new Thread(e::close).start();
        sound.mode = Sound.OFF;
        super.onDestroy();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- события рабочего потока ----------

    @Override public void status(String s, boolean on) {
        runOnUiThread(() -> {
            if (engine == null) return; // отключились сами, текст уже стоит
            connected = on;
            status.setText(s);
            if (!on) {
                engine = null;
                connect.setText("Старт");
                if (signalScreen.getVisibility() == View.VISIBLE) { toast(s); closeSignal(); }
            }
        });
    }

    @Override public void overview(float[] db, float progress, int n) {
        runOnUiThread(() -> {
            overview.set(db, progress);
            sweeps = progress >= 1 ? n + 1 : n;
            if (connected) status.setText("Проход " + (n + 1) + ", " + Math.round(progress * 100) + "%");
        });
    }

    @Override public void checking(int i, int n, double f) {
        runOnUiThread(() -> { if (connected) status.setText("Проверяю " + i + " из " + n + ": " + mhz(f) + " МГц"); });
    }

    @Override public void scanDone(String s) {
        String time = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
        runOnUiThread(() -> {
            if (engine == null) return;
            boolean first = doneText.isEmpty();
            doneText = "Сканирование завершено в " + time + ", частоты проверены. Слежу дальше.\n";
            refresh();
            if (first && signalScreen.getVisibility() != View.VISIBLE)
                new AlertDialog.Builder(this).setTitle("Сканирование завершено").setMessage(s).setPositiveButton("К списку", null).show();
        });
    }

    @Override public void analysis(Analyzer.Result r, Demod.Mode m) {
        runOnUiThread(() -> {
            String[] names = {"узкая FM", "широкая FM", "AM"};
            boolean idle = r.kind == Analyzer.Kind.SILENT;
            now.setText(idle ? "Сейчас передачи нет, жду"
                : "Модуляция: " + r.mod() + "\nКодировка: " + r.code() + "\nПриём: " + names[m.ordinal()]);
            now.setTextColor(idle ? Ui.MUTED : Ui.ACCENT);
        });
    }

    @Override public void signals() {
        long now = System.currentTimeMillis();
        if (now - signalsAt < 500) return;
        signalsAt = now;
        runOnUiThread(this::refresh);
    }

    @Override public void zoom(float[] db, double centre, double span) {
        runOnUiThread(() -> { if (centre == freq) zoom.set(db, -1); });
    }

    @Override public void level(float db, float overload) {
        sound.level(db);
        long now = System.currentTimeMillis();
        if (now - levelAt < 100) return;
        levelAt = now;
        runOnUiThread(() -> {
            best = Math.max(best, db);
            levelText.setText(String.format(Locale.US, "Уровень %.0f дБ, максимум %.0f", db, best));
            levelBar.setProgress(Math.max(0, Math.min(90, Math.round(db + 90))));
            levelHint.setText(overload > 0.01f ? "Перегрузка. Уменьшите усиление, иначе уровень врёт" : "");
        });
    }

    @Override public void decoded(Frame t) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + t.text() + "\n\n";
        runOnUiThread(() -> {
            logText.insert(0, line);
            if (logText.length() > 20000) logText.setLength(20000);
            log.setText(logText);
        });
    }

    @Override public void audio(float[] x, int n) { sound.play(x, n); }

    @Override public void test(int progress, ToneTest r) {
        runOnUiThread(() -> {
            if (r == null) { testButton.setText(progress < 0 ? "Слышит ли он комнату?" : "Проверяю… " + progress + "%"); return; }
            testButton.setText(r.confirmed ? "ДА: передатчик слышит комнату" : "Писк в эфире не обнаружен");
            new AlertDialog.Builder(this).setTitle(r.confirmed ? "Это работающий микрофон" : "Писк не обнаружен")
                .setMessage(r.confirmed
                    ? "Писк телефона появлялся в эфире в такт. Включите «Близость», чтобы найти место: чем чаще щелчки, тем ближе."
                    : "Аналоговый микрофон на этой частоте не подтвердился. Цифровой, шифрованный или молчащий жучок этой проверкой не выявить. Попробуйте также другой режим: узкую или широкую FM.")
                .setPositiveButton("Понятно", null).show();
        });
    }

    @Override public void tone(boolean on) { sound.tone(on); }
}
