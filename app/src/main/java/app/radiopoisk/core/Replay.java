package app.radiopoisk.core;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Воспроизводит запись IQ (256 тыс. отсчётов в секунду) с тем же разбором, что и живой приём. */
public final class Replay extends Runner {
    private static final int BLOCK = Demod.MID / 50, F = 512; // 20 мс
    private final Engine.Listener l;
    private final Config cfg;
    private final File file;
    private final double freq;
    private volatile Demod.Mode mode;

    public Replay(Engine.Listener l, Config cfg, File file) {
        this.l = l; this.cfg = cfg; this.file = file;
        freq = frequency(file.getName());
        mode = Band.suggestMode(freq, 0);
    }

    /** Имя вида iq_173.4148M_256k_….cu8 */
    public static double frequency(String name) {
        Matcher m = Pattern.compile("_(\\d+\\.\\d+)M_").matcher(name);
        return m.find() ? Double.parseDouble(m.group(1)) * 1e6 : 0;
    }

    @Override public boolean listens() { return true; }
    @Override public void scan(Band b) { }
    @Override public void tune(double hz, Demod.Mode m) { mode = m; }
    @Override public void tuneAuto(double hz, double bw) { mode = Band.suggestMode(freq, bw); }
    @Override public void measure() { }
    @Override public void restart() { }
    @Override public void close() { stop = true; }

    @Override public void run() {
        l.status("Воспроизведение записи", true);
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new FileInputStream(file), 1 << 16))) {
            byte[] b = new byte[2 * BLOCK];
            Fft fft = new Fft(F);
            float[] re = new float[F], im = new float[F], acc = new float[F], sum = new float[F];
            Demod d = null;
            Engine.Decoders dec = null;
            Analyzer an = null;
            Passport pass = new Passport(freq);
            long start = System.nanoTime();
            float level = -200;
            for (long k = 0; !stop; k++) {
                try { in.readFully(b); } catch (EOFException e) { break; }
                if (d == null || d.mode != mode) {
                    d = new Demod(mode, cfg.get(Opt.CHANNEL));
                    pass = new Passport(freq);
                    final Passport p = pass;
                    dec = new Engine.Decoders(f -> { p.frame(f); l.decoded(f); }, cfg);
                    an = new Analyzer(mode == Demod.Mode.WFM, cfg.get(Opt.BAUD));
                }
                d.runMid(b, b.length);
                level = level < -190 ? d.level : level + 0.35f * (d.level - level);
                pass.level = level;
                l.level(level, 0, -1);
                l.audio(d.audio, d.audioN);
                dec.feed(d);
                if (d.mode == Demod.Mode.WFM) pass.time.feed(d.midPower, d.midN, Demod.MID, 0);
                else pass.time.feed(d.nbPower, d.audioN, Demod.AUDIO, 0);
                Arrays.fill(acc, 0);
                for (int j = 0; j < 8; j++) fft.addPower(b, j * 2 * F, re, im, acc);
                for (int i = 0; i < F; i++) sum[i] += acc[i];
                if (k % 3 == 0) {
                    float[] db = new float[F];
                    for (int i = 0; i < F; i++) db[i] = Dsp.db(acc[i] / 8);
                    l.scatter(Engine.points(d), Engine.hertz(d));
                    l.zoom(db, freq, Demod.MID);
                }
                float[] sd = new float[F];
                for (int i = 0; i < F; i++) sd[i] = Dsp.db(sum[i]);
                float[] s = Arrays.copyOf(sd, F);
                Arrays.sort(s);
                float peak = -200;
                for (int i = F / 2 - 16; i <= F / 2 + 16; i++) peak = Math.max(peak, sd[i]);
                pass.snr = peak - s[F / 4];
                Analyzer.Result r = an.feed(d, pass.snr > 6);
                if (r != null) {
                    int w = 0;
                    for (int i = 0; i < F; i++) if (sd[i] > s[F / 4] + 8 && sd[i] > peak - 30) w++;
                    pass.window(r, pass.snr > 6, w * 500.0, Lines.find(sd, 500));
                    Arrays.fill(sum, 0);
                    l.passport(pass.report(), d.mode);
                    Frame f = cfg.on(Opt.STREAM) ? Engine.stream(r) : null;
                    if (f != null) l.decoded(f);
                }
                long wait = start + (k + 1) * 20000000L - System.nanoTime();
                if (wait > 0) Thread.sleep(wait / 1000000);
            }
            l.status(stop ? "Остановлено" : "Запись закончилась", false);
        } catch (IOException e) {
            l.status("Не удалось прочитать запись: " + e.getMessage(), false);
        } catch (InterruptedException e) {
            l.status("Остановлено", false);
        }
    }
}
