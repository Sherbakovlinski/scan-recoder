package app.radiopoisk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;
import java.util.Locale;

/** Спектр со шкалой уровня, под ним при необходимости водопад. */
final class GraphView extends View {
    interface Tap { void at(float x); }

    private static final int ROWS = 180;
    static volatile int palette;
    static volatile boolean gridOn = true;

    private final float split; // доля высоты под спектр; 1 = без водопада
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(), grid = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG), box = new Paint(Paint.ANTI_ALIAS_FLAG), soft = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path(), area = new Path();
    private final float d;
    private float[] data;
    private float lo = -100, hi = -40, progress = -1, peak = -200;
    private boolean scaled;
    private String[] labels = {};
    private String unit = "дБ";
    private Bitmap bmp;
    private int[] row;
    private int head;
    private Tap tap;

    GraphView(Context c, float split) {
        super(c);
        this.split = split;
        d = getResources().getDisplayMetrics().density;
        line.setColor(Ui.CYAN);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.3f * d);
        fill.setColor(0x4D1477E6);
        grid.setColor(0xFF17263A);
        grid.setStrokeWidth(d);
        text.setColor(Ui.MUTED);
        text.setTextSize(11 * d);
        mark.setColor(0xFFFF4D4D);
        mark.setStrokeWidth(1.4f * d);
        setBackgroundColor(0xFF030810);
    }

    void onTap(Tap t) { tap = t; }
    void labels(String... l) { labels = l; invalidate(); }
    void unit(String u) { unit = u; }
    void reset() { data = null; bmp = null; scaled = false; peak = -200; progress = -1; invalidate(); }

    void set(float[] db, float progress) {
        data = db;
        this.progress = progress;
        float[] s = db.clone();
        Arrays.sort(s);
        int first = 0;
        while (first < s.length - 1 && s[first] <= -119.5f) first++; // ещё не просмотренные участки
        float floor = s[first + (s.length - first) / 4], top = s[s.length - 1];
        float a = floor - 8, b = Math.max(top + 6, floor + 34);
        if (scaled) { lo += 0.2f * (a - lo); hi += 0.2f * (b - hi); } else { lo = a; hi = b; scaled = true; }
        peak = -200;
        for (int i = db.length * 47 / 100; i <= db.length * 53 / 100; i++) peak = Math.max(peak, db[i]);
        if (split < 1) {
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

    private static final int[][] RAINBOW = {{0, 0, 70}, {0, 20, 190}, {0, 170, 230}, {30, 220, 70}, {250, 235, 30}, {240, 30, 20}};
    private static final int[][] BLUES = {{2, 6, 20}, {8, 40, 100}, {20, 110, 200}, {60, 200, 245}, {240, 250, 255}};
    private static final int[][] GREYS = {{0, 0, 0}, {255, 255, 255}};

    private static int color(float v) {
        int[][] p = palette == 1 ? BLUES : palette == 2 ? GREYS : RAINBOW;
        float x = Math.max(0, Math.min(0.9999f, v)) * (p.length - 1);
        int i = (int) x;
        float f = x - i;
        int c = 0xFF;
        for (int k = 0; k < 3; k++) c = c << 8 | (int) (p[i][k] + (p[i + 1][k] - p[i][k]) * f);
        return c;
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float ts = text.getTextSize(), left = ts * 3f, foot = ts * 1.7f, gh = split < 1 ? h * split - foot : h - foot;
        text.setTextAlign(Paint.Align.RIGHT);
        float stepDb = hi - lo > 70 ? 20 : 10;
        for (float v = (float) Math.ceil(lo / stepDb) * stepDb; v < hi; v += stepDb) {
            float y = y(v, gh);
            if (gridOn) c.drawLine(left, y, w, y, grid);
            if (y > ts * 1.8f && y < gh - 2) c.drawText(String.valueOf(Math.round(v)), left - ts * 0.3f, y + ts * 0.35f, text);
        }
        c.drawText(unit, left - ts * 0.3f, ts * 1.1f, text);
        if (gridOn) for (int i = 1; i < 6; i++) c.drawLine(left + (w - left) * i / 6, 0, left + (w - left) * i / 6, gh, grid);
        float[] db = data;
        if (db != null) {
            path.rewind();
            for (int i = 0; i < db.length; i++) {
                float x = left + (w - left) * i / (db.length - 1), y = y(db[i], gh);
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            area.set(path);
            area.lineTo(w, gh);
            area.lineTo(left, gh);
            area.close();
            c.drawPath(area, fill);
            c.drawPath(path, line);
        }
        if (split < 1) {
            c.drawLine((left + w) / 2, 0, (left + w) / 2, gh, mark);
            if (peak > -199) {
                String s = String.format(Locale.US, "%.1f %s", peak, unit);
                text.setTextSize(13 * d);
                float tw = text.measureText(s);
                RectF r = new RectF(w - tw - 22 * d, 6 * d, w - 6 * d, 30 * d);
                box.setStyle(Paint.Style.FILL);
                box.setColor(0xE60E1826);
                c.drawRoundRect(r, 6 * d, 6 * d, box);
                box.setStyle(Paint.Style.STROKE);
                box.setStrokeWidth(d);
                box.setColor(Ui.CYAN);
                c.drawRoundRect(r, 6 * d, 6 * d, box);
                text.setColor(Ui.INK);
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(s, r.centerX(), r.centerY() + 4.6f * d, text);
                text.setColor(Ui.MUTED);
                text.setTextSize(ts);
            }
        } else if (progress >= 0 && progress < 1) c.drawLine(left + (w - left) * progress, 0, left + (w - left) * progress, gh, mark);
        for (int i = 0; i < labels.length; i++) {
            text.setTextAlign(i == 0 ? Paint.Align.LEFT : i == labels.length - 1 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            c.drawText(labels[i], left + (w - left) * i / Math.max(1, labels.length - 1), gh + ts * 1.25f, text);
        }
        if (split < 1 && bmp != null) {
            float top = gh + foot, k = (h - top) / ROWS;
            int a = ROWS - head;
            c.drawBitmap(bmp, new Rect(0, head, bmp.getWidth(), ROWS), new RectF(left, top, w, top + a * k), soft);
            if (head > 0) c.drawBitmap(bmp, new Rect(0, 0, bmp.getWidth(), head), new RectF(left, top + a * k, w, h), soft);
        }
    }

    private float y(float v, float h) { return h - Math.max(0, Math.min(1, (v - lo) / (hi - lo))) * h; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (tap == null) return super.onTouchEvent(e);
        if (e.getAction() == MotionEvent.ACTION_UP) {
            performClick();
            float left = text.getTextSize() * 3;
            tap.at(Math.max(0, Math.min(1, (e.getX() - left) / (getWidth() - left))));
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }
}
