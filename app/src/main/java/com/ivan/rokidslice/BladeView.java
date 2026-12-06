package com.ivan.rokidslice;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Finger Blade: the camera follows your index fingertip, which is a blade.
 * Fruit is tossed up from below; swipe through it to cut it.
 *
 *   swipe your finger through fruit -> cut it (also starts a game from the title)
 *   tap (temple)                    -> start a game
 *   swipe forward (temple)          -> set-up: rest your fingertip on two crosses so the
 *                                      blade sits where your real finger is
 *   swipe back (temple)             -> forget the set-up
 *   double tap (system BACK)        -> exit
 */
public class BladeView extends View implements Render.Pen {

    private static final String TAG = "FingerBlade";
    private static final long SWIPE_DEBOUNCE_MS = 150;
    private static final int INDEX_TIP = 8;

    private final Paint bright = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Game game = new Game(System.nanoTime());
    private final Render render = new Render();
    private final SharedPreferences prefs;
    private final AtomicReference<HandFrame> latest = new AtomicReference<>();
    private volatile boolean fresh;
    private HandSource source;
    private String blocker; // why there is no camera yet (permission), or null

    /** What a tap does while there is no camera (ask for the permission again). */
    Runnable tapAction;

    private Canvas canvas;
    private int w, h;
    private boolean resumed;
    private long lastFrameNanos, lastSwipeMs;
    private final long startNanos = System.nanoTime();
    private String note = "";
    private long noteUntilMs;
    private int savedBest;

    public BladeView(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        setFocusable(true);
        setFocusableInTouchMode(true);

        // White lights the panel at full brightness, grey less so; black is transparent.
        bright.setColor(Color.WHITE);
        bright.setStyle(Paint.Style.STROKE);
        bright.setStrokeCap(Paint.Cap.ROUND);
        dim.setColor(Color.rgb(125, 125, 125));
        dim.setStyle(Paint.Style.STROKE);
        dim.setStrokeCap(Paint.Cap.ROUND);
        blade.setColor(Color.WHITE);
        blade.setStyle(Paint.Style.STROKE);
        blade.setStrokeCap(Paint.Cap.ROUND);
        fill.setColor(Color.WHITE);
        fill.setStyle(Paint.Style.FILL);
        text.setColor(Color.WHITE);
        text.setTypeface(Typeface.MONOSPACE);

        prefs = context.getSharedPreferences("blade", Context.MODE_PRIVATE);
        savedBest = prefs.getInt("best", 0);
        game.best = savedBest;
        if (prefs.getBoolean("calibrated", false)) {
            game.setCalibration(prefs.getFloat("ax", 1f), prefs.getFloat("bx", 0f),
                    prefs.getFloat("ay", 1f), prefs.getFloat("by", 0f));
        }
    }

    /** MainActivity hands over the camera once permission is settled, or says why not. */
    void setSource(HandSource source, String blocker) {
        this.source = source;
        this.blocker = blocker;
        invalidate();
    }

    /** From the tracker's thread. */
    void onHand(HandFrame frame) {
        latest.set(frame);
        fresh = true;
    }

    public void onResume() {
        resumed = true;
        lastFrameNanos = 0;
        invalidate();
    }

    public void onPause() {
        resumed = false;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        super.onSizeChanged(width, height, oldw, oldh);
        w = width;
        h = height;
        float stroke = Math.max(2f, Math.min(w, h) * 0.005f);
        bright.setStrokeWidth(stroke * 1.3f);
        dim.setStrokeWidth(stroke);
        game.resize(w, h);
        Log.i(TAG, "view size " + w + "x" + h);
    }

    // ----------------------------------------------------------------- input

