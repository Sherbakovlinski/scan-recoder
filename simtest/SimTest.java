import app.radiopoisk.core.*;
import java.io.*;
import java.net.*;
import java.util.*;

/** Поддельный донгл с синтетическим эфиром и проверка всего ядра через настоящий протокол rtl_tcp. */
public class SimTest {
    static final int FS = Demod.FS;
    static volatile boolean speaker;
    static volatile boolean bugOn;
    static volatile double tuned = 100e6;

    /** Модуляция: возвращает амплитуду, в dphi кладёт девиацию в Гц. */
    interface Mod { double at(long t, double[] dev); }
    static class Tx {
        double f, amp, ph; Mod m;
        Tx(double f, double amp, Mod m) { this.f = f; this.amp = amp; this.m = m; }
    }
    static double tone(long t, double f) { return Math.sin(2 * Math.PI * f * ((t % (FS * 10L)) / (double) FS)); }

    static Mod nrz(String bits, double baud, double dev, long pause) {
        double spb = FS / baud;
        long len = (long) (bits.length() * spb), period = len + pause;
        return (t, d) -> {
            long x = t % period;
            if (x >= len) return 0;
            d[0] = bits.charAt(Math.min(bits.length() - 1, (int) (x / spb))) == '1' ? dev : -dev;
            return 1;
        };
    }
    static String bin(long v, int n) { StringBuilder b = new StringBuilder(); for (int i = n - 1; i >= 0; i--) b.append(v >>> i & 1); return b.toString(); }
    static int word(int d21) {
        int r = d21 << 10;
        for (int i = 30; i >= 10; i--) if ((r >>> i & 1) != 0) r ^= 0x769 << (i - 10);
        int w = d21 << 11 | (r & 0x3FF) << 1;
        return w | Integer.bitCount(w) & 1;
    }
    static String pocsag(int ric, String text) {
        StringBuilder m = new StringBuilder();
        for (char c : text.toCharArray()) for (int j = 0; j < 7; j++) m.append(c >> j & 1);
        while (m.length() % 20 != 0) m.append('0');
        List<Integer> w = new ArrayList<>();
        for (int i = 0; i < (ric & 7) * 2; i++) w.add(0x7A89C197);
        w.add(word((ric >> 3) << 2 | 3));
        for (int i = 0; i < m.length(); i += 20) w.add(word(1 << 20 | Integer.parseInt(m.substring(i, i + 20), 2)));
        do w.add(0x7A89C197); while (w.size() % 16 != 0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 576; i++) b.append(i % 2 == 0 ? '1' : '0');
        for (int i = 0; i < w.size(); i++) { if (i % 16 == 0) b.append(bin(0x7CD215D8L, 32)); b.append(bin(w.get(i) & 0xFFFFFFFFL, 32)); }
        StringBuilder inv = new StringBuilder();
        for (char c : b.toString().toCharArray()) inv.append(c == '1' ? '0' : '1'); // единица = нижняя частота
        return inv.toString();
    }
    static Mod ev1527(int code) {
        double T = FS * 350e-6;
        StringBuilder s = new StringBuilder("1" + "0".repeat(31));
        for (int i = 23; i >= 0; i--) s.append((code >> i & 1) == 1 ? "1110" : "1000");
        String p = s.toString();
        long len = (long) (p.length() * T);
        return (t, d) -> { long x = t % (len * 14); return x < len * 8 && p.charAt((int) Math.min(p.length() - 1, (x % len) / T)) == '1' ? 1 : 0; };
    }
    static Mod dmr() {
        Random r = new Random(5);
        int[] sym = new int[144 * 40]; // непрерывный поток базовой станции, 30 мс = 144 символа
        for (int i = 0; i < sym.length; i++) sym[i] = new int[] {-3, -1, 1, 3}[r.nextInt(4)];
        long sy = 0x755FD7DF75F7L;
        for (int k = 0; k < 40; k += 2) for (int i = 0; i < 24; i++) sym[k * 144 + 60 + i] = (sy >>> (46 - 2 * i) & 3) == 1 ? 3 : -3;
        return (t, d) -> { // косинусный переход между символами
            double x = t * 4800.0 / FS; long i = (long) x; double f = x - i;
            double a = sym[(int) (i % sym.length)], b = sym[(int) ((i + 1) % sym.length)];
            d[0] = 648 * (a + (b - a) * (0.5 - 0.5 * Math.cos(Math.PI * f)));
            return 1;
        };
    }

