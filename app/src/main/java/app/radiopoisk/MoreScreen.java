package app.radiopoisk;

import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import app.radiopoisk.core.Config;
import app.radiopoisk.core.Opt;
import app.radiopoisk.core.Radio;
import app.radiopoisk.core.Signal;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Меню «Ещё»: настройки, выбор приёмника, история, фон, справка. */
final class MoreScreen extends MainActivity.Screen {
    private final LinearLayout body;
    private final ScrollView scroll;
    private final ListView past;
    private final SignalList pastList;
    private int page; // 0 меню, 1 настройки, 2 история, 3 о приложении, 4 один скан

    MoreScreen(MainActivity a) {
        super(a);
        header(Glyph.MORE, "Ещё", false);
        scroll = new ScrollView(a);
        body = Ui.column(a);
        scroll.addView(body);
        view.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        past = new ListView(a);
        pastList = new SignalList(a, past, false);
        past.setVisibility(View.GONE);
        view.addView(past, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
    }

    @Override void shown() { open(page); }

    @Override boolean back() {
        if (page == 0) return false;
        open(page == 4 ? 2 : 0);
        return true;
    }

    private void open(int p) {
        boolean same = p == page;
        page = p;
        scroll.setVisibility(p == 4 ? View.GONE : View.VISIBLE);
        past.setVisibility(p == 4 ? View.VISIBLE : View.GONE);
        if (p == 4) return;
        body.removeAllViews();
        if (p > 0) Ui.add(body, Ui.chip(a, "‹  Назад", v -> back()), 0, 8);
        if (p == 0) menu(); else if (p == 1) settings(); else if (p == 2) history(); else about();
        Ui.add(body, new View(a), 12, 0);
        if (!same) scroll.scrollTo(0, 0);
    }

    // ---------- строки ----------

    private void item(LinearLayout to, String title, String hint, String value, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Ui.dp(a, 48));
        r.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
        LinearLayout t = Ui.column(a);
        t.addView(Ui.text(a, title, 15, Ui.INK));
        if (!hint.isEmpty()) t.addView(Ui.text(a, hint, 12.5f, Ui.MUTED));
        r.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView v = Ui.text(a, value + "  ›", 14, Ui.CYAN);
        v.setGravity(Gravity.END);
        v.setMaxWidth(Ui.dp(a, 150));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        p.leftMargin = Ui.dp(a, 10);
        r.addView(v, p);
        r.setOnClickListener(l);
        to.addView(r);
    }