    /** @return true if the key was used. BACK is left to the system so the app can always be closed. */
    public boolean onKey(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) swipe(+1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) swipe(-1);
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_SPACE:
                if (down && event.getRepeatCount() == 0) tap();
                return true;
            case KeyEvent.KEYCODE_NOTIFICATION:
                // Sent ahead of every touchpad gesture; carries no meaning for us.
                return true;
            default:
                return false;
        }
    }

    /** Some firmware reports swipes as scroll events instead of keys. */
    public boolean onScroll(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_SCROLL
                || (event.getSource() & InputDevice.SOURCE_CLASS_POINTER) == 0) {
            return false;
        }
        float vs = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
        float hs = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
        float amount = Math.abs(hs) > Math.abs(vs) ? hs : -vs;
        if (amount == 0f) return false;
        swipe(amount > 0 ? +1 : -1);
        return true;
    }

    private void swipe(int direction) {
        long now = SystemClock.uptimeMillis();
        if (now - lastSwipeMs < SWIPE_DEBOUNCE_MS) return;
        lastSwipeMs = now;
        if (source == null) return;
        if (game.calibrating()) {
            game.cancelCalibration();
        } else if (direction > 0) {
            game.startCalibration();
        } else if (game.calibrated) {
            game.resetCalibration();
            prefs.edit().putBoolean("calibrated", false).apply();
            say("SET-UP FORGOTTEN", now);
        }
        invalidate();
    }

    private void tap() {
        if (source == null) {
            if (tapAction != null) tapAction.run();
            return;
        }
        if (game.calibrating()) {
            game.cancelCalibration();
        } else if (game.phase != Game.Phase.PLAYING) {
            game.start();
        }
        invalidate();
    }

    private void say(String message, long now) {
        note = message;
        noteUntilMs = now + 1800;
    }

    // --------------------------------------------------------------- drawing

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (w == 0) return;
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 0f : Math.min((now - lastFrameNanos) / 1_000_000_000f, 0.1f);
        lastFrameNanos = now;
        long ms = SystemClock.uptimeMillis();

        if (fresh) {
            fresh = false;
            HandFrame frame = latest.get();
            // Only the index fingertip matters here.
            if (frame != null) game.onFinger(frame.image[INDEX_TIP * 3], frame.image[INDEX_TIP * 3 + 1]);
        }
        game.step(dt);

        if (game.justCalibrated) {
            game.justCalibrated = false;
            prefs.edit().putBoolean("calibrated", true)
                    .putFloat("ax", game.ax).putFloat("bx", game.bx)
                    .putFloat("ay", game.ay).putFloat("by", game.by).apply();
            say("SET UP. THE BLADE IS YOUR FINGERTIP.", ms);
        }
        if (game.best > savedBest) {
            savedBest = game.best;
            prefs.edit().putInt("best", savedBest).apply();
        }

        float unit = Math.min(w, h);
        float inset = unit * 0.04f;

        if (source != null) {
            canvas = c;
            render.draw(this, game, (now - startNanos) / 1_000_000_000f);
            canvas = null;
        }
        if (game.flash > 0f) {
            // Hit a mine: the whole frame lights up for a moment.
            blade.setStrokeWidth(unit * 0.03f);
            c.drawRect(inset / 2f, inset / 2f, w - inset / 2f, h - inset / 2f, blade);
        }

        text.setTextSize(unit * 0.036f);
        float top = inset + text.getTextSize();
        float bottom = h - inset;
        float cx = w / 2f;

        if (source == null) {
            centred(c, "FINGER BLADE", blocker == null ? "STARTING" : blocker);
        } else if (game.calibrating()) {
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText(game.phase == Game.Phase.CAL_FIRST ? "SET-UP 1/2" : "SET-UP 2/2", cx, top, text);
            String hint = !game.fingerVisible ? "SHOW YOUR HAND TO THE CAMERA"
                    : game.calNote.isEmpty() ? "REST YOUR REAL INDEX FINGERTIP ON THE CROSS" : game.calNote;
            c.drawText(hint, cx, bottom - text.getTextSize() * 1.4f, text);
            c.drawText("TAP: CANCEL", cx, bottom, text);
        } else {
            boolean tracking = "RUNNING".equals(source.status);
            if (game.phase == Game.Phase.PLAYING) {
                text.setTextAlign(Paint.Align.LEFT);
                text.setTextSize(unit * 0.06f);
                c.drawText(String.valueOf(game.score), inset, inset + text.getTextSize(), text);
                // Lives as dots, top right.
                float r = unit * 0.014f;
                for (int i = 0; i < Game.START_LIVES; i++) {
                    float x = w - inset - r - i * r * 3.2f, y = inset + r * 1.6f;
                    if (i < game.lives) c.drawCircle(x, y, r, fill); else c.drawCircle(x, y, r, dim);
                }
                if (game.comboShow > 0f && game.combo >= 2) {
                    text.setTextAlign(Paint.Align.CENTER);
                    text.setTextSize(unit * 0.07f);
                    c.drawText("x" + game.combo, game.comboX, game.comboY - unit * 0.12f, text);
                }
                text.setTextSize(unit * 0.036f);
                text.setTextAlign(Paint.Align.CENTER);
                if (!tracking) {
                    c.drawText(source.status, cx, bottom, text);
                } else if (!game.fingerVisible) {
                    c.drawText("SHOW YOUR FINGER", cx, bottom, text);
                }
            } else {
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(unit * 0.085f);
                boolean over = game.phase == Game.Phase.OVER;
                c.drawText(over ? "GAME OVER" : "FINGER BLADE", cx, h * 0.2f, text);
                text.setTextSize(unit * 0.045f);
                if (over) c.drawText("SCORE " + game.score, cx, h * 0.2f + unit * 0.08f, text);
                if (game.best > 0) c.drawText("BEST " + game.best, cx, h * 0.2f + unit * (over ? 0.14f : 0.08f), text);
                text.setTextSize(unit * 0.036f);
                c.drawText(over ? "CUT THE FRUIT TO PLAY AGAIN" : "SWIPE YOUR FINGERTIP THROUGH THE FRUIT",
                        cx, h * 0.78f, text);
                c.drawText("AVOID THE SPIKED MINES", cx, h * 0.78f + text.getTextSize() * 1.45f, text);
                String status = ms < noteUntilMs ? note
                        : !tracking ? source.status
                        : !game.fingerVisible ? "SHOW YOUR FINGER   SWIPE FWD: SET-UP"
                        : Math.round(source.fps) + " FPS " + source.delegate + "   SWIPE FWD: SET-UP";
                c.drawText(status, cx, bottom, text);
            }
        }

        if (resumed) postInvalidateOnAnimation();
    }

    private void centred(Canvas c, String title, String body) {
        float unit = Math.min(w, h);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(unit * 0.08f);
        c.drawText(title, w / 2f, h * 0.4f, text);
        text.setTextSize(unit * 0.034f);
        float y = h * 0.4f + unit * 0.09f;
        for (String part : body.split("\n")) {
            c.drawText(part, w / 2f, y, text);
            y += text.getTextSize() * 1.45f;
        }
    }

    // ------------------------------------------------------------ Render.Pen

    @Override
    public void line(float x1, float y1, float x2, float y2, boolean isBright) {
        canvas.drawLine(x1, y1, x2, y2, isBright ? bright : dim);
    }

    @Override
    public void thick(float x1, float y1, float x2, float y2, float width) {
        blade.setStrokeWidth(width);
        canvas.drawLine(x1, y1, x2, y2, blade);
    }

    @Override
    public void circle(float x, float y, float radius, boolean isBright) {
        canvas.drawCircle(x, y, radius, isBright ? bright : dim);
    }

    @Override
    public void dot(float x, float y, float radius) {
        canvas.drawCircle(x, y, radius, fill);
    }

    private int[] colors = new int[512];

    @Override
    public void triangles(float[] xy, int[] shade, int vertexCount, short[] index, int indexCount) {
        if (indexCount == 0) return;
        if (colors.length < vertexCount) colors = new int[vertexCount];
        // Grey levels: the panel shows them as shades of its one colour.
        for (int i = 0; i < vertexCount; i++) {
            int s = shade[i];
            colors[i] = 0xff000000 | (s << 16) | (s << 8) | s;
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, vertexCount * 2, xy, 0, null, 0,
                colors, 0, index, 0, indexCount, fill);
    }
}
