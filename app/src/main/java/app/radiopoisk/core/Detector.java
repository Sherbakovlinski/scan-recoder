package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Ищет сигналы в одном усреднённом спектре (дБ). */
public final class Detector {
    public static final class Hit {
        public double freq, bw;
        public float snr, power;
    }

    public float threshold = 8;
    public float lastFloor;
    /** Искать зеркала IQ-приёмника; анализатору спектра это не нужно. */
    public boolean mirrors = true;

    /** from..to: рабочие отсчёты спектра; binHz: ширина отсчёта; f0: частота отсчёта 0. */
    public List<Hit> find(float[] db, int from, int to, double f0, double binHz) {
        final int block = 128;
        int nb = Math.max(1, (to - from) / block);
        float[] low = new float[nb];
        for (int b = 0; b < nb; b++) {
            float[] t = Arrays.copyOfRange(db, from + b * block, from + (b + 1) * block);
            Arrays.sort(t);
            low[b] = t[block * 3 / 10];
        }
        float[] sorted = low.clone();
        Arrays.sort(sorted);
        // Нижняя треть устойчива, даже когда половину окна занимает широкий сигнал.
        float base = sorted[nb / 3];
        lastFloor = base;

        List<Hit> out = new ArrayList<>();
        int gap = Math.max(3, (int) Math.round(9000 / binHz));
        int i = from;
        while (i < to) {
            int b = Math.min(nb - 1, (i - from) / block);
            float floor = Math.max(base - 6, Math.min(low[b], base + 3)) + 0.8f;
            if (db[i] < floor + threshold) { i++; continue; }
            int start = i, end = i, peak = i;
            for (int j = i; j < to && j - end <= gap; j++) {
                if (db[j] >= floor + threshold) {
                    end = j;
                    if (db[j] > db[peak]) peak = j;
                }
            }
            // Границы считаем не ниже 30 дБ от пика, чтобы боковые шумы не раздували ширину.
            float edge = Math.max(floor + threshold, db[peak] - 30);
            int l = start, r = end;
            while (l < peak && db[l] < edge) l++;
            while (r > peak && db[r] < edge) r--;
            double p = 0;
            for (int k = l; k <= r; k++) p += Math.pow(10, db[k] / 10);
            Hit h = new Hit();
            h.bw = (r - l + 1) * binHz;
            h.freq = h.bw < 4000 ? f0 + peak * binHz : f0 + (l + r) / 2.0 * binHz;
            h.snr = db[peak] - floor;
            h.power = Dsp.db(p);
            out.add(h);
            i = end + 1;
        }
        if (!mirrors) return out;
        // Зеркала: слабая копия сильного сигнала по другую сторону от центра.
        double centre = f0 + db.length / 2 * binHz;
        List<Hit> clean = new ArrayList<>();
        for (Hit h : out) {
            boolean mirror = false;
            for (Hit s : out) {
                if (s != h && s.power > h.power + 28
                        && Math.abs((s.freq - centre) + (h.freq - centre)) < Math.max(3000, s.bw / 2)) mirror = true;
                // Брызги рядом с намного более сильным сигналом
                if (s != h && h.snr < 12 && s.snr > h.snr + 22 && Math.abs(s.freq - h.freq) < s.bw / 2 + 100e3) mirror = true;
            }
            if (!mirror) clean.add(h);
        }
        return clean;
    }
}
