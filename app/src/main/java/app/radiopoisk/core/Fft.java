package app.radiopoisk.core;

/** БПФ по основанию 2 с окном Блэкмана-Харриса. */
public final class Fft {
    public final int n;
    private final float[] cos, sin, window;
    private final int[] rev;

    public Fft(int n) {
        if (Integer.bitCount(n) != 1) throw new IllegalArgumentException("n must be a power of two");
        this.n = n;
        cos = new float[n / 2];
        sin = new float[n / 2];
        window = new float[n];
        rev = new int[n];
        double power = 0;
        for (int i = 0; i < n / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / n);
            sin[i] = (float) -Math.sin(2 * Math.PI * i / n);
        }
        int bits = Integer.numberOfTrailingZeros(n);
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            double w = 0.35875 - 0.48829 * Math.cos(a) + 0.14128 * Math.cos(2 * a) - 0.01168 * Math.cos(3 * a);
            window[i] = (float) w;
            power += w * w;
            rev[i] = Integer.reverse(i) >>> (32 - bits);
        }
        float k = (float) (1 / Math.sqrt(power * n));
        for (int i = 0; i < n; i++) window[i] *= k;
    }

    /** Прибавляет к acc спектр мощности блока uint8 IQ; нулевая частота в середине массива. */
    public void addPower(byte[] iq, int off, float[] re, float[] im, float[] acc) {
        for (int i = 0; i < n; i++) {
            int r = rev[i];
            float w = window[i];
            re[r] = ((iq[off + 2 * i] & 255) - 127.4f) / 128f * w;
            im[r] = ((iq[off + 2 * i + 1] & 255) - 127.4f) / 128f * w;
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1, step = n / len;
            for (int i = 0; i < n; i += len) {
                for (int j = 0, k = 0; j < half; j++, k += step) {
                    int a = i + j, b = a + half;
                    float xr = re[b] * cos[k] - im[b] * sin[k];
                    float xi = re[b] * sin[k] + im[b] * cos[k];
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                }
            }
        }
        int h = n / 2;
        for (int i = 0; i < n; i++) {
            int s = (i + h) & (n - 1);
            acc[i] += re[s] * re[s] + im[s] * im[s];
        }
    }
}
