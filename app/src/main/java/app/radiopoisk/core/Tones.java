package app.radiopoisk.core;

/** Тональный набор DTMF и пакеты AX.25/APRS (AFSK 1200). Вход: демодулированная ЧМ, 32 кГц. */
public final class Tones {
    private static final double[] ROW = {697, 770, 852, 941}, COL = {1209, 1336, 1477, 1633};
    private static final String KEYS = "123A456B789C*0#D";
    private final Frame.Out out;

    private final float[] buf = new float[960]; // 30 мс
    private int have, quiet;
    private char last, held;
    private final StringBuilder digits = new StringBuilder();

    private static final int WIN = 27; // один символ на 1200 бод
    private final double[] cm = new double[160], sm = new double[160], cs = new double[160], ss = new double[160];
    private final float[] line = new float[WIN];
    private final double[][] prod = new double[4][WIN];
    private final double[] sum = new double[4];
    private long t;
    private double phase;
    private boolean lastLevel, lastBit;
    private int ones, reg, nbits;
    private boolean inFrame;
    private final byte[] pkt = new byte[400];
    private int len;

    public Tones(Frame.Out out) {
        this.out = out;
        for (int i = 0; i < 160; i++) { // 1200 и 2200 Гц повторяются каждые 160 отсчётов
            cm[i] = Math.cos(2 * Math.PI * 1200 * i / Demod.AUDIO); sm[i] = Math.sin(2 * Math.PI * 1200 * i / Demod.AUDIO);
            cs[i] = Math.cos(2 * Math.PI * 2200 * i / Demod.AUDIO); ss[i] = Math.sin(2 * Math.PI * 2200 * i / Demod.AUDIO);
        }
    }

    public void feed(float[] x, int n) {
        for (int i = 0; i < n; i++) {
            buf[have++] = x[i];
            if (have == buf.length) { have = 0; dtmf(); }
            afsk(x[i]);
        }
    }

    private void dtmf() {
        double mean = 0, e = 0;
        for (float v : buf) mean += v / buf.length;
        for (int i = 0; i < buf.length; i++) { buf[i] -= mean; e += buf[i] * buf[i] / buf.length; }
        int r = 0, c = 0;
        double[] a = new double[4], b = new double[4];
        for (int i = 0; i < 4; i++) {
            a[i] = Dsp.goertzel(buf, buf.length, ROW[i], Demod.AUDIO);
            b[i] = Dsp.goertzel(buf, buf.length, COL[i], Demod.AUDIO);
            if (a[i] > a[r]) r = i;
            if (b[i] > b[c]) c = i;
        }
        // Два тона должны содержать почти всю энергию и быть сравнимы по силе
        boolean ok = e > 1e-6 && 8 * (a[r] + b[c]) > e * 0.75 && a[r] < b[c] * 8 && b[c] < a[r] * 8;
        char k = ok ? KEYS.charAt(r * 4 + c) : 0;
        if (k != 0 && k == last && k != held) { digits.append(k); held = k; }
        if (k == 0 && last == 0) held = 0;
        quiet = k == 0 ? quiet + 1 : 0;
        last = k;
        if (digits.length() > 0 && (quiet > 40 || digits.length() >= 32)) {
            Frame f = new Frame("Тональный набор DTMF");
            f.category = Group.VOICE;
            f.mod = "ЧМ, пары тонов";
            f.code = "DTMF";
            f.type = "цифры";
            f.field("набрано", digits);
            digits.setLength(0);
            out.frame(f);
        }
    }

    private void afsk(float v) {
        int k = (int) (t % 160), w = (int) (t % WIN);
        t++;
        double[] now = {v * cm[k], v * sm[k], v * cs[k], v * ss[k]};
        for (int i = 0; i < 4; i++) { sum[i] += now[i] - prod[i][w]; prod[i][w] = now[i]; }
        if (t % 32000 == 0) for (int i = 0; i < 4; i++) { sum[i] = 0; for (double q : prod[i]) sum[i] += q; } // накопление ошибок
        boolean level = sum[0] * sum[0] + sum[1] * sum[1] > sum[2] * sum[2] + sum[3] * sum[3];
        if (level != lastLevel) {
            double e = phase > 0.5 ? phase - 1 : phase;
            phase -= e * 0.25;
            if (phase < 0) phase += 1;
            lastLevel = level;
        }
        double before = phase;
        phase += 1200.0 / Demod.AUDIO;
        if (before < 0.5 && phase >= 0.5) { bit(level == lastBit); lastBit = level; } // NRZI: нет смены = 1
        if (phase >= 1) phase -= 1;
    }

    private void bit(boolean one) {
        if (one) {
            ones++;
            if (ones > 6) { inFrame = false; return; }
        } else {
            int o = ones;
            ones = 0;
            if (o == 6) { // флаг 01111110
                if (inFrame && len >= 17) packet();
                inFrame = true;
                len = nbits = reg = 0;
                return;
            }
            if (o == 5) return; // вставленный ноль
        }
        if (!inFrame) return;
        reg = reg >> 1 | (one ? 128 : 0);
        if (++nbits == 8) {
            nbits = 0;
            if (len == pkt.length) { inFrame = false; return; }
            pkt[len++] = (byte) reg;
        }
    }

    static int fcs(byte[] b, int n) {
        int c = 0xFFFF;
        for (int i = 0; i < n; i++) {
            c ^= b[i] & 255;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >> 1 ^ 0x8408 : c >> 1;
        }
        return c ^ 0xFFFF;
    }

    private static String call(byte[] b, int at) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 6; i++) { char c = (char) ((b[at + i] & 255) >> 1); if (c > 32 && c < 127) s.append(c); }
        int ssid = b[at + 6] >> 1 & 15;
        return ssid == 0 ? s.toString() : s + "-" + ssid;
    }

    private void packet() {
        if (fcs(pkt, len - 2) != ((pkt[len - 2] & 255) | (pkt[len - 1] & 255) << 8)) return;
        int p = 0;
        while (p + 7 <= len - 2 && (pkt[p + 6] & 1) == 0) p += 7;
        p += 7;
        if (p < 14 || p + 2 > len - 2) return;
        Frame f = new Frame("Пакетная связь AX.25 / APRS");
        f.mod = "AFSK, тоны 1200 и 2200 Гц, 1200 бод";
        f.code = "NRZI, кадры HDLC";
        f.type = "пакет с текстом";
        f.field("от кого", call(pkt, 7)).field("кому", call(pkt, 0));
        for (int i = 14; i < p; i += 7) f.field("через", call(pkt, i));
        StringBuilder s = new StringBuilder();
        for (int i = p + 2; i < len - 2; i++) s.append(pkt[i] >= 32 && pkt[i] < 127 ? (char) pkt[i] : '·');
        f.field("данные", s).field("контрольная сумма", "CRC-16/X.25, сошлась");
        out.frame(f);
    }
}
