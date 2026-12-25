package app.radiopoisk.core;

import java.util.Arrays;
import java.util.Locale;

/** Определяет модуляцию, число уровней и скорость по отрезку сигнала длиной около 0,75 с. */
public final class Analyzer {
    public enum Kind { SILENT, CARRIER, FM_SOUND, FM_STEREO, FM_TONE, AM, FSK2, FSK4, BURSTS, OTHER, COMB, VIDEO, HOP }

    public static final class Result {
        public Kind kind = Kind.OTHER;
        public double baud, dev, tone;
        public String bits = "";
        public boolean wide;

        public String mod() {
            switch (kind) {
                case SILENT: return "сигнала сейчас нет";
                case CARRIER: return "несущая без модуляции";
                case FM_SOUND: return String.format(Locale.US, "аналоговая ЧМ, девиация %.1f кГц", dev / 1000);
                case FM_STEREO: return "широкая ЧМ, стерео";
                case FM_TONE: return String.format(Locale.US, "ЧМ, тон %.0f Гц", tone);
                case AM: return "амплитудная (АМ)";
                case FSK2: return String.format(Locale.US, "2-FSK, %.0f бод, девиация %.1f кГц", baud, dev / 1000);
                case FSK4: return String.format(Locale.US, "4-FSK, %.0f симв/с, девиация %.1f кГц", baud, dev / 1000);
                case BURSTS: return "короткие посылки";
                case VIDEO: return "аналоговое видео, широкая ЧМ, " + (tone < 15680 ? "PAL (15625 строк/с)" : "NTSC (15734 строки/с)");
                case HOP: return "короткие пакеты со скачками частоты";
                case COMB: return String.format(Locale.US, "нет: ровные линии через %.1f кГц", tone / 1000);
                default: return "сложная, не опознана";
            }
        }
        public String code() {
            switch (kind) {
                case FSK2: return Bits.manchester(bits) != null ? "манчестер" : "NRZ, 1 бит на символ";
                case FSK4: return "2 бита на символ";
                case FM_SOUND: case FM_STEREO: case AM: return "аналоговый звук, кода нет";
                case FM_TONE: return "тон, данных нет";
                case VIDEO: return "аналоговая картинка, кода нет";
                case HOP: return "цифровая, содержимое закрыто";
                case CARRIER: case COMB: return "данных нет";
                default: return "не определена";
            }
        }
    }

    private static final double[] RATES = {512, 600, 1200, 2000, 2400, 3600, 4800, 5000, 6000, 8000, 9600, 10000, 12500,
        16000, 19200, 20000, 25000, 32768, 38400, 40000, 50000, 57600, 76800, 100000};

    /** Ближайшая стандартная скорость, если до неё не больше 1,2 %. */
    public static double nice(double b) {
        for (double r : RATES) if (Math.abs(b - r) < r * 0.012) return r;
        return Math.rint(b / 10) * 10;
    }

    static boolean standard(double b) { for (double r : RATES) if (r == b) return true; return false; }

    private final boolean wide;
    private final int fs;
    private final float[] fm, pw;
    private int n;

    private final int forced;

    public Analyzer(boolean wide) { this(wide, 0); }

    /** forced: скорость, заданная вручную, или 0. */
    public Analyzer(boolean wide, int forced) {
        this.forced = forced;
        this.wide = wide;
        fs = wide ? Demod.MID : Demod.AUDIO;
        fm = new float[fs * 3 / 4];
        pw = new float[fm.length];
    }

    /** Возвращает результат, когда отрезок набран, иначе null. present: сигнал виден на спектре. */
    public Result feed(Demod d, boolean present) {
        float[] f = wide ? d.midFm : d.nbFm, p = wide ? d.midPower : d.nbPower;
        int k = Math.min(wide ? d.midN : d.audioN, fm.length - n);
        System.arraycopy(f, 0, fm, n, k);
        System.arraycopy(p, 0, pw, n, k);
        n += k;
        if (n < fm.length) return null;
        n = 0;
        return analyze(present);
    }

