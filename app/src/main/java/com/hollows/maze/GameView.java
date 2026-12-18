package com.hollows.maze;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * Hosts the game loop on its own thread and handles touch input:
 * left half = floating movement joystick, right half = drag to look,
 * plus RUN (hold) and LIGHT (tap) buttons on the right.
 */
public final class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    private static final int FRAME_H = 200; // internal render height in pixels

    private final Sound sound = new Sound();
    private final Textures textures = new Textures();
    private final Renderer renderer = new Renderer(textures);
    private final Game game;
    private final SharedPreferences prefs;
    private final Vibrator vibrator;

    private Thread thread;
    private volatile boolean running, surfaceReady, resumed;
    private Bitmap frame;
    private int vw, vh;

    // input (touched by UI thread, read by game thread)
    private final Object inLock = new Object();
    private final Game.Input input = new Game.Input();
    private int joyId = -1, lookId = -1, runId = -1;
    private float joyCX, joyCY, joyX, joyY, lookLastX, runLastX;
    private float lookSens;

    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pUi = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBlit = new Paint();
    private final Rect src = new Rect(), dst = new Rect();
    private final RectF rf = new RectF();

    public GameView(Context ctx) {
        super(ctx);
        prefs = ctx.getSharedPreferences("hollows", Context.MODE_PRIVATE);
        vibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        game = new Game(sound, this::buzz);
        game.best = prefs.getInt("best", 1);
        getHolder().addCallback(this);
        setFocusable(true);
        pText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        pBlit.setFilterBitmap(false);
        lookSens = 3.2f / ctx.getResources().getDisplayMetrics().widthPixels * 1.6f;
    }

    private void buzz(long ms, int amp) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, Math.max(1, Math.min(255, amp))));
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ lifecycle

    public void onResume() {
        resumed = true;
        startIfReady();
    }

    public void onPause() {
        resumed = false;
        synchronized (inLock) {
            game.pause();
        }
        stopThread();
        prefs.edit().putInt("best", game.best).apply();
    }

    /** Back button: pause during play. Returns true if handled. */
    public boolean onBack() {
        synchronized (inLock) {
            if (game.state == Game.PLAY) {
                game.pause();
                return true;
            }
        }
        return false;
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w, int hgt) {
        stopThread();
        vw = w;
        vh = hgt;
        int fw = Math.max(160, Math.round(FRAME_H * (float) w / hgt));
        renderer.resize(fw, FRAME_H);
        frame = Bitmap.createBitmap(fw, FRAME_H, Bitmap.Config.ARGB_8888);
        surfaceReady = true;
        startIfReady();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        surfaceReady = false;
        stopThread();
    }

    private synchronized void startIfReady() {
        if (running || !surfaceReady || !resumed) return;
        running = true;
        sound.start();
        thread = new Thread(this, "hollows-game");
        thread.start();
    }

    private synchronized void stopThread() {
        running = false;
        if (thread != null) {
            try { thread.join(1000); } catch (InterruptedException ignored) { }
            thread = null;
        }
        sound.stop();
    }

    // ------------------------------------------------------------------ loop

    @Override
    public void run() {
        long last = System.nanoTime();
        int lastBest = game.best;
        while (running) {
            long now = System.nanoTime();
            float dt = Math.min((now - last) / 1e9f, 0.05f);
            last = now;

            synchronized (inLock) {
                if (joyId >= 0) {
                    float r = vh * 0.13f;
                    input.moveX = Math.max(-1, Math.min(1, (joyX - joyCX) / r));
                    input.moveY = Math.max(-1, Math.min(1, (joyY - joyCY) / r));
                } else {
                    input.moveX = 0;
                    input.moveY = 0;
                }
                input.sprint = runId >= 0;
                game.update(dt, input);
            }
            if (game.best != lastBest) {
                lastBest = game.best;
                prefs.edit().putInt("best", lastBest).apply();
            }

            if (game.state != Game.DEAD) {
                renderer.render(game);
                frame.setPixels(renderer.buf, 0, renderer.W, 0, 0, renderer.W, renderer.H);
            }

            Canvas c = null;
            try {
                c = getHolder().lockHardwareCanvas();
            } catch (Exception e) {
                try { c = getHolder().lockCanvas(); } catch (Exception ignored) { }
            }
            if (c == null) continue;
            try {
                drawFrame(c);
            } finally {
                getHolder().unlockCanvasAndPost(c);
            }
        }
    }

    // ------------------------------------------------------------------ drawing

    private void drawFrame(Canvas c) {
        c.drawColor(Color.BLACK);
        int st = game.state;
        if (st != Game.DEAD) {
            src.set(0, 0, renderer.W, renderer.H);
            dst.set(0, 0, vw, vh);
            c.drawBitmap(frame, src, dst, pBlit);
        }
        switch (st) {
            case Game.TITLE: drawTitle(c); break;
            case Game.PLAY: drawHud(c); break;
            case Game.CAUGHT: drawScare(c); break;
            case Game.DEAD: drawDead(c); break;
            case Game.ESCAPED: drawEscaped(c); break;
            case Game.PAUSED: drawHud(c); drawPaused(c); break;
        }
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align a) {
        pText.setTextSize(size);
        pText.setTextAlign(a);
        pText.setColor(color);
        c.drawText(s, x, y, pText);
    }

    private void shadowText(Canvas c, String s, float x, float y, float size, int color) {
        text(c, s, x + size * 0.06f, y + size * 0.06f, size, Color.argb(Color.alpha(color), 0, 0, 0), Paint.Align.CENTER);
        text(c, s, x, y, size, color, Paint.Align.CENTER);
    }

    private void drawTitle(Canvas c) {
        c.drawColor(Color.argb(150, 0, 0, 0));
        float t = game.time;
        boolean glitch = (int) (t * 7) % 23 == 0;
        float cx = vw / 2f;
        int red = glitch ? Color.rgb(230, 230, 230) : Color.rgb(170, 12, 12);
        shadowText(c, "HOLLOWS", cx + (glitch ? 8 : 0), vh * 0.33f, vh * 0.17f, red);
        text(c, "find the keys.  find the door.  don't let it find you.", cx, vh * 0.46f, vh * 0.035f,
                Color.rgb(180, 170, 160), Paint.Align.CENTER);
        int a = (int) (140 + 115 * Math.sin(t * 3));
        text(c, "TAP TO ENTER", cx, vh * 0.66f, vh * 0.055f, Color.argb(a, 230, 220, 210), Paint.Align.CENTER);
        float s = vh * 0.03f;
        int dim = Color.rgb(120, 112, 105);
        text(c, "LEFT: move    RIGHT: look    RUN: sprint (it hears you)    LIGHT: flashlight (it sees it)",
                cx, vh * 0.82f, s, dim, Paint.Align.CENTER);
        text(c, "headphones recommended" + (game.best > 1 ? "      deepest level: " + game.best : ""),
                cx, vh * 0.89f, s, dim, Paint.Align.CENTER);
    }

    private void drawHud(Canvas c) {
        float u = vh * 0.1f;
        // keys
        float x = u * 0.5f, y = u * 0.7f;
        text(c, "KEYS", x, y, u * 0.32f, Color.rgb(170, 160, 140), Paint.Align.LEFT);
        for (int i = 0; i < game.keysNeeded; i++) {
            float kx = x + u * 1.25f + i * u * 0.42f;
            pUi.setStyle(Paint.Style.STROKE);
            pUi.setStrokeWidth(u * 0.05f);
            pUi.setColor(i < game.keysGot ? Color.rgb(220, 175, 70) : Color.argb(90, 160, 150, 130));
            c.drawCircle(kx, y - u * 0.12f, u * 0.12f, pUi);
            if (i < game.keysGot) {
                pUi.setStyle(Paint.Style.FILL);
                c.drawCircle(kx, y - u * 0.12f, u * 0.06f, pUi);
            }
        }
        if (game.exitOpen) {
            int a = (int) (150 + 100 * Math.sin(game.time * 4));
            text(c, "THE DOOR IS OPEN - FIND THE EXIT", x, y + u * 0.55f, u * 0.3f, Color.argb(a, 120, 230, 130), Paint.Align.LEFT);
        }

        // battery
        float bx = u * 0.5f, by = vh - u * 0.55f, bw = u * 1.8f, bh = u * 0.32f;
        pUi.setStyle(Paint.Style.STROKE);
        pUi.setStrokeWidth(u * 0.04f);
        pUi.setColor(Color.argb(160, 180, 170, 150));
        rf.set(bx, by - bh, bx + bw, by);
        c.drawRect(rf, pUi);
        c.drawRect(bx + bw, by - bh * 0.7f, bx + bw + u * 0.08f, by - bh * 0.3f, pUi);
        pUi.setStyle(Paint.Style.FILL);
        boolean low = game.battery < 0.2f;
        if (!low || ((int) (game.time * 3)) % 2 == 0) {
            pUi.setColor(low ? Color.argb(200, 200, 40, 30) : Color.argb(170, 200, 190, 120));
            rf.set(bx + u * 0.06f, by - bh + u * 0.06f, bx + u * 0.06f + (bw - u * 0.12f) * game.battery, by - u * 0.06f);
            c.drawRect(rf, pUi);
        }
        // stamina
        if (game.stamina < 0.99f) {
            pUi.setColor(game.exhausted ? Color.argb(170, 160, 50, 40) : Color.argb(120, 200, 200, 200));
            rf.set(bx, by + u * 0.12f, bx + bw * game.stamina, by + u * 0.2f);
            c.drawRect(rf, pUi);
        }

        // message
        if (game.msgT > 0) {
            int a = (int) (255 * Math.min(1f, game.msgT));
            shadowText(c, game.msg, vw / 2f, vh * 0.8f, vh * 0.04f, Color.argb(a, 210, 200, 190));
        }

        // joystick
        synchronized (inLock) {
            if (joyId >= 0) {
                float r = vh * 0.13f;
                pUi.setStyle(Paint.Style.STROKE);
                pUi.setStrokeWidth(u * 0.04f);
                pUi.setColor(Color.argb(60, 220, 220, 220));
                c.drawCircle(joyCX, joyCY, r, pUi);
                pUi.setStyle(Paint.Style.FILL);
                pUi.setColor(Color.argb(70, 220, 220, 220));
                float dx = joyX - joyCX, dy = joyY - joyCY, l = (float) Math.hypot(dx, dy);
                if (l > r) { dx = dx / l * r; dy = dy / l * r; }
                c.drawCircle(joyCX + dx, joyCY + dy, r * 0.4f, pUi);
            } else {
                text(c, "MOVE", vw * 0.16f, vh * 0.75f, u * 0.25f, Color.argb(35, 255, 255, 255), Paint.Align.CENTER);
            }
        }

        // buttons
        drawButton(c, runCX(), runCY(), "RUN", runId >= 0, game.exhausted);
        drawButton(c, lightCX(), lightCY(), "LIGHT", game.light, game.battery <= 0);
    }

    private void drawButton(Canvas c, float x, float y, String label, boolean on, boolean disabled) {
        float r = btnR();
        pUi.setStyle(Paint.Style.FILL);
        pUi.setColor(on ? Color.argb(70, 230, 220, 190) : Color.argb(35, 200, 200, 200));
        c.drawCircle(x, y, r, pUi);
        pUi.setStyle(Paint.Style.STROKE);
        pUi.setStrokeWidth(r * 0.06f);
        pUi.setColor(disabled ? Color.argb(80, 170, 40, 40) : Color.argb(90, 230, 230, 230));
        c.drawCircle(x, y, r, pUi);
        text(c, label, x, y + r * 0.13f, r * 0.36f, Color.argb(disabled ? 80 : 150, 230, 230, 230), Paint.Align.CENTER);
    }

    private void drawScare(Canvas c) {
        float t = game.stateT;
        Bitmap face = textures.scareFace;
        boolean flash = ((int) (t * 18)) % 3 == 0;
        if (t < 1.6f) {
            float s = vh * (1.05f + t * 0.5f + (float) Math.random() * 0.06f);
            float jx = ((float) Math.random() - 0.5f) * vh * 0.08f, jy = ((float) Math.random() - 0.5f) * vh * 0.08f;
            c.drawColor(flash ? Color.rgb(90, 0, 0) : Color.BLACK);
            src.set(0, 0, face.getWidth(), face.getHeight());
            dst.set((int) (vw / 2f - s / 2 + jx), (int) (vh / 2f - s * 0.48f + jy),
                    (int) (vw / 2f + s / 2 + jx), (int) (vh / 2f + s * 0.52f + jy));
            pUi.setStyle(Paint.Style.FILL);
            pUi.setAlpha(255);
            c.drawBitmap(face, src, dst, null);
            if (flash) c.drawColor(Color.argb(90, 255, 0, 0));
        } else {
            c.drawColor(Color.BLACK);
        }
    }

    private void drawDead(Canvas c) {
        float cx = vw / 2f;
        float t = game.stateT;
        int a = (int) Math.min(255, t * 200);
        shadowText(c, "IT FOUND YOU", cx, vh * 0.4f, vh * 0.12f, Color.argb(a, 160, 10, 10));
        text(c, "you reached level " + game.level + "     deepest: " + game.best, cx, vh * 0.55f, vh * 0.04f,
                Color.argb(a, 170, 160, 150), Paint.Align.CENTER);
        if (t > 1f) {
            int b = (int) (140 + 115 * Math.sin(t * 3));
            text(c, "TAP TO TRY AGAIN", cx, vh * 0.75f, vh * 0.05f, Color.argb(b, 220, 210, 200), Paint.Align.CENTER);
        }
    }

    private void drawEscaped(Canvas c) {
        c.drawColor(Color.argb((int) Math.min(230, game.stateT * 300), 0, 0, 0));
        float cx = vw / 2f;
        shadowText(c, "YOU ESCAPED", cx, vh * 0.38f, vh * 0.11f, Color.rgb(200, 190, 170));
        text(c, "...but the stairs only lead further down.", cx, vh * 0.5f, vh * 0.04f,
                Color.rgb(150, 140, 130), Paint.Align.CENTER);
        if (game.stateT > 1f) {
            int b = (int) (140 + 115 * Math.sin(game.stateT * 3));
            text(c, "TAP TO DESCEND TO LEVEL " + game.level, cx, vh * 0.72f, vh * 0.05f,
                    Color.argb(b, 220, 210, 200), Paint.Align.CENTER);
        }
    }

    private void drawPaused(Canvas c) {
        c.drawColor(Color.argb(190, 0, 0, 0));
        shadowText(c, "PAUSED", vw / 2f, vh * 0.45f, vh * 0.1f, Color.rgb(200, 190, 170));
        text(c, "tap to keep going. it is waiting.", vw / 2f, vh * 0.58f, vh * 0.04f,
                Color.rgb(150, 140, 130), Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ buttons layout

    private float btnR() { return vh * 0.085f; }
    private float runCX() { return vw - vh * 0.16f; }
    private float runCY() { return vh - vh * 0.18f; }
    private float lightCX() { return vw - vh * 0.38f; }
    private float lightCY() { return vh - vh * 0.36f; }

    private boolean inCircle(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    // ------------------------------------------------------------------ touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        synchronized (inLock) {
            boolean playing = game.state == Game.PLAY;
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    int id = e.getPointerId(idx);
                    float x = e.getX(idx), y = e.getY(idx);
                    if (!playing) {
                        input.tap = true;
                        break;
                    }
                    float hit = btnR() * 1.2f;
                    if (inCircle(x, y, lightCX(), lightCY(), hit)) {
                        input.toggleLight = true;
                    } else if (inCircle(x, y, runCX(), runCY(), hit) && runId < 0) {
                        runId = id;
                        runLastX = x;
                    } else if (x < vw * 0.45f && joyId < 0) {
                        joyId = id;
                        joyCX = x;
                        joyCY = y;
                        joyX = x;
                        joyY = y;
                    } else if (lookId < 0) {
                        lookId = id;
                        lookLastX = x;
                    }
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        int id = e.getPointerId(i);
                        float x = e.getX(i), y = e.getY(i);
                        if (id == joyId) {
                            joyX = x;
                            joyY = y;
                            // let the stick drift with the thumb so it never runs out of range
                            float r = vh * 0.13f;
                            float dx = joyX - joyCX, dy = joyY - joyCY, l = (float) Math.hypot(dx, dy);
                            if (l > r * 1.4f) {
                                joyCX = joyX - dx / l * r * 1.4f;
                                joyCY = joyY - dy / l * r * 1.4f;
                            }
                        } else if (id == lookId) {
                            input.turn += (x - lookLastX) * lookSens;
                            lookLastX = x;
                        } else if (id == runId) {
                            // dragging off the RUN button still turns the camera
                            input.turn += (x - runLastX) * lookSens;
                            runLastX = x;
                        }
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (action == MotionEvent.ACTION_CANCEL) {
                        joyId = lookId = runId = -1;
                        break;
                    }
                    int id = e.getPointerId(idx);
                    if (id == joyId) joyId = -1;
                    if (id == lookId) lookId = -1;
                    if (id == runId) runId = -1;
                    if (action == MotionEvent.ACTION_UP) joyId = lookId = runId = -1;
                    break;
                }
            }
        }
        return true;
    }
}
