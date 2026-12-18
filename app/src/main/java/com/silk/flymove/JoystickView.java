package com.silk.flymove;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** 원형 조이스틱. 위쪽 = 북쪽, 오른쪽 = 동쪽. x,y는 -1..1 */
public class JoystickView extends View {

    public interface Listener {
        void onMove(float x, float y);
    }

    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int sizePx;
    private float kx, ky;
    private Listener listener;

    public JoystickView(Context c, int sizePx) {
        super(c);
        this.sizePx = sizePx;
        base.setColor(0x66FFFFFF);
        ring.setColor(0xAA1E88E5);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(sizePx * 0.03f);
        knob.setColor(0xEE1E88E5);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(sizePx, sizePx);
    }

    private float radius() {
        return Math.min(getWidth(), getHeight()) / 2f - sizePx * 0.03f;
    }

    private float knobRadius() {
        return radius() * 0.38f;
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = radius();
        c.drawCircle(cx, cy, r, base);
        c.drawCircle(cx, cy, r, ring);
        float max = r - knobRadius();
        c.drawCircle(cx + kx * max, cy + ky * max, knobRadius(), knob);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                float max = radius() - knobRadius();
                float dx = e.getX() - cx, dy = e.getY() - cy;
                float d = (float) Math.hypot(dx, dy);
                if (d > max) {
                    dx = dx / d * max;
                    dy = dy / d * max;
                }
                kx = dx / max;
                ky = dy / max;
                if (listener != null) listener.onMove(kx, -ky);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                kx = 0;
                ky = 0;
                if (listener != null) listener.onMove(0, 0);
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
