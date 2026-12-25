package app.radiopoisk.core;

/** Пейджинговый протокол POCSAG на одной из скоростей, обе полярности. */
public final class Pocsag {
    static final int SYNC = 0x7CD215D8, IDLE = 0x7A89C197;
    private final Frame.Out out;
    private final int baud;
    private double phase;
    private float sum, prev, avg;
    private int reg, left, bits;
    private boolean synced, inverted;
    private long address = -1;
    private int func;
    private final StringBuilder msg = new StringBuilder();

    public Pocsag(int baud, Frame.Out out) { this.baud = baud; this.out = out; }

    public void feed(float[] x, int n) {
        double step = baud / (double) Demod.AUDIO;
        for (int i = 0; i < n; i++) {
            avg += 0.0005f * (x[i] - avg);
            float v = x[i] - avg;
            if (v > 0 != prev > 0) { // подстройка такта по фронту
                double e = phase > 0.5 ? phase - 1 : phase;
                phase -= e * 0.12;
                if (phase < 0) phase += 1;
            }
            prev = v;
            sum += v;
            phase += step;
            if (phase >= 1) {
                phase -= 1;
                bit(sum < 0 ? 1 : 0); // в POCSAG единица передаётся нижней частотой
                sum = 0;
            }
        }
    }

    private void bit(int b) {
        reg = reg << 1 | b;
        if (!synced) {
            int d = Integer.bitCount(reg ^ SYNC);
            if (d <= 2 || d >= 30) { synced = true; inverted = d >= 30; left = 16; bits = 0; }
            return;
        }
        if (++bits < 32) return;
        bits = 0;
        int w = inverted ? ~reg : reg;
        if (left == 0) {
            if (Integer.bitCount(w ^ SYNC) <= 4) left = 16;
            else { synced = false; flush(); }
            return;
        }
        int frame = (16 - left) / 2;
        left--;
        w = fix(w);
        if (w == 0) { if (address >= 0) msg.append("...................."); return; }
        if (w == IDLE) { flush(); return; }
        if (w >= 0) {
            flush();
            address = ((w >>> 13) & 0x3FFFF) * 8L + frame;
            func = (w >>> 11) & 3;
        } else if (address >= 0) {
            for (int k = 30; k >= 11; k--) msg.append((w >>> k & 1) == 1 ? '1' : '0');
        }
    }

    static int bch(int data21) {
        int r = data21 << 10;
        for (int i = 30; i >= 10; i--) if ((r >>> i & 1) != 0) r ^= 0x769 << (i - 10);
        return r & 0x3FF;
    }

    static boolean ok(int w) { return bch(w >>> 11) == (w >>> 1 & 0x3FF) && (Integer.bitCount(w) & 1) == 0; }

    static int fix(int w) {
        if (ok(w)) return w;
        for (int i = 0; i < 32; i++) if (ok(w ^ 1 << i)) return w ^ 1 << i;
        return 0;
    }

    private void flush() {
        if (address < 0) return;
        String m = msg.toString(), text, type;
        msg.setLength(0);
        StringBuilder a = new StringBuilder();
        int bad = 0;
        for (int i = 0; i + 7 <= m.length(); i += 7) {
            int c = 0;
            boolean lost = false;
            for (int j = 6; j >= 0; j--) { if (m.charAt(i + j) == '.') lost = true; c = c * 2 + (m.charAt(i + j) == '1' ? 1 : 0); }
            if (lost) a.append('?');
            else if (c >= 32 && c < 127) a.append((char) c);
            else if (c == 10 || c == 13) a.append(' ');
            else if (c != 0 && c != 3 && c != 4) bad++;
        }
        if (m.isEmpty()) { text = ""; type = "вызов без сообщения"; }
        else if (a.length() >= 2 && bad * 10 <= a.length()) { text = a.toString().trim(); type = "текст, 7-битный ASCII"; }
        else {
            StringBuilder d = new StringBuilder();
            for (int i = 0; i + 4 <= m.length(); i += 4) {
                int c = 0;
                for (int j = 3; j >= 0; j--) c = c * 2 + (m.charAt(i + j) == '1' ? 1 : 0);
                d.append(m.charAt(i) == '.' ? '?' : "0123456789*U -)(".charAt(c));
            }
            text = d.toString().trim();
            type = "цифры, код BCD";
        }
        Frame f = new Frame("Пейджер POCSAG");
        f.mod = "2-FSK, " + baud + " бод";
        f.code = "NRZ, кодовые слова BCH(31,21) с исправлением ошибки";
        f.type = type;
        f.field("синхрослово", "7CD215D8").field("адрес пейджера", address).field("функция", func);
        if (!text.isEmpty()) f.field("сообщение", text);
        out.frame(f);
        address = -1;
    }
}
