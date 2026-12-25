package app.radiopoisk.core;

/** Базовые блоки обработки. Все хранят состояние между вызовами. */
public final class Dsp {
    private Dsp() {}

    public static float db(double p) { return (float) (10 * Math.log10(p + 1e-20)); }

    public static float[] lowpass(int taps, double cutoff) { // cutoff в долях частоты дискретизации
        float[] h = new float[taps];
        double sum = 0, m = (taps - 1) / 2.0;
        for (int i = 0; i < taps; i++) {
            double x = i - m;
            double s = x == 0 ? 2 * cutoff : Math.sin(2 * Math.PI * cutoff * x) / (Math.PI * x);
            double w = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / (taps - 1)) + 0.08 * Math.cos(4 * Math.PI * i / (taps - 1));
            h[i] = (float) (s * w);
            sum += h[i];
        }
        for (int i = 0; i < taps; i++) h[i] /= sum;
        return h;
    }

    /** Фильтр с прореживанием для одного вещественного потока. */
    public static final class Decimator {
        private final float[] h;
        private final int d;
        private float[] buf;
        private int have;

        public Decimator(float[] h, int d) {
            this.h = h;
            this.d = d;
            buf = new float[h.length + 4096];
            have = h.length - 1;
        }

        public int run(float[] in, int n, float[] out) {
            if (buf.length < have + n) buf = java.util.Arrays.copyOf(buf, have + n);
            System.arraycopy(in, 0, buf, have, n);
            have += n;
            int pos = 0, o = 0;
            final int taps = h.length;
            while (pos + taps <= have) {
                float s = 0;
                for (int k = 0; k < taps; k++) s += buf[pos + k] * h[k];
                out[o++] = s;
                pos += d;
            }
            // d никогда не больше длины фильтра, поэтому pos <= have
            System.arraycopy(buf, pos, buf, 0, have - pos);
            have -= pos;
            return o;
        }
    }

    /** Энергия одной частоты на блоке. */
    public static double goertzel(float[] x, int n, double freq, double fs) {
        double c = 2 * Math.cos(2 * Math.PI * freq / fs), a = 0, b = 0;
        for (int i = 0; i < n; i++) {
            double w = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / n);
            double t = x[i] * w + c * a - b;
            b = a;
            a = t;
        }
        return (a * a + b * b - c * a * b) / ((double) n * n);
    }
}
