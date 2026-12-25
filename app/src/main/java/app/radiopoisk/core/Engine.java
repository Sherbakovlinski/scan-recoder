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
public final class Engine extends Runner {
    /** Все вызовы приходят из рабочего потока. */
    public interface Listener extends ToneTest.Speaker {
        void status(String s, boolean connected);
        void overview(float[] db, float progress, int sweeps);
        void signals();
        void zoom(float[] db, double centre, double span);
        /** gain: действующее усиление в десятых дБ или -1 при автоусилении. */
        void level(float db, float overload, int gain);
        void decoded(Frame f);
        void audio(float[] x, int n);
        void test(int progress, ToneTest finished);
        /** Проверка найденных частот после прохода. */
        void checking(int index, int count, double freq);
        void scanDone(String summary);
        /** Что сейчас передаётся на открытой частоте. */
        void passport(Frame report, Demod.Mode mode);
        /** Ход измерения; report не null, когда готово; progress -1, если прервано. */
        void measured(int progress, Frame report);
        /** Ход записи IQ: 100 готово, -1 не удалось. */
        void recorded(int progress);
        /** Точки канала для созвездия: пары I/Q и мгновенная частота в Гц. */
        void scatter(float[] iq, float[] hz);
        /** Найден признак дрона. */
        void drone(String what);
    }

    public static final int N = 4096, FS = Demod.FS, OVERVIEW = 1024;
    static final double BIN = FS / (double) N;
    static final double STEP = 1.4e6;

    private final Listener l;
    public final SignalStore store;
    private final String host;
    private final int port;
    private volatile Band band;
    private final Radio radio;
    public final Config cfg;
    private volatile double tuneTo; // 0: сканировать
    private volatile Demod.Mode mode = Demod.Mode.NFM;
    private volatile boolean changed, startTest, auto;

    private Socket sock;
    private DataInputStream in;
    private DataOutputStream os;
    private final Fft fft = new Fft(N);
    private final float[] re = new float[N], im = new float[N], acc = new float[N];
    private final byte[] block = new byte[81920];
    private final byte[] trash = new byte[16384];
    private int setGain = Integer.MIN_VALUE, setPpm, setTunerAgc = -1, setRtlAgc = -1;
    private volatile int measureFor;
    private volatile java.io.OutputStream recordTo;
    private volatile boolean recStop;
    private final Detector near = new Detector();
    private final java.util.LinkedHashMap<String, Long> recent = new java.util.LinkedHashMap<>();
    private long lastStream, lastKnown;

    public Engine(Listener l, SignalStore store, Config cfg, Radio radio, Band band, String host, int port) {
        this.cfg = cfg; this.radio = radio; this.band = band;
        this.l = l; this.store = store; this.host = host; this.port = port;
    }

    @Override public boolean listens() { return true; }
    @Override public void scan(Band b) { band = b; tuneTo = 0; changed = true; }
    @Override public void tune(double hz, Demod.Mode m) { lastKnown = 0; startTest = false; auto = false; mode = m; tuneTo = hz; changed = true; }
    /** Режим подбирается сам и меняется, если передача оказалась другой. */
    @Override public void tuneAuto(double hz, double bw) { tune(hz, Band.suggestMode(hz, bw)); auto = true; }
    @Override public void startTest() { startTest = true; }
    /** Полное измерение текущей частоты с чистого листа. */
    @Override public void measure() { measureFor = cfg.get(Opt.MEASURE); }
    /** Пишет 256 кГц вокруг сигнала: пары uint8 I/Q, 256000 отсчётов в секунду. Поток закроет движок. */
    @Override public void record(java.io.OutputStream to) { recStop = false; recordTo = to; }
    @Override public void stopRecord() { recStop = true; }
    /** Настройки изменились: начать текущую работу заново. */
    @Override public void restart() { changed = true; }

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

