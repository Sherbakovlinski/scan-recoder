package app.radiopoisk.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Один поток: читает отсчёты из rtl_tcp и либо сканирует, либо разбирает выбранный сигнал. */
public final class Engine implements Runnable {
    /** Все вызовы приходят из рабочего потока. */
    public interface Listener extends ToneTest.Speaker {
        void status(String s, boolean connected);
        void overview(float[] db, float progress, int sweeps);
        void signals();
        void zoom(float[] db, double centre, double span);
        void level(float db, float overload);
        void decoded(String text);
        void audio(float[] x, int n);
        void test(int progress, ToneTest finished);
    }

    public static final int N = 4096, FS = Demod.FS, OVERVIEW = 1024;
    static final double BIN = FS / (double) N;
    static final double STEP = 1.4e6;

    private final Listener l;
    public final SignalStore store;
    private final String host;
    private final int port;
    public volatile boolean stop;
    public volatile Band band = Band.PRESETS[0];
    public volatile int gain = 297, ppm = 0;
    public volatile float threshold = 8;
    public volatile int settleMs = 130;
    private volatile double tuneTo; // 0: сканировать
    private volatile Demod.Mode mode = Demod.Mode.NFM;
    private volatile boolean changed, startTest;

    private Socket sock;
    private DataInputStream in;
    private DataOutputStream os;
    private final Fft fft = new Fft(N);
    private final float[] re = new float[N], im = new float[N], acc = new float[N];
    private final byte[] dwell = new byte[2 * N * 20], block = new byte[81920];
    private final byte[] trash = new byte[16384];
    private int setGain = Integer.MIN_VALUE, setPpm;
    private String lastText = "";
    private long lastTextAt;

    public Engine(Listener l, SignalStore store, String host, int port) {
        this.l = l; this.store = store; this.host = host; this.port = port;
    }

    public void scan(Band b) { band = b; tuneTo = 0; changed = true; }
    public void tune(double hz, Demod.Mode m) { startTest = false; mode = m; tuneTo = hz; changed = true; }
    public void startTest() { startTest = true; }

    @Override public void run() {
        try {
            connect();
            l.status("Донгл подключён", true);
            while (!stop) {
                changed = false;
                if (tuneTo > 0) listen(tuneTo, mode); else sweepLoop(band);
            }
            l.status("Остановлено", false);
        } catch (IOException e) {
            l.status(stop ? "Остановлено" : "Связь с донглом потеряна: " + e.getMessage(), false);
        } catch (RuntimeException e) {
            l.status("Ошибка обработки: " + e, false);
        } finally {
            l.tone(false);
            close();
        }
    }

    public void close() {
        stop = true;
        try { if (sock != null) sock.close(); } catch (IOException ignored) { }
    }