    static final Tx[] AIR = {
        new Tx(100.0e6, 0.12, (t, d) -> { d[0] = 40e3 * (tone(t, 440) * 0.6 + tone(t, 1870) * 0.3 * tone(t, 1) + 0.4 * tone(t, 5300)); return 1; }),
        new Tx(105.37e6, 0.25, (t, d) -> { if (!bugOn) return 0; d[0] = 25e3 * (0.3 * tone(t, 210) + (speaker ? 0.35 * tone(t, 1870) : 0)); return 1; }),
        new Tx(446.05625e6, 0.05, (t, d) -> { d[0] = 1800 * tone(t, 700) * tone(t, 3) + 400 * tone(t, 88.5); return 1; }),
        new Tx(433.92e6, 0.2, ev1527(0xA5C3F1)),
        new Tx(160.1e6, 0.1, nrz(pocsag(1234567, "TEST 123 HELLO"), 1200, 4500, FS / 5)),
        new Tx(450.5e6, 0.08, dmr()),
        new Tx(868.3e6, 0.15, nrz("10".repeat(24) + bin(0x2DD4, 16) + bin(0xCAFE1234L, 32), 9600, 30e3, FS / 12)),
        new Tx(125.5e6, 0.05, (t, d) -> 0.6 + 0.4 * tone(t, 600)),
    };

    static void serve(ServerSocket ss) throws Exception {
        Socket s = ss.accept();
        OutputStream o = s.getOutputStream();
        o.write(new byte[] {'R', 'T', 'L', '0', 0, 0, 0, 5, 0, 0, 0, 29});
        DataInputStream in = new DataInputStream(s.getInputStream());
        Thread c = new Thread(() -> { try { while (true) { int k = in.read(); long v = in.readInt() & 0xFFFFFFFFL; if (k == 1) tuned = v; if (k < 0) return; } } catch (IOException e) { } });
        c.setDaemon(true); c.start();
        final int B = 65536;
        byte[] buf = new byte[2 * B];
        float[] re = new float[B], im = new float[B];
        Random r = new Random(1);
        float[] noise = new float[1 << 20];
        for (int i = 0; i < noise.length; i++) noise[i] = (float) (r.nextGaussian() * 2.5 / 128);
        long t = 0, start = System.nanoTime();
        double[] d = new double[1];
        while (true) {
            double f = tuned;
            int p = r.nextInt(noise.length - 2 * B);
            for (int i = 0; i < B; i++) { re[i] = noise[p + 2 * i]; im[i] = noise[p + 2 * i + 1]; }
            for (Tx x : AIR) {
                double off = x.f - f;
                if (Math.abs(off) > 1.02e6) continue;
                for (int i = 0; i < B; i++) {
                    d[0] = 0;
                    double a = x.amp * x.m.at(t + i, d);
                    x.ph += 2 * Math.PI * (off + d[0]) / FS;
                    if (a != 0) { re[i] += a * Math.cos(x.ph); im[i] += a * Math.sin(x.ph); }
                }
                x.ph %= 2 * Math.PI;
            }
            for (int i = 0; i < B; i++) {
                buf[2 * i] = (byte) Math.max(0, Math.min(255, Math.round(re[i] * 128 + 127.4f)));
                buf[2 * i + 1] = (byte) Math.max(0, Math.min(255, Math.round(im[i] * 128 + 127.4f)));
            }
            t += B;
            long due = start + (long) (t * 1e9 / FS), wait = due - System.nanoTime();
            if (wait > 0) Thread.sleep(wait / 1000000); else start -= wait; // как у донгла: отставание не догоняем
            o.write(buf);
        }
    }

    static int bad;
    static void check(boolean ok, String what) { System.out.println((ok ? "  OK   " : "  FAIL ") + what); if (!ok) bad++; }
    static final List<String> texts = Collections.synchronizedList(new ArrayList<>());
    static volatile int sweeps; static volatile float progress; static volatile ToneTest result; static volatile float lvl;
    static volatile long audio;

    static Signal near(SignalStore st, double f, double tol) { for (Signal s : st.snapshot()) if (Math.abs(s.freq - f) < tol) return s; return null; }
    static void sweep(Engine e, Band b, int n) throws Exception { e.scan(b); Thread.sleep(700); sweeps = 0; while (sweeps < n && !e.stop) Thread.sleep(50); }
    static String decode(Engine e, double f, Demod.Mode m, int ms) throws Exception { e.tune(f, m); Thread.sleep(120); texts.clear(); Thread.sleep(ms); return String.join(" | ", texts); }

