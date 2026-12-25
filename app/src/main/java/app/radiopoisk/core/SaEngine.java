package app.radiopoisk.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Анализатор спектра tinySA по USB: даёт уровни, поэтому умеет искать и показывать близость, но не слушать. */
public final class SaEngine extends Runner {
    private final Engine.Listener l;
    private final SignalStore store;
    private final Config cfg;
    private final Radio radio;
    private final InputStream in;
    private final OutputStream out;
    private volatile Band band;
    private volatile double tuneTo;
    private volatile boolean changed, measure;
    private boolean ultra;
    private int rbw;

    public SaEngine(Engine.Listener l, SignalStore store, Config cfg, Radio radio, Band band, InputStream in, OutputStream out) {
        this.l = l; this.store = store; this.cfg = cfg; this.radio = radio; this.band = band; this.in = in; this.out = out;
        ultra = radio == Radio.TINYSA_ULTRA || radio == Radio.TINYSA_ULTRA6;
    }

    @Override public boolean listens() { return false; }
    @Override public void scan(Band b) { band = b; tuneTo = 0; changed = true; }
    @Override public void tune(double hz, Demod.Mode m) { tuneTo = hz; changed = true; }
    @Override public void tuneAuto(double hz, double bw) { tune(hz, null); }
    @Override public void measure() { measure = true; }
    @Override public void restart() { changed = true; }
    @Override public void close() {
        stop = true;
        try { in.close(); } catch (IOException ignored) { }
        try { out.close(); } catch (IOException ignored) { }
    }

    @Override public void run() {
        try {
            String v = command("version");
            if (v.toLowerCase(Locale.US).contains("tinysa4")) ultra = true;
            else if (v.toLowerCase(Locale.US).contains("tinysa_")) ultra = false;
            else if (!v.toLowerCase(Locale.US).contains("tinysa")) throw new IOException("прибор не ответил как tinySA");
            if (!ultra && radio == Radio.TINYSA_LOW) command("mode low input");
            if (!ultra && radio == Radio.TINYSA_HIGH) command("mode high input");
            l.status("Подключён " + (ultra ? "tinySA Ultra" : "tinySA"), true);
            while (!stop) {
                changed = false;
                if (tuneTo > 0) watch(tuneTo); else sweep(band);
            }
            l.status("Остановлено", false);
        } catch (IOException e) {
            l.status(stop ? "Остановлено" : "Связь с tinySA потеряна: " + e.getMessage(), false);
        } catch (RuntimeException e) {
            l.status("Ошибка обработки: " + e, false);
        } finally { close(); }
    }

    // ---------- протокол ----------

    private int read() throws IOException {
        int b = in.read();
        if (b < 0) throw new IOException("прибор отключился");
        return b;
    }

    private void send(String s) throws IOException {
        out.write((s + "\r").getBytes("US-ASCII"));
        out.flush();
    }

    /** Команда с текстовым ответом: читаем до приглашения «ch> ». */
    private String command(String s) throws IOException {
        send(s);
        return prompt();
    }

    private String prompt() throws IOException {
        StringBuilder b = new StringBuilder();
        while (b.length() < 4 || !b.substring(b.length() - 4).equals("ch> ")) {
            b.append((char) read());
            if (b.length() > 20000) throw new IOException("неожиданный ответ");
        }
        return b.toString();
    }

    /** Уровни в дБм: scanraw отдаёт «{», затем по три байта «x», младший, старший, затем «}». */
    float[] raw(double from, double to, int points) throws IOException {
        send(String.format(Locale.US, "scanraw %.0f %.0f %d", from, to, points));
        int c;
        int guard = 0;
        while ((c = read()) != '{') if (++guard > 2000) throw new IOException("прибор не начал измерение");
        float[] r = new float[points];
        for (int i = 0; i < points; i++) {
            if (read() != 'x') throw new IOException("сбой в потоке измерений");
            int lo = read(), hi = read();
            r[i] = (lo | hi << 8) / 32f - (ultra ? 174 : 128);
        }
        if (read() != '}') throw new IOException("сбой в конце измерения");
        prompt();
        return r;
    }

    private void rbw(double step) throws IOException {
        int k = (int) Math.max(3, Math.min(600, Math.ceil(step * 1.2 / 1000)));
        if (k != rbw) { rbw = k; command("rbw " + k); }
    }

