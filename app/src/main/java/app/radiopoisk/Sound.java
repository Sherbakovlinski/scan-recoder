package app.radiopoisk;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import app.radiopoisk.core.Demod;
import app.radiopoisk.core.ToneTest;

/** Звук эфира, щелчки приближения и писк для проверки микрофона. */
final class Sound {
    static final int OFF = 0, LISTEN = 1, NEAR = 2;
    volatile int mode = LISTEN;
    volatile float squelch = -200, volume = 0.7f;
    private volatile float level = -200;
    private final AudioTrack live = track(AudioTrack.MODE_STREAM, Demod.AUDIO / 3);
    private final AudioTrack beep = track(AudioTrack.MODE_STATIC, Demod.AUDIO);
    private float[] tmp = new float[0];
    private long clock;
    private double nextClick;
    private boolean beeping;

    Sound() {
        float[] t = new float[Demod.AUDIO];
        for (int i = 0; i < t.length; i++) t[i] = (float) (0.7 * Math.sin(2 * Math.PI * ToneTest.TONE * i / Demod.AUDIO));
        beep.write(t, 0, t.length, AudioTrack.WRITE_BLOCKING);
        beep.setLoopPoints(0, t.length, -1);
        live.play();
    }

    private static AudioTrack track(int mode, int frames) {
        int min = AudioTrack.getMinBufferSize(Demod.AUDIO, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        return new AudioTrack(
            new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            new AudioFormat.Builder().setSampleRate(Demod.AUDIO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            mode == AudioTrack.MODE_STATIC ? frames * 4 : Math.max(min, frames * 4), mode, 0);
    }

    void level(float db) { level = db; }

    void play(float[] x, int n) {
        if (mode == OFF) return;
        if (tmp.length < n) tmp = new float[n];
        if (mode == LISTEN) {
            float g = level < squelch ? 0 : volume * 1.4f;
            for (int i = 0; i < n; i++) tmp[i] = Math.max(-1, Math.min(1, x[i] * g));
        } else {
            // Чем сильнее сигнал, тем чаще щелчки: от одного до двадцати в секунду.
            double rate = Math.max(1, Math.min(20, 1 + (level + 70) / 65 * 19));
            for (int i = 0; i < n; i++, clock++) {
                if (clock >= nextClick) nextClick = clock + Demod.AUDIO / rate;
                double since = clock - (nextClick - Demod.AUDIO / rate);
                tmp[i] = since < 500 ? (float) (volume * Math.sin(2 * Math.PI * 1100 * since / Demod.AUDIO) * (1 - since / 500)) : 0;
            }
        }
        // Без ожидания: если звук не успевает, приём важнее.
        live.write(tmp, 0, n, AudioTrack.WRITE_NON_BLOCKING);
    }

    synchronized void tone(boolean on) {
        if (on == beeping) return;
        beeping = on;
        if (on) beep.play(); else beep.pause();
    }

    synchronized void release() { live.release(); beep.release(); beeping = false; }
}
