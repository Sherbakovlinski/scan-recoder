package app.radiopoisk;

import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.radiopoisk.core.Bits;
import app.radiopoisk.core.Frame;

import java.util.Locale;

/** Разобранные посылки: по полям, в HEX и в битах. */
final class DecodeScreen extends MainActivity.Screen {
    boolean paused;
    private final TextView badge, text, pause;
    private final TextView[] tabs = new TextView[3];
    private final LinearLayout card;
    private int tab;

    DecodeScreen(MainActivity a) {
        super(a);
        header(Glyph.DECODE, "Декодер сигналов", false);
        badge = Ui.text(a, "", 15, Ui.GREEN);
        badge.setBackground(Ui.box(a, 0xFF0B2B1C, 0xFF1F7A45));
        badge.setPadding(Ui.dp(a, 12), Ui.dp(a, 7), Ui.dp(a, 12), Ui.dp(a, 7));
        Ui.add(view, badge, 0, 8);
        card = Ui.card(a);
        Ui.add(view, card, 0, 8);
        String[] n = {"Пакеты", "HEX", "Биты"};
        for (int i = 0; i < 3; i++) { final int k = i; tabs[i] = Ui.chip(a, n[i], v -> { tab = k; refresh(); }); }
        Ui.add(view, Ui.row(a, tabs), 0, 8);
        ScrollView sv = new ScrollView(a);
        text = Ui.text(a, "", 14, Ui.INK);
        text.setTextIsSelectable(true);
        sv.addView(text);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.MATCH, 0, 1);
        p.topMargin = Ui.dp(a, 8);
        view.addView(sv, p);
        pause = Ui.chip(a, "Пауза", v -> { paused = !paused; refresh(); });
        Ui.add(view, Ui.row(a, pause, Ui.chip(a, "Копировать", v -> a.copy(content())), Ui.chip(a, "Отправить", v -> a.share(MainActivity.mhz(a.freq) + " МГц\n" + content()))), 0, 8);
        Ui.add(view, new View(a), 8, 0);
        refresh();
    }

    @Override void shown() { refresh(); }

    private Frame withBits() { for (Frame f : a.frames) if (!f.bits.isEmpty()) return f; return null; }

    private String content() {
        if (tab == 0) {
            if (a.frames.isEmpty()) return a.freq == 0 ? "Откройте частоту на экране «Сканер»." : "Посылок пока нет. Как только пройдёт передача, здесь появятся её тип, кодировка и содержимое по полям.";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < a.frames.size() && b.length() < 12000; i++) b.append(a.frameTimes.get(i)).append("  ").append(a.frames.get(i).text()).append("\n\n");
            return b.toString();
        }
        Frame f = withBits();
        if (f == null) return "Двоичных данных пока нет.";
        StringBuilder b = new StringBuilder();
        if (tab == 1) {
            byte[] d = Bits.bytes(f.bits);
            for (int i = 0; i < d.length; i += 8) {
                b.append(String.format(Locale.US, "%04X  ", i));
                StringBuilder s = new StringBuilder();
                for (int k = i; k < i + 8; k++) {
                    b.append(k < d.length ? String.format(Locale.US, "%02X ", d[k]) : "   ");
                    if (k < d.length) s.append(d[k] >= 32 && d[k] < 127 ? (char) d[k] : '·');
                }
                b.append(" ").append(s).append('\n');
            }
            if (f.bits.length() % 8 != 0) b.append("остаток: ").append(f.bits.substring(f.bits.length() / 8 * 8));
        } else for (int i = 0; i < f.bits.length(); i += 32) b.append(String.format(Locale.US, "%04d  ", i)).append(Bits.group(f.bits.substring(i, Math.min(f.bits.length(), i + 32)), 32)).append('\n');
        return b.toString();
    }

    void refresh() {
        for (int i = 0; i < 3; i++) Ui.select(tabs[i], i == tab);
        pause.setText(paused ? "Продолжить" : "Пауза");
        Frame r = a.report, f = a.frames.isEmpty() ? null : a.frames.get(0);
        badge.setText("● " + (f != null ? f.title : r != null ? r.title : "Нет сигнала"));
        card.removeAllViews();
        String mod = "", code = "";
        if (r != null) for (String[] x : r.fields) { if (x[0].equals("модуляция")) mod = x[1]; if (x[0].equals("кодировка")) code = x[1]; }
        if (f != null) { if (!f.mod.isEmpty()) mod = f.mod; if (!f.code.isEmpty()) code = f.code; }
        card.addView(Ui.pair(a, "Модуляция", mod.isEmpty() ? "не определена" : mod));
        card.addView(Ui.pair(a, "Кодировка", code.isEmpty() ? "не определена" : code));
        if (f != null && !f.type.isEmpty()) card.addView(Ui.pair(a, "Тип данных", f.type));
        if (f != null && !f.bits.isEmpty()) card.addView(Ui.pair(a, "Длина кадра", f.bits.length() + " бит (" + f.bits.length() / 8 + " байт)"));
        text.setTypeface(tab == 0 ? Typeface.DEFAULT : Typeface.MONOSPACE);
        text.setTextSize(tab == 0 ? 14 : 12.5f);
        text.setText(content());
    }
}