    private int maxPoints() { return ultra ? 450 : 290; }

    // ---------- поиск ----------

    /** Шаг не шире фильтра прибора, иначе узкие сигналы проваливались бы между точками. */
    static double step(double total) { return total > 1e9 ? 500e3 : total > 100e6 ? 100e3 : total > 20e6 ? 25e3 : 5e3; }

    private void sweep(Band b) throws IOException {
        double total = 0;
        for (int i = 0; i < b.ranges.length; i += 2) total += b.ranges[i + 1] - b.ranges[i];
        final double step = step(total);
        rbw(step);
        float[] view = new float[Engine.OVERVIEW];
        Arrays.fill(view, -120);
        Detector det = new Detector();
        det.mirrors = false;
        for (int pass = 0; !stop && !changed; pass++) {
            det.threshold = Math.max(10, cfg.get(Opt.THRESHOLD)); // точки не усреднены, шум скачет сильнее
            double done = 0;
            for (int i = 0; i < b.ranges.length; i += 2) {
                double lo = b.ranges[i], hi = b.ranges[i + 1];
                int n = (int) Math.max(256, Math.ceil((hi - lo) / step) + 1);
                double st = (hi - lo) / (n - 1);
                float[] db = new float[n];
                for (int a = 0; a < n; a += maxPoints()) {
                    int k = Math.min(maxPoints(), n - a);
                    if (k < 20) { a -= 20 - k; k = 20; } // прибор не любит очень короткие проходы
                    System.arraycopy(raw(lo + a * st, lo + (a + k - 1) * st, k), 0, db, a, k);
                    if (stop || changed) return;
                    for (int p = a; p < a + k; p++) {
                        int from = (int) ((done + p * st) / total * view.length), to = (int) ((done + (p + 1) * st) / total * view.length);
                        for (int v = from; v <= Math.min(to, view.length - 1); v++) view[v] = v == from && p > a && from == (int) ((done + (p - 1) * st) / total * view.length) ? Math.max(view[v], db[p]) : db[p];
                    }
                    l.overview(view.clone(), (float) Math.min(1, (done + (a + k) * st) / total), pass);
                    if (a + k >= n) break;
                }
                long now = System.currentTimeMillis();
                for (Detector.Hit h : det.find(db, 0, n, lo, st)) {
                    if (h.bw <= 3 * st) h.bw = Math.min(h.bw, 12500); // уже шага прибора: настоящая ширина неизвестна
                    if (!Engine.skipped(cfg, h.freq)) store.add(h, now);
                }
                l.signals();
                done += hi - lo;
            }
            l.overview(view.clone(), 1, pass);
            l.scanDone(store.summary() + "\n\nПрибор измеряет только уровень, поэтому группы определены по частоте и ширине.");
        }
    }

    // ---------- один сигнал ----------

    private void watch(double hz) throws IOException {
        final double span = 256e3;
        final int points = 128;
        rbw(span / points * 1.5);
        float level = -200, best = -200;
        long last = System.nanoTime();
        float[] silence = new float[Demod.AUDIO / 2];
        double from = Math.max(radio.lo, hz - span / 2);
        while (!stop && !changed) {
            float[] db = raw(from, from + span, points);
            float top = -200;
            for (int i = points / 2 - 8; i <= points / 2 + 8; i++) top = Math.max(top, db[i]);
            level = level < -190 ? top : level + 0.5f * (top - level);
            best = Math.max(best, level);
            l.level(level, 0, -1);
            l.zoom(db, hz, span);
            long now = System.nanoTime();
            l.audio(silence, (int) Math.min(silence.length, (now - last) * Demod.AUDIO / 1000000000L));
            last = now;
            Signal s = new Signal();
            s.freq = hz;
            Frame f = new Frame("Уровень на " + String.format(Locale.US, "%.4f МГц", hz / 1e6));
            f.field("вероятно", Band.guess(hz, 0)).field("уверенность", "низкая").field("уровень", String.format(Locale.US, "%.0f дБм, максимум %.0f", level, best));
            f.field("почему", "tinySA передаёт только уровни, для звука и расшифровки нужен SDR-приёмник");
            l.passport(f, null);
            if (measure) { measure = false; l.measured(100, f); }
        }
    }
}
