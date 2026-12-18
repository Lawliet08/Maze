package com.hollows.maze;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * Everything drawn over the 3D view (HUD, title, pause, death and escape screens) and all touch
 * input: left side = floating joystick, right side = drag to look, RUN (hold) and LIGHT (tap).
 */
public final class HudView extends View {
    public interface Listener {
        void settingsChanged();
    }

    private static final String[] QUALITY = {"LOW", "MEDIUM", "HIGH"};

    private final Game game;
    private final Game.Input input;
    private final GameSurface surface;
    private final Listener listener;

    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTitle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pUi = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pShade = new Paint();
    private final RectF rf = new RectF();
    private final Path path = new Path();
    private final Typeface condensed, serif;
    private float vw = 1, vh = 1;
    private int shadeH;

    // touch state (UI thread only)
    private int joyId = -1, lookId = -1, runId = -1;
    private float joyCX, joyCY, joyX, joyY, lookLastX, lookLastY, runLastX, runLastY;

    // menu buttons, laid out while drawing so the hit tests match what is on screen
    private final RectF bQuality = new RectF(), bDim = new RectF(), bBright = new RectF(), bContinue = new RectF(),
            bNew = new RectF(), bQuit = new RectF(), bPause = new RectF();
    private boolean titleButtons, pausedButtons;
    private int lastBest = -1;