    @Override public void close() {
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

    private void applyGain(int g) throws IOException {
        int agc = cfg.get(Opt.TUNER_AGC), rtl = cfg.get(Opt.RTL_AGC);
        if (rtl != setRtlAgc) { setRtlAgc = rtl; command(8, rtl); }
        if (agc != setTunerAgc) { setTunerAgc = agc; command(3, agc == 0 ? 1 : 0); setGain = Integer.MIN_VALUE; }
        if (agc == 0 && g != setGain) { setGain = g; command(4, g); }
    }

    /** Следующая ступень усиления вниз или то же значение, если ниже некуда. */
    static int lower(int g) {
        int r = g;
        for (int v : Opt.GAIN.values) if (v < g) r = v;
        return r;
    }

    private boolean guard() { return cfg.on(Opt.GUARD) && !cfg.on(Opt.TUNER_AGC); }

    /** Приводит уровни к одному усилению, чтобы их можно было сравнивать. */
    private float norm() { return cfg.on(Opt.TUNER_AGC) ? 0 : (297 - setGain) / 10f; }

    private void retune(double hz, int g) throws IOException {
        applyGain(g);
        if (cfg.get(Opt.PPM) != setPpm) { setPpm = cfg.get(Opt.PPM); command(5, setPpm); }
        command(1, Math.round(hz));
        settle();
    }

    /** Выбрасываем всё, что было принято до перестройки и лежит в буферах. */
    private void settle() throws IOException {
        long until = System.nanoTime() + cfg.get(Opt.SETTLE) * 1000000L;
        while (System.nanoTime() < until && !stop) in.readFully(trash);
    }

    static float clipped(byte[] iq) {
        int c = 0, n = 0;
        for (int i = 0; i < iq.length; i += 3, n++) if (iq[i] == 0 || iq[i] == -1) c++;
        return c / (float) n;
    }

    // ---------- сканирование ----------

    static List<double[]> plan(Band b, boolean odd, double lowest) { // {центр, от, до}
        List<double[]> r = new ArrayList<>();
        for (int i = 0; i < b.ranges.length; i += 2) {
            double lo = b.ranges[i], hi = b.ranges[i + 1];
            if (hi - lo <= 1.0e6) { r.add(new double[] {(lo + hi) / 2 + (odd ? 1.5e5 : -1.5e5), lo, hi}); continue; }
            for (double c = lo + 0.7e6 - (odd ? 0.5e6 : 0); ; c += STEP) {
                r.add(new double[] {Math.max(c, lowest), lo, hi});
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
            List<double[]> steps = plan(b, sweep % 2 == 1, radio.lo);
            float[] floors = new float[steps.size()];
            det.threshold = cfg.get(Opt.THRESHOLD);
            final int frames = cfg.get(Opt.AVERAGE);
            byte[] dwell = new byte[2 * N * frames];
            int hot = 0;
            float[] steady = new float[steps.size()]; // средняя мощность участка
            java.util.TreeMap<Integer, HopCheck> hops = new java.util.TreeMap<>();
            for (int s = 0; s < steps.size() && !stop && !changed; s++) {
                double[] st = steps.get(s);
                int g = cfg.get(Opt.GAIN);
                retune(st[0], g);
                in.readFully(dwell);
                if (clipped(dwell) > 0.01f) {
                    hot++;
                    for (int k = 0; k < 4 && guard() && clipped(dwell) > 0.01f && lower(g) != g; k++) {
                        g = lower(lower(g));
                        applyGain(g);
                        settle();
                        in.readFully(dwell);
                    }
                }
                Arrays.fill(acc, 0);
                for (int k = 0; k < frames; k++) fft.addPower(dwell, 2 * N * k, re, im, acc);
                float[] db = new float[N];
                for (int i = 0; i < N; i++) db[i] = Dsp.db(acc[i] / frames);
                float side = (db[N / 2 - 4] + db[N / 2 + 4]) / 2;
                for (int i = -3; i <= 3; i++) db[N / 2 + i] = Math.min(db[N / 2 + i], side);
                double f0 = st[0] - N / 2 * BIN;
                List<Detector.Hit> hits = det.find(db, from, to, f0, BIN);
                floors[s] = det.lastFloor;
                double all = 0;
                for (int i = from; i < to; i++) all += acc[i] / frames;
                steady[s] = Dsp.db(all / (to - from)) + norm();
                if (b.drones && cfg.on(Opt.DRONES) && st[0] < 1.0e9) hopping(hops.computeIfAbsent((int) (st[1] / 1e6), x -> new HopCheck()), f0, from, to);
                long now = System.currentTimeMillis();
                double left = f0 + from * BIN, right = f0 + to * BIN;
                for (Detector.Hit h : hits) {
                    if (h.freq < st[1] || h.freq > st[2]) continue;
                    // Обрезанный краем окна сигнал целиком виден в соседнем шаге.
                    boolean cutL = h.freq - h.bw / 2 < left + 2 * BIN && left > st[1];
                    boolean cutR = h.freq + h.bw / 2 > right - 3 * BIN && right < st[2];
                    if ((cutL || cutR) && h.bw < 6e5) continue;
                    if (skipped(cfg, h.freq)) continue;
                    h.power += norm();
                    store.add(h, now);
                }
                paint(view, b, total, db, f0, from, to);
                l.overview(view.clone(), (s + 1f) / steps.size(), sweep);
                if (!hits.isEmpty()) l.signals();
            }
            if (stop || changed) return;
            if (b.drones && cfg.on(Opt.DRONES)) { drones(steps, steady, hops); if (stop || changed) return; }
            wide(steps, floors);
            l.signals();
            identify(begun);
            if (stop || changed) return;
            l.signals();
            l.scanDone(store.summary() + (hot == 0 ? "" : "\n\nПерегрузка на " + hot + " участках из " + steps.size()
                + (guard() ? ", усиление там снижалось само" : ": уменьшите усиление или включите защиту")));
        }
    }

    static boolean skipped(Config cfg, double hz) {
        double f = hz / 1e6;
        return cfg.on(Opt.SKIP_FM) && f >= 87.5 && f <= 108
            || cfg.on(Opt.SKIP_CELL) && (f >= 791 && f < 821 || f >= 832 && f < 862 || f >= 880 && f < 960);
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

    // ---------- дроны ----------

    /** Четверть секунды смотрим участок кадрами по 2 мс: ищем короткие скачущие посылки. */
    private void hopping(HopCheck h, double f0, int from, int to) throws IOException {
        byte[] one = new byte[2 * N];
        float[] db = new float[N];
        for (int k = 0; k < 128 && !stop && !changed; k++) {
            in.readFully(one);
            Arrays.fill(acc, 0);
            fft.addPower(one, 0, re, im, acc);
            for (int i = 0; i < N; i++) db[i] = Dsp.db(acc[i]);
            h.frame(db, from, to, f0, BIN, norm());
        }
        h.gap();
    }

    private void drones(List<double[]> steps, float[] power, java.util.TreeMap<Integer, HopCheck> hops) throws IOException {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<Integer, HopCheck> e : hops.entrySet()) {
            HopCheck h = e.getValue();
            if (!h.found()) continue;
            double lo = 0, hi = 0;
            for (double[] st : steps) if ((int) (st[1] / 1e6) == e.getKey()) { lo = st[1]; hi = st[2]; }
            Analyzer.Result r = new Analyzer.Result();
            r.kind = Analyzer.Kind.HOP;
            store.special((lo + hi) / 2, hi - lo, h.power, h.snr, r, now);
            l.drone(String.format(java.util.Locale.US, "Скачущий линк в полосе %.0f–%.0f МГц: %d посылок на %d каналах%s", lo / 1e6, hi / 1e6, h.bursts, h.channelCount(),
                h.lora() ? ", ширина как у ELRS" : ""));
        }
        // Видео поднимает мощность сразу нескольких участков подряд; проверяем только такие
        double a = 0, z = 0;
        float best = -200;
        double line = 0;
        for (int i = 0, checked = 0; i <= steps.size() && !stop && !changed; i++) {
            double[] st = i < steps.size() ? steps.get(i) : null;
            double found = 0;
            if (st != null && st[0] > 1.0e9 && power[i] > localFloor(power, i) + 4 && checked < 60) {
                checked++;
                l.checking(checked, 0, st[0]);
                found = video(st[0]);
            }
            if (found > 0) {
                // Сигнал шире, чем участки, где различим такт строк: добавляем соседние поднятые
                int lo = i, hi = i;
                while (lo > 0 && steps.get(lo - 1)[1] == st[1] && power[lo - 1] > localFloor(power, lo - 1) + 4) lo--;
                while (hi + 1 < steps.size() && steps.get(hi + 1)[1] == st[1] && power[hi + 1] > localFloor(power, hi + 1) + 4) hi++;
                if (a == 0) a = steps.get(lo)[0];
                z = steps.get(hi)[0];
                line = found;
                best = Math.max(best, power[i]);
            } else if (a > 0 && (st == null || st[0] - z > 2.5 * STEP)) {
                Analyzer.Result r = new Analyzer.Result();
                r.kind = Analyzer.Kind.VIDEO;
                r.tone = line;
                double bw = z - a + STEP;
                store.special((a + z) / 2, bw, best + Dsp.db(bw / BIN), best - localFloor(power, Math.min(i, power.length - 1)), r, now);
                l.drone(String.format(java.util.Locale.US, "Аналоговое видео около %.0f МГц: FPV-дрон или беспроводная камера", (a + z) / 2e6));
                a = 0;
                best = -200;
            }
        }
    }

    private double video(double hz) throws IOException {
        int g = cfg.get(Opt.GAIN);
        retune(hz, g);
        in.readFully(block);
        while (guard() && clipped(block) > 0.01f && lower(g) != g) { applyGain(g = lower(lower(g))); settle(); in.readFully(block); }
        VideoCheck v = new VideoCheck();
        while (!stop && !changed) {
            in.readFully(block);
            double f = v.feed(block);
            if (v.ready) return f;
        }
        return 0;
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
            Passport pass = new Passport(s.freq);
            Decoders dec = new Decoders(pass::frame, cfg);
            int g = cfg.get(Opt.GAIN);
            retune(s.freq - Demod.OFFSET, g);
            in.readFully(block);
            while (guard() && clipped(block) > 0.01f && lower(g) != g) { applyGain(g = lower(lower(g))); settle(); in.readFully(block); }
            float[] sum = new float[512];
            boolean present = false;
            double bw = 0;
            Analyzer.Result last = null;
            int want = cfg.get(Opt.WINDOWS);
            for (int k = 0; vote(pass) < want && !stop && !changed; k++) {
                in.readFully(block);
                d.run(block, block.length);
                dec.feed(d);
                if (wide) pass.time.feed(d.midPower, d.midN, Demod.MID, 0); else pass.time.feed(d.nbPower, d.audioN, Demod.AUDIO, 0);
                Detector.Hit h = visible(s.freq, s.bw, 4);
                if (h != null) { present = true; bw = Math.max(bw, h.bw); }
                addZoom(sum);
                Analyzer.Result r = an.feed(d, present);
                if (r == null) continue;
                last = r;
                pass.window(r, present, bw, Lines.find(db(sum), BIN));
                Arrays.fill(sum, 0);
                present = false;
                bw = 0;
            }
            if (last == null || stop || changed) return;
            Analyzer.Result r = pass.result();
            Signal p = pass.signal();
            Frame f;
            if (!p.proto.isEmpty()) { f = new Frame(p.proto); f.category = p.decoded; f.mod = p.mod; f.code = p.code; }
            else {
                f = stream(r);
                if (f != null && f.title.startsWith("Цифровой поток")) f = null; // название протокола неизвестно
            }
            store.identified(s.id, r, f);
            l.signals();
        }
    }

    private static int vote(Passport p) { return p.vote.size(); }

    private static final int HALF = 256, MID = N / 2 + (int) (Demod.OFFSET / BIN);

    /** Копит участок ±128 кГц вокруг сигнала из последнего спектра. */
    private void addZoom(float[] sum) { for (int i = 0; i < sum.length; i++) sum[i] += acc[MID - HALF + i]; }

    private static float[] db(float[] p) { float[] r = new float[p.length]; for (int i = 0; i < r.length; i++) r[i] = Dsp.db(p[i]); return r; }

    private float[] seen = new float[N];

    /** Есть ли сигнал на настроенной частоте в последнем принятом блоке. */
    private Detector.Hit visible(double hz, double bw, int frames) {
        Arrays.fill(acc, 0);
        for (int j = 0; j < frames; j++) fft.addPower(block, j * 2 * N, re, im, acc);
        for (int i = 0; i < N; i++) seen[i] = Dsp.db(acc[i] / frames);
        near.threshold = frames >= 4 ? 7 : frames == 2 ? 10 : 13; // без усреднения шум скачет сильнее
        Detector.Hit best = null;
        for (Detector.Hit h : near.find(seen, N / 2 - 1600, N / 2 + 1600, hz - Demod.OFFSET - N / 2 * BIN, BIN))
            if (Math.abs(h.freq - hz) < Math.max(7e3, Math.max(bw, h.bw) / 2) && (best == null || h.power > best.power)) best = h;
        return best;
    }

    /** Все распознаватели разом. */
    static final class Decoders {
        private final PulseDecoder pulse;
        private final Pocsag[] pagers;
        private final VoiceInfo voice;
        private final Tones tones;

        private final Config c;

        Decoders(Frame.Out o, Config c) {
            this.c = c;
            pulse = new PulseDecoder(o);
            pagers = new Pocsag[] {new Pocsag(512, o), new Pocsag(1200, o), new Pocsag(2400, o)};
            voice = new VoiceInfo(o);
            tones = new Tones(o);
        }

        void feed(Demod d) {
            if (c.on(Opt.PULSES)) pulse.feed(d.midPower, d.midFm, d.midN);
            if (d.mode != Demod.Mode.NFM) return;
            if (c.on(Opt.PAGERS)) for (Pocsag p : pagers) p.feed(d.disc, d.audioN);
            if (c.on(Opt.DMR)) voice.feed(d.disc, d.audioN);
            if (c.on(Opt.TONES)) tones.feed(d.disc, d.audioN);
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
        int g = cfg.get(Opt.GAIN), wanted = g;
        retune(hz - Demod.OFFSET, g);
        Demod.Mode m = first, wish = m;
        final int channel = cfg.get(Opt.CHANNEL), forced = cfg.get(Opt.BAUD);
        Demod d = new Demod(m, channel);
        final Passport[] pass = {new Passport(hz)};
        Frame.Out out = f -> { pass[0].frame(f); decoded(f); };
        Decoders dec = new Decoders(out, cfg);
        VideoCheck video = new VideoCheck();
        Analyzer an = new Analyzer(m == Demod.Mode.WFM, forced);
        ToneTest test = null;
        float level = -200;
        boolean present = false;
        double width = 0;
        float[] sum = new float[512];
        Analyzer.Result before = null;
        int hot = 0, hold = 0;
        long measureEnd = 0, measureLen = 0;
        java.io.OutputStream rec = null;
        long recLeft = 0, recAll = 1;
        float recScale = 1;
        for (int k = 0; !stop && !changed; k++) {
            if (cfg.get(Opt.GAIN) != wanted) g = wanted = cfg.get(Opt.GAIN);
            applyGain(g);
            in.readFully(block);
            d.run(block, block.length);
            if (hold > 0) hold--;
            else {
                hot = d.overload > 0.01f ? hot + 1 : 0;
                if (hot >= 3 && guard() && lower(g) != g) { g = lower(g); hot = 0; hold = 15; } // ждём, пока новое усиление дойдёт
            }
            pass[0].level = level;
            pass[0].overload = d.overload > 0.01f && hold == 0;
            float now = d.level + norm();
            level = level < -190 ? now : level + 0.35f * (now - level);
            l.level(level, d.overload, cfg.on(Opt.TUNER_AGC) ? -1 : g);
            if (startTest) { startTest = false; test = new ToneTest(l); }
            if (test != null) {
                test.feed(d.audio, d.audioN);
                l.test(test.progress(), test.done ? test : null);
                if (test.done) test = null;
            } else l.audio(d.audio, d.audioN);

            java.io.OutputStream asked = recordTo;
            if (asked != null) {
                recordTo = null;
                if (rec == null) {
                    rec = asked;
                    recLeft = recAll = (long) cfg.get(Opt.RECORD) * Demod.MID;
                    double p = 1e-9;
                    for (int i = 0; i < d.midN; i++) p = Math.max(p, d.midPower[i]);
                    recScale = (float) Math.min(4000, 50 / Math.sqrt(p)); // запас вдвое от предела 8 бит
                } else asked.close();
            }
            if (rec != null) {
                int n = (int) Math.min(recLeft, d.midN);
                boolean ok = true;
                if (recStop) { recStop = false; recLeft = n; }
                try {
                    rec.write(cu8(d.midI(), d.midQ(), n, recScale));
                    recLeft -= n;
                    if (recLeft == 0) rec.close();
                } catch (IOException e) { ok = false; }
                if (recLeft == 0 || !ok) { rec = null; l.recorded(ok ? 100 : -1); }
                else if (k % 10 == 0) l.recorded((int) Math.min(99, 100 - recLeft * 100 / recAll));
            }

            dec.feed(d);
            flushPending();
            if (d.mode == Demod.Mode.WFM) pass[0].time.feed(d.midPower, d.midN, Demod.MID, norm());
            else pass[0].time.feed(d.nbPower, d.audioN, Demod.AUDIO, norm());
            if (hz > 1e9 && cfg.on(Opt.DRONES)) { double line = video.feed(block); if (video.ready) pass[0].video(line); }
            if (k % 3 == 0) {
                Detector.Hit h = visible(hz, 0, cfg.get(Opt.SMOOTH));
                if (h != null) { present = true; width = Math.max(width, h.bw); pass[0].offset = h.freq - hz; pass[0].snr = h.snr; }
                addZoom(sum);
                l.scatter(points(d), hertz(d));
                l.zoom(Arrays.copyOfRange(seen, MID - HALF, MID + HALF), hz, 2 * HALF * BIN);
            }
            int ask = measureFor;
            if (ask > 0) {
                measureFor = 0;
                measureLen = ask * 1000L;
                measureEnd = System.currentTimeMillis() + measureLen;
                pass[0] = new Passport(hz);
            }
            Analyzer.Result r = an.feed(d, present);
            if (r == null) continue;
            if (hold == 0) pass[0].window(r, present, width, Lines.find(db(sum), BIN));
            Arrays.fill(sum, 0);
            Frame report = pass[0].report();
            if (measureEnd > 0) {
                long left = measureEnd - System.currentTimeMillis();
                l.measured((int) Math.max(0, Math.min(99, 100 - left * 100 / measureLen)), left <= 0 ? report : null);
                if (left <= 0) measureEnd = 0;
            }
            l.passport(report, m);
            store.refine(pass[0].signal());
            boolean sure = before != null && Vote.same(before, r) && pass[0].result().kind == r.kind;
            before = r;
            if (sure && cfg.on(Opt.STREAM)) { Frame f = stream(r); if (f != null) decoded(f); }
            if (auto && test == null) {
                Demod.Mode want = m;
                if (r.kind != Analyzer.Kind.SILENT && r.kind != Analyzer.Kind.CARRIER && r.kind != Analyzer.Kind.OTHER)
                    want = r.kind == Analyzer.Kind.AM ? Demod.Mode.AM : Band.suggestMode(hz, width) == Demod.Mode.WFM ? Demod.Mode.WFM : Demod.Mode.NFM;
                if (want != m && want == wish) { // два одинаковых вывода подряд
                    m = want;
                    d = new Demod(m, channel);
                    dec = new Decoders(out, cfg);
                    an = new Analyzer(m == Demod.Mode.WFM, forced);
                    if (measureEnd == 0) pass[0] = new Passport(hz);
                }
                wish = want;
            }
            present = false;
            width = 0;
        }
        if (test != null) { l.tone(false); l.test(-1, null); }
        if (rec != null) { try { rec.close(); } catch (IOException ignored) { } l.recorded(-1); }
        if (measureEnd > 0) l.measured(-1, null);
    }

    static float[] points(Demod d) {
        boolean w = d.mode == Demod.Mode.WFM;
        float[] i = w ? d.midI() : d.narrowI(), q = w ? d.midQ() : d.narrowQ();
        int n = Math.min(w ? d.midN : d.audioN, 600);
        float top = 1e-9f;
        float[] r = new float[2 * n];
        for (int k = 0; k < n; k++) { r[2 * k] = i[k]; r[2 * k + 1] = q[k]; top = Math.max(top, i[k] * i[k] + q[k] * q[k]); }
        top = (float) Math.sqrt(top);
        for (int k = 0; k < r.length; k++) r[k] /= top;
        return r;
    }

    static float[] hertz(Demod d) {
        boolean w = d.mode == Demod.Mode.WFM;
        float[] f = Arrays.copyOf(w ? d.midFm : d.nbFm, Math.min(w ? d.midN : d.audioN, 600));
        for (int k = 0; k < f.length; k++) f[k] *= w ? Demod.MID : Demod.AUDIO;
        return f;
    }

    static byte[] cu8(float[] i, float[] q, int n, float scale) {
        byte[] b = new byte[2 * n];
        for (int k = 0; k < n; k++) {
            b[2 * k] = (byte) Math.max(0, Math.min(255, Math.round(i[k] * scale + 127.4f)));
            b[2 * k + 1] = (byte) Math.max(0, Math.min(255, Math.round(q[k] * scale + 127.4f)));
        }
        return b;
    }

    private Frame pending;
    private long pendingAt;

    /** Посылка так и не повторилась: показываем с оговоркой. */
    private void flushPending() {
        if (pending == null || System.currentTimeMillis() - pendingAt < 1500) return;
        Frame f = pending;
        pending = null;
        f.field("проверка", "принято один раз, возможна ошибка");
        l.decoded(f);
    }

    private void decoded(Frame f) {
        long now = System.currentTimeMillis();
        boolean strict = cfg.on(Opt.CONFIRM);
        if (f.stream) {
            if (strict || now - lastStream < 3000 || now - lastKnown < 10000) return; // протокол известен: сырой поток не нужен
            lastStream = now;
        } else {
            lastKnown = now;
            Long at = recent.get(f.key());
            recent.put(f.key(), now);
            if (recent.size() > 64) recent.remove(recent.keySet().iterator().next());
            boolean counted = false;
            for (String[] x : f.fields) counted |= x[0].equals("повторов в посылке") || x[0].equals("контрольная сумма");
            if (f.category == Group.REMOTE && !counted && at == null) { // пульты повторяют посылку: ждём совпадения
                if (!strict) { pending = f; pendingAt = now; }
                return;
            }
            if (pending != null && pending.key().equals(f.key())) { pending = null; f.field("проверка", "принято одинаково несколько раз"); at = null; }
            if (strict && at == null && !counted && f.category != Group.REMOTE) return;
            if (at != null && now - at < 2500) return; // повтор той же посылки
        }
        l.decoded(f);
    }
}
