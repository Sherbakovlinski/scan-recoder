package app.radiopoisk.core;

/** Перенос выбранной частоты в ноль, фильтрация и демодуляция. */
public final class Demod {
    public enum Mode { NFM, WFM, AM }

    public static final int FS = 2048000, MID = 256000, AUDIO = 32000;
    /** Донгл настраивается в стороне от сигнала, чтобы не попасть на помеху в центре. */
    public static final int OFFSET = 256000;

    public final Mode mode;
    // Сдвиг ровно на FS/8, поэтому гетеродин состоит из 8 значений.
    private static final float[] C = new float[8], S = new float[8];
    static {
        for (int i = 0; i < 8; i++) { C[i] = (float) Math.cos(Math.PI * i / 4); S[i] = (float) -Math.sin(Math.PI * i / 4); }
    }
    private int phase;
    private float[] fi = new float[0], fq, mi, mq, ni, nq, ta, tb;
    private final Dsp.Decimator di, dq, ci, cq, da;
    private float pi, pq, deemph, dc, hp;

    /** Результаты последнего блока. */
    public float[] audio, disc, midPower, midFm;
    /** Узкий канал 32 кГц: мощность и частота, доступны в режимах NFM и AM. */
    public float[] nbPower, nbFm;
    public int audioN, midN;
    public float level = -120, overload;

    public Demod(Mode mode) {
        this.mode = mode;
        float[] a = Dsp.lowpass(48, 110e3 / FS);
        di = new Dsp.Decimator(a, 8);
        dq = new Dsp.Decimator(a, 8);
        float[] c = Dsp.lowpass(129, (mode == Mode.AM ? 5e3 : 8e3) / MID);
        ci = new Dsp.Decimator(c, 8);
        cq = new Dsp.Decimator(c, 8);
        da = new Dsp.Decimator(Dsp.lowpass(97, 13e3 / MID), 8);
    }

    public void run(byte[] iq, int bytes) {
        int n = bytes / 2;
        if (fi.length < n) {
            fi = new float[n]; fq = new float[n];
            int m = n / 8 + 2;
            mi = new float[m]; mq = new float[m]; midPower = new float[m]; midFm = new float[m];
            int k = m / 8 + 2;
            ni = new float[k]; nq = new float[k]; audio = new float[k]; disc = new float[k]; nbPower = new float[k]; nbFm = new float[k];
        }
        int clip = 0;
        for (int i = 0; i < n; i++) {
            int a = iq[2 * i] & 255, b = iq[2 * i + 1] & 255;
            if (a == 0 || a == 255 || b == 0 || b == 255) clip++;
            float x = (a - 127.4f) / 128f, y = (b - 127.4f) / 128f;
            float c = C[phase], s = S[phase];
            phase = (phase + 1) & 7;
            fi[i] = x * c - y * s;
            fq[i] = x * s + y * c;
        }
        overload = n == 0 ? 0 : clip / (float) n;
        midN = di.run(fi, n, mi);
        dq.run(fq, n, mq);
        double p = 0;
        for (int i = 0; i < midN; i++) {
            float x = mi[i], y = mq[i];
            midPower[i] = x * x + y * y;
            p += midPower[i];
            midFm[i] = fm(x, y);
        }
        if (mode == Mode.WFM) {
            audioN = da.run(midFm, midN, disc);
            float k = 1 - (float) Math.exp(-1 / (50e-6 * AUDIO));
            for (int i = 0; i < audioN; i++) {
                deemph += k * (disc[i] - deemph);
                audio[i] = clamp(block(deemph) * MID / 90e3f * 0.8f);
            }
            level = Dsp.db(p / Math.max(1, midN));
        } else {
            audioN = ci.run(mi, midN, ni);
            cq.run(mq, midN, nq);
            p = 0;
            for (int i = 0; i < audioN; i++) p += nbPower[i] = ni[i] * ni[i] + nq[i] * nq[i];
            float mean = (float) Math.sqrt(p / Math.max(1, audioN)) + 1e-9f;
            float sx = pi, sy = pq;
            pi = lx; pq = ly;
            for (int i = 0; i < audioN; i++) {
                nbFm[i] = fm(ni[i], nq[i]);
                if (mode == Mode.AM) {
                    disc[i] = (float) Math.sqrt(nbPower[i]) / mean - 1;
                    audio[i] = clamp(block(disc[i]) * 0.7f);
                } else {
                    disc[i] = nbFm[i];
                    // 300 Гц и выше: убирает субтон из динамика
                    float v = disc[i] * AUDIO / 5e3f;
                    audio[i] = clamp(highpass(v) * 0.8f);
                }
            }
            lx = pi; ly = pq;
            pi = sx; pq = sy;
            level = Dsp.db(p / Math.max(1, audioN));
        }
    }

    private float lx, ly, hpY;

    /** Мгновенная частота в долях частоты дискретизации. */
    private float fm(float x, float y) {
        float re = x * pi + y * pq, im = y * pi - x * pq;
        pi = x; pq = y;
        return re == 0 && im == 0 ? 0 : (float) (Math.atan2(im, re) / (2 * Math.PI));
    }

    private float block(float v) { dc += 0.002f * (v - dc); return v - dc; }

    private float highpass(float v) { hpY = 0.945f * (hpY + v - hp); hp = v; return hpY; }

    private static float clamp(float v) { return v > 1 ? 1 : v < -1 ? -1 : v; }
}
