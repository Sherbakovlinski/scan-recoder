package app.radiopoisk;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Простые линейные значки, рисуются в поле 24×24. */
final class Glyph extends View {
    static final int SCAN = 0, RADIO = 1, BARS = 2, DECODE = 3, REC = 4, MORE = 5, STAR = 6, STAR_ON = 7;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int kind;

    Glyph(Context c, int kind, int color) {
        super(c);
        this.kind = kind;
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    void set(int kind, int color) { this.kind = kind; p.setColor(color); invalidate(); }

    @Override protected void onDraw(Canvas c) {
        float k = Math.min(getWidth(), getHeight()) / 24f;
        c.translate((getWidth() - 24 * k) / 2, (getHeight() - 24 * k) / 2);
        c.scale(k, k);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f);
        switch (kind) {
            case SCAN:
                c.drawCircle(12, 12, 9, p); c.drawCircle(12, 12, 4.5f, p); c.drawLine(12, 12, 18.4f, 5.6f, p);
                break;
            case RADIO:
                c.drawLine(12, 10, 7.5f, 21, p); c.drawLine(12, 10, 16.5f, 21, p); c.drawLine(9.3f, 17, 14.7f, 17, p);
                c.drawArc(new RectF(7.5f, 4, 16.5f, 13), 150, 60, false, p); c.drawArc(new RectF(7.5f, 4, 16.5f, 13), -30, 60, false, p);
                c.drawArc(new RectF(3.5f, 0, 20.5f, 17), 150, 60, false, p); c.drawArc(new RectF(3.5f, 0, 20.5f, 17), -30, 60, false, p);
                break;
            case BARS:
                float[] h = {8, 14, 5, 18, 11};
                for (int i = 0; i < 5; i++) c.drawLine(4 + 4 * i, 20, 4 + 4 * i, 20 - h[i], p);
                break;
            case DECODE:
                c.drawLines(new float[] {3, 16, 3, 8, 3, 8, 8, 8, 8, 8, 8, 16, 8, 16, 12, 16, 12, 16, 12, 8, 12, 8, 17, 8, 17, 8, 17, 16, 17, 16, 21, 16}, p);
                break;
            case REC:
                c.drawCircle(12, 12, 9, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 4.5f, p);
                break;
            case MORE:
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 3; i++) c.drawCircle(5 + 7 * i, 12, 2, p);
                break;
            default:
                android.graphics.Path s = new android.graphics.Path();
                for (int i = 0; i < 10; i++) {
                    double a = Math.PI * i / 5 - Math.PI / 2, r = i % 2 == 0 ? 9.5 : 4.2;
                    float x = (float) (12 + r * Math.cos(a)), y = (float) (12.5 + r * Math.sin(a));
                    if (i == 0) s.moveTo(x, y); else s.lineTo(x, y);
                }
                s.close();
                if (kind == STAR_ON) p.setStyle(Paint.Style.FILL_AND_STROKE);
                c.drawPath(s, p);
        }
    }
}
