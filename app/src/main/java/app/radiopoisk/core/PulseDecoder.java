package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Короткие цифровые посылки: брелоки, датчики, пульты (OOK и простая FSK). */
public final class PulseDecoder {
    private static final double US = 1e6 / Demod.MID;
    private final Frame.Out out;
    private float noise = -1, smooth, peak;
    private boolean high;
    private int run;
    private final List<Integer> pulses = new ArrayList<>(), gaps = new ArrayList<>();
    private final float[] fm = new float[Demod.MID / 10];
    private int fmN;
    private boolean longCarrier;

    public PulseDecoder(Frame.Out out) { this.out = out; }

    public void feed(float[] power, float[] freq, int n) {
        if (n == 0) return;
        if (noise < 0) {
            float[] t = Arrays.copyOf(power, n);
            Arrays.sort(t);
            noise = Math.max(1e-9f, t[n / 4] * 1.5f);
            smooth = noise;
        }
        for (int i = 0; i < n; i++) {
            smooth += 0.2f * (power[i] - smooth);
            boolean active = high || !pulses.isEmpty();
            float on = active ? Math.max(noise * 8, peak * 0.3f) : noise * 12;
            float off = Math.max(noise * 5, peak * 0.2f);
            if (high) {
                run++;
                if (smooth > peak) peak = smooth;
                if (pulses.isEmpty() && fmN < fm.length) fm[fmN++] = freq[i];
                if (run > Demod.MID * 2) { // постоянная несущая, это не посылка
                    noise = smooth;
                    reset();
                    longCarrier = true;
                } else if (smooth < off) {
                    pulses.add(run);
                    high = false;
                    run = 0;
                }
            } else {
                run++;
                if (smooth > on) {
                    if (!pulses.isEmpty()) gaps.add(run);
                    high = true;
                    run = 0;
                    if (smooth > peak) peak = smooth;
                } else if (!pulses.isEmpty()) {
                    if (run > Demod.MID / 100 || pulses.size() > 3000) finish();
                } else {
                    noise += (smooth - noise) * (smooth < noise ? 1 / 512f : 1 / 8192f);
                    if (noise < 1e-9f) noise = 1e-9f;
                }
            }
        }
    }

    private void reset() {
        pulses.clear();
        gaps.clear();
        high = false;
        run = 0;
        peak = 0;
        fmN = 0;
    }

    private void finish() {
        Frame r = null;
        if (!longCarrier) {
            if (pulses.size() >= 8) r = ook();
            else if (pulses.size() <= 2 && pulses.get(0) * US > 3000) r = fsk();
        }
        longCarrier = false;
        reset();
        if (r != null) out.frame(r);
    }

