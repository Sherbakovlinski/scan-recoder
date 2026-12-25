package app.radiopoisk;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.Locale;

/** Слева созвездие I/Q, справа распределение частоты: у 2-FSK видны два горба, у 4-FSK четыре. */
final class ScatterView extends View {
    private static final int KEEP = 6, BINS = 80;
    private final float[][] iq = new float[KEEP][];
    private int at;
    private final float[] hist = new float[BINS];
    private float span = 3000;
    private final Paint dot = new Paint(), grid = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    ScatterView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        dot.setColor(0xB04CE04C);
        dot.setStrokeWidth(2 * d);
        grid.setColor(0xFF22344D);
        grid.setStrokeWidth(d);
        text.setColor(Ui.MUTED);
        text.setTextSize(11 * d);
        setBackgroundColor(0xFF030810);
    }

    void reset() { for (int i = 0; i < KEEP; i++) iq[i] = null; java.util.Arrays.fill(hist, 0); invalidate(); }

    void set(float[] points, float[] hz) {
        iq[at = (at + 1) % KEEP] = points;
        float[] s = hz.clone();
        java.util.Arrays.sort(s);
        if (s.length > 20) {
            float w = Math.max(Math.abs(s[s.length / 20]), Math.abs(s[s.length - 1 - s.length / 20])) * 1.8f;
            float next = Math.max(500, w);
            if (next > span * 1.5f || next < span / 2) { span = next; java.util.Arrays.fill(hist, 0); }
        }
        for (int i = 0; i < BINS; i++) hist[i] *= 0.92f;
        for (float f : hz) { int b = (int) ((f / span + 1) / 2 * BINS); if (b >= 0 && b < BINS) hist[b]++; }
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), side = Math.min(w * 0.48f, h), cx = side / 2, cy = h / 2, ts = text.getTextSize();
        c.drawLine(0, cy, side, cy, grid);
        c.drawLine(cx, 0, cx, h, grid);
        c.drawText("Q", cx + 4 * d, ts, text);
        c.drawText("I", side - 10 * d, cy - 4 * d, text);
        for (float[] p : iq) if (p != null) for (int i = 0; i + 1 < p.length; i += 2) c.drawPoint(cx + p[i] * side * 0.45f, cy - p[i + 1] * side * 0.45f, dot);
        float left = side + 14 * d, bw = (w - left - 6 * d) / BINS, base = h - ts * 1.6f, top = 0;
        for (float v : hist) top = Math.max(top, v);
        for (int i = 0; i < BINS && top > 0; i++) c.drawRect(left + i * bw, base - hist[i] / top * (base - ts * 1.6f), left + (i + 0.8f) * bw, base, dot);
        c.drawText("Частота внутри канала", left, ts, text);
        c.drawText(String.format(Locale.US, "−%.1f", span / 1000), left, h - ts * 0.4f, text);
        String r = String.format(Locale.US, "+%.1f кГц", span / 1000);
        c.drawText(r, w - text.measureText(r) - 6 * d, h - ts * 0.4f, text);
    }
}
