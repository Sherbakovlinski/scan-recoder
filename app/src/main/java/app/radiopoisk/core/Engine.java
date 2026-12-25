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
        void decoded(Frame f);
        void audio(float[] x, int n);
        void test(int progress, ToneTest finished);
        /** Проверка найденных частот после прохода. */
        void checking(int index, int count, double freq);
        void scanDone(String summary);
        /** Что сейчас передаётся на открытой частоте. */
        void analysis(Analyzer.Result r, Demod.Mode mode);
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
    private volatile boolean changed, startTest, auto;

    private Socket sock;
    private DataInputStream in;
    private DataOutputStream os;
    private final Fft fft = new Fft(N);
    private final float[] re = new float[N], im = new float[N], acc = new float[N];
    private final byte[] dwell = new byte[2 * N * 20], block = new byte[81920];
    private final byte[] trash = new byte[16384];
    private int setGain = Integer.MIN_VALUE, setPpm;
    private final Detector near = new Detector();
    private final java.util.LinkedHashMap<String, Long> recent = new java.util.LinkedHashMap<>();
    private long lastStream, lastKnown;

    public Engine(Listener l, SignalStore store, String host, int port) {
        this.l = l; this.store = store; this.host = host; this.port = port;
    }

    public void scan(Band b) { band = b; tuneTo = 0; changed = true; }
    public void tune(double hz, Demod.Mode m) { lastKnown = 0; startTest = false; auto = false; mode = m; tuneTo = hz; changed = true; }
    /** Режим подбирается сам и меняется, если передача оказалась другой. */
    public void tuneAuto(double hz, double bw) { tune(hz, Band.suggestMode(hz, bw)); auto = true; }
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
            long begun = System.currentTimeMillis();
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
            if (stop || changed) return;
            wide(steps, floors);
            l.signals();
            identify(begun);
            if (stop || changed) return;
            l.signals();
            l.scanDone(store.summary());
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

    // ---------- проверка найденного ----------

    /** Коротко заходит на каждую новую частоту и определяет, что там передаётся. */
    private void identify(long since) throws IOException {
        List<Signal> todo = store.unchecked(since);
        for (int i = 0; i < todo.size() && !stop && !changed; i++) {
            Signal s = todo.get(i);
            l.checking(i + 1, todo.size(), s.freq);
            if (s.bw > 300e3) { // шире канала донгла: содержимое не разобрать
                Analyzer.Result r = new Analyzer.Result();
                store.identified(s.id, r, null);
                continue;
            }
            boolean wide = Band.suggestMode(s.freq, s.bw) == Demod.Mode.WFM;
            Demod d = new Demod(wide ? Demod.Mode.WFM : Demod.Mode.NFM);
            Analyzer an = new Analyzer(wide);
            final Frame[] got = new Frame[1];
            Decoders dec = new Decoders(f -> { if (got[0] == null || got[0].category == Group.UNKNOWN) got[0] = f; });
            retune(s.freq - Demod.OFFSET);
            Analyzer.Result r = null;
            boolean present = false;
            while (r == null && !stop && !changed) {
                in.readFully(block);
                d.run(block, block.length);
                dec.feed(d);
                present |= visible(s.freq, s.bw) != null;
                r = an.feed(d, present);
            }
            if (r == null) return;
            Frame f = got[0] != null ? got[0] : stream(r);
            if (f != null && f.stream && f.title.startsWith("Цифровой поток")) f = null; // название протокола неизвестно
            store.identified(s.id, r, f);
            l.signals();
        }
    }

    private float[] seen = new float[N];

    /** Есть ли сигнал на настроенной частоте в последнем принятом блоке. */
    private Detector.Hit visible(double hz, double bw) {
        Arrays.fill(acc, 0);
        for (int j = 0; j < 4; j++) fft.addPower(block, j * 2 * N, re, im, acc);
        for (int i = 0; i < N; i++) seen[i] = Dsp.db(acc[i] / 4);
        near.threshold = 7;
        Detector.Hit best = null;
        for (Detector.Hit h : near.find(seen, N / 2 - 1600, N / 2 + 1600, hz - Demod.OFFSET - N / 2 * BIN, BIN))
            if (Math.abs(h.freq - hz) < Math.max(7e3, Math.max(bw, h.bw) / 2) && (best == null || h.power > best.power)) best = h;
        return best;
    }

    /** Все распознаватели разом. */
    private static final class Decoders {
        private final PulseDecoder pulse;
        private final Pocsag[] pagers;
        private final VoiceInfo voice;
        private final Tones tones;

        Decoders(Frame.Out o) {
            pulse = new PulseDecoder(o);
            pagers = new Pocsag[] {new Pocsag(512, o), new Pocsag(1200, o), new Pocsag(2400, o)};
            voice = new VoiceInfo(o);
            tones = new Tones(o);
        }

        void feed(Demod d) {
            pulse.feed(d.midPower, d.midFm, d.midN);
            if (d.mode != Demod.Mode.NFM) return;
            for (Pocsag p : pagers) p.feed(d.disc, d.audioN);
            voice.feed(d.disc, d.audioN);
            tones.feed(d.disc, d.audioN);
        }
    }

    private static boolean contains(String bits, String pattern, int step, int errors) {
        for (int i = 0; i + pattern.length() <= bits.length(); i += step) {
            int e = 0, inv = 0;
            for (int k = 0; k < pattern.length() && (e <= errors || inv <= errors); k++) {
                if (bits.charAt(i + k) != pattern.charAt(k)) e++; else if (step == 1) inv++; else inv = 99;
            }
            if (e <= errors || step == 1 && inv <= errors) return true;
        }
        return false;
    }

    private static String bin(long v, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = n - 1; i >= 0; i--) b.append(v >>> i & 1);
        return b.toString();
    }

    /** Кадр из непрерывного цифрового потока, если анализатор увидел символы. */
    static Frame stream(Analyzer.Result r) {
        if (r.kind == Analyzer.Kind.FSK2) {
            Frame f = null;
            if (r.baud == 4800 && contains(r.bits, "101010101011010001101000", 1, 1)) {
                f = new Frame("Цифровая рация D-STAR");
                f.category = Group.VOICE;
                f.type = "голос и данные";
            } else if (contains(r.bits, bin(Pocsag.SYNC, 32), 1, 2)) {
                return null; // этим занимается декодер пейджеров
            }
            Frame d = Bits.describe(r.bits, r.mod(), r.baud);
            if (f == null) {
                f = new Frame("Цифровой поток");
                f.type = d.type;
                f.fields.addAll(d.fields);
            }
            f.mod = d.mod;
            f.code = d.code;
            f.bits = d.bits.length() > 512 ? d.bits.substring(0, 512) : d.bits;
            f.stream = true;
            return f;
        }
        if (r.kind == Analyzer.Kind.FSK4) {
            String t = "Цифровой поток 4-FSK";
            boolean voice = false;
            if (r.baud == 4800 && (contains(r.bits, bin(0x755FD7DF75F7L, 48), 2, 3) || contains(r.bits, bin(0xDFF57D75DF5DL, 48), 2, 3)
                || contains(r.bits, bin(0x7F7D5DD57DFDL, 48), 2, 3) || contains(r.bits, bin(0xD5D7F77FD757L, 48), 2, 3))) return null; // DMR разбирает VoiceInfo
            if (r.baud == 4800 && contains(r.bits, bin(0x5575F5FF77FFL, 48), 2, 3)) { t = "Цифровая рация P25"; voice = true; }
            else if (r.baud == 4800 && contains(r.bits, bin(0xD471C9634DL, 40), 2, 2)) { t = "Цифровая рация YSF (Yaesu)"; voice = true; }
            Frame f = new Frame(t);
            f.mod = r.mod();
            f.code = r.code();
            f.category = Group.VOICE;
            f.type = voice ? "голос и служебные данные" : r.baud == 2400 ? "вероятно, рация NXDN или dPMR" : "протокол не опознан";
            f.bits = r.bits.length() > 512 ? r.bits.substring(0, 512) : r.bits;
            f.stream = true;
            return f;
        }
        return null;
    }

    // ---------- один сигнал ----------

    private void listen(double hz, Demod.Mode first) throws IOException {
        retune(hz - Demod.OFFSET);
        Demod.Mode m = first;
        Demod d = new Demod(m);
        Decoders dec = new Decoders(this::decoded);
        Analyzer an = new Analyzer(m == Demod.Mode.WFM);
        ToneTest test = null;
        float level = -200;
        boolean present = false;
        double width = 0;
        Demod.Mode wish = m;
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
            dec.feed(d);
            if (k % 3 == 0) {
                Detector.Hit h = visible(hz, 0);
                if (h != null) { present = true; width = Math.max(width, h.bw); }
                l.zoom(Arrays.copyOfRange(seen, mid - half, mid + half), hz, 2 * half * BIN);
            }
            Analyzer.Result r = an.feed(d, present);
            if (r == null) continue;
            l.analysis(r, m);
            Frame f = stream(r);
            if (f != null) decoded(f);
            if (auto && test == null) {
                Demod.Mode want = m;
                if (r.kind != Analyzer.Kind.SILENT && r.kind != Analyzer.Kind.CARRIER)
                    want = r.kind == Analyzer.Kind.AM ? Demod.Mode.AM : Band.suggestMode(hz, width) == Demod.Mode.WFM ? Demod.Mode.WFM : Demod.Mode.NFM;
                if (want != m && want == wish) { // два одинаковых вывода подряд
                    m = want;
                    d = new Demod(m);
                    dec = new Decoders(this::decoded);
                    an = new Analyzer(m == Demod.Mode.WFM);
                }
                wish = want;
            }
            present = false;
            width = 0;
        }
        if (test != null) { l.tone(false); l.test(-1, null); }
    }

    private void decoded(Frame f) {
        long now = System.currentTimeMillis();
        if (f.stream) { if (now - lastStream < 3000 || now - lastKnown < 10000) return; lastStream = now; } // протокол известен: сырой поток не нужен
        else {
            lastKnown = now;
            Long at = recent.get(f.key());
            recent.put(f.key(), now);
            if (at != null && now - at < 2500) return; // повтор той же посылки
            if (recent.size() > 64) recent.remove(recent.keySet().iterator().next());
        }
        l.decoded(f);
    }
}
