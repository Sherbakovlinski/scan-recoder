package app.radiopoisk.core;

import java.util.Locale;

/** Узнаёт субтон CTCSS и цифровую рацию DMR по синхрослову. Голос DMR не декодирует. */
public final class VoiceInfo {
    static final double[] TONES = {67, 69.3, 71.9, 74.4, 77, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4, 100, 103.5, 107.2,
        110.9, 114.8, 118.8, 123, 127.3, 131.8, 136.5, 141.3, 146.2, 151.4, 156.7, 162.2, 167.9, 173.8, 179.9, 186.2,
        192.8, 203.5, 210.7, 218.1, 225.7, 233.6, 241.8, 250.3};
    static final long[] SYNCS = {0x755FD7DF75F7L, 0x7F7D5DD57DFDL};

    private final PulseDecoder.Out out;
    private final Dsp.Decimator dec = new Dsp.Decimator(Dsp.lowpass(257, 270.0 / Demod.AUDIO), 32);
    private float[] low = new float[256];
    private final float[] buf = new float[1000];
    private int have;
    private double lastTone, reported;

    private final float[] ring = new float[256];
    private int pos;
    private long time, lastHit = -1000000, lastReport = -1000000000;
    private final float[][] sym = new float[SYNCS.length][24];

    public VoiceInfo(PulseDecoder.Out out) {
        this.out = out;
        for (int s = 0; s < SYNCS.length; s++)
            for (int i = 0; i < 24; i++) sym[s][i] = (SYNCS[s] >>> (46 - 2 * i) & 3) == 1 ? 1 : -1;
    }

    public void feed(float[] x, int n) {
        if (low.length < n / 32 + 2) low = new float[n / 32 + 2];
        int m = dec.run(x, n, low);
        for (int i = 0; i < m; i++) {
            buf[have++] = low[i];
            if (have == buf.length) {
                tone();
                System.arraycopy(buf, 500, buf, 0, 500);
                have = 500;
            }
        }
        for (int i = 0; i < n; i++) dmr(x[i]);
    }

    private void tone() {
        double mean = 0, p = 0;
        for (float v : buf) mean += v;
        mean /= buf.length;
        float[] y = new float[buf.length];
        for (int i = 0; i < y.length; i++) { y[i] = (float) (buf[i] - mean); p += y[i] * y[i]; }
        p = p / y.length + 1e-15;
        double best = 0, f = 0;
        for (double t : TONES) {
            double g = 8 * Dsp.goertzel(y, y.length, t, 1000) / p;
            if (g > best) { best = g; f = t; }
        }
        if (best > 0.4 && p > 1e-6) {
            if (f == lastTone && f != reported) {
                reported = f;
                out.text(String.format(Locale.US, "Аналоговая рация, субтон CTCSS %.1f Гц", f));
            }
            lastTone = f;
        } else lastTone = 0;
    }

    private void dmr(float v) {
        ring[pos = (pos + 1) & 255] = v;
        time++;
        if (time < 256) return;
        final float sps = Demod.AUDIO / 4800f;
        for (float[] s : sym) {
            float c = 0, e = 0, m = 0;
            for (int i = 0; i < 24; i++) {
                float at = (23 - i) * sps;
                int k = (int) at;
                float fr = at - k;
                float a = ring[(pos - k) & 255] * (1 - fr) + ring[(pos - k - 1) & 255] * fr;
                c += a * s[i];
                e += a * a;
                m += a;
            }
            e -= m * m / 24;
            if (e < 24 * 1e-4f) continue; // девиация меньше 300 Гц
            // У обоих синхрослов сумма символов близка к нулю, поэтому сдвиг частоты не мешает.
            if (Math.abs(c) / Math.sqrt(24 * e) > 0.93) {
                long d = time - lastHit;
                if (d > 200) {
                    // Синхрослова следуют через кратные 30 мс промежутки
                    double slots = d / (Demod.AUDIO * 0.03);
                    if (d < Demod.AUDIO * 2 && Math.abs(slots - Math.rint(slots)) < 0.02 && time - lastReport > Demod.AUDIO * 30L) {
                        lastReport = time;
                        out.text("Цифровая рация DMR. Факт передачи виден, голос эта версия не декодирует");
                    }
                    lastHit = time;
                }
            }
        }
    }
}