    private static double[] split(List<Integer> v) { // {короткий, длинный, порог}; длинный=0, если группа одна
        int[] a = new int[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        Arrays.sort(a);
        int from = a.length / 20, to = a.length - 1 - (a.length + 10) / 20;
        double lo = a[from], hi = a[Math.max(from, to)];
        if (hi < lo * 1.5) return new double[] {a[a.length / 2], 0, 1e18};
        double t = Math.sqrt(lo * hi), s = 0, l = 0;
        int ns = 0, nl = 0;
        for (int i = from; i <= to; i++) if (a[i] < t) { s += a[i]; ns++; } else { l += a[i]; nl++; }
        return new double[] {s / Math.max(1, ns), l / Math.max(1, nl), t};
    }

    private Frame ook() {
        double[] q0 = split(gaps);
        double breakGap = q0[1] > 0 ? q0[1] * 1.6 : q0[0] * 2.5;
        List<Integer> inner = new ArrayList<>();
        for (int x : gaps) if (x <= breakGap) inner.add(x);
        double[] p = split(pulses), q = split(inner);
        if (p[0] * US < 40) return null; // слишком коротко, скорее всего помеха
        String mod = "OOK (включение и выключение несущей)";
        int mode;
        String code;
        if (p[1] == 0 && q[1] == 0) {
            Frame f = new Frame("Серия одинаковых импульсов");
            f.mod = mod;
            f.category = Group.UNKNOWN;
            f.type = "данных нет";
            f.field("импульсы", String.format(Locale.US, "%d шт. по %.0f мкс, пауза %.0f мкс", pulses.size(), round(p[0] * US, 20), round(q[0] * US, 20)));
            return f;
        }
        if (p[1] == 0) { mode = 1; code = "PPM: бит задаёт длина паузы"; }
        else if (q[1] == 0) { mode = 0; code = "PWM: бит задаёт длина импульса"; }
        else {
            // У PWM сумма импульса и паузы постоянна, у манчестера нет.
            int same = 0, cnt = 0;
            double period = p[0] + q[1];
            for (int i = 0; i < gaps.size(); i++) {
                if (gaps.get(i) > breakGap) continue;
                cnt++;
                if (Math.abs(pulses.get(i) + gaps.get(i) - period) < period * 0.18) same++;
            }
            if (same > cnt * 0.85) { mode = 0; code = "PWM: бит задаёт длина импульса"; }
            else { mode = 2; code = "манчестер: бит задаёт направление перепада"; }
        }
        Map<String, Integer> rows = new LinkedHashMap<>();
        StringBuilder b = new StringBuilder();
        boolean half = false; // манчестер: остался непарный полубит
        for (int i = 0; i < pulses.size(); i++) {
            boolean last = i == gaps.size() || gaps.get(i) > breakGap;
            if (mode == 0) b.append(pulses.get(i) > p[2] ? '1' : '0');
            else if (mode == 1) { if (!last) b.append(gaps.get(i) > q[2] ? '1' : '0'); }
            else {
                // Спад в середине бита даёт 1, подъём даёт 0.
                if (pulses.get(i) > p[2]) { b.append('1'); half = false; }
                else if (half) { b.append('1'); half = false; }
                else half = true;
                if (!last) {
                    if (gaps.get(i) > q[2]) { b.append('0'); half = false; }
                    else if (half) { b.append('0'); half = false; }
                    else half = true;
                }
            }
            if (last) {
                if (b.length() >= 8) rows.merge(b.toString(), 1, Integer::sum);
                b.setLength(0);
                half = false;
            }
        }
        String best = null;
        for (Map.Entry<String, Integer> e : rows.entrySet())
            if (best == null || e.getValue() > rows.get(best)) best = e.getKey();
        if (best == null) return null;
        Frame f = known(best, mode);
        f.mod = mod;
        f.code = code + String.format(Locale.US, "; импульс %.0f", round(p[0] * US, 20))
            + (p[1] > 0 ? String.format(Locale.US, "/%.0f", round(p[1] * US, 20)) : "") + " мкс";
        f.category = Group.REMOTE;
        if (rows.get(best) > 1) f.field("повторов в посылке", rows.get(best));
        return f;
    }

    /** Известные форматы брелоков и датчиков. */
    private static Frame known(String b, int mode) {
        // 25-й короткий импульс у этих пультов служит разделителем, а не данными
        if (mode == 0 && b.length() == 25 && b.endsWith("0")) b = b.substring(0, 24);
        Frame f;
        if (mode == 0 && b.length() == 24) {
            StringBuilder tri = new StringBuilder();
            for (int i = 0; i < 24; i += 2) {
                String p = b.substring(i, i + 2);
                tri.append(p.equals("00") ? '0' : p.equals("11") ? '1' : p.equals("01") ? 'F' : '?');
            }
            boolean pt = tri.indexOf("?") < 0;
            f = new Frame(pt ? "Пульт или датчик, формат PT2262" : "Пульт или датчик, формат EV1527");
            f.type = "команда с постоянным кодом";
            if (pt) f.field("адрес (троичный)", tri.substring(0, 8)).field("команда", tri.substring(8));
            else f.field("номер пульта", Bits.hex(b.substring(0, 20)) + " (20 бит)").field("кнопка", b.substring(20));
        } else if (mode == 0 && b.length() >= 64 && b.length() <= 69) {
            f = new Frame("Пульт с меняющимся кодом, похоже на KeeLoq");
            f.type = "команда, часть зашифрована";
            f.field("зашифрованная часть", "первые 32 бита, меняются при каждом нажатии, прочитать нельзя");
            f.field("открытая часть", Bits.group(b.substring(32), 64) + " (номер пульта и кнопка)");
        } else if (mode == 1 && b.length() == 36 && nexus(b)) {
            int t = Integer.parseInt(b.substring(12, 24), 2);
            if (t >= 2048) t -= 4096;
            f = new Frame("Датчик погоды, формат Nexus");
            f.type = "температура и влажность";
            f.field("номер датчика", Integer.parseInt(b.substring(0, 8), 2));
            f.field("батарея", b.charAt(8) == '1' ? "в норме" : "разряжена");
            f.field("канал", Integer.parseInt(b.substring(10, 12), 2) + 1);
            f.field("температура", String.format(Locale.US, "%.1f °C", t / 10.0));
            f.field("влажность", Integer.parseInt(b.substring(28), 2) + " %");
        } else {
            f = new Frame("Посылка пульта или датчика");
            f.type = "двоичные данные, формат не опознан";
            f.field("данные", b.length() + " бит");
        }
        f.bits = b;
        return f;
    }

    private static boolean nexus(String b) {
        int t = Integer.parseInt(b.substring(12, 24), 2), h = Integer.parseInt(b.substring(28), 2);
        if (t >= 2048) t -= 4096;
        return b.startsWith("1111", 24) && b.charAt(9) == '0' && t > -400 && t < 700 && h <= 100;
    }

    private Frame fsk() {
        int skip = 64, n = fmN - 64;
        if (n - skip < 512) return null;
        float[] f = new float[n - skip];
        double mean = 0;
        // Сглаживаем по 16 отсчётам и вычитаем середину между крайними частотами.
        float acc = 0;
        for (int i = 0; i < f.length; i++) {
            acc += fm[skip + i];
            if (i >= 16) acc -= fm[skip + i - 16];
            f[i] = acc / 16;
        }
        float[] s = Arrays.copyOfRange(f, 16, f.length);
        Arrays.sort(s);
        double lo = s[s.length / 10], hi = s[s.length - 1 - s.length / 10];
        double dev = (hi - lo) / 2 * Demod.MID;
        mean = (hi + lo) / 2;
        if (dev < 4000) return null;
        int near = 0;
        for (float x : s) if (Math.min(Math.abs(x - lo), Math.abs(x - hi)) < (hi - lo) * 0.2) near++;
        if (near < s.length * 0.7) return null; // нет двух чётких частот
        List<Integer> runs = new ArrayList<>();
        boolean cur = f[16] > mean, first = cur;
        int r = 0;
        for (int i = 16; i < f.length; i++) {
            boolean v = f[i] > mean;
            if (v == cur) r++;
            else { runs.add(r); r = 1; cur = v; }
        }
        if (runs.size() < 16) return null;
        int[] a = new int[runs.size() - 1];
        for (int i = 0; i < a.length; i++) a[i] = runs.get(i + 1);
        Arrays.sort(a);
        double unit = a[a.length / 10];
        for (int pass = 0; pass < 3; pass++) {
            double sum = 0, cnt = 0;
            for (int x : a) { double k = Math.rint(x / unit); if (k >= 1 && k <= 4) { sum += x; cnt += k; } }
            if (cnt > 0) unit = sum / cnt;
        }
        StringBuilder b = new StringBuilder();
        boolean v = !first;
        for (int i = 1; i < runs.size(); i++, v = !v) {
            int k = (int) Math.max(1, Math.rint(runs.get(i) / unit));
            for (int j = 0; j < k && j < 64; j++) b.append(v ? '1' : '0');
        }
        double baud = Demod.MID / unit;
        double shown = Analyzer.nice(baud);
        Frame out = Bits.describe(b.toString(), String.format(Locale.US, "2-FSK, %.0f бод, девиация %.0f кГц", shown, dev / 1000), shown);
        // Одно чередование без данных: начало чужой длинной передачи
        return b.length() - Math.max(0, alternating(b)) < 12 ? null : out;
    }

    private static int alternating(CharSequence b) {
        int n = 1;
        for (int i = 1; i < b.length(); i++) if (b.charAt(i) != b.charAt(i - 1)) n++;
        return n;
    }

    private static double round(double v, double to) { return Math.rint(v / to) * to; }
}