    private Result analyze(boolean present) {
        Result r = new Result();
        r.wide = wide;
        final int bl = fs / 1000, nb = fm.length / bl; // блоки по 1 мс
        float[] lev = new float[nb];
        double[] cv = new double[nb];
        for (int b = 0; b < nb; b++) {
            double s = 0, s2 = 0;
            for (int i = b * bl; i < (b + 1) * bl; i++) { s += pw[i]; s2 += (double) pw[i] * pw[i]; }
            s /= bl;
            lev[b] = (float) s;
            cv[b] = s2 / bl / (s * s + 1e-30) - 1;
        }
        float[] so = lev.clone();
        Arrays.sort(so);
        double top = so[nb * 95 / 100] + 1e-20, low = so[nb / 10] + 1e-20;
        boolean bursty = top / low > 10;
        double gate = bursty ? Math.sqrt(top * low) : 0;
        // Активные блоки подряд, самый длинный отрезок идёт в анализ
        int bestLen = 0, bestAt = 0, run = 0, active = 0;
        double c = 0;
        for (int b = 0; b < nb; b++) {
            if (lev[b] >= gate) { run++; active++; c += cv[b]; if (run > bestLen) { bestLen = run; bestAt = b - run + 1; } } else run = 0;
        }
        c /= Math.max(1, active);
        if (!present && !bursty || !bursty && c > 0.62) { r.kind = present && c <= 1.6 ? Kind.OTHER : Kind.SILENT; return r; }
        if (bursty && bestLen < 100) { r.kind = Kind.BURSTS; return r; }

        int from = bestAt * bl, len = bestLen * bl;
        if (bursty) { from += 2 * bl; len -= 4 * bl; }
        float[] x = Arrays.copyOfRange(fm, from, from + len);
        double pm = 0, p2 = 0, w = 0, mean = 0;
        for (int i = 0; i < len; i++) { double p = pw[from + i]; pm += p; p2 += p * p; w += p; mean += p * x[i]; }
        mean /= w;
        double env = p2 / len / (pm / len * pm / len) - 1;
        // Частота, сглаженная до полосы звука: шум не должен выглядеть девиацией
        int sm = Math.max(1, fs / 8000);
        double acc = 0, var = 0, vw = 0;
        for (int i = 0; i < len; i++) {
            acc += x[i] - mean;
            if (i >= sm) acc -= x[i - sm] - mean;
            if (i >= sm) { double v = acc / sm; var += v * v * pw[from + i]; vw += pw[from + i]; }
        }
        double sd = Math.sqrt(var / vw) * fs;
        if (sd < 350) {
            r.kind = env > 0.02 && !wide || env > 0.08 ? Kind.AM : Kind.CARRIER;
            return r;
        }
        if (env > 0.5) { r.kind = Kind.OTHER; return r; }
        if (symbols(x, r)) return r;

        r.dev = Math.min(sd * 1.6, wide ? 100e3 : 8e3);
        if (wide) {
            double g = Dsp.goertzel(x, len, 19000, fs), o = 0;
            for (double d : new double[] {-700, -500, -300, 300, 500, 700}) o += Dsp.goertzel(x, len, 19000 + d, fs) / 6;
            if (g > o * 40) { r.kind = Kind.FM_STEREO; return r; }
        }
        tone(x, r);
        if (r.tone == 0) r.kind = Kind.FM_SOUND;
        return r;
    }

