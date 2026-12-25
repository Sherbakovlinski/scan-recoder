package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Линк управления дроном: короткие широкие посылки, скачущие по каналам (ELRS, Crossfire и похожие). */
public final class HopCheck {
    /** Середины посылок, Гц, и сколько их было. */
    private final List<double[]> channels = new ArrayList<>();
    public int bursts, wide;
    public float power = -200, snr;
    private final List<double[]> open = new ArrayList<>(); // {середина, ширина, кадров, мощность}

    /** db: спектр одного кадра 2 мс, порядок частот обычный. */
    public void frame(float[] db, int from, int to, double f0, double binHz, float norm) {
        final int cell = 50; // 25 кГц
        int n = (to - from) / cell;
        float[] c = new float[n];
        for (int i = 0; i < n; i++) {
            double p = 0;
            for (int k = 0; k < cell; k++) p += Math.pow(10, db[from + i * cell + k] / 10);
            c[i] = Dsp.db(p / cell);
        }
        float[] s = c.clone();
        Arrays.sort(s);
        float floor = s[n / 4];
        List<double[]> now = new ArrayList<>();
        for (int i = 0; i < n; ) {
            if (c[i] < floor + 6) { i++; continue; }
            int a = i, last = i;
            double p = 0, top = -200;
            for (; i < n && i - last <= 2; i++) if (c[i] >= floor + 6) { last = i; p += Math.pow(10, c[i] / 10) * cell; top = Math.max(top, c[i]); }
            double w = (last - a + 1) * cell * binHz;
            boolean cut = a == 0 || last == n - 1;
            // Ровная полка: у чирпа и быстрой FSK энергия размазана, у узких сигналов собрана в пик
            int flat = 0;
            for (int k = a; k <= last; k++) if (c[k] > top - 9) flat++;
            if (!cut && w >= 150e3 && w <= 750e3 && flat * 2 >= last - a + 1) now.add(new double[] {f0 + (from + (a + last + 1) / 2.0 * cell) * binHz, w, 1, Dsp.db(p) + norm, top - floor});
        }
        for (int i = open.size() - 1; i >= 0; i--) {
            double[] o = open.get(i);
            boolean goes = false;
            for (int k = now.size() - 1; k >= 0; k--) if (Math.abs(now.get(k)[0] - o[0]) < 150e3) { o[2]++; o[1] = Math.max(o[1], now.get(k)[1]); now.remove(k); goes = true; }
            if (!goes) { open.remove(i); close(o); }
        }
        open.addAll(now);
    }

    private void close(double[] o) {
        if (o[2] > 25) return; // дольше 50 мс: это не пакет управления
        bursts++;
        if (o[1] >= 350e3) wide++;
        power = Math.max(power, (float) o[3]);
        snr = Math.max(snr, (float) o[4]);
        for (double[] c : channels) if (Math.abs(c[0] - o[0]) < 250e3) { c[1]++; return; }
        channels.add(new double[] {o[0], 1});
    }

    /** Закончить окно: незакрытые посылки не считаются. */
    public void gap() { open.clear(); }

    public int channelCount() { return channels.size(); }

    public boolean found() { return bursts >= 5 && channels.size() >= 3; }

    /** 500 кГц занимает ELRS; более узкие посылки встречаются и у других устройств. */
    public boolean lora() { return wide * 2 > bursts; }
}