    public HudView(Context ctx, Game game, Game.Input input, GameSurface surface, Listener listener) {
        super(ctx);
        this.game = game;
        this.input = input;
        this.surface = surface;
        this.listener = listener;
        condensed = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
        serif = Typeface.create(Typeface.SERIF, Typeface.BOLD);
        pText.setTypeface(condensed);
        pTitle.setTypeface(serif);
        setHapticFeedbackEnabled(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        vw = Math.max(1, w);
        vh = Math.max(1, h);
        shadeH = 0;
    }

    private static float now() {
        return SystemClock.uptimeMillis() / 1000f;
    }

    private float u() {
        return Math.min(vh, vw * 0.6f) * 0.1f;
    }

    // ================================================================ drawing

    @Override
    protected void onDraw(Canvas c) {
        String err = surface.error;
        if (err != null) {
            drawError(c, err);
            postInvalidateOnAnimation();
            return;
        }
        if (surface.frames == 0) {
            c.drawColor(Color.BLACK);
            int a = (int) (90 + 80 * Math.sin(now() * 4));
            text(c, "\u2022  \u2022  \u2022", vw / 2f, vh / 2f, u() * 0.5f, Color.argb(a, 200, 190, 180), Paint.Align.CENTER);
            postInvalidateOnAnimation();
            return;
        }
        titleButtons = pausedButtons = false;
        if (game.best != lastBest) {
            // a new deepest level: save it straight away
            if (lastBest >= 0 && listener != null) listener.settingsChanged();
            lastBest = game.best;
        }
        switch (game.state) {
            case Game.TITLE:
                drawTitle(c);
                break;
            case Game.PLAY:
                drawHud(c);
                break;
            case Game.CAUGHT:
                break;
            case Game.DEAD:
                drawDead(c);
                break;
            case Game.ESCAPED:
                drawEscaped(c);
                break;
            case Game.PAUSED:
                drawHud(c);
                drawPaused(c);
                break;
        }
        postInvalidateOnAnimation();
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align a) {
        pText.setTextSize(size);
        pText.setTextAlign(a);
        pText.setColor(color);
        c.drawText(s, x, y, pText);
    }

    private void shadowText(Canvas c, String s, float x, float y, float size, int color) {
        int sh = Color.argb((int) (Color.alpha(color) * 0.8f), 0, 0, 0);
        text(c, s, x + size * 0.05f, y + size * 0.05f, size, sh, Paint.Align.CENTER);
        text(c, s, x, y, size, color, Paint.Align.CENTER);
    }

    /** Darkens the top and bottom so menu text reads over the scene. */
    private void shade(Canvas c, int alpha) {
        if (shadeH != (int) vh) {
            shadeH = (int) vh;
            pShade.setShader(new LinearGradient(0, 0, 0, vh,
                    new int[]{Color.argb(215, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(235, 0, 0, 0)},
                    new float[]{0f, 0.36f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        }
        pShade.setAlpha(alpha);
        c.drawRect(0, 0, vw, vh, pShade);
    }

    private void drawTitle(Canvas c) {
        float t = now(), u = u(), cx = vw / 2f;
        float in = Math.min(1f, game.stateT * 0.7f);
        shade(c, 255);
        // the name, with the odd tracking glitch
        float size = u * 1.7f, ty = vh * 0.2f;
        pTitle.setTextSize(size);
        pTitle.setTextAlign(Paint.Align.CENTER);
        pTitle.setLetterSpacing(0.22f);
        int a = (int) (255 * in);
        boolean glitch = (t % 4.3f) < 0.14f || (t % 7.9f) < 0.06f;
        pTitle.setColor(Color.argb((int) (a * 0.8f), 0, 0, 0));
        c.drawText("HOLLOWS", cx + size * 0.04f, ty + size * 0.04f, pTitle);
        pTitle.setColor(Color.argb(a, 150, 14, 12));
        if (!glitch) {
            c.drawText("HOLLOWS", cx, ty, pTitle);
        } else {
            float top = ty - size * 0.8f, band = size * 0.3f;
            for (int i = 0; i < 3; i++) {
                c.save();
                c.clipRect(0, top + band * i, vw, top + band * (i + 1));
                float off = (float) Math.sin(t * 91f + i * 2.3f) * size * 0.08f;
                if (i == 1) pTitle.setColor(Color.argb(a, 200, 190, 180));
                c.drawText("HOLLOWS", cx + off, ty, pTitle);
                if (i == 1) pTitle.setColor(Color.argb(a, 150, 14, 12));
                c.restore();
            }
        }
        int sub = Color.argb((int) (200 * in), 175, 165, 155);
        text(c, "find the keys.   find the door.   don't let it find you.", cx, vh * 0.29f, u * 0.34f, sub, Paint.Align.CENTER);

        // start
        int best = game.best;
        int pulse = (int) ((150 + 100 * Math.sin(t * 2.6)) * in);
        float by = vh * 0.72f;
        if (best > 1) {
            float bh = u * 0.8f, gap = u * 0.35f;
            String cont = "CONTINUE  \u00b7  LEVEL " + best;
            float bw = Math.max(buttonWidth(cont, bh), buttonWidth("NEW GAME", bh));
            bContinue.set(cx - gap / 2 - bw, by - bh / 2, cx - gap / 2, by + bh / 2);
            bNew.set(cx + gap / 2, by - bh / 2, cx + gap / 2 + bw, by + bh / 2);
            button(c, bContinue, cont, pulse);
            button(c, bNew, "NEW GAME", (int) (150 * in));
        } else {
            bContinue.setEmpty();
            bNew.setEmpty();
            pText.setLetterSpacing(0.12f);
            text(c, "TAP TO ENTER", cx, by + u * 0.2f, u * 0.5f, Color.argb(pulse, 225, 215, 205), Paint.Align.CENTER);
            pText.setLetterSpacing(0f);
        }

        // settings
        settingsRow(c, vh * 0.855f, (int) (255 * in));
        titleButtons = true;

        int dim = Color.argb((int) (170 * in), 125, 117, 110);
        text(c, "left: move  \u00b7  right: look  \u00b7  RUN: it hears you  \u00b7  LIGHT: it sees that too  \u00b7  headphones on",
                cx, vh * 0.955f, u * 0.26f, dim, Paint.Align.CENTER);
    }

    /** Width a menu button needs for its label at the size {@link #button} draws it. */
    private float buttonWidth(String label, float h) {
        float u = u(), size = Math.min(h * 0.45f, u * 0.36f);
        pText.setTextSize(size);
        pText.setLetterSpacing(0.08f);
        float w = pText.measureText(label);
        pText.setLetterSpacing(0f);
        return w + u * 0.9f;
    }

    /** Quality and brightness controls, shared by the title and pause screens. */
    private void settingsRow(Canvas c, float y, int alpha) {
        float u = u(), cx = vw / 2f, h = u * 0.62f;
        // quality
        float qw = buttonWidth("QUALITY:  MEDIUM", h);
        bQuality.set(cx - u * 0.3f - qw, y - h / 2, cx - u * 0.3f, y + h / 2);
        button(c, bQuality, "QUALITY:  " + QUALITY[Math.max(0, Math.min(2, game.quality))], (int) (170 * alpha / 255f));
        // brightness: - [bar] +
        float x0 = cx + u * 0.3f;
        bDim.set(x0, y - h / 2, x0 + h, y + h / 2);
        float barW = u * 1.9f;
        bBright.set(x0 + h + barW + u * 0.2f, y - h / 2, x0 + h * 2 + barW + u * 0.2f, y + h / 2);
        button(c, bDim, "\u2013", (int) (170 * alpha / 255f));
        button(c, bBright, "+", (int) (170 * alpha / 255f));
        float bx = x0 + h + u * 0.1f, f = (game.brightness - 0.6f) / 1.0f;
        pUi.setStyle(Paint.Style.FILL);
        pUi.setColor(Color.argb((int) (40 * alpha / 255f), 220, 210, 200));
        rf.set(bx, y - u * 0.06f, bx + barW, y + u * 0.06f);
        c.drawRect(rf, pUi);
        pUi.setColor(Color.argb((int) (170 * alpha / 255f), 220, 210, 200));
        rf.set(bx, y - u * 0.06f, bx + barW * Math.max(0.04f, Math.min(1f, f)), y + u * 0.06f);
        c.drawRect(rf, pUi);
        text(c, "BRIGHTNESS", bx + barW / 2, y - h * 0.62f, u * 0.22f, Color.argb((int) (130 * alpha / 255f), 200, 190, 180), Paint.Align.CENTER);
    }

    private void button(Canvas c, RectF r, String label, int alpha) {
        float u = u();
        pUi.setStyle(Paint.Style.FILL);
        pUi.setColor(Color.argb((int) (alpha * 0.25f), 30, 26, 24));
        c.drawRoundRect(r, u * 0.08f, u * 0.08f, pUi);
        pUi.setStyle(Paint.Style.STROKE);
        pUi.setStrokeWidth(Math.max(1f, u * 0.03f));
        pUi.setColor(Color.argb((int) (alpha * 0.7f), 210, 200, 190));
        c.drawRoundRect(r, u * 0.08f, u * 0.08f, pUi);
        float size = Math.min(r.height() * 0.45f, u * 0.36f);
        pText.setLetterSpacing(0.08f);
        text(c, label, r.centerX(), r.centerY() + size * 0.36f, size, Color.argb(alpha, 225, 215, 205), Paint.Align.CENTER);
        pText.setLetterSpacing(0f);
    }

    private void drawHud(Canvas c) {
        float u = u(), t = now();
        // keys, top left
        float x = u * 0.55f, y = u * 0.72f;
        for (int i = 0; i < game.keysNeeded; i++) drawKey(c, x + i * u * 0.62f, y, u * 0.5f, i < game.keysGot);
        if (game.exitOpen) {
            int a = (int) (140 + 90 * Math.sin(t * 3.5));
            text(c, "THE DOOR IS OPEN", x - u * 0.15f, y + u * 0.72f, u * 0.3f, Color.argb(a, 150, 215, 140), Paint.Align.LEFT);
        }
        // pause, top right
        float ps = u * 0.62f;
        bPause.set(vw - u * 0.45f - ps, u * 0.3f, vw - u * 0.45f, u * 0.3f + ps);
        pUi.setStyle(Paint.Style.FILL);
        pUi.setColor(Color.argb(70, 220, 215, 205));
        float bw = ps * 0.2f;
        c.drawRect(bPause.left + ps * 0.25f, bPause.top + ps * 0.2f, bPause.left + ps * 0.25f + bw, bPause.bottom - ps * 0.2f, pUi);
        c.drawRect(bPause.right - ps * 0.25f - bw, bPause.top + ps * 0.2f, bPause.right - ps * 0.25f, bPause.bottom - ps * 0.2f, pUi);

        // battery, bottom left
        float bx = u * 0.55f, by = vh - u * 0.6f, bwid = u * 1.7f, bh = u * 0.34f;
        pUi.setStyle(Paint.Style.STROKE);
        pUi.setStrokeWidth(u * 0.035f);
        pUi.setColor(Color.argb(120, 190, 180, 165));
        rf.set(bx, by - bh, bx + bwid, by);
        c.drawRoundRect(rf, u * 0.04f, u * 0.04f, pUi);
        pUi.setStyle(Paint.Style.FILL);
        c.drawRect(bx + bwid, by - bh * 0.68f, bx + bwid + u * 0.07f, by - bh * 0.32f, pUi);
        float batt = game.battery;
        boolean low = batt < 0.2f;
        if (!low || ((int) (t * 3)) % 2 == 0) {
            pUi.setColor(low ? Color.argb(190, 190, 40, 30) : Color.argb(130, 205, 195, 140));
            rf.set(bx + u * 0.06f, by - bh + u * 0.06f, bx + u * 0.06f + (bwid - u * 0.12f) * Math.max(0f, batt), by - u * 0.06f);
            c.drawRect(rf, pUi);
        }
        // stamina, under the battery
        float st = game.stamina;
        if (st < 0.99f) {
            pUi.setColor(game.exhausted ? Color.argb(160, 170, 50, 40) : Color.argb(100, 210, 205, 200));
            rf.set(bx, by + u * 0.13f, bx + bwid * st, by + u * 0.2f);
            c.drawRect(rf, pUi);
        }

        // message
        float mt = game.msgT;
        if (mt > 0f) {
            float fadeIn = Math.min(1f, (game.msgDur - mt) / 0.3f), fadeOut = Math.min(1f, mt / 0.8f);
            int a = (int) (230 * Math.max(0f, Math.min(fadeIn, fadeOut)));
            pText.setLetterSpacing(0.12f);
            shadowText(c, game.msg, vw / 2f, vh * 0.8f, u * 0.36f, Color.argb(a, 215, 205, 195));
            pText.setLetterSpacing(0f);
        }

        // joystick
        float r = vh * 0.13f;
        if (joyId >= 0) {
            pUi.setStyle(Paint.Style.STROKE);
            pUi.setStrokeWidth(u * 0.035f);
            pUi.setColor(Color.argb(55, 220, 220, 220));
            c.drawCircle(joyCX, joyCY, r, pUi);
            pUi.setStyle(Paint.Style.FILL);
            pUi.setColor(Color.argb(60, 220, 220, 220));
            float dx = joyX - joyCX, dy = joyY - joyCY, l = (float) Math.hypot(dx, dy);
            if (l > r) {
                dx = dx / l * r;
                dy = dy / l * r;
            }
            c.drawCircle(joyCX + dx, joyCY + dy, r * 0.4f, pUi);
        } else if (game.level <= 1 && game.levelTime < 25f) {
            pUi.setStyle(Paint.Style.STROKE);
            pUi.setStrokeWidth(u * 0.03f);
            pUi.setColor(Color.argb(30, 255, 255, 255));
            c.drawCircle(vw * 0.17f, vh * 0.68f, r, pUi);
            text(c, "MOVE", vw * 0.17f, vh * 0.68f + u * 0.1f, u * 0.28f, Color.argb(45, 255, 255, 255), Paint.Align.CENTER);
            text(c, "DRAG TO LOOK", vw * 0.62f, vh * 0.5f, u * 0.28f, Color.argb(35, 255, 255, 255), Paint.Align.CENTER);
        }

        // buttons
        drawButton(c, runCX(), runCY(), "RUN", runId >= 0, game.exhausted);
        drawButton(c, lightCX(), lightCY(), "LIGHT", game.light, game.battery <= 0f);
    }

    /** A small old key: ring, shaft and two teeth. */
    private void drawKey(Canvas c, float x, float y, float s, boolean got) {
        int col = got ? Color.argb(220, 215, 170, 75) : Color.argb(70, 170, 160, 140);
        pUi.setColor(col);
        pUi.setStyle(Paint.Style.STROKE);
        pUi.setStrokeWidth(s * 0.1f);
        float r = s * 0.2f;
        c.drawCircle(x, y - s * 0.3f, r, pUi);
        c.drawLine(x, y - s * 0.3f + r, x, y + s * 0.42f, pUi);
        c.drawLine(x, y + s * 0.2f, x + s * 0.18f, y + s * 0.2f, pUi);
        c.drawLine(x, y + s * 0.38f, x + s * 0.22f, y + s * 0.38f, pUi);
    }

    private void drawButton(Canvas c, float x, float y, String label, boolean on, boolean disabled) {
        float r = btnR();
        pUi.setStyle(Paint.Style.FILL);
        pUi.setColor(on ? Color.argb(60, 230, 220, 190) : Color.argb(28, 200, 200, 200));
        c.drawCircle(x, y, r, pUi);
        pUi.setStyle(Paint.Style.STROKE);
        pUi.setStrokeWidth(r * 0.05f);
        pUi.setColor(disabled ? Color.argb(80, 170, 40, 40) : Color.argb(80, 230, 230, 230));
        c.drawCircle(x, y, r, pUi);
        pText.setLetterSpacing(0.1f);
        text(c, label, x, y + r * 0.13f, r * 0.34f, Color.argb(disabled ? 80 : 140, 230, 230, 230), Paint.Align.CENTER);
        pText.setLetterSpacing(0f);
    }

    private void drawDead(Canvas c) {
        float cx = vw / 2f, t = game.stateT, u = u();
        c.drawColor(Color.BLACK);
        int a = (int) Math.min(255, t * 160);
        pTitle.setTextSize(u * 1.15f);
        pTitle.setLetterSpacing(0.12f);
        pTitle.setTextAlign(Paint.Align.CENTER);
        pTitle.setColor(Color.argb(a, 140, 10, 8));
        float j = t < 1.2f ? (float) Math.sin(t * 70) * u * 0.03f : 0f;
        c.drawText("IT FOUND YOU", cx + j, vh * 0.42f, pTitle);
        text(c, "level " + game.level + "      deepest " + game.best, cx, vh * 0.55f, u * 0.36f,
                Color.argb((int) (a * 0.7f), 170, 160, 150), Paint.Align.CENTER);
        if (t > 1.5f) {
            int b = (int) (140 + 100 * Math.sin(t * 2.6));
            text(c, "TAP TO TRY AGAIN", cx, vh * 0.74f, u * 0.45f, Color.argb(b, 220, 210, 200), Paint.Align.CENTER);
        }
    }

    private void drawEscaped(Canvas c) {
        float cx = vw / 2f, t = game.stateT, u = u();
        int a = (int) Math.min(255, Math.max(0f, t - 0.6f) * 220);
        pTitle.setTextSize(u * 1.0f);
        pTitle.setLetterSpacing(0.14f);
        pTitle.setTextAlign(Paint.Align.CENTER);
        pTitle.setColor(Color.argb(a, 205, 195, 175));
        c.drawText("YOU GOT OUT", cx, vh * 0.4f, pTitle);
        text(c, "...but the stairs only lead further down.", cx, vh * 0.52f, u * 0.36f,
                Color.argb((int) (a * 0.75f), 160, 150, 140), Paint.Align.CENTER);
        if (t > 1.5f) {
            int b = (int) (140 + 100 * Math.sin(t * 2.6));
            text(c, "TAP TO GO DOWN TO LEVEL " + (game.level + 1), cx, vh * 0.72f, u * 0.45f, Color.argb(b, 220, 210, 200), Paint.Align.CENTER);
        }
    }

    private void drawPaused(Canvas c) {
        float u = u(), cx = vw / 2f;
        c.drawColor(Color.argb(200, 0, 0, 0));
        pTitle.setTextSize(u * 0.9f);
        pTitle.setLetterSpacing(0.2f);
        pTitle.setTextAlign(Paint.Align.CENTER);
        pTitle.setColor(Color.rgb(200, 190, 175));
        c.drawText("PAUSED", cx, vh * 0.32f, pTitle);
        text(c, "tap anywhere to go back in.  it is waiting.", cx, vh * 0.43f, u * 0.34f, Color.rgb(150, 140, 130), Paint.Align.CENTER);
        settingsRow(c, vh * 0.6f, 255);
        float bh = u * 0.62f, bw = buttonWidth("QUIT TO TITLE", bh);
        bQuit.set(cx - bw / 2, vh * 0.78f - bh / 2, cx + bw / 2, vh * 0.78f + bh / 2);
        button(c, bQuit, "QUIT TO TITLE", 170);
        pausedButtons = true;
    }

    private void drawError(Canvas c, String err) {
        c.drawColor(Color.BLACK);
        float u = u(), cx = vw / 2f;
        text(c, "The graphics driver on this phone could not start Hollows.", cx, vh * 0.42f, u * 0.38f,
                Color.rgb(200, 190, 180), Paint.Align.CENTER);
        text(c, "It needs OpenGL ES 3.0.", cx, vh * 0.5f, u * 0.3f, Color.rgb(150, 140, 130), Paint.Align.CENTER);
        String e = err.length() > 120 ? err.substring(0, 120) + "..." : err;
        text(c, e, cx, vh * 0.6f, u * 0.22f, Color.rgb(110, 100, 95), Paint.Align.CENTER);
    }

    // ================================================================ layout

    private float btnR() {
        return vh * 0.085f;
    }

    private float runCX() {
        return vw - vh * 0.17f;
    }

    private float runCY() {
        return vh - vh * 0.19f;
    }

    private float lightCX() {
        return vw - vh * 0.4f;
    }

    private float lightCY() {
        return vh - vh * 0.37f;
    }

    private static boolean inCircle(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    private static boolean hit(RectF r, float x, float y, float pad) {
        return !r.isEmpty() && x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad;
    }

    private void click() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    // ================================================================ touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        int state = game.state;
        if (state != Game.PLAY) releaseAll();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int id = e.getPointerId(idx);
                float x = e.getX(idx), y = e.getY(idx);
                if (surface.error != null || surface.frames == 0) break;
                switch (state) {
                    case Game.TITLE:
                        if (titleButtons && settingsTouch(x, y)) break;
                        if (game.best > 1) {
                            if (hit(bContinue, x, y, u() * 0.2f)) {
                                click();
                                input.command(Game.CMD_CONTINUE);
                            } else if (hit(bNew, x, y, u() * 0.2f)) {
                                click();
                                input.command(Game.CMD_NEW);
                            }
                        } else if (game.stateT > 0.8f) {
                            click();
                            input.command(Game.CMD_NEW);
                        }
                        break;
                    case Game.PAUSED:
                        if (pausedButtons && settingsTouch(x, y)) break;
                        click();
                        if (pausedButtons && hit(bQuit, x, y, u() * 0.2f)) input.command(Game.CMD_QUIT);
                        else input.command(Game.CMD_RESUME);
                        break;
                    case Game.DEAD:
                    case Game.ESCAPED:
                        input.tap();
                        break;
                    case Game.PLAY:
                        playDown(id, x, y);
                        break;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (state != Game.PLAY) break;
                float sens = 4.2f / vw, psens = sens * 0.7f;
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    float x = e.getX(i), y = e.getY(i);
                    if (id == joyId) {
                        joyX = x;
                        joyY = y;
                        // the stick follows the thumb so it never runs out of range
                        float r = vh * 0.13f;
                        float dx = joyX - joyCX, dy = joyY - joyCY, l = (float) Math.hypot(dx, dy);
                        if (l > r * 1.35f) {
                            joyCX = joyX - dx / l * r * 1.35f;
                            joyCY = joyY - dy / l * r * 1.35f;
                        }
                        updateStick();
                    } else if (id == lookId) {
                        input.look((x - lookLastX) * sens, -(y - lookLastY) * psens);
                        lookLastX = x;
                        lookLastY = y;
                    } else if (id == runId) {
                        // dragging off the RUN button still turns the view
                        input.look((x - runLastX) * sens, -(y - runLastY) * psens);
                        runLastX = x;
                        runLastY = y;
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(idx);
                if (id == joyId) {
                    joyId = -1;
                    updateStick();
                }
                if (id == lookId) lookId = -1;
                if (id == runId) {
                    runId = -1;
                    input.sprint = false;
                }
                if (action == MotionEvent.ACTION_UP) releaseAll();
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                releaseAll();
                break;
        }
        return true;
    }

    private void playDown(int id, float x, float y) {
        float hitR = btnR() * 1.25f;
        if (hit(bPause, x, y, u() * 0.25f)) {
            click();
            input.command(Game.CMD_PAUSE);
            releaseAll();
        } else if (inCircle(x, y, lightCX(), lightCY(), hitR)) {
            click();
            input.toggleLight();
        } else if (inCircle(x, y, runCX(), runCY(), hitR) && runId < 0) {
            runId = id;
            runLastX = x;
            runLastY = y;
            input.sprint = true;
        } else if (x < vw * 0.42f && joyId < 0) {
            joyId = id;
            joyCX = joyX = x;
            joyCY = joyY = y;
            updateStick();
        } else if (lookId < 0) {
            lookId = id;
            lookLastX = x;
            lookLastY = y;
        }
    }

    private void updateStick() {
        if (joyId < 0) {
            input.moveX = 0f;
            input.moveY = 0f;
            return;
        }
        float r = vh * 0.13f;
        float dx = (joyX - joyCX) / r, dy = (joyY - joyCY) / r;
        // a small dead zone, then full range
        float l = (float) Math.hypot(dx, dy);
        if (l < 0.12f) {
            dx = dy = 0f;
        } else if (l > 1f) {
            dx /= l;
            dy /= l;
        }
        input.moveX = dx;
        input.moveY = dy;
    }

    private void releaseAll() {
        joyId = lookId = runId = -1;
        input.moveX = 0f;
        input.moveY = 0f;
        input.sprint = false;
    }

    /** Quality and brightness buttons; true if the touch landed on one. */
    private boolean settingsTouch(float x, float y) {
        float pad = u() * 0.15f;
        if (hit(bQuality, x, y, pad)) {
            game.quality = (game.quality + 1) % 3;
        } else if (hit(bDim, x, y, pad)) {
            game.brightness = Math.max(0.6f, Math.round((game.brightness - 0.1f) * 10f) / 10f);
        } else if (hit(bBright, x, y, pad)) {
            game.brightness = Math.min(1.6f, Math.round((game.brightness + 0.1f) * 10f) / 10f);
        } else {
            return false;
        }
        click();
        if (listener != null) listener.settingsChanged();
        return true;
    }
}