    /** Один чистый тон занимает почти всю энергию модуляции. */
    private void tone(float[] x, Result r) {
        int m = 4096, d = wide ? 8 : 1;
        if (x.length < m * d) return;
        float[] re = new float[m], im = new float[m];
        double mean = 0;
        for (int i = 0; i < m; i++) { float s = 0; for (int j = 0; j < d; j++) s += x[i * d + j]; re[i] = s; mean += s / m; }
        for (int i = 0; i < m; i++) re[i] = (float) ((re[i] - mean) * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / m)));
        fft(re, im);
        double rate = fs / (double) d, all = 0, best = 0;
        int k0 = (int) (250 * m / rate), k1 = (int) (4000 * m / rate), at = 0;
        for (int k = 2; k < k1; k++) {
            double p = re[k] * re[k] + im[k] * im[k];
            all += p;
            if (k >= k0 && p > best) { best = p; at = k; }
        }
        double near = 0;
        for (int k = Math.max(2, at - 3); k <= at + 3; k++) near += re[k] * re[k] + im[k] * im[k];
        if (near > all * 0.85) { r.kind = Kind.FM_TONE; r.tone = at * rate / m; }
    }

    static void fft(float[] re, float[] im) {
        int n = re.length, bits = Integer.numberOfTrailingZeros(n);
        for (int i = 0; i < n; i++) {
            int j = Integer.reverse(i) >>> (32 - bits);
            if (j > i) { float t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int l = 2; l <= n; l <<= 1) {
            for (int j = 0; j < l / 2; j++) {
                double a = -2 * Math.PI * j / l;
                float c = (float) Math.cos(a), s = (float) Math.sin(a);
                for (int i = j; i < n; i += l) {
                    int b = i + l / 2;
                    float xr = re[b] * c - im[b] * s, xi = re[b] * s + im[b] * c;
                    re[b] = re[i] - xr; im[b] = im[i] - xi; re[i] += xr; im[i] += xi;
                }
            }
        }
    }

    /** Ищет тактовую частоту символов и проверяет, что в середине символов уровни действительно дискретны. */
    private boolean symbols(float[] x, Result r) {
        if (forced > 0) return eye(x, forced, r);
        int m = Integer.highestOneBit(Math.min(x.length - 2, 65536));
        if (m < 2048) return false;
        float[] re = new float[m], im = new float[m];
        double mean = 0;
        for (int i = 0; i < m; i++) { float d = x[i + 2] - x[i]; re[i] = d * d; mean += re[i] / m; }
        for (int i = 0; i < m; i++) re[i] = (float) ((re[i] - mean) * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / m)));
        fft(re, im);
        int k0 = (int) (1000.0 * m / fs), k1 = (int) (m / 2.9);
        float[] p = new float[k1 + 1];
        for (int k = k0 - 4; k <= k1; k++) p[k] = re[k] * re[k] + im[k] * im[k];
        float[] s = Arrays.copyOfRange(p, k0, k1);
        Arrays.sort(s);
        float floor = s[s.length / 2] + 1e-30f;
        for (int t = 0; t < 6; t++) {
            int k = k0;
            for (int i = k0; i < k1; i++) if (p[i] > p[k]) k = i;
            if (p[k] < floor * 25) return false;
            // Уточнение вершины по соседям
            double a = Math.sqrt(p[k - 1]), b = Math.sqrt(p[k]), c = Math.sqrt(p[Math.min(k1, k + 1)]);
            double f = k + 0.5 * (c - a) / (2 * b - a - c + 1e-30) ;
            if (eye(x, f * fs / m, r)) return true;
            for (int i = Math.max(k0, k - 4); i <= Math.min(k1, k + 4); i++) p[i] = 0;
        }
        return false;
    }

    private boolean eye(float[] x, double baud, Result r) {
        baud = nice(baud);
        double step = baud / fs, sps = fs / baud;
        int half = Math.max(0, (int) (sps * 0.2)); // усредняем середину символа
        // Начальная фаза: где энергия перепадов наименьшая
        double cs = 0, sn = 0;
        int n = x.length;
        for (int i = 1; i < n - 1; i++) { double d = x[i + 1] - x[i - 1]; d *= d; double a = 2 * Math.PI * ((i * step) % 1); cs += d * Math.cos(a); sn += d * Math.sin(a); }
        if (Math.hypot(cs, sn) == 0) return false;
        float[] q = x.clone();
        Arrays.sort(q);
        double mid = (q[n / 20] + q[n - 1 - n / 20]) / 2.0;
        // Делим на участки по 100 символов и для каждого уточняем фазу: частоты кварцев не равны
        float[] v = new float[(int) (n * step) + 2];
        int cnt = 0, seg = (int) (100 * sps);
        double pos = 0;
        for (int a = 0; a < n; a += seg) {
            int e = Math.min(n, a + seg);
            double c1 = 0, s1 = 0;
            for (int i = Math.max(1, a); i < Math.min(n - 1, e); i++) { double d = x[i + 1] - x[i - 1]; d *= d; double w = 2 * Math.PI * ((i * step) % 1); c1 += d * Math.cos(w); s1 += d * Math.sin(w); }
            double edge = Math.atan2(s1, c1) / (2 * Math.PI); // доля такта, где перепад
            double centre = (edge + 0.5 + 2) % 1;
            // Отсчёты: i*step = целое + centre
            double first = (Math.ceil(a * step - centre) + centre) * sps;
            while (first < pos + sps * 0.5) first += sps; // не брать символ дважды на стыке
            for (double at = first; at < e - half - 1 && cnt < v.length; at += sps) {
                int i = (int) Math.round(at);
                if (i - half < 0) continue;
                float u = 0;
                for (int j = i - half; j <= i + half; j++) u += x[j];
                v[cnt++] = (float) (u / (2 * half + 1) - mid);
                pos = at;
            }
        }
        if (cnt < 60) return false;
        float[] o = Arrays.copyOf(v, cnt);
        Arrays.sort(o);
        double out = (o[cnt * 95 / 100] - o[cnt * 5 / 100]) / 2.0;
        if (out <= 0) return false;
        int centre = 0, flips = 0;
        int[] occ = new int[4];
        double e4 = 0;
        for (int i = 0; i < cnt; i++) {
            double u = v[i] / out;
            if (Math.abs(u) < 0.2) centre++;
            int l = u < -2 / 3.0 ? 0 : u < 0 ? 1 : u < 2 / 3.0 ? 2 : 3;
            occ[l]++;
            double d = u - (l - 1.5) * 2 / 3;
            e4 += d * d;
            if (i > 0 && v[i] > 0 != v[i - 1] > 0) flips++;
        }
        if (flips > cnt * 0.9) return false; // это тон, а не данные
        boolean four = Math.sqrt(e4 / cnt) < 0.125 && occ[1] > cnt * 0.07 && occ[2] > cnt * 0.07 && occ[0] > cnt * 0.07 && occ[3] > cnt * 0.07;
        // Нестандартной скорости верим только при безупречной картине уровней
        if (four && !standard(baud) || !four && centre > cnt * (forced > 0 ? 0.08 : standard(baud) ? 0.035 : 0.01)) return false;
        r.kind = four ? Kind.FSK4 : Kind.FSK2;
        r.baud = baud;
        r.dev = out * fs;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < cnt; i++) {
            double u = v[i] / out;
            if (four) b.append(u > 2 / 3.0 ? "01" : u > 0 ? "00" : u > -2 / 3.0 ? "10" : "11"); // раскладка DMR/P25/C4FM
            else b.append(u > 0 ? '1' : '0');
        }
        r.bits = b.toString();
        // Такт мог найтись на удвоенной частоте: тогда каждый бит записан дважды
        while (!four && forced == 0 && r.baud > 600) {
            int[] change = new int[2];
            for (int i = 1; i < r.bits.length(); i++) if (r.bits.charAt(i) != r.bits.charAt(i - 1)) change[i & 1]++;
            int skip = change[0] <= change[1] ? 1 : 0; // пары начинаются с нечётной или чётной позиции
            if (Math.min(change[0], change[1]) > 0.03 * (change[0] + change[1])) break;
            StringBuilder h = new StringBuilder();
            for (int i = skip; i < r.bits.length(); i += 2) h.append(r.bits.charAt(i));
            r.bits = h.toString();
            r.baud = nice(r.baud / 2);
            if (h.length() < 40) break;
        }
        return true;
    }
}
