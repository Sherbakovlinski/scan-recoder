package app.radiopoisk.core;

import java.util.Locale;

/** Узнаёт субтон CTCSS и рацию DMR; у DMR читает служебную метку пакета. Голос DMR не декодирует. */
public final class VoiceInfo {
    static final double[] TONES = {67, 69.3, 71.9, 74.4, 77, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4, 100, 103.5, 107.2,
        110.9, 114.8, 118.8, 123, 127.3, 131.8, 136.5, 141.3, 146.2, 151.4, 156.7, 162.2, 167.9, 173.8, 179.9, 186.2,
        192.8, 203.5, 210.7, 218.1, 225.7, 233.6, 241.8, 250.3};
    /** Голосовые синхрослова базы и рации; у пакетов данных знак обратный. */
    static final long[] SYNCS = {0x755FD7DF75F7L, 0x7F7D5DD57DFDL};
    private static final String[] TYPES = {"заголовок шифрования (PI)", "начало разговора", "конец разговора",
        "управление (CSBK)", "начало длинной команды", "продолжение команды", "заголовок данных", "данные 1/2",
        "данные 3/4", "пустой пакет, канал свободен", "данные без защиты"};
    private static final float SPS = Demod.AUDIO / 4800f;

    private final Frame.Out out;
    private final Dsp.Decimator dec = new Dsp.Decimator(Dsp.lowpass(257, 270.0 / Demod.AUDIO), 32);
    private float[] low = new float[256];
    private final float[] buf = new float[1000];
    private int have;
    private double lastTone, reported;

    private final float[] ring = new float[256];
    private int pos;
    private long time, lastHit = -1000000, peakAt = -1;
    private float peak, amp, mid;
    private int peakSync;
    private final long[] said = new long[32];
    private final float[][] sym = new float[SYNCS.length][24];

    public VoiceInfo(Frame.Out out) {
        this.out = out;
        java.util.Arrays.fill(said, -1000000000);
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
                Frame r = new Frame("Аналоговая рация");
                r.category = Group.VOICE;
                r.mod = "узкая ЧМ";
                r.type = "голос";
                r.field("субтон CTCSS", String.format(Locale.US, "%.1f Гц (открывает шумодав своих раций)", f));
                out.frame(r);
            }
            lastTone = f;
        } else lastTone = 0;
    }

    private float at(double back) { // значение back отсчётов назад
        int k = (int) back;
        float fr = (float) (back - k);
        return ring[(pos - k) & 255] * (1 - fr) + ring[(pos - k - 1) & 255] * fr;
    }

    private void dmr(float v) {
        ring[pos = (pos + 1) & 255] = v;
        time++;
        if (time < 256) return;
        if (peakAt < 0 || time - peakAt < 6) {
            for (int s = 0; s < sym.length; s++) {
                float c = 0, e = 0, m = 0;
                for (int i = 0; i < 24; i++) {
                    float a = at((23 - i) * SPS);
                    c += a * sym[s][i];
                    e += a * a;
                    m += a;
                }
                e -= m * m / 24;
                if (e < 24 * 1e-4f) continue; // девиация меньше 300 Гц
                // Сумма символов обоих слов почти нулевая, поэтому сдвиг частоты не мешает
                float q = (float) (Math.abs(c) / Math.sqrt(24 * e));
                if (q > 0.93f && (peakAt < 0 || q > peak)) { peak = q; peakAt = time; peakSync = c > 0 ? s : s + 2; amp = Math.abs(c) / 24; mid = m / 24; }
            }
            return;
        }
        if (time - peakAt < 34) return; // ждём пять символов после синхрослова
        long hit = peakAt, d = hit - lastHit;
        int back = (int) (time - peakAt);
        peakAt = -1;
        lastHit = hit;
        double slots = d / (Demod.AUDIO * 0.03);
        // Случайное совпадение отсекаем: синхрослова идут через кратные 30 мс промежутки
        if (d > Demod.AUDIO * 2 || Math.abs(slots - Math.rint(slots)) > 0.03) return;
        int slot = peakSync >= 2 ? slotType(back) : -1;
        int key = peakSync < 2 ? 30 : slot < 0 ? 31 : Math.min(15, slot & 15);
        if (time - said[key] < Demod.AUDIO * 8L) return;
        if (key == 31 && time - Math.max(said[30], said[31]) < Demod.AUDIO * 30L) return;
        said[key] = time;
        Frame f = new Frame("Цифровая рация DMR");
        f.category = Group.VOICE;
        f.mod = "4-FSK, 4800 симв/с";
        f.code = "2 бита на символ, два разговора по очереди (TDMA)";
        f.field("источник", peakSync % 2 == 0 ? "база или ретранслятор" : "носимая рация");
        if (peakSync < 2) { f.type = "голос, кодек AMBE+2"; f.field("пакет", "голос; эта версия его не воспроизводит"); }
        else if (slot >= 0) {
            int t = slot & 15;
            f.type = t == 0 ? "признак шифрования" : t <= 2 ? "служебный пакет разговора" : t == 9 ? "заполнение" : "данные";
            f.field("цветовой код", slot >> 4).field("пакет", t < TYPES.length ? TYPES[t] : "тип " + t);
        } else f.type = "пакет данных, метка принята с ошибками";
        out.frame(f);
    }

    static int golay(int info) { // укороченный код Голея (20,8)
        int r = info << 11;
        for (int i = 18; i >= 11; i--) if ((r >> i & 1) != 0) r ^= 0xC75 << (i - 11);
        int w = info << 11 | r & 0x7FF;
        return w << 1 | Integer.bitCount(w) & 1;
    }

    /** Цветовой код и тип пакета: по пять символов до и после синхрослова. */
    private int slotType(int back) {
        int w = 0;
        for (int i = 0; i < 10; i++) {
            double b = i < 5 ? back + (28 - i) * SPS : back - (i - 4) * SPS;
            float u = (at(Math.max(0, b)) - mid) / amp;
            w = w << 2 | (u > 2 / 3f ? 1 : u > 0 ? 0 : u > -2 / 3f ? 2 : 3);
        }
        for (int v = 0; v < 256; v++) if (Integer.bitCount(golay(v) ^ w) <= 2) return v;
        return -1;
    }
}
