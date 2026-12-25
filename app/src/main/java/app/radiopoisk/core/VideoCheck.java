package app.radiopoisk.core;

/**
 * Аналоговое видео (так передают FPV-камеры): картинка идёт строками, поэтому мощность
 * в узком окне меняется в такт строкам: 15625 раз в секунду у PAL и 15734 у NTSC.
 * Изображение не восстанавливается, проверяется только этот признак.
 */
public final class VideoCheck {
    private static final int N = 65536; // 0,256 с, шаг 3,9 Гц
    private final float[] buf = new float[N];
    private int n;

    /** 0: пока мало данных или видео нет; иначе строчная частота. ready показывает, что отрезок набран. */
    public boolean ready;

    private float[] power = new float[0];

    /** Мощность всего окна приёмника (около 2 МГц): так строки видны лучше, чем в узком канале. */
    public double feed(byte[] iq) {
        int m = iq.length / 16;
        if (power.length < m) power = new float[m];
        for (int i = 0; i < m; i++) {
            float p = 0;
            for (int k = 0; k < 16; k++) { float v = (iq[i * 16 + k] & 255) - 127.4f; p += v * v; }
            power[i] = p;
        }
        return feed(power, m);
    }

    double feed(float[] power, int count) {
        ready = false;
        int k = Math.min(count, N - n);
        System.arraycopy(power, 0, buf, n, k);
        n += k;
        if (n < N) return 0;
        n = 0;
        ready = true;
        double mean = 0;
        for (float v : buf) mean += v / N;
        float[] re = new float[N], im = new float[N];
        for (int i = 0; i < N; i++) re[i] = (float) ((buf[i] / (mean + 1e-20) - 1) * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N)));
        Analyzer.fft(re, im);
        for (double line : new double[] {15625, 15734.3}) {
            // Кварц камеры и донгла вместе расходятся не больше чем на сотню миллионных
            double a = peak(re, im, line, 6), b = peak(re, im, 2 * line, 10), c = peak(re, im, 3 * line, 14);
            // У шума каждая из трёх гармоник не выше 5–6, вместе они не поднимаются
            if (a > 6 && b > 6 && c > 6 && a * b * c > 3000) return line;
        }
        return 0;
    }

    private static double peak(float[] re, float[] im, double hz, double tol) {
        double step = Demod.MID / (double) N, best = 0, around = 0;
        int c = (int) Math.round(hz / step), t = (int) Math.ceil(tol / step), cnt = 0;
        for (int i = c - 60; i <= c + 60; i++) {
            double p = re[i] * re[i] + im[i] * im[i];
            if (Math.abs(i - c) <= t) best = Math.max(best, p);
            else if (Math.abs(i - c) > t + 3) { around += p; cnt++; }
        }
        return best / (around / cnt + 1e-30);
    }
}