    public static void main(String[] a) throws Exception {
        ServerSocket ss = new ServerSocket(0);
        Thread srv = new Thread(() -> { try { serve(ss); } catch (Exception e) { System.out.println("сервер: " + e); } });
        srv.setDaemon(true); srv.start();
        SignalStore st = new SignalStore();
        Engine e = new Engine(new Engine.Listener() {
            public void status(String s, boolean c) { System.out.println("статус: " + s); }
            public void overview(float[] d, float p, int n) { progress = p; sweeps = n; }
            public void signals() { }
            public void zoom(float[] d, double c, double s) { }
            public void level(float d, float o) { lvl = d; }
            public void decoded(String t) { texts.add(t.replace('\n', ' ')); }
            public void audio(float[] x, int n) { audio += n; }
            public void test(int p, ToneTest f) { if (f != null) result = f; }
            public void tone(boolean on) { speaker = on; }
        }, st, "127.0.0.1", ss.getLocalPort());
        Thread th = new Thread(e); th.start();
        Band fm = new Band("t", 98, 108), all = new Band("t", 98, 108, 124, 127, 159, 162, 432, 452, 866, 870);

        long t0 = System.currentTimeMillis();
        sweep(e, all, 5); // редкие посылки попадают не в каждый проход
        System.out.println("5 проходов по 38 МГц: " + (System.currentTimeMillis() - t0) + " мс");
        for (Signal s : st.snapshot()) System.out.printf(Locale.US, "    %.4f МГц  %.1f кГц  snr %.0f  %s x%d%n", s.freq / 1e6, s.bw / 1e3, s.snr, s.type(), s.hits);
        for (Tx x : AIR) if (x.f != 105.37e6) check(near(st, x.f, 15e3) != null, "найден " + x.f / 1e6);
        check(near(st, 105.37e6, 60e3) == null, "выключенный жучок не найден");
        check(st.snapshot().size() == AIR.length - 1, "нет ложных сигналов: " + st.snapshot().size());

        st.learn();
        SignalStore copy = new SignalStore(); copy.load(st.save());
        check(copy.snapshot().size() == st.snapshot().size() && copy.hasBaseline(), "фон сохраняется и читается");
        bugOn = true;
        sweep(e, fm, 2);
        Signal b = st.snapshot().get(0);
        check(!b.known && Math.abs(b.freq - 105.37e6) < 30e3, "новый жучок стоит первым: " + b.freq / 1e6 + ", ширина " + b.bw);
        check(st.snapshot().stream().filter(s -> !s.known).count() == 1, "новый сигнал ровно один");

        for (double f : new double[] {105.37e6, 100.0e6}) {
            e.tune(f, Demod.Mode.WFM); Thread.sleep(300);
            result = null; e.startTest();
            for (int i = 0; result == null && i < 500; i++) Thread.sleep(50);
            if (result == null) { check(false, "тест микрофона не закончился"); continue; }
            check(result.confirmed == (f > 101e6), "тест микрофона на " + f / 1e6 + ": " + result.confirmed + ", " + result.diff + " дБ");
        }
        String r;
        r = decode(e, 433.92e6, Demod.Mode.NFM, 3000); check(r.contains("HEX A5 C3 F1"), "пульт: " + r);
        r = decode(e, 868.3e6, Demod.Mode.NFM, 1500); check(r.contains("CA FE 12 34") || r.contains("FSK"), "FSK: " + r);
        r = decode(e, 160.1e6, Demod.Mode.NFM, 5000); check(r.contains("1234567/3") && r.contains("TEST 123 HELLO"), "пейджер: " + r);
        r = decode(e, 446.05625e6, Demod.Mode.NFM, 3000); check(r.contains("88.5"), "рация CTCSS: " + r);
        r = decode(e, 450.5e6, Demod.Mode.NFM, 3000); check(r.contains("DMR"), "DMR: " + r);
        r = decode(e, 441.3e6, Demod.Mode.NFM, 4000); check(r.isEmpty(), "на пустой частоте тишина: " + r);
        audio = 0; r = decode(e, 125.5e6, Demod.Mode.AM, 3000); check(r.isEmpty() && audio > 85000, "AM: звук идёт, " + audio + " отсчётов; " + r);
        r = decode(e, 100.0e6, Demod.Mode.WFM, 3000); check(r.isEmpty(), "FM-радио без ложных посылок: " + r);
        e.close(); th.join(3000);
        System.out.println(bad == 0 ? "ВСЁ ПРОШЛО" : "ОШИБОК: " + bad);
        System.exit(bad);
    }
}
