package app.radiopoisk.core;

import java.util.Arrays;

/**
 * Проверка на микрофон: телефон прерывисто пищит, а мы смотрим, появляется ли
 * этот писк в эфире в такт. Если да, передатчик слышит комнату.
 */
public final class ToneTest {
    public static final double TONE = 1870;
    public static final int PAIRS = 6, PHASE = Demod.AUDIO * 9 / 10, IGNORE = Demod.AUDIO * 45 / 100, BLOCK = 1600;

    public interface Speaker { void tone(boolean on); }

    private final Speaker speaker;
    private final float[] buf = new float[BLOCK];
    private int have, t, step = -1;
    private final float[] vals = new float[PHASE / BLOCK + 2];
    private int nv;
    private final float[] result = new float[PAIRS * 2];
    public boolean done, confirmed;
    public float diff;

    public ToneTest(Speaker speaker) { this.speaker = speaker; }

    public int progress() { return done ? 100 : Math.max(0, step) * 100 / (PAIRS * 2); }

    public void feed(float[] audio, int n) {
        for (int i = 0; i < n && !done; i++) {
            if (step < 0) { step = 0; speaker.tone(false); }
            if (t++ >= IGNORE) {
                buf[have++] = audio[i];
                if (have == BLOCK) { vals[nv++] = measure(); have = 0; }
            }
            if (t >= PHASE) {
                Arrays.sort(vals, 0, nv);
                result[step] = vals[nv / 2];
                nv = have = t = 0;
                step++;
                speaker.tone(step < PAIRS * 2 && step % 2 == 1);
                if (step == PAIRS * 2) finish();
            }
        }
    }

    private float measure() {
        double g = Dsp.goertzel(buf, BLOCK, TONE, Demod.AUDIO), o = 0;
        for (double d : new double[] {-240, -160, 160, 240}) o += Dsp.goertzel(buf, BLOCK, TONE + d, Demod.AUDIO) / 4;
        return Dsp.db(g + 1e-9) - Dsp.db(o + 1e-9);
    }

    private void finish() {
        int good = 0;
        float s = 0;
        for (int i = 0; i < PAIRS; i++) {
            float d = result[2 * i + 1] - result[2 * i];
            s += d;
            if (d > 6) good++;
        }
        diff = s / PAIRS;
        confirmed = good >= PAIRS - 1 && diff > 9;
        done = true;
    }
}