    private void connect() throws IOException {
        IOException last = null;
        for (int i = 0; i < 20 && !stop; i++) { // серверу драйвера нужно время на запуск
            Socket s = new Socket();
            try {
                s.setReceiveBufferSize(128 * 1024);
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress(host, port), 1000);
                s.setSoTimeout(5000);
                sock = s;
                in = new DataInputStream(s.getInputStream());
                os = new DataOutputStream(s.getOutputStream());
                byte[] head = new byte[12];
                in.readFully(head);
                if (head[0] != 'R' || head[1] != 'T' || head[2] != 'L') throw new IOException("драйвер ответил не как rtl_tcp");
                command(2, FS);
                command(3, 1);
                command(8, 0);
                return;
            } catch (IOException e) {
                last = e;
                s.close();
                try { Thread.sleep(250); } catch (InterruptedException x) { break; }
            }
        }
        throw last != null ? last : new IOException("остановлено");
    }

    private void command(int c, long v) throws IOException {
        byte[] b = {(byte) c, (byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
        os.write(b);
        os.flush();
    }

    private void retune(double hz) throws IOException {
        if (gain != setGain) { setGain = gain; command(4, setGain); }
        if (ppm != setPpm) { setPpm = ppm; command(5, setPpm); }
        command(1, Math.round(hz));
        // Выбрасываем всё, что было принято на старой частоте и лежит в буферах.
        long until = System.nanoTime() + settleMs * 1000000L;
        while (System.nanoTime() < until && !stop) in.readFully(trash);
    }

    // ---------- сканирование ----------

    static List<double[]> plan(Band b, boolean odd) { // {центр, от, до}
        List<double[]> r = new ArrayList<>();
        for (int i = 0; i < b.ranges.length; i += 2) {
            double lo = b.ranges[i], hi = b.ranges[i + 1];
            if (hi - lo <= 1.0e6) { r.add(new double[] {(lo + hi) / 2 + (odd ? 1.5e5 : -1.5e5), lo, hi}); continue; }
            for (double c = lo + 0.7e6 - (odd ? 0.5e6 : 0); ; c += STEP) {
                r.add(new double[] {Math.max(c, 24e6), lo, hi});
                if (c + 0.7e6 >= hi) break;
            }
        }
        return r;
    }

    private void sweepLoop(Band b) throws IOException {
        float[] view = new float[OVERVIEW];
        Arrays.fill(view, -120);
        double total = 0;
        for (int i = 0; i < b.ranges.length; i += 2) total += b.ranges[i + 1] - b.ranges[i];
        Detector det = new Detector();
        final int half = 1600, from = N / 2 - half, to = N / 2 + half;
        for (int sweep = 0; !stop && !changed; sweep++) {
            List<double[]> steps = plan(b, sweep % 2 == 1);
            float[] floors = new float[steps.size()];
            det.threshold = threshold;
            for (int s = 0; s < steps.size() && !stop && !changed; s++) {
                double[] st = steps.get(s);
                retune(st[0]);
                in.readFully(dwell);
                Arrays.fill(acc, 0);
                for (int k = 0; k < 20; k++) fft.addPower(dwell, 2 * N * k, re, im, acc);
                float[] db = new float[N];
                for (int i = 0; i < N; i++) db[i] = Dsp.db(acc[i] / 20);
                float side = (db[N / 2 - 4] + db[N / 2 + 4]) / 2;
                for (int i = -3; i <= 3; i++) db[N / 2 + i] = Math.min(db[N / 2 + i], side);
                double f0 = st[0] - N / 2 * BIN;
                List<Detector.Hit> hits = det.find(db, from, to, f0, BIN);
                floors[s] = det.lastFloor;
                long now = System.currentTimeMillis();
                double left = f0 + from * BIN, right = f0 + to * BIN;
                for (Detector.Hit h : hits) {
                    if (h.freq < st[1] || h.freq > st[2]) continue;
                    // Обрезанный краем окна сигнал целиком виден в соседнем шаге.
                    boolean cutL = h.freq - h.bw / 2 < left + 2 * BIN && left > st[1];
                    boolean cutR = h.freq + h.bw / 2 > right - 3 * BIN && right < st[2];
                    if ((cutL || cutR) && h.bw < 6e5) continue;
                    store.add(h, now);
                }
                paint(view, b, total, db, f0, from, to);
                l.overview(view.clone(), (s + 1f) / steps.size(), sweep);
                if (!hits.isEmpty()) l.signals();
            }
            if (!stop && !changed) { wide(steps, floors); l.signals(); }
        }
    }

    private static void paint(float[] view, Band b, double total, float[] db, double f0, int from, int to) {
        double done = 0;
        for (int i = 0; i < b.ranges.length; i += 2) {
            double lo = b.ranges[i], hi = b.ranges[i + 1];
            for (int v = (int) Math.ceil(done / total * OVERVIEW); v < OVERVIEW && v < (done + hi - lo) / total * OVERVIEW; v++) {
                double fa = lo + v * total / OVERVIEW - done, fb = fa + total / OVERVIEW;
                int a = (int) Math.floor((fa - f0) / BIN), z = Math.max(a + 1, (int) Math.floor((fb - f0) / BIN));
                if (a < from && z <= from || a >= to) continue;
                float m = -200;
                for (int k = Math.max(a, from); k < Math.min(z, to); k++) m = Math.max(m, db[k]);
                // У границы соседних окон отсчёт виден частично; берём то, что видно.
                if (m > -200) view[v] = m;
            }
            done += hi - lo;
        }
    }

    /** Частота, на которую указывает место x (0..1) на общем графике. */
    public static double overviewFreq(Band b, double x) {
        double total = 0;
        for (int i = 0; i < b.ranges.length; i += 2) total += b.ranges[i + 1] - b.ranges[i];
        double p = x * total;
        for (int i = 0; i < b.ranges.length; i += 2) {
            double w = b.ranges[i + 1] - b.ranges[i];
            if (p <= w || i + 2 >= b.ranges.length) return b.ranges[i] + p;
            p -= w;
        }
        return b.ranges[0];
    }

    /** Сигнал шире окна (LTE, ТВ) поднимает весь шум шага; ищем такие шаги. */
    private void wide(List<double[]> steps, float[] floors) {
        int n = floors.length;
        if (n < 12) return;
        for (int i = 0; i < n; ) {
            float ref = localFloor(floors, i);
            if (floors[i] < ref + 7) { i++; continue; }
            int a = i;
            float sum = 0;
            while (i < n && floors[i] >= localFloor(floors, i) + 7 && steps.get(i)[1] == steps.get(a)[1]) sum += floors[i++];
            Detector.Hit h = new Detector.Hit();
            h.freq = (steps.get(a)[0] + steps.get(i - 1)[0]) / 2;
            h.bw = steps.get(i - 1)[0] - steps.get(a)[0] + STEP;
            float mean = sum / (i - a);
            h.snr = mean - ref;
            h.power = mean + Dsp.db(h.bw / BIN);
            store.add(h, System.currentTimeMillis());
        }
    }

    private static float localFloor(float[] f, int i) {
        float[] t = Arrays.copyOfRange(f, Math.max(0, i - 20), Math.min(f.length, i + 21));
        Arrays.sort(t);
        return t[t.length / 4];
    }

    // ---------- один сигнал ----------

    private void listen(double hz, Demod.Mode m) throws IOException {
        retune(hz - Demod.OFFSET);
        Demod d = new Demod(m);
        PulseDecoder.Out out = this::text;
        PulseDecoder pulse = new PulseDecoder(out);
        Pocsag[] pagers = {new Pocsag(512, out), new Pocsag(1200, out), new Pocsag(2400, out)};
        VoiceInfo voice = new VoiceInfo(out);
        ToneTest test = null;
        float level = -200;
        final int half = 256, mid = N / 2 + (int) (Demod.OFFSET / BIN);
        for (int k = 0; !stop && !changed; k++) {
            if (gain != setGain) { setGain = gain; command(4, setGain); }
            in.readFully(block);
            d.run(block, block.length);
            level = level < -190 ? d.level : level + 0.35f * (d.level - level);
            l.level(level, d.overload);
            if (startTest) { startTest = false; test = new ToneTest(l); }
            if (test != null) {
                test.feed(d.audio, d.audioN);
                l.test(test.progress(), test.done ? test : null);
                if (test.done) test = null;
            } else l.audio(d.audio, d.audioN);
            pulse.feed(d.midPower, d.midFm, d.midN);
            if (m == Demod.Mode.NFM) {
                for (Pocsag p : pagers) p.feed(d.disc, d.audioN);
                voice.feed(d.disc, d.audioN);
            }
            if (k % 3 == 0) {
                Arrays.fill(acc, 0);
                for (int j = 0; j < 4; j++) fft.addPower(block, j * 2 * N, re, im, acc);
                float[] z = new float[2 * half];
                for (int i = 0; i < z.length; i++) z[i] = Dsp.db(acc[mid - half + i] / 4);
                l.zoom(z, hz, z.length * BIN);
            }
        }
        if (test != null) { l.tone(false); l.test(-1, null); }
    }

    private void text(String s) {
        long now = System.currentTimeMillis();
        if (s.equals(lastText) && now - lastTextAt < 1500) { lastTextAt = now; return; } // повторы одной посылки
        lastText = s;
        lastTextAt = now;
        l.decoded(s);
    }
}
