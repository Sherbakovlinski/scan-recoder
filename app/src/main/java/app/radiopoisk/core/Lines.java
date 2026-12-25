package app.radiopoisk.core;

import java.util.Arrays;

/** Спектральные линии вокруг сигнала и поиск «гребёнки»: многих линий через равный шаг. */
public final class Lines {
    public int count;
    /** Шаг гребёнки в Гц; 0, если её нет. */
    public double spacing;

    public static Lines find(float[] db, double binHz) {
        Lines r = new Lines();
        int n = db.length;
        float[] x = new float[n];
        for (int i = 0; i < n; i++) {
            float[] t = Arrays.copyOfRange(db, Math.max(0, i - 12), Math.min(n, i + 13));
            Arrays.sort(t);
            x[i] = Math.max(0, Math.min(20, db[i] - t[t.length / 2] - 2)); // слабые линии важны не меньше сильных
        }
        int first = -1, last = 0;
        for (int i = 1; i < n - 1; i++)
            if (x[i] > 3 && x[i] >= x[i - 1] && x[i] > x[i + 1]) { r.count++; if (first < 0) first = i; last = i; }
        if (r.count < 7) return r;
        double mean = 0;
        for (float v : x) mean += v / n;
        int hi = (int) Math.min(n / 4.0, 40000 / binHz), lo = (int) Math.ceil(2500 / binHz);
        double[] a = new double[2 * hi + 2];
        for (int k = 0; k < a.length; k++) { for (int i = 0; i + k < n; i++) a[k] += (x[i] - mean) * (x[i + k] - mean); a[k] /= n - k; }
        int best = 0;
        for (int k = lo; k <= hi; k++) if (a[k] >= a[k - 1] && a[k] >= a[k + 1] && (best == 0 || a[k] > a[best] * 1.15)) best = k;
        if (best == 0 || a[best] < a[0] * 0.38) return r;
        // Шаг должен повториться и на удвоенном расстоянии
        double twice = Math.max(a[2 * best], Math.max(a[2 * best - 1], a[2 * best + 1]));
        if (twice < a[0] * 0.25 || last - first < 5 * best) return r;
        double p = a[best - 1], q = a[best], s = a[best + 1], den = p - 2 * q + s;
        r.spacing = (best + (den == 0 ? 0 : 0.5 * (p - s) / den)) * binHz;
        return r;
    }

    /** Что обычно даёт такой шаг. */
    public static String cause(double hz) {
        if (Math.abs(hz - 8000) < 250) return "совпадает с тактом шины USB 2.0 (125 мкс): наводка от телефона, кабеля или самого донгла";
        if (Math.abs(hz - 15625) < 200 || Math.abs(hz - 15734) < 200) return "строчная развёртка телевизора или монитора";
        if (Math.abs(hz - 31469) < 400) return "развёртка монитора";
        return "похоже на блок питания, зарядку, экран или другую электронику";
    }
}