    private static final class Toggle extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean on;
        Toggle(android.content.Context c, boolean on) { super(c); this.on = on; }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth(), r = h / 2;
            p.setColor(on ? 0xFF19A6FF : 0xFF2A3A50);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(on ? w - r : r, r, r * 0.8f, p);
        }
    }

    private void toggle(LinearLayout to, Opt o) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Ui.dp(a, 48));
        r.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
        LinearLayout t = Ui.column(a);
        t.addView(Ui.text(a, o.title, 15, Ui.INK));
        if (!o.hint.isEmpty()) t.addView(Ui.text(a, o.hint, 12.5f, Ui.MUTED));
        r.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 24));
        p.leftMargin = Ui.dp(a, 10);
        r.addView(new Toggle(a, a.cfg.on(o)), p);
        r.setOnClickListener(v -> { a.set(o, a.cfg.on(o) ? 0 : 1); open(page); });
        r.setContentDescription(o.title + ": " + (a.cfg.on(o) ? "включено" : "выключено"));
        to.addView(r);
    }

    // ---------- меню ----------

    private void menu() {
        LinearLayout c = Ui.card(a);
        item(c, "Настройки", "Приём, сканирование, анализ, расшифровка, вид", "", v -> open(1));
        item(c, "Приёмник", a.radio.span(), a.radio.title, v -> chooseRadio());
        item(c, "Готовый набор настроек", "Жучки, рации, датчики, измерение", "", v -> chooseProfile());
        Ui.add(body, c, 0, 10);
        LinearLayout h = Ui.card(a);
        item(h, "История сканирований", "Каждый скан сохраняется по блокам", "", v -> open(2));
        item(h, "Очистить найденное", "Фон останется", "", v -> { a.store.clearFound(); a.scan.refresh(); a.toast("Список очищен"); });
        item(h, "Стереть фон", "", "", v -> new AlertDialog.Builder(a).setMessage("Стереть запомненный фон и весь список?")
            .setPositiveButton("Стереть", (d, i) -> { a.store.clearAll(); a.saveBaseline(); a.prefs.edit().remove("baseline").apply(); a.scan.refresh(); }).setNegativeButton("Отмена", null).show());
        Ui.add(body, h, 0, 10);
        LinearLayout i = Ui.card(a);
        item(i, "Чего прибор не увидит", "", "", v -> new AlertDialog.Builder(a).setTitle("Чего прибор не увидит").setMessage(
            "• всё выше своей границы: " + a.radio.span() + "\n• FPV с цифровым видео и управлением на 2,4 и 5,8 ГГц, если прибор туда не достаёт\n• диктофоны и устройства, которые сейчас молчат\n"
            + "• передачу по проводам и оптоволокну\n\nПустой список не доказывает, что жучка или дрона нет.").setPositiveButton("Понятно", null).show());
        item(i, "О приложении", "", "", v -> open(3));
        Ui.add(body, i, 0, 10);
    }

    private void chooseRadio() {
        Radio[] r = Radio.values();
        String[] n = new String[r.length];
        for (int i = 0; i < r.length; i++) n[i] = r[i].title + "\n" + r[i].span() + "\n" + r[i].hint + "\n";
        new AlertDialog.Builder(a).setTitle("Чем сканировать").setItems(n, (d, i) -> { a.setRadio(r[i]); open(page); }).show();
    }

    private void chooseProfile() {
        String[] n = new String[Config.PROFILES.length];
        for (int i = 0; i < n.length; i++) n[i] = Config.PROFILES[i] + "\n" + Config.PROFILE_HINTS[i] + "\n";
        new AlertDialog.Builder(a).setTitle("Набор настроек").setItems(n, (d, i) -> { a.profile(i); open(page); a.toast("Применён набор «" + Config.PROFILES[i] + "»"); }).show();
    }

    /** Окно выбора значения; вызывается и с других экранов. */
    void choose(Opt o) {
        if (o.values == null) {
            EditText e = new EditText(a);
            e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
            e.setText(String.valueOf(a.cfg.get(o)));
            new AlertDialog.Builder(a).setTitle(o.title).setMessage(o.hint).setView(Ui.inset(e)).setPositiveButton("Сохранить", (d, i) -> {
                try {
                    int v = Integer.parseInt(e.getText().toString().trim());
                    if (Math.abs(v) > 300) a.toast("Допустимо от −300 до 300"); else changed(o, v);
                } catch (NumberFormatException x) { a.toast("Нужно целое число"); }
            }).setNegativeButton("Отмена", null).show();
            return;
        }
        String[] n = new String[o.values.length];
        int at = -1;
        for (int i = 0; i < n.length; i++) { n[i] = o.label(o.values[i]); if (o.values[i] == a.cfg.get(o)) at = i; }
        new AlertDialog.Builder(a).setTitle(o.title).setSingleChoiceItems(n, at, (d, i) -> { d.dismiss(); changed(o, o.values[i]); }).setNegativeButton("Отмена", null).show();
    }

    private void changed(Opt o, int v) {
        a.set(o, v);
        if (a.tab == MainActivity.MORE) open(page);
        if (a.tab == MainActivity.RECORD) a.record.shown();
    }

    private void settings() {
        Ui.add(body, Ui.section(a, "Устройство"), 0, 10);
        LinearLayout c = Ui.card(a);
        item(c, "Тип приёмника", a.radio.hint, a.radio.title, v -> chooseRadio());
        item(c, "Диапазон", "Выставляется по прибору", a.radio.span(), v -> a.show(MainActivity.SCAN));
        item(c, "Готовый набор", "Меняет сразу все настройки ниже", "", v -> chooseProfile());
        Ui.add(body, c, 0, 4);
        String section = "";
        for (Opt o : Opt.values()) {
            if (!o.section.equals(section)) {
                section = o.section;
                Ui.add(body, Ui.section(a, section), 0, 10);
                c = Ui.card(a);
                Ui.add(body, c, 0, 4);
            }
            if (o.isSwitch()) toggle(c, o); else item(c, o.title, o.hint, o.label(a.cfg.get(o)), v -> choose(o));
        }
        if (!a.radio.listens()) Ui.add(body, Ui.text(a, "С tinySA действуют только порог поиска и разделы «Список» и «Интерфейс»: прибор передаёт уровни, а не сам сигнал.", 13, Ui.WARN), 0, 10);
    }

    // ---------- история ----------

    private void history() {
        File[] l = a.history().listFiles();
        if (l == null || l.length == 0) { Ui.add(body, Ui.text(a, "Здесь появятся завершённые сканы", 14, Ui.MUTED), 0, 12); return; }
        Arrays.sort(l, (x, y) -> y.getName().compareTo(x.getName()));
        for (File f : l) {
            List<Signal> s = new ArrayList<>();
            String name = read(f, s);
            LinearLayout c = Ui.card(a);
            long at = 0;
            try { at = Long.parseLong(f.getName().replace(".txt", "")); } catch (NumberFormatException ignored) { }
            c.addView(Ui.text(a, new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(new Date(at)) + "  ·  сигналов: " + s.size(), 15, Ui.INK));
            c.addView(Ui.text(a, name, 13, Ui.MUTED));
            c.setOnClickListener(v -> { pastList.set(s, false); open(4); });
            Ui.add(body, c, 0, 8);
        }
    }

    private static String read(File f, List<Signal> to) {
        String name = "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            name = r.readLine();
            for (String s; (s = r.readLine()) != null; ) { Signal x = Signal.parse(s); if (x != null) to.add(x); }
        } catch (IOException ignored) { }
        to.sort((x, y) -> { int g = x.group().ordinal() - y.group().ordinal(); return g != 0 ? g : x.sub().compareTo(y.sub()); });
        return name == null ? "" : name;
    }

    private void about() {
        Glyph g = new Glyph(a, Glyph.RADIO, Ui.CYAN);
        g.setBackground(Ui.box(a, 0xFF0B2A52, 0xFF1477E6));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(a, 84), Ui.dp(a, 84));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.topMargin = Ui.dp(a, 12);
        body.addView(g, p);
        String v = "";
        try { v = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        TextView t = Ui.text(a, "Радиопоиск\nверсия " + v, 18, Ui.INK);
        t.setGravity(Gravity.CENTER);
        Ui.add(body, t, 0, 10);
        LinearLayout c = Ui.card(a);
        c.addView(Ui.pair(a, "Телефон", Build.MANUFACTURER + " " + Build.MODEL));
        c.addView(Ui.pair(a, "Android", Build.VERSION.RELEASE));
        c.addView(Ui.pair(a, "Приёмник", a.radio.title));
        c.addView(Ui.pair(a, "Диапазон", a.radio.span()));
        c.addView(Ui.pair(a, "Расшифровка", "OOK, 2-FSK, POCSAG, APRS, DTMF, CTCSS, метки DMR"));
        c.addView(Ui.pair(a, "Данные", "хранятся только в телефоне; приложение ничего не отправляет само"));
        Ui.add(body, c, 0, 12);
    }
}
