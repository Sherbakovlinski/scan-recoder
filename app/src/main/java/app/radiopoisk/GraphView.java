package app.radiopoisk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;

/** График спектра, под ним при необходимости водопад. */
public final class GraphView extends View {
    public interface Tap { void at(float x); }

    private static final int ROWS = 160;
    private final boolean waterfall;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint soft = new Paint(Paint.FILTER_BITMAP_FLAG);
    private float[] data, pts;
    private float lo = -100, hi = -40, progress = -1;
    private String left = "", right = "";
    private Bitmap bmp;
    private int[] row;
    private int head;
    private Tap tap;

    public GraphView(Context c, boolean waterfall) {
        super(c);
        this.waterfall = waterfall;
        float d = getResources().getDisplayMetrics().density;
        line.setColor(Ui.ACCENT);
        line.setStrokeWidth(1.3f * d);
        grid.setColor(0xFF2A333C);
        grid.setStrokeWidth(d);
        text.setColor(Ui.MUTED);
        text.setTextSize(11 * d);
        setBackgroundColor(0xFF0B0F13);
    }

    public void onTap(Tap t) { tap = t; }

    public void labels(String l, String r) { left = l; right = r; invalidate(); }

    public void reset() { data = null; bmp = null; invalidate(); }

    public void set(float[] db, float progress) {
        data = db;
        this.progress = progress;
        float[] s = db.clone();
        Arrays.sort(s);
        int first = 0;
        while (first < s.length - 1 && s[first] <= -119) first++; // ещё не просмотренные участки
        float floor = s[first + (s.length - first) / 4], top = s[s.length - 1];
        lo += 0.2f * (floor - 6 - lo);
        hi += 0.2f * (Math.max(top + 5, floor + 30) - hi);
        if (waterfall) {
            if (bmp == null || bmp.getWidth() != db.length) {
                bmp = Bitmap.createBitmap(db.length, ROWS, Bitmap.Config.ARGB_8888);
                row = new int[db.length];
                head = 0;
            }
            head = (head + ROWS - 1) % ROWS;
            for (int i = 0; i < row.length; i++) row[i] = color((db[i] - lo) / (hi - lo));
            bmp.setPixels(row, 0, row.length, 0, head, row.length, 1);
        }
        invalidate();
    }

    private static int color(float v) {
        v = Math.max(0, Math.min(1, v));
        int r = (int) (255 * Math.min(1, Math.max(0, v * 2.2f - 0.9f)));
        int g = (int) (255 * Math.min(1, Math.max(0, v * 1.5f - 0.25f)));
        int b = (int) (255 * Math.min(1, 0.12f + v * 0.9f) * (v > 0.7f ? 1 - (v - 0.7f) * 1.5f : 1));
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float ts = text.getTextSize();
        float gh = waterfall ? h * 0.45f : h - ts * 1.6f;
        for (int i = 1; i < 4; i++) c.drawLine(0, gh * i / 4, w, gh * i / 4, grid);
        if (waterfall) c.drawLine(w / 2f, 0, w / 2f, gh, grid);
        float[] d = data;
        if (d != null && w > 0) {
            int n = d.length;
            if (pts == null || pts.length != (n - 1) * 4) pts = new float[(n - 1) * 4];
            float px = 0, py = y(d[0], gh);
            for (int i = 1; i < n; i++) {
                float x = (float) w * i / (n - 1), y = y(d[i], gh);
                int k = (i - 1) * 4;
                pts[k] = px; pts[k + 1] = py; pts[k + 2] = x; pts[k + 3] = y;
                px = x; py = y;
            }
            c.drawLines(pts, line);
        }
        if (progress >= 0 && !waterfall) c.drawLine(w * progress, 0, w * progress, gh, text);
        if (waterfall && bmp != null) {
            float top = gh + ts * 1.6f, k = (h - top) / ROWS;
            int a = ROWS - head;
            c.drawBitmap(bmp, new Rect(0, head, bmp.getWidth(), ROWS), new Rect(0, (int) top, w, (int) (top + a * k)), soft);
            if (head > 0) c.drawBitmap(bmp, new Rect(0, 0, bmp.getWidth(), head), new Rect(0, (int) (top + a * k), w, h), soft);
        }
        text.setTextAlign(Paint.Align.LEFT);
        c.drawText(left, ts * 0.5f, gh + ts * 1.2f, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(right, w - ts * 0.5f, gh + ts * 1.2f, text);
    }

    private float y(float v, float h) { return h - Math.max(0, Math.min(1, (v - lo) / (hi - lo))) * h; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (tap == null) return super.onTouchEvent(e);
        if (e.getAction() == MotionEvent.ACTION_UP) { performClick(); tap.at(Math.max(0, Math.min(1, e.getX() / getWidth()))); }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }
}
