import app.radiopoisk.core.*;
import java.io.*;
import java.net.*;
import java.util.*;

/** Поддельный донгл с синтетическим эфиром и проверка всего ядра через настоящий протокол rtl_tcp. */
public class SimTest {
    static final int FS = Demod.FS;
    static volatile boolean speaker;
    static volatile boolean bugOn;
    static volatile double tuned = 100e6, amp = 1;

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
        long sy = 0xDFF57D75DF5DL; // пакеты данных базы
        int st = slot(5, 3);
        for (int k = 0; k < 40; k += 2) for (int i = 0; i < 24; i++) sym[k * 144 + 60 + i] = (sy >>> (46 - 2 * i) & 3) == 1 ? 3 : -3;
        for (int k = 0; k < 40; k += 2) for (int i = 0; i < 10; i++) sym[k * 144 + (i < 5 ? 55 + i : 79 + i)] = new int[] {1, 3, -1, -3}[st >> (18 - 2 * i) & 3];
        return (t, d) -> { // косинусный переход между символами
            double x = t * 4800.0 / FS; long i = (long) x; double f = x - i;
            double a = sym[(int) (i % sym.length)], b = sym[(int) ((i + 1) % sym.length)];
            d[0] = 648 * (a + (b - a) * (0.5 - 0.5 * Math.cos(Math.PI * f)));
            return 1;
        };
    }

    static int slot(int cc, int type) { // Голей (20,8), как в стандарте DMR
        int info = cc << 4 | type, x = info << 11;
        for (int i = 18; i >= 11; i--) if ((x >> i & 1) != 0) x ^= 0xC75 << (i - 11);
        int w = info << 11 | x & 0x7FF;
        return w << 1 | Integer.bitCount(w) & 1;
    }
    static int crc(byte[] b, int poly, int c) { for (byte v : b) { c ^= (v & 255) << 8; for (int k = 0; k < 8; k++) c = (c & 0x8000) != 0 ? (c << 1 ^ poly) & 0xFFFF : c << 1 & 0xFFFF; } return c; }
    static String text(String t) { StringBuilder b = new StringBuilder(); for (char c : t.toCharArray()) b.append(bin(c, 8)); return b.append(bin(crc(t.getBytes(), 0x1021, 0xFFFF), 16)).toString(); }
    static Mod nexus(int id, int temp, int hum) {
        String b = bin(id, 8) + "1000" + bin(temp & 0xFFF, 12) + "1111" + bin(hum, 8);
        long pulse = FS / 2000, len = 0;
        List<Long> starts = new ArrayList<>();
        for (int rep = 0; rep < 8; rep++) {
            for (char c : b.toCharArray()) { starts.add(len); len += pulse + (c == '1' ? FS / 500 : FS / 1000); }
            starts.add(len); len += pulse + FS / 250;
        }
        final long period = len + FS / 2;
        final byte[] on = new byte[(int) len + 1];
        for (long s : starts) for (int i = 0; i < pulse; i++) on[(int) s + i] = 1;
        return (t, d) -> { long x = t % period; return x < on.length ? on[(int) x] : 0; };
    }
    static Mod aprs(String from, String to, String info) {
        byte[] p = new byte[16 + info.length() + 2];
        for (int i = 0; i < 6; i++) { p[i] = (byte) ((i < to.length() ? to.charAt(i) : ' ') << 1); p[7 + i] = (byte) ((i < from.length() ? from.charAt(i) : ' ') << 1); }
        p[6] = (byte) 0x60; p[13] = (byte) 0x61; p[14] = 3; p[15] = (byte) 0xF0;
        for (int i = 0; i < info.length(); i++) p[16 + i] = (byte) info.charAt(i);
        int c = 0xFFFF, n = p.length - 2;
        for (int i = 0; i < n; i++) { c ^= p[i] & 255; for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >> 1 ^ 0x8408 : c >> 1; }
        c ^= 0xFFFF; p[n] = (byte) c; p[n + 1] = (byte) (c >> 8);
        StringBuilder raw = new StringBuilder();
        for (int i = 0; i < 30; i++) raw.append("01111110");
        int ones = 0;
        for (byte v : p) for (int k = 0; k < 8; k++) { boolean one = (v >> k & 1) == 1; raw.append(one ? '1' : '0'); ones = one ? ones + 1 : 0; if (ones == 5) { raw.append('0'); ones = 0; } }
        for (int i = 0; i < 4; i++) raw.append("01111110");
        final int spb = FS / 1200, total = raw.length() * spb;
        final float[] w = new float[total];
        double ph = 0; boolean mark = true;
        for (int i = 0; i < raw.length(); i++) { if (raw.charAt(i) == '0') mark = !mark; for (int k = 0; k < spb; k++) { ph += 2 * Math.PI * (mark ? 1200 : 2200) / FS; w[i * spb + k] = (float) Math.sin(ph); } }
        return (t, d) -> { int x = (int) (t % (total + FS / 2)); if (x >= total) return 0; d[0] = 3000 * w[x]; return 1; };
    }
    static Mod stream(double baud, double dev, long seed) { // сглаженный случайный поток, как GMSK
        Random r = new Random(seed); int[] b = new int[4096]; for (int i = 0; i < b.length; i++) b[i] = r.nextBoolean() ? 1 : -1;
        return (t, d) -> { double x = t * baud / FS; long i = (long) x; double f = x - i, a = b[(int) (i % 4096)], c = b[(int) ((i + 1) % 4096)]; d[0] = dev * (a + (c - a) * (0.5 - 0.5 * Math.cos(Math.PI * f))); return 1; };
    }
    static double voice(long t) { return voice(t, 1); }
    static double voice(long t, int low) { // грубое подобие речи: основной тон с гуляющей высотой и огибающей
        double s = (t % (FS * 7L)) / (double) FS, p = 2 * Math.PI * (130 * s + 9 * Math.sin(2 * Math.PI * 0.7 * s)), v = 0;
        for (int k = low; k < 16; k++) v += Math.sin(k * p + k * k) / k * (0.6 + 0.4 * Math.sin(2 * Math.PI * (1.3 + k * 0.21) * s));
        return v * (0.4 + 0.35 * Math.sin(2 * Math.PI * 2.3 * s));
    }

    static double comb(long t) { // короткий импульс каждые 125 мкс, как наводка от USB
        double x = 0, u = (t % (FS / 8000)) / (double) (FS / 8000);
        for (int k = 1; k < 9; k++) x += Math.cos(2 * Math.PI * k * u + k * k);
        return 0.35 + 0.18 * x;
    }

    static double lumaHz(long t) { // строка 64 мкс: синхроимпульс 4,7 мкс, дальше яркость с движением картинки
        double us = (t % (long) (FS / 15625.0 * 125000)) / (double) FS * 1e6, x = us % 64, line = Math.floor(us / 64);
        if (x < 4.7) return -4.0e6;
        if (x < 10) return -2.2e6;
        return -1.5e6 + 4.5e6 * (0.5 + 0.3 * Math.sin(x / 7 + line / 40) + 0.2 * Math.sin(x * 1.9 + line));
    }
    static final double VIDEO = 1280e6;
    static final int[] HOPS = new Random(8).ints(4096, 0, 12).toArray();
    static double hopFreq(long t) { long k = t / (FS / 100); return 863.6e6 + 0.525e6 * HOPS[(int) (k % 4096)]; }
    static boolean hopOn(long t) { return t % (FS / 100) < FS / 160; } // 100 пакетов в секунду по 6 мс
    static double vph, hph;
    static void drone(double f, float[] re, float[] im, long t, double gain) {
        if (Math.abs(f - VIDEO) < 8e6) for (int i = 0; i < re.length; i++) {
            double hz = VIDEO + lumaHz(t + i) - f;
            vph += 2 * Math.PI * hz / FS;
            if (Math.abs(hz) < 1.0e6) { re[i] += 0.2 * gain * Math.cos(vph); im[i] += 0.2 * gain * Math.sin(vph); }
        }
        if (f > 862e6 && f < 872e6) for (int i = 0; i < re.length; i++) {
            if (!hopOn(t + i)) continue;
            double sym = ((t + i) % (FS / 1000)) / (double) (FS / 1000), hz = hopFreq(t + i) + 500e3 * (sym - 0.5) - f;
            hph += 2 * Math.PI * hz / FS;
            if (Math.abs(hz) < 1.0e6) { re[i] += 0.12 * gain * Math.cos(hph); im[i] += 0.12 * gain * Math.sin(hph); }
        }
        vph %= 2 * Math.PI; hph %= 2 * Math.PI;
    }

    static final Tx[] AIR = {
        new Tx(172.4148e6, 0.06, (t, d) -> { d[0] = 25 * tone(t, 3); return comb(t); }),
        new Tx(461.0e6, 2.5, (t, d) -> { d[0] = 2000 * voice(t, 3); return 1; }),
        new Tx(100.0e6, 0.12, (t, d) -> { d[0] = 40e3 * (tone(t, 440) * 0.6 + tone(t, 1870) * 0.3 * tone(t, 1) + 0.4 * tone(t, 5300)) + 6000 * tone(t, 19000); return 1; }),
        new Tx(105.37e6, 0.25, (t, d) -> { if (!bugOn) return 0; d[0] = 25e3 * (0.5 * voice(t) + (speaker ? 0.35 * tone(t, 1870) : 0)); return 1; }),
        new Tx(446.05625e6, 0.05, (t, d) -> { d[0] = 1700 * voice(t, 3) + /* рации срезают голос ниже 300 Гц */ 400 * tone(t, 88.5); return 1; }),
        new Tx(433.92e6, 0.2, ev1527(0xA5C3F1)),
        new Tx(160.1e6, 0.1, nrz(pocsag(1234567, "TEST 123 HELLO"), 1200, 4500, FS / 5)),
        new Tx(450.5e6, 0.08, dmr()),
        new Tx(868.3e6, 0.15, nrz("10".repeat(24) + bin(0x2DD4, 16) + text("TEMP=21.5C") + "0011", 9600, 30e3, FS / 12)),
        new Tx(125.5e6, 0.05, (t, d) -> 0.6 + 0.35 * voice(t)),
        new Tx(434.42e6, 0.2, nexus(0x5A, -37, 64)),
        new Tx(144.8e6, 0.08, aprs("UR5ABC", "APRS", ">Test paketa 73")),
        new Tx(163.0e6, 0.08, stream(4800, 2400, 3)),
        new Tx(165.0e6, 0.08, (t, d) -> 1),
        new Tx(151.0e6, 0.08, (t, d) -> { double x = t % (FS * 3L) / (double) FS; int k = (int) (x / 0.2); if (k < 4 && x % 0.2 < 0.1) d[0] = 1500 * (tone(t, new int[] {697, 770, 852, 941}[k]) + tone(t, new int[] {1209, 1336, 1477, 1336}[k])); return 1; }),
    };

    static void serve(ServerSocket ss) throws Exception {
        Socket s = ss.accept();
        OutputStream o = s.getOutputStream();
        o.write(new byte[] {'R', 'T', 'L', '0', 0, 0, 0, 5, 0, 0, 0, 29});
        DataInputStream in = new DataInputStream(s.getInputStream());
        Thread c = new Thread(() -> { try { while (true) { int k = in.read(); long v = in.readInt() & 0xFFFFFFFFL; if (k == 1) tuned = v; if (k == 4) amp = Math.pow(10, ((int) v - 297) / 200.0); if (k < 0) return; } } catch (IOException e) { } });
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
            double f = tuned, gain = amp;
            int p = r.nextInt(noise.length - 2 * B);
            for (int i = 0; i < B; i++) { re[i] = noise[p + 2 * i]; im[i] = noise[p + 2 * i + 1]; }
            if (dronesOn) drone(f, re, im, t, gain);
            for (Tx x : AIR) {
                double off = x.f - f;
                if (Math.abs(off) > 1.02e6) continue;
                for (int i = 0; i < B; i++) {
                    d[0] = 0;
                    double a = x.amp * gain * x.m.at(t + i, d);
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

    static volatile String done, seen = "", pass = "", measured;
    static volatile String drone = ""; static volatile boolean dronesOn;
    static volatile int rec, gainNow; static volatile float clip;
    static class Tiny { // отвечает по описанию протокола scanraw
        final PipedInputStream toApp = new PipedInputStream(1 << 16), fromApp = new PipedInputStream(1 << 12);
        final PipedOutputStream w = new PipedOutputStream(), app = new PipedOutputStream();
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        Tiny() throws IOException { w.connect(toApp); app.connect(fromApp); Thread t = new Thread(() -> { try { loop(); } catch (IOException e) { } }); t.setDaemon(true); t.start(); }
        void loop() throws IOException {
            Random r = new Random(4);
            while (true) {
                StringBuilder b = new StringBuilder(); int c;
                while ((c = fromApp.read()) != '\r') { if (c < 0) return; b.append((char) c); }
                String s = b.toString(); log.add(s); w.write((s + "\r\n").getBytes());
                if (s.equals("version")) w.write("tinySA4_v1.4-217\r\nHW Version:V0.4.5.1\r\n".getBytes());
                if (s.startsWith("scanraw")) {
                    String[] p = s.split(" "); double lo = Double.parseDouble(p[1]), hi = Double.parseDouble(p[2]); int n = Integer.parseInt(p[3]);
                    w.write('{');
                    for (int i = 0; i < n; i++) {
                        double f = lo + (hi - lo) * i / (n - 1), v = -100 + r.nextGaussian() * 1.5, st = (hi - lo) / (n - 1);
                        if (Math.abs(f - 446.1e6) <= st) v = -52;
                        if (Math.abs(f - 5790e6) < 9e6 || Math.abs(f - 1300e6) < 9e6) v = -60 + r.nextGaussian();
                        int q = (int) Math.round((v + 174) * 32); w.write(new byte[] {'x', (byte) q, (byte) (q >> 8)});
                    }
                    w.write('}');
                }
                w.write("\r\nch> ".getBytes()); w.flush();
            }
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
        if (a.length == 2 && a[0].equals("serve")) { // только поддельный донгл: для проверки приложения на эмуляторе
            bugOn = dronesOn = true;
            while (true) { ServerSocket one = new ServerSocket(Integer.parseInt(a[1])); try { serve(one); } catch (Exception x) { System.out.println("клиент ушёл: " + x); } one.close(); }
        }
        // Настоящие данные: водопад со снимка экрана пользователя, 173.4148 МГц
        String[] num = new String(SimTest.class.getResourceAsStream("comb_173.txt").readAllBytes()).trim().split(" ");
        float[] real = new float[num.length]; for (int i = 0; i < real.length; i++) real[i] = Float.parseFloat(num[i]);
        Lines ln = Lines.find(real, 500);
        check(Math.abs(ln.spacing - 8000) < 200, "гребёнка на настоящем сигнале 173.4148: линий " + ln.count + ", шаг " + ln.spacing + " Гц");
        ServerSocket ss = new ServerSocket(0);
        Thread srv = new Thread(() -> { try { serve(ss); } catch (Exception e) { System.out.println("сервер: " + e); } });
        srv.setDaemon(true); srv.start();
        SignalStore st = new SignalStore();
        Config cfg = new Config();
        Engine.Listener lis = new Engine.Listener() {
            public void status(String s, boolean c) { System.out.println("статус: " + s); }
            public void overview(float[] d, float p, int n) { progress = p; sweeps = n; }
            public void signals() { }
            public void zoom(float[] d, double c, double s) { }
            public void level(float d, float o, int g) { lvl = d; clip = o; gainNow = g; }
            public void decoded(Frame t) { texts.add(t.text().replaceAll("\\s*\n\\s*", "; ")); }
            public void audio(float[] x, int n) { audio += n; }
            public void test(int p, ToneTest f) { if (f != null) result = f; }
            public void tone(boolean on) { speaker = on; }
            public void checking(int i, int n, double f) { }
            public void scanDone(String s) { done = s; }
            public void passport(Frame r, Demod.Mode m) { pass = r.text().replace('\n', ';'); seen = m + ": " + pass; }
            public void measured(int p, Frame r) { if (r != null) measured = r.text(); }
            public void recorded(int p) { rec = p; }
            public void scatter(float[] a, float[] b) { }
            public void drone(String s) { drone += s + "; "; System.out.println("    дрон: " + s); }
        };
        Engine e = new Engine(lis, st, cfg, Radio.RTL, Band.forRadio(Radio.RTL).get(1), "127.0.0.1", ss.getLocalPort());
        Thread th = new Thread(e); th.start();
        Band fm = new Band("t", 98, 108), all = new Band("t", 98, 108, 124, 127, 144, 146, 150, 152, 159, 166, 172, 173, 432, 452, 866, 870);

        long t0 = System.currentTimeMillis();
        sweep(e, all, 5); // редкие посылки попадают не в каждый проход
        System.out.println("5 проходов по 48 МГц: " + (System.currentTimeMillis() - t0) + " мс");
        for (Signal s : st.snapshot()) System.out.printf(Locale.US, "    %.4f МГц  %.1f кГц  snr %.0f  %s | %s | %s | %s x%d%n", s.freq / 1e6, s.bw / 1e3, s.snr, s.group(), s.type(), s.mod, s.code, s.hits);
        for (Tx x : AIR) if (x.f != 105.37e6 && x.f != 461.0e6) check(near(st, x.f, 15e3) != null, "найден " + x.f / 1e6);
        System.out.println(done);
        Object[][] want = {{100.0, Group.BROADCAST}, {446.05625, Group.VOICE}, {450.5, Group.VOICE}, {160.1, Group.DATA}, {125.5, Group.AIR},
            {434.42, Group.REMOTE}, {433.92, Group.REMOTE}, {868.3, Group.REMOTE}, {163.0, Group.DATA}, {165.0, Group.UNKNOWN}, {172.4148, Group.SPUR}, {144.8, null}, {151.0, null}};
        for (Object[] w : want) { Signal s = near(st, (Double) w[0] * 1e6, 15e3); check(s != null && (w[1] == null ? s.group() == Group.VOICE || s.group() == Group.DATA || s.group() == Group.UNKNOWN : s.group() == w[1]), "группа " + w[0] + ": " + (s == null ? null : s.group())); }
        check(done != null && done.contains("Рации"), "итог сканирования есть");
        check(near(st, 105.37e6, 60e3) == null, "выключенный жучок не найден");
        check(st.snapshot().size() == AIR.length - 2, "нет ложных сигналов: " + st.snapshot().size());

        st.learn();
        SignalStore copy = new SignalStore(); copy.load(st.save());
        check(copy.snapshot().size() == st.snapshot().size() && copy.hasBaseline(), "фон сохраняется и читается");
        bugOn = true;
        sweep(e, fm, 2);
        Signal b = st.snapshot().get(0);
        check(!b.known && Math.abs(b.freq - 105.37e6) < 30e3, "новый жучок стоит первым: " + b.freq / 1e6 + ", ширина " + b.bw);
        check(b.group() == Group.CHECK, "жучок в группе «Проверить»: " + b.group() + ", " + b.mod);
        check(st.snapshot().stream().filter(s -> !s.known).count() == 1, "новый сигнал ровно один");

        for (double f : new double[] {105.37e6, 100.0e6}) {
            e.tune(f, Demod.Mode.WFM); Thread.sleep(300);
            result = null; e.startTest();
            for (int i = 0; result == null && i < 500; i++) Thread.sleep(50);
            if (result == null) { check(false, "тест микрофона не закончился"); continue; }
            check(result.confirmed == (f > 101e6), "тест микрофона на " + f / 1e6 + ": " + result.confirmed + ", " + result.diff + " дБ");
        }
        String r;
        r = decode(e, 433.92e6, Demod.Mode.NFM, 3000); check(r.contains("HEX: A5 C3 F1"), "пульт: " + r);
        r = decode(e, 868.3e6, Demod.Mode.NFM, 1500); check(r.contains("текст: TEMP=21.5C") && r.contains("CRC-16/CCITT-FALSE, сошлась"), "FSK: " + r);
        r = decode(e, 160.1e6, Demod.Mode.NFM, 5000); check(r.contains("адрес пейджера: 1234567") && r.contains("TEST 123 HELLO"), "пейджер: " + r);
        r = decode(e, 446.05625e6, Demod.Mode.NFM, 3000); check(r.contains("88.5"), "рация CTCSS: " + r);
        r = decode(e, 450.5e6, Demod.Mode.NFM, 3000); check(r.contains("цветовой код: 5") && r.contains("CSBK"), "DMR: " + r);
        r = decode(e, 434.42e6, Demod.Mode.NFM, 3000); check(r.contains("-3.7 °C") && r.contains("64 %"), "датчик погоды: " + r);
        r = decode(e, 144.8e6, Demod.Mode.NFM, 4000); check(r.contains("UR5ABC") && r.contains("Test paketa 73"), "пакет: " + r);
        r = decode(e, 151.0e6, Demod.Mode.NFM, 7000); check(r.contains("набрано: 1590"), "DTMF: " + r);
        r = decode(e, 163.0e6, Demod.Mode.NFM, 2500); check((seen.contains("2-FSK, 4800")) && r.contains("Цифровой поток"), "поток: " + seen + " " + r);
        e.tuneAuto(125.5e6, 60e3); Thread.sleep(5000); check(seen.startsWith("AM"), "автовыбор: " + seen);
        e.tuneAuto(100.0e6, 5e3); Thread.sleep(5000); check(seen.startsWith("WFM"), "автовыбор: " + seen);
        r = decode(e, 441.3e6, Demod.Mode.NFM, 4000); check(r.isEmpty(), "на пустой частоте тишина: " + r);
        audio = 0; r = decode(e, 125.5e6, Demod.Mode.AM, 3000); check(r.isEmpty() && audio > 85000, "AM: звук идёт, " + audio + " отсчётов; " + r);
        r = decode(e, 100.0e6, Demod.Mode.WFM, 3000); check(r.isEmpty(), "FM-радио без ложных посылок: " + r);
        // Дроны
        Band fpv = Band.forRadio(Radio.RTL).stream().filter(q -> q.name.startsWith("FPV-дроны: видео")).findFirst().get();
        Band small = new Band("t", 863, 870, 1264, 1296); small.drones = true;
        sweep(e, small, 1); check(drone.isEmpty(), "без дрона тревоги нет: " + drone);
        dronesOn = true; long d0 = System.currentTimeMillis(); sweep(e, small, 1);
        check(drone.contains("видео") && drone.contains("Скачущий"), "дрон найден за " + (System.currentTimeMillis() - d0) / 1000 + " с: " + drone);
        for (Signal s : st.snapshot()) if (s.group() == Group.DRONE) System.out.printf(Locale.US, "    %.1f МГц, %.1f МГц шириной: %s / %s / %s%n", s.freq / 1e6, s.bw / 1e6, s.sub(), s.type(), s.mod);
        check(st.snapshot().stream().anyMatch(s -> s.kind == Analyzer.Kind.VIDEO && Math.abs(s.freq - VIDEO) < 3e6), "видео стоит на своей частоте");
        e.tune(VIDEO, Demod.Mode.WFM); for (int i = 0; i < 400 && !pass.contains("аналоговое видео"); i++) Thread.sleep(50); check(pass.contains("аналоговое видео"), "паспорт видео: " + pass);
        dronesOn = false;
        // LSB/USB: тон выше несущей слышен только в верхней полосе
        Demod up = new Demod(Demod.Mode.USB), dn = new Demod(Demod.Mode.LSB); byte[] tb = new byte[2 * FS / 4];
        for (int i = 0; i < tb.length / 2; i++) { double p = 2 * Math.PI * (Demod.OFFSET + 1000.0) * i / FS; tb[2 * i] = (byte) Math.round(127.4 + 60 * Math.cos(p)); tb[2 * i + 1] = (byte) Math.round(127.4 + 60 * Math.sin(p)); }
        up.run(tb, tb.length); dn.run(tb, tb.length);
        float[] ua = Arrays.copyOfRange(up.audio, 2000, 6000);
        check(Dsp.goertzel(ua, 4000, 1000, Demod.AUDIO) > 0.005, "USB: тон 1 кГц слышен");
        // tinySA
        Tiny ty = new Tiny(); SignalStore ts = new SignalStore(); done = null;
        SaEngine sa = new SaEngine(lis, ts, cfg, Radio.TINYSA_ULTRA6, new Band("t", 400, 1400, 5600, 5900), ty.toApp, ty.app);
        Thread tt = new Thread(sa); tt.start(); for (int i = 0; done == null && i < 400; i++) Thread.sleep(50);
        for (Signal s : ts.snapshot()) System.out.printf(Locale.US, "    tinySA %.2f МГц, %.1f МГц: %s / %s%n", s.freq / 1e6, s.bw / 1e6, s.group().title, s.type());
        check(near(ts, 446.1e6, 1e6) != null && near(ts, 5790e6, 2e6) != null && ts.snapshot().size() == 3, "tinySA: найдено " + ts.snapshot().size());
        sa.tune(446.1e6, null); Thread.sleep(700); check(Math.abs(lvl + 52) < 2, "tinySA: уровень " + lvl + " дБм"); sa.close();
        check(Band.forRadio(Radio.TINYSA_HIGH).get(0).ranges[0] == 240000000L && Band.forRadio(Radio.TINYSA_HIGH).stream().noneMatch(q -> q.name.startsWith("Авиация")), "диапазон следует за прибором");
        // Паспорт и настройки
        e.tuneAuto(172.4148e6, 15e3); Thread.sleep(5000);
        check(pass.contains("через 8.0 кГц") && pass.contains("USB") && !pass.contains("FSK"), "наводка USB: " + pass);
        cfg.set(Opt.MEASURE, 10); e.tune(868.3e6, Demod.Mode.NFM); Thread.sleep(1500); e.measure();
        for (int i = 0; measured == null && i < 300; i++) Thread.sleep(50);
        check(measured != null && measured.contains("ровно каждые") && measured.contains("2-FSK"), "измерение 868.3: " + measured);
        cfg.set(Opt.RECORD, 3); ByteArrayOutputStream iq = new ByteArrayOutputStream(); rec = 0; e.record(iq);
        for (int i = 0; rec != 100 && i < 200; i++) Thread.sleep(50);
        check(iq.size() == 3 * 256000 * 2, "запись IQ: " + iq.size() + " байт");
        File rf = new File(System.getProperty("java.io.tmpdir"), "iq_868.3000M_256k_test.cu8"); try (FileOutputStream fo = new FileOutputStream(rf)) { fo.write(iq.toByteArray()); }
        texts.clear(); Replay rp = new Replay(lis, cfg, rf); e.stop = false; rp.run(); check(String.join("", texts).contains("TEMP=21.5C") && Replay.frequency(rf.getName()) == 868.3e6, "запись воспроизводится и расшифровывается"); rf.delete();
        e.tune(461e6, Demod.Mode.NFM); Thread.sleep(4000);
        check(clip < 0.01 && gainNow < 297, "защита от перегрузки: усиление " + gainNow / 10.0 + ", ограничено " + clip);
        SignalStore strong = st; sweep(e, new Band("t", 455, 467), 2);
        check(st.snapshot().stream().filter(s -> s.freq > 455e6 && s.freq < 467e6).count() == 1, "рядом с сильным сигналом нет призраков: " + st.snapshot().stream().filter(s -> s.freq > 455e6 && s.freq < 467e6).map(s -> s.freq / 1e6 + "/" + s.snr).toList());
        cfg.set(Opt.CONFIRM, 1); r = decode(e, 163.0e6, Demod.Mode.NFM, 2500); check(r.isEmpty(), "только подтверждённые: поток скрыт");
        for (Signal s : st.snapshot()) { Signal q = Signal.parse(s.save()); if (q == null || !q.type().equals(s.type()) || q.group() != s.group() || !q.sub().equals(s.sub())) check(false, "история: " + s.save()); }
        for (Signal s : st.snapshot()) System.out.printf(Locale.US, "    %.4f  %s / %s | %s | %s%n", s.freq / 1e6, s.group().title, s.sub(), s.type(), s.confidence());
        e.close(); th.join(3000);
        System.out.println(bad == 0 ? "ВСЁ ПРОШЛО" : "ОШИБОК: " + bad);
        System.exit(bad);
    }
}
