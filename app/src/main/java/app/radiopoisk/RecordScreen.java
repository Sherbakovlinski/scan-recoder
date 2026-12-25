package app.radiopoisk;

import android.app.AlertDialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.radiopoisk.core.Opt;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** Запись исходного сигнала, список файлов и воспроизведение. */
final class RecordScreen extends MainActivity.Screen {
    private final TextView time, button;
    private final LinearLayout card, files;
    private int progress = -1;

    RecordScreen(MainActivity a) {
        super(a);
        header(Glyph.REC, "Запись сигнала", false);
        LinearLayout box = Ui.card(a);
        time = Ui.text(a, "", 20, Ui.INK);
        box.addView(time);
        card = Ui.column(a);
        box.addView(card);
        Ui.add(view, box, 0, 8);
        button = Ui.action(a, "", Ui.RED, v -> { if (a.recording == null) a.startRecord(); else if (a.runner != null) a.runner.stopRecord(); });
        Ui.add(view, button, 48, 8);
        Ui.add(view, Ui.section(a, "Записи: нажмите, чтобы воспроизвести или отправить"), 0, 10);
        ScrollView sv = new ScrollView(a);
        files = Ui.column(a);
        sv.addView(files);
        view.addView(sv, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        shown();
    }

    void progress(int p) { progress = p; if (p == 100 || p < 0) { progress = -1; a.recording = null; } shown(); }

    private static String size(long b) { return String.format(Locale.US, "%.1f с · %.1f МБ", b / 512000.0, b / 1048576.0); }

    @Override void shown() {
        boolean on = a.recording != null;
        int all = a.cfg.get(Opt.RECORD);
        time.setText(on ? String.format(Locale.US, "● REC   %.0f с", Math.max(0, progress) * all / 100.0) : "Готово к записи");
        time.setTextColor(on ? 0xFFFF5A5A : Ui.INK);
        card.removeAllViews();
        card.addView(Ui.pair(a, "Частота", a.freq == 0 ? "не выбрана" : MainActivity.mhz(a.freq) + " МГц"));
        card.addView(Ui.pair(a, "Формат", "IQ, 8 бит (cu8)"));
        card.addView(Ui.pair(a, "Частота отсчётов", "256 тыс./с, ±128 кГц"));
        LinearLayout d = Ui.pair(a, "Длительность", "до " + Opt.RECORD.label(all) + "  ›");
        ((TextView) d.getChildAt(1)).setTextIsSelectable(false);
        d.getChildAt(1).setOnClickListener(v -> a.more.choose(Opt.RECORD));
        card.addView(d);
        button.setText(on ? "■  Остановить запись" : "●  Начать запись");
        files.removeAllViews();
        File[] l = MainActivity.records(a).listFiles();
        if (l == null || l.length == 0) { Ui.add(files, Ui.text(a, "Записей пока нет", 14, Ui.MUTED), 0, 10); return; }
        Arrays.sort(l, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        for (File f : l) {
            if (f.equals(a.recording)) continue;
            LinearLayout c = Ui.card(a);
            c.addView(Ui.text(a, f.getName(), 14, Ui.INK));
            c.addView(Ui.text(a, size(f.length()), 13, Ui.MUTED));
            c.setOnClickListener(v -> menu(f));
            Ui.add(files, c, 0, 6);
        }
    }

    private void menu(File f) {
        new AlertDialog.Builder(a).setTitle(f.getName()).setItems(new String[] {"Воспроизвести и расшифровать", "Отправить", "Удалить"}, (d, i) -> {
            if (i == 0) a.replay(f);
            else if (i == 1) a.share(f);
            else new AlertDialog.Builder(a).setMessage("Удалить запись? Вернуть её будет нельзя.").setPositiveButton("Удалить", (x, k) -> { f.delete(); shown(); }).setNegativeButton("Отмена", null).show();
        }).show();
    }
}
