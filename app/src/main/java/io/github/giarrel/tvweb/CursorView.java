package io.github.giarrel.tvweb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/** Mauszeiger für das Steuerkreuz. Am Bildschirmrand scrollt die Seite. */
final class CursorView extends View implements Choreographer.FrameCallback {
    private static final long HIDE_AFTER_MS = 4000;
    private static final float START_SPEED = 350, MAX_SPEED = 1600, ACCELERATION = 2200; // dp/s

    private final View target;
    private final float dp = getResources().getDisplayMetrics().density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final Runnable hide = () -> setAlpha(0);

    private float x = -1, y = -1, speed;
    private boolean left, right, up, down, running;
    private long lastFrame, pressedAt;

    CursorView(Context c, View target) {
        super(c);
        this.target = target;
        fill.setColor(0xFFFFFFFF);
        outline.setColor(0xFF101418);
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(2 * dp);
        outline.setStrokeJoin(Paint.Join.ROUND);
        float[][] points = {{0, 18}, {4.5f, 14}, {7.5f, 20.5f}, {10.5f, 19}, {7.5f, 12.8f}, {13, 12.8f}};
        arrow.moveTo(0, 0);
        for (float[] p : points) arrow.lineTo(p[0] * dp, p[1] * dp);
        arrow.close();
        setAlpha(0);
    }

    /** Gibt true zurück, wenn die Taste zum Zeiger gehört. */
    boolean handleKey(KeyEvent e) {
        boolean pressed = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: left = pressed; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: right = pressed; break;
            case KeyEvent.KEYCODE_DPAD_UP: up = pressed; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: down = pressed; break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                show();
                if (pressed && e.getRepeatCount() == 0) touch(MotionEvent.ACTION_DOWN);
                else if (!pressed) touch(MotionEvent.ACTION_UP);
                return true;
            default: return false;
        }
        show();
        if (!running && (left || right || up || down)) {
            running = true;
            speed = START_SPEED;
            lastFrame = 0;
            Choreographer.getInstance().postFrameCallback(this);
        }
        return true;
    }

    /** Beim Verlassen der App kommt das Loslassen der Taste nicht mehr an. */
    void release() {
        left = right = up = down = false;
        if (pressedAt != 0) touch(MotionEvent.ACTION_CANCEL);
        removeCallbacks(hide);
        setAlpha(0);
    }

    @Override
    public void doFrame(long nanos) {
        if (!(left || right || up || down)) {
            running = false;
            return;
        }
        float dt = lastFrame == 0 ? 1 / 60f : Math.min((nanos - lastFrame) / 1e9f, 0.05f);
        lastFrame = nanos;
        speed = Math.min(MAX_SPEED, speed + ACCELERATION * dt);
        float step = speed * dp * dt;
        float dx = (right ? step : 0) - (left ? step : 0);
        float dy = (down ? step : 0) - (up ? step : 0);
        float nx = x + dx, ny = y + dy;
        x = Math.max(0, Math.min(getWidth() - 1, nx));
        y = Math.max(0, Math.min(getHeight() - 1, ny));
        if (pressedAt != 0) touch(MotionEvent.ACTION_MOVE);
        else if (nx != x || ny != y) mouse(MotionEvent.ACTION_SCROLL, nx - x, ny - y);
        else mouse(MotionEvent.ACTION_HOVER_MOVE, 0, 0);
        show();
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void show() {
        if (getWidth() == 0) return;
        if (x < 0) {
            x = getWidth() / 2f;
            y = getHeight() / 2f;
        }
        setAlpha(1);
        invalidate();
        removeCallbacks(hide);
        postDelayed(hide, HIDE_AFTER_MS);
    }

    private void touch(int action) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) pressedAt = now;
        if (pressedAt == 0) return;
        MotionEvent e = MotionEvent.obtain(pressedAt, now, action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        target.dispatchTouchEvent(e);
        e.recycle();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) pressedAt = 0;
    }

    private void mouse(int action, float scrollX, float scrollY) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.id = 0;
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = x;
        c.y = y;
        // Ein Rad-Schritt entspricht in GeckoView 64 dp.
        c.setAxisValue(MotionEvent.AXIS_HSCROLL, scrollX / (64 * dp));
        c.setAxisValue(MotionEvent.AXIS_VSCROLL, -scrollY / (64 * dp));
        MotionEvent e = MotionEvent.obtain(now, now, action, 1,
                new MotionEvent.PointerProperties[] {p}, new MotionEvent.PointerCoords[] {c},
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        target.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.translate(x, y);
        canvas.drawPath(arrow, fill);
        canvas.drawPath(arrow, outline);
    }
}
