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

import java.util.ArrayList;
import java.util.Locale;

/**
 * Everything drawn over the 3D view (HUD, title, pause, death and escape screens, the story's
 * chapter cards, the finale's prompts and the endings) and all touch input: left side = floating
 * joystick, right side = drag to look, RUN (hold) and LIGHT (tap).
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
    private final Typeface condensed, serif, prose, proseItalic;
    private float vw = 1, vh = 1;
    private int shadeH;

    // touch state (UI thread only)
    private int joyId = -1, lookId = -1, runId = -1;
    private float joyCX, joyCY, joyX, joyY, lookLastX, lookLastY, runLastX, runLastY;

    // menu buttons, laid out while drawing so the hit tests match what is on screen
    private final RectF bQuality = new RectF(), bDim = new RectF(), bBright = new RectF(), bContinue = new RectF(),
            bNew = new RectF(), bQuit = new RectF(), bPause = new RectF();
    private boolean titleButtons, pausedButtons;
    private int lastBest = -1, lastEndings = -1, lastLastEnding = -1;
    // a tap in the finale is a touch that hardly moved
    private float tapX, tapY, tapT;

    // wrapped text, cached by the identity of the string and the size it was wrapped at
    private static final int WRAP_CACHE = 24;
    private final String[] wrapSrc = new String[WRAP_CACHE];
    private final float[] wrapSize = new float[WRAP_CACHE], wrapW = new float[WRAP_CACHE];
    private final String[][] wrapOut = new String[WRAP_CACHE][];
    private int wrapNext;

    public HudView(Context ctx, Game game, Game.Input input, GameSurface surface, Listener listener) {
        super(ctx);
        this.game = game;
        this.input = input;
        this.surface = surface;
        this.listener = listener;
        condensed = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
        serif = Typeface.create(Typeface.SERIF, Typeface.BOLD);
        prose = Typeface.create(Typeface.SERIF, Typeface.NORMAL);
        proseItalic = Typeface.create(Typeface.SERIF, Typeface.ITALIC);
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
        if (game.best != lastBest || game.endingsFound != lastEndings || game.lastEnding != lastLastEnding) {
            // a new chapter reached, or an ending seen: save it straight away
            if (lastBest >= 0 && listener != null) listener.settingsChanged();
            lastBest = game.best;
            lastEndings = game.endingsFound;
            lastLastEnding = game.lastEnding;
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
            case Game.CARD:
                drawCard(c);
                break;
            case Game.FINALE:
                drawFinale(c);
                break;
            case Game.ENDING:
                drawEnding(c);
                break;
        }
        postInvalidateOnAnimation();
    }

    // ================================================================ text

    /** Breaks a paragraph into lines no wider than maxW at the paint's current size and typeface. */
    private String[] wrap(Paint p, String s, float maxW) {
        float size = p.getTextSize();
        for (int i = 0; i < WRAP_CACHE; i++)
            if (wrapSrc[i] == s && wrapSize[i] == size && wrapW[i] == maxW) return wrapOut[i];
        ArrayList<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.isEmpty()) continue;
            int keep = line.length();
            if (keep > 0) line.append(' ');
            line.append(w);
            if (keep > 0 && p.measureText(line.toString()) > maxW) {
                lines.add(line.substring(0, keep));
                line.setLength(0);
                line.append(w);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        String[] out = lines.toArray(new String[0]);
        int i = wrapNext;
        wrapNext = (wrapNext + 1) % WRAP_CACHE;
        wrapSrc[i] = s;
        wrapSize[i] = size;
        wrapW[i] = maxW;
        wrapOut[i] = out;
        return out;
    }

    /** How much of something that fades in at `start` and out after `end` is showing at time t. */
    private static float envelope(float t, float start, float in, float end, float out) {
        if (t < start) return 0f;
        float a = Math.min(1f, (t - start) / in);
        if (t > end) a *= Math.max(0f, 1f - (t - end) / out);
        return a;
    }

    /** The widest a column of story text should be. */
    private float proseWidth() {
        return Math.min(vw * 0.72f, u() * 14f);
    }

    /** Height of a paragraph wrapped by {@link #paragraph} at this size. */
    private float paragraphHeight(String s, float size, float maxW) {
        pText.setTypeface(prose);
        pText.setTextSize(size);
        float h = wrap(pText, s, maxW).length * size * 1.42f;
        pText.setTypeface(condensed);
        return h;
    }

    /** A centred paragraph of story text with its first line's top at y; returns its height. */
    private float paragraph(Canvas c, String s, float y, float size, float maxW, int color, boolean italic) {
        pText.setTypeface(italic ? proseItalic : prose);
        pText.setTextSize(size);
        pText.setTextAlign(Paint.Align.CENTER);
        String[] lines = wrap(pText, s, maxW);
        float lh = size * 1.42f;
        for (int i = 0; i < lines.length; i++) {
            float by = y + size + i * lh;
            if (Color.alpha(color) > 0) {
                pText.setColor(Color.argb((int) (Color.alpha(color) * 0.8f), 0, 0, 0));
                c.drawText(lines[i], vw / 2f + size * 0.05f, by + size * 0.05f, pText);
                pText.setColor(color);
                c.drawText(lines[i], vw / 2f, by, pText);
            }
        }
        pText.setTypeface(condensed);
        return lines.length * lh;
    }

    /** How far a line of a page has faded in. */
    private float pageAlpha(int i) {
        if (i >= game.pageLines) return 0f;
        if (i < game.pageFrom) return 1f;
        return Math.min(1f, game.pageLineT / 1.1f);
    }

    private static String clock(float seconds) {
        int s = Math.max(0, (int) seconds), h = s / 3600, m = (s / 60) % 60;
        if (h > 0) return h + " h " + (m < 10 ? "0" : "") + m + " min";
        return m + " min " + (s % 60 < 10 ? "0" : "") + (s % 60) + " s";
    }

    // ================================================================ the story

    private void drawCard(Canvas c) {
        c.drawColor(Color.BLACK);
        float u = u(), cx = vw / 2f, t = game.stateT;
        int ch = Math.max(0, Math.min(Story.CHAPTERS - 1, game.chapter));
        float hin = Math.min(1f, t / 1.2f);
        pTitle.setTextAlign(Paint.Align.CENTER);
        pTitle.setTextSize(u * 0.3f);
        pTitle.setLetterSpacing(0.35f);
        pTitle.setColor(Color.argb((int) (170 * hin), 150, 22, 18));
        float hy = vh * 0.13f;
        c.drawText("CHAPTER " + Story.NUMERALS[ch], cx, hy, pTitle);
        pTitle.setTextSize(u * 0.8f);
        pTitle.setLetterSpacing(0.16f);
        pTitle.setColor(Color.argb((int) (225 * hin), 205, 195, 180));
        c.drawText(Story.TITLES[ch], cx, hy + u * 0.95f, pTitle);

        // the paragraphs, laid out as if all were showing so nothing moves when the next arrives
        String[] paras = Story.CARDS[ch];
        float size = u * 0.33f, maxW = proseWidth(), gap = size * 0.75f, total = 0f;
        for (String p : paras) total += paragraphHeight(p, size, maxW) + gap;
        total -= gap;
        float top = hy + u * 1.5f, bottom = vh * 0.88f;
        float y = top + Math.max(0f, (bottom - top - total) * 0.4f);
        for (int i = 0; i < paras.length; i++) {
            float a = pageAlpha(i);
            float h = paragraphHeight(paras[i], size, maxW);
            if (a > 0f) paragraph(c, paras[i], y + (1f - a) * size * 0.4f, size, maxW, Color.argb((int) (235 * a), 205, 197, 186), false);
            y += h + gap;
        }
        if (game.pageLines >= paras.length && game.pageLineT > 1.4f) {
            int b = (int) ((150 + 70 * Math.sin(now() * 2.4)) * Math.min(1f, (game.pageLineT - 1.4f) / 0.8f));
            pText.setLetterSpacing(0.25f);
            text(c, "TAP TO GO DOWN", cx, vh * 0.95f, u * 0.27f, Color.argb(b, 215, 205, 195), Paint.Align.CENTER);
            pText.setLetterSpacing(0f);
        }
    }

    private void drawFinale(Canvas c) {
        float u = u(), cx = vw / 2f, t = game.finaleT, bt = game.finaleBoxT;
        pTitle.setTextAlign(Paint.Align.CENTER);
        switch (game.finalePhase) {
            case Game.F_KNEEL: {
                float a = Math.min(1f, Math.max(0f, t - 1.4f) / 0.9f);
                if (a <= 0f) break;
                int al = (int) (a * (175 + 60 * Math.sin(now() * 2.4)));
                pTitle.setTextSize(u * 0.85f);
                pTitle.setLetterSpacing(0.3f);
                pTitle.setColor(Color.argb((int) (al * 0.8f), 0, 0, 0));
                c.drawText(Story.FINALE_WIND, cx + u * 0.05f, vh * 0.3f + u * 0.05f, pTitle);
                pTitle.setColor(Color.argb(al, 210, 198, 180));
                c.drawText(Story.FINALE_WIND, cx, vh * 0.3f, pTitle);
                pText.setLetterSpacing(0.25f);
                text(c, "TAP", cx, vh * 0.3f + u * 0.6f, u * 0.25f, Color.argb((int) (a * 120), 215, 205, 195), Paint.Align.CENTER);
                pText.setLetterSpacing(0f);
                break;
            }
            case Game.F_SEEK: {
                float a = envelope(bt, 0.15f, 0.5f, 3.4f, 1.0f);
                if (a > 0f) {
                    pTitle.setTextSize(u * 1.0f);
                    pTitle.setLetterSpacing(0.3f);
                    pTitle.setColor(Color.argb((int) (200 * a), 0, 0, 0));
                    c.drawText(Story.FINALE_FIND, cx + u * 0.05f, vh * 0.3f + u * 0.05f, pTitle);
                    pTitle.setColor(Color.argb((int) (235 * a), 165, 22, 16));
                    c.drawText(Story.FINALE_FIND, cx, vh * 0.3f, pTitle);
                    paragraph(c, Story.FINALE_FIND_SUB, vh * 0.3f + u * 0.25f, u * 0.38f, proseWidth(),
                            Color.argb((int) (200 * a), 200, 190, 178), true);
                }
                float b = envelope(bt, 5.5f, 0.6f, 7.7f, 1.3f);
                if (b > 0f) paragraph(c, Story.FINALE_HINT, vh * 0.24f, u * 0.44f, proseWidth(), Color.argb((int) (215 * b), 200, 190, 178), true);
                break;
            }
            case Game.F_FOUND: {
                float[] at = {0.2f, 3f, 7.4f}, until = {2.6f, 6.6f, 11f};
                for (int i = 0; i < Story.FOUND_LINES.length; i++) {
                    float a = envelope(t, at[i], 0.9f, until[i], 1.0f);
                    if (a > 0f) paragraph(c, Story.FOUND_LINES[i], vh * 0.78f, u * (i == 0 ? 0.46f : 0.38f), proseWidth(),
                            Color.argb((int) (225 * a), 215, 205, 192), i == 0);
                }
                break;
            }
            default:
                break;
        }
    }

    private void drawEnding(Canvas c) {
        c.drawColor(Color.BLACK);
        float u = u(), cx = vw / 2f;
        int e = Math.max(1, Math.min(2, game.ending));
        String[] lines = Story.ENDINGS[e];
        int n = lines.length;
        float size = u * 0.32f, maxW = proseWidth(), gap = size * 0.7f, total = 0f;
        for (String l : lines) total += paragraphHeight(l, size, maxW) + gap;
        total -= gap;
        float top = vh * 0.08f, bottom = vh * 0.64f;
        float y = top + Math.max(0f, (bottom - top - total) * 0.5f);
        for (int i = 0; i < n; i++) {
            float a = pageAlpha(i);
            float h = paragraphHeight(lines[i], size, maxW);
            boolean last = i == n - 1;
            int col = last && e == Story.ENDING_LOST ? Color.argb((int) (235 * a), 175, 30, 24) : Color.argb((int) (235 * a), 205, 197, 186);
            if (a > 0f) paragraph(c, lines[i], y + (1f - a) * size * 0.4f, size, maxW, col, last);
            y += h + gap;
        }
        // its name
        float ta = pageAlpha(n);
        if (ta > 0f) {
            pTitle.setTextAlign(Paint.Align.CENTER);
            pTitle.setTextSize(u * 1.15f);
            pTitle.setLetterSpacing(0.2f);
            boolean lost = e == Story.ENDING_LOST;
            pTitle.setColor(Color.argb((int) (230 * ta), lost ? 150 : 215, lost ? 14 : 205, lost ? 12 : 188));
            c.drawText(Story.ENDING_TITLE[e], cx, vh * 0.77f, pTitle);
        }
        // and what it cost
        float sa = pageAlpha(n + 1);
        if (sa > 0f) {
            int col = Color.argb((int) (170 * sa), 165, 155, 145);
            int k = game.catches;
            pText.setLetterSpacing(0.08f);
            text(c, "it caught you " + k + (k == 1 ? " time" : " times") + "      " + clock(game.storyTime) + " in the dark",
                    cx, vh * 0.845f, u * 0.3f, col, Paint.Align.CENTER);
            text(c, "endings found  " + Integer.bitCount(game.endingsFound & 3) + " / 2", cx, vh * 0.895f, u * 0.25f,
                    Color.argb((int) (120 * sa), 150, 140, 130), Paint.Align.CENTER);
            pText.setLetterSpacing(0f);
        }
        if (game.pageLines >= n + 2 && game.pageLineT > 1.6f) {
            int b = (int) ((145 + 70 * Math.sin(now() * 2.4)) * Math.min(1f, (game.pageLineT - 1.6f) / 0.8f));
            pText.setLetterSpacing(0.25f);
            text(c, "TAP", cx, vh * 0.96f, u * 0.25f, Color.argb(b, 215, 205, 195), Paint.Align.CENTER);
            pText.setLetterSpacing(0f);
        }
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
        int le = Math.max(0, Math.min(2, game.lastEnding));
        text(c, Story.TITLE_AFTER[le], cx, vh * 0.29f, u * 0.34f, sub, Paint.Align.CENTER);
        int found = Integer.bitCount(game.endingsFound & 3);
        if (found > 0) {
            pText.setLetterSpacing(0.2f);
            text(c, "ENDINGS FOUND  " + found + " / 2", cx, vh * 0.345f, u * 0.22f,
                    Color.argb((int) (120 * in), 150, 140, 130), Paint.Align.CENTER);
            pText.setLetterSpacing(0f);
        }

        // start
        int best = game.best;
        int pulse = (int) ((150 + 100 * Math.sin(t * 2.6)) * in);
        float by = vh * 0.72f;
        if (best > 1) {
            float bh = u * 0.8f, gap = u * 0.35f;
            String cont = "CONTINUE  \u00b7  CHAPTER " + Story.NUMERALS[Math.min(best, Story.CHAPTERS) - 1];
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

        // message: a line in capitals, and sometimes something remembered under it
        float mt = game.msgT;
        String head = game.msgHead, body = game.msgBody;
        if (mt > 0f && head != null) {
            float fadeIn = Math.min(1f, (game.msgDur - mt) / 0.3f), fadeOut = Math.min(1f, mt / 0.8f);
            float a = Math.max(0f, Math.min(fadeIn, fadeOut));
            pText.setLetterSpacing(0.12f);
            float hy = body == null ? vh * 0.8f : vh * 0.72f;
            shadowText(c, head, vw / 2f, hy, u * 0.36f, Color.argb((int) (230 * a), 215, 205, 195));
            pText.setLetterSpacing(0f);
            if (body != null) {
                // the second part fades in a moment later
                float a2 = a * Math.min(1f, Math.max(0f, game.msgDur - mt - 0.5f) / 0.8f);
                if (a2 > 0f) paragraph(c, body, hy + u * 0.22f, u * 0.32f, Math.min(vw * 0.6f, u * 12f),
                        Color.argb((int) (220 * a2), 200, 190, 178), true);
            }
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
        int ch = Math.max(0, Math.min(Story.CHAPTERS - 1, game.chapter));
        text(c, "chapter " + Story.NUMERALS[ch] + "   \u00b7   " + Story.TITLES[ch].toLowerCase(Locale.ROOT), cx, vh * 0.55f, u * 0.36f,
                Color.argb((int) (a * 0.7f), 170, 160, 150), Paint.Align.CENTER);
        if (t > 1.5f) {
            int b = (int) (140 + 100 * Math.sin(t * 2.6));
            text(c, "TAP TO TRY AGAIN", cx, vh * 0.74f, u * 0.45f, Color.argb(b, 220, 210, 200), Paint.Align.CENTER);
        }
    }

    private void drawEscaped(Canvas c) {
        // through the door, and down the stairs to the next chapter
        float t = game.stateT, u = u();
        float a = envelope(t, 1.0f, 0.8f, 2.7f, 0.6f);
        if (a > 0f) paragraph(c, "the stairs only lead further down.", vh * 0.47f, u * 0.38f, proseWidth(),
                Color.argb((int) (200 * a), 175, 165, 152), true);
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
        if (state != Game.PLAY && state != Game.FINALE) releaseAll();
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
                    case Game.CARD:
                    case Game.ENDING:
                        input.tap();
                        break;
                    case Game.PLAY:
                        playDown(id, x, y);
                        break;
                    case Game.FINALE:
                        // on your knees: only looking, and a tap
                        if (lookId < 0) {
                            lookId = id;
                            lookLastX = tapX = x;
                            lookLastY = tapY = y;
                            tapT = now();
                        }
                        break;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (state != Game.PLAY && state != Game.FINALE) break;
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
                if (id == lookId) {
                    if (state == Game.FINALE && Math.hypot(e.getX(idx) - tapX, e.getY(idx) - tapY) < u() * 0.4f
                            && now() - tapT < 0.5f) input.tap();
                    lookId = -1;
                }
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
