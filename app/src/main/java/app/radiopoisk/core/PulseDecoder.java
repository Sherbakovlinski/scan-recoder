package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Короткие цифровые посылки: брелоки, датчики, пульты (OOK и простая FSK). */
public final class PulseDecoder {
    public interface Out { void text(String s); }

    private static final double US = 1e6 / Demod.MID;
    private final Out out;
    private float noise = -1, smooth, peak;
    private boolean high;
    private int run;
    private final List<Integer> pulses = new ArrayList<>(), gaps = new ArrayList<>();
    private final float[] fm = new float[Demod.MID / 10];
    private int fmN;
    private boolean longCarrier;

    public PulseDecoder(Out out) { this.out = out; }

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
        String r = null;
        if (!longCarrier) {
            if (pulses.size() >= 8) r = ook();
            else if (pulses.size() <= 2 && pulses.get(0) * US > 3000) r = fsk();
        }
        longCarrier = false;
        reset();
        if (r != null) out.text(r);
    }

    private static double[] split(List<Integer> v) { // {короткий, длинный, порог}; длинный=0, если группа одна
        int[] a = new int[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        Arrays.sort(a);
        double lo = a[a.length / 20], hi = a[a.length - 1 - a.length / 20];
        if (hi < lo * 1.5) return new double[] {a[a.length / 2], 0, 1e18};
        double t = Math.sqrt(lo * hi), s = 0, l = 0;
        int ns = 0, nl = 0;
        for (int x : a) if (x < t) { s += x; ns++; } else { l += x; nl++; }
        return new double[] {s / Math.max(1, ns), l / Math.max(1, nl), t};
    }

    private String ook() {
        int[] g = new int[gaps.size()];
        for (int i = 0; i < g.length; i++) g[i] = gaps.get(i);
        Arrays.sort(g);
        double breakGap = g[g.length / 2] * 4.5;
        List<Integer> inner = new ArrayList<>();
        for (int x : gaps) if (x <= breakGap) inner.add(x);
        double[] p = split(pulses), q = split(inner);
        double pmed = p[0] * US;
        if (pmed < 40) return null; // слишком коротко, скорее всего помеха
        String kind;
        int mode;
        if (p[1] == 0 && q[1] == 0) return String.format(Locale.US, "Импульсы без данных: %d шт., длина %.0f мкс, пауза %.0f мкс", pulses.size(), p[0] * US, q[0] * US);
        if (p[1] == 0) { kind = "PPM"; mode = 1; }
        else if (q[1] == 0) { kind = "PWM"; mode = 0; }
        else {
            // У PWM сумма импульса и паузы постоянна, у манчестера нет.
            int same = 0, cnt = 0;
            double period = p[0] + q[1];
            for (int i = 0; i < gaps.size(); i++) {
                if (gaps.get(i) > breakGap) continue;
                cnt++;
                if (Math.abs(pulses.get(i) + gaps.get(i) - period) < period * 0.18) same++;
            }
            if (same > cnt * 0.85) { kind = "PWM"; mode = 0; } else { kind = "манчестер"; mode = 2; }
        }
        Map<String, Integer> rows = new LinkedHashMap<>();
        StringBuilder b = new StringBuilder();
        boolean half = false; // манчестер: остался непарный полубит
        for (int i = 0; i < pulses.size(); i++) {
            boolean last = i == gaps.size() || gaps.get(i) > breakGap;
            if (mode == 0) b.append(pulses.get(i) > p[2] ? '1' : '0');
            else if (mode == 1) { if (!last) b.append(gaps.get(i) > q[2] ? '1' : '0'); }
            else {
                // Фронт в середине бита: спад даёт 1, подъём даёт 0.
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
        int rep = rows.get(best);
        // 25-й короткий импульс у пультов EV1527/PT2262 служит разделителем, а не данными
        if (mode == 0 && best.length() == 25 && best.endsWith("0")) best = best.substring(0, 24);
        String hint = mode == 0 && best.length() == 24 ? ", похоже на пульт EV1527/PT2262" : "";
        return String.format(Locale.US, "OOK %s, %d бит%s%s\nимпульс %.0f/%.0f мкс\nHEX %s",
                kind, best.length(), rep > 1 ? ", повторов " + rep : "", hint, round(p[0] * US, 20), round(p[1] * US, 20), hex(best));
    }

    private String fsk() {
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
        return String.format(Locale.US, "FSK, около %.0f бод, девиация %.0f кГц, %d бит\nHEX %s",
                round(Demod.MID / unit, 50), dev / 1000, b.length(), hex(b.toString()));
    }

    private static double round(double v, double to) { return Math.rint(v / to) * to; }

    static String hex(String bits) {
        StringBuilder h = new StringBuilder();
        for (int i = 0; i < bits.length() && i < 512; i += 4) {
            int v = 0;
            for (int j = 0; j < 4; j++) v = v * 2 + (i + j < bits.length() && bits.charAt(i + j) == '1' ? 1 : 0);
            h.append(Character.toUpperCase(Character.forDigit(v, 16)));
            if (i % 8 == 4) h.append(' ');
        }
        return h.toString().trim();
    }
}
