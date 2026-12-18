package com.hollows.maze.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;

import com.hollows.maze.Level;

import java.util.Random;

/** Canvas-painted art: the exit sign and the decal atlas (blood writing, prints, drawings...). */
public final class Art {
    private Art() {
    }

    public static final int ATLAS = 1024;

    /** Atlas rectangle {x, y, w, h} for a decal kind (writings use their variant). */
    public static int[] rect(int kind, int variant) {
        switch (kind) {
            case Level.D_WRITING: return new int[]{(variant % 2) * 512, (variant / 2) * 96, 512, 96};
            case Level.D_HAND: return new int[]{0, 384, 128, 128};
            case Level.D_HAND2: return new int[]{128, 384, 128, 128};
            case Level.D_SMEAR: return new int[]{256, 384, 256, 128};
            case Level.D_TALLY: return new int[]{512, 384, 256, 128};
            case Level.D_CLAW: return new int[]{768, 384, 256, 128};
            case Level.D_POOL: return new int[]{0, 512, 384, 384};
            case Level.D_SPLATTER: return new int[]{384, 512, 256, 256};
            case Level.D_DRAWING: return new int[]{640, 512, 384, 384};
            default: return new int[]{384, 768, 256, 256}; // footprints
        }
    }

    /** Roughness used when lighting a decal: fresh blood is glossy, scratches and paper are not. */
    public static float roughness(int kind) {
        switch (kind) {
            case Level.D_TALLY:
            case Level.D_CLAW:
            case Level.D_DRAWING:
                return 0.9f;
            case Level.D_POOL:
                return 0.14f;
            case Level.D_WRITING:
                return 0.55f;
            default:
                return 0.42f;
        }
    }

    public static Bitmap sign() {
        Bitmap b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(150);
        c.save();
        c.scale(1f, 3.1f);
        c.drawText("EXIT", 256, 132, p);
        c.restore();
        return b;
    }

    // ------------------------------------------------------------------ atlas

    private static final int BLOOD = Color.rgb(86, 9, 7), BLOOD_DARK = Color.rgb(46, 6, 4);

    /** Height of the band at the top of the atlas that holds the eight writings. */
    public static final int WRITING_H = 384;

    public static Bitmap atlas() {
        Bitmap b = Bitmap.createBitmap(ATLAS, ATLAS, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Random r = new Random(666);
        for (int k = 0; k < Level.WRITINGS.length; k++) writing(c, rect(Level.D_WRITING, k), Level.WRITINGS[k], r);
        hand(c, rect(Level.D_HAND, 0), r, false, 1f);
        hand(c, rect(Level.D_HAND2, 0), r, true, 1f);
        smear(c, rect(Level.D_SMEAR, 0), r);
        tally(c, rect(Level.D_TALLY, 0), r);
        claw(c, rect(Level.D_CLAW, 0), r);
        pool(c, rect(Level.D_POOL, 0), r);
        splatter(c, rect(Level.D_SPLATTER, 0), r);
        drawing(c, rect(Level.D_DRAWING, 0), r);
        footprints(c, rect(Level.D_FOOTPRINTS, 0), r);
        // dried, uneven texture over everything painted in blood
        int[] px = new int[ATLAS * ATLAS];
        b.getPixels(px, 0, ATLAS, 0, 0, ATLAS, ATLAS);
        dry(px, ATLAS, rect(Level.D_DRAWING, 0));
        b.setPixels(px, 0, ATLAS, 0, 0, ATLAS, ATLAS);
        return b;
    }

    /** Just the band of writings (the top of the atlas), painted with other words. */
    public static Bitmap writings(String[] texts) {
        Bitmap b = Bitmap.createBitmap(ATLAS, WRITING_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Random r = new Random(666);
        for (int k = 0; k < texts.length && k < 8; k++) writing(c, rect(Level.D_WRITING, k), texts[k], r);
        int[] px = new int[ATLAS * WRITING_H];
        b.getPixels(px, 0, ATLAS, 0, 0, ATLAS, WRITING_H);
        dry(px, WRITING_H, rect(Level.D_DRAWING, 0));
        b.setPixels(px, 0, ATLAS, 0, 0, ATLAS, WRITING_H);
        return b;
    }

    /** Rows 0..h of the atlas: blood dries uneven and patchy (the drawing is paper, and is left alone). */
    private static void dry(int[] px, int h, int[] dr) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < ATLAS; x++) {
                int i = y * ATLAS + x;
                int a = px[i] >>> 24;
                if (a == 0) continue;
                if (x >= dr[0] && y >= dr[1] && x < dr[0] + dr[2] && y < dr[1] + dr[3]) continue;
                float n = noise(x * 0.09f, y * 0.09f) * 0.6f + noise(x * 0.35f, y * 0.35f) * 0.4f;
                float k = 0.68f + 0.5f * n;
                int na = Math.min(255, (int) (a * k));
                float shade = 0.75f + 0.45f * noise(x * 0.05f + 50, y * 0.05f);
                int rr = Math.min(255, (int) (((px[i] >> 16) & 255) * shade));
                int gg = Math.min(255, (int) (((px[i] >> 8) & 255) * shade));
                int bb = Math.min(255, (int) ((px[i] & 255) * shade));
                px[i] = na << 24 | rr << 16 | gg << 8 | bb;
            }
        }
    }

    private static float hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return ((h ^ (h >>> 16)) & 0xffffff) / (float) 0xffffff;
    }

    private static float noise(float x, float y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        float a = hash(x0, y0), b = hash(x0 + 1, y0), c = hash(x0, y0 + 1), d = hash(x0 + 1, y0 + 1);
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy;
    }

    private static Paint fill(int color, int alpha) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setAlpha(alpha);
        p.setStyle(Paint.Style.FILL);
        return p;
    }

    private static Paint stroke(int color, int alpha, float w) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setAlpha(alpha);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setStrokeCap(Paint.Cap.ROUND);
        return p;
    }

    private static void drip(Canvas c, float x, float y, float len, float w, int alpha) {
        Paint p = stroke(BLOOD, alpha, w);
        c.drawLine(x, y, x + (float) Math.sin(y) * 0.8f, y + len, p);
        c.drawCircle(x, y + len, w * 0.9f, fill(BLOOD, alpha));
    }

    /** Finger-painted words: smeared, uneven strokes; each letter wobbles and some of them run. */
    private static void writing(Canvas c, int[] rc, String text, Random r) {
        Paint p = fill(BLOOD, 235);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        float size = 64;
        p.setTextSize(size);
        float w = p.measureText(text);
        size = Math.min(62f, size * 430f / w);
        p.setTextSize(size);
        w = p.measureText(text) * 1.07f;
        float x = rc[0] + (rc[2] - w) / 2f, base = rc[1] + 18 + size * 0.75f;
        for (int i = 0; i < text.length(); i++) {
            String ch = text.substring(i, i + 1);
            float cw = p.measureText(ch);
            float jy = (r.nextFloat() - 0.5f) * 8f;
            float sc = 0.9f + r.nextFloat() * 0.2f;
            float rot = (r.nextFloat() - 0.5f) * 16f;
            // several passes, slightly offset, like a finger going over the letter again
            for (int pass = 0; pass < 3; pass++) {
                c.save();
                c.rotate(rot + (r.nextFloat() - 0.5f) * 3f, x + cw / 2, base + jy);
                c.translate((r.nextFloat() - 0.5f) * 3f, (r.nextFloat() - 0.5f) * 3f);
                c.scale(sc, sc, x + cw / 2, base + jy);
                p.setStyle(Paint.Style.FILL_AND_STROKE);
                p.setStrokeWidth(pass == 0 ? 3.5f : 1.0f + r.nextFloat() * 2f);
                p.setColor(pass == 2 ? BLOOD_DARK : BLOOD);
                p.setAlpha(pass == 0 ? 225 + r.nextInt(30) : 120 + r.nextInt(80));
                c.drawText(ch, x, base + jy, p);
                c.restore();
            }
            if (!ch.equals(" ") && r.nextFloat() < 0.5f) {
                float maxLen = rc[1] + rc[3] - 4 - base;
                drip(c, x + cw * (0.25f + 0.5f * r.nextFloat()), base - 3, Math.max(4f, maxLen * (0.3f + 0.7f * r.nextFloat())),
                        1.5f + r.nextFloat() * 2f, 205);
            }
            x += cw * 1.07f;
        }
    }

    private static void hand(Canvas c, int[] rc, Random r, boolean mirror, float alphaScale) {
        float s = rc[2] / 128f;
        c.save();
        c.translate(rc[0] + rc[2] / 2f, rc[1] + rc[3] / 2f + 8 * s);
        if (mirror) c.scale(-1f, 1f);
        c.rotate((r.nextFloat() - 0.5f) * 30f);
        c.scale(s, s);
        int a = (int) (225 * alphaScale);
        Paint p = fill(BLOOD, a);
        c.drawOval(-22, -10, 22, 34, p);
        float[][] fingers = {{-26, -62, 9}, {-9, -70, 9.5f}, {8, -68, 9}, {24, -56, 8}};
        Paint fs = stroke(BLOOD, a, 15);
        for (float[] f : fingers) {
            float bx = f[0] * 0.6f, by = -6;
            fs.setStrokeWidth(f[2] * 1.6f);
            c.drawLine(bx, by, f[0], f[1], fs);
        }
        fs.setStrokeWidth(14);
        c.drawLine(18, 18, 44, -8, fs);
        c.restore();
    }

    private static void smear(Canvas c, int[] rc, Random r) {
        int[] hr = {rc[0] + 4, rc[1], 128, 128};
        hand(c, hr, r, false, 0.95f);
        // the hand was dragged across the wall
        for (int k = 0; k < 4; k++) {
            float y = rc[1] + 34 + k * 17 + r.nextFloat() * 4;
            float x0 = rc[0] + 80;
            Path pth = new Path();
            pth.moveTo(x0, y);
            pth.cubicTo(x0 + 50, y + 6, x0 + 110, y + 4 + k * 3, x0 + 150 + r.nextFloat() * 20, y + 18 + k * 4);
            Paint p = stroke(BLOOD, 150 - k * 18, 12 - k * 1.5f);
            c.drawPath(pth, p);
        }
    }

    private static void scratch(Canvas c, float x0, float y0, float x1, float y1, Random r) {
        Paint dark = stroke(Color.rgb(18, 15, 13), 200, 3.2f);
        Paint light = stroke(Color.rgb(196, 188, 172), 170, 1.6f);
        float jx = (r.nextFloat() - 0.5f) * 3, jy = (r.nextFloat() - 0.5f) * 3;
        c.drawLine(x0, y0, x1 + jx, y1 + jy, dark);
        c.drawLine(x0 + 1.6f, y0 + 0.8f, x1 + jx + 1.6f, y1 + jy + 0.8f, light);
    }

    private static void tally(Canvas c, int[] rc, Random r) {
        for (int g = 0; g < 5; g++) {
            float gx = rc[0] + 14 + g * 48, gy = rc[1] + 20 + (g % 2) * 6;
            for (int k = 0; k < 4; k++) {
                float x = gx + k * 9 + r.nextFloat() * 2;
                scratch(c, x, gy + r.nextFloat() * 5, x + (r.nextFloat() - 0.5f) * 5, gy + 78 + r.nextFloat() * 8, r);
            }
            if (g < 4) scratch(c, gx - 6, gy + 66, gx + 38, gy + 12, r);
        }
    }

    private static void claw(Canvas c, int[] rc, Random r) {
        for (int k = 0; k < 4; k++) {
            float ox = rc[0] + 30 + k * 26, oy = rc[1] + 12 + k * 4;
            Path pth = new Path();
            float ex = ox + 170, ey = oy + 96 - k * 6;
            float mx = (ox + ex) / 2 + 8, my = (oy + ey) / 2 - 10;
            float wmid = 5.5f - k * 0.6f;
            // tapered gouge
            pth.moveTo(ox, oy);
            pth.quadTo(mx - wmid, my + wmid, ex, ey);
            pth.quadTo(mx + wmid, my - wmid, ox, oy);
            pth.close();
            c.drawPath(pth, fill(Color.rgb(14, 11, 9), 235));
            Paint rim = stroke(Color.rgb(176, 166, 150), 140, 1.4f);
            Path rp = new Path();
            rp.moveTo(ox + 2, oy - 1);
            rp.quadTo(mx + wmid + 2, my - wmid - 1, ex + 1, ey - 2);
            c.drawPath(rp, rim);
        }
    }

    private static void blob(Canvas c, float cx, float cy, float rad, int color, int alpha, Random r, int lobes) {
        Paint p = fill(color, alpha);
        c.drawCircle(cx, cy, rad, p);
        for (int i = 0; i < lobes; i++) {
            double a = r.nextFloat() * Math.PI * 2;
            float d = rad * (0.45f + r.nextFloat() * 0.5f);
            c.drawCircle(cx + (float) Math.cos(a) * d, cy + (float) Math.sin(a) * d, rad * (0.35f + r.nextFloat() * 0.45f), p);
        }
    }

    private static void pool(Canvas c, int[] rc, Random r) {
        float cx = rc[0] + rc[2] / 2f, cy = rc[1] + rc[3] / 2f;
        Random r2 = new Random(5);
        blob(c, cx, cy, 104, BLOOD, 235, r2, 14);
        r2 = new Random(5);
        blob(c, cx + 4, cy + 3, 92, BLOOD_DARK, 240, r2, 14);
        for (int i = 0; i < 26; i++) {
            double a = r.nextFloat() * Math.PI * 2;
            float d = 120 + r.nextFloat() * 55;
            c.drawCircle(cx + (float) Math.cos(a) * d, cy + (float) Math.sin(a) * d, 2 + r.nextFloat() * 6, fill(BLOOD, 220));
        }
    }

    private static void splatter(Canvas c, int[] rc, Random r) {
        float cx = rc[0] + rc[2] / 2f, cy = rc[1] + rc[3] * 0.4f;
        blob(c, cx, cy, 34, BLOOD, 235, r, 9);
        for (int i = 0; i < 30; i++) {
            double a = r.nextFloat() * Math.PI * 2;
            float d = 40 + r.nextFloat() * 70;
            float x = cx + (float) Math.cos(a) * d, y = cy + (float) Math.sin(a) * d;
            Paint p = stroke(BLOOD, 220, 2 + r.nextFloat() * 4);
            c.drawLine(x, y, x + (float) Math.cos(a) * (6 + r.nextFloat() * 14), y + (float) Math.sin(a) * (6 + r.nextFloat() * 14), p);
        }
        for (int i = 0; i < 6; i++) {
            float x = cx - 30 + r.nextFloat() * 60;
            drip(c, x, cy + 10, Math.min(rc[1] + rc[3] - cy - 20, 50 + r.nextFloat() * 80), 2 + r.nextFloat() * 2.5f, 215);
        }
    }

    /** A child's crayon drawing taped to the wall: a family, and something tall standing beside them. */
    private static void drawing(Canvas c, int[] rc, Random r) {
        c.save();
        c.translate(rc[0] + rc[2] / 2f, rc[1] + rc[3] / 2f);
        c.rotate(-4f);
        float hw = 150, hh = 176;
        Paint paper = fill(Color.rgb(214, 204, 178), 255);
        c.drawRect(-hw, -hh, hw, hh, paper);
        // age stains
        for (int i = 0; i < 9; i++) {
            c.drawCircle(-hw + r.nextFloat() * hw * 2, -hh + r.nextFloat() * hh * 2, 20 + r.nextFloat() * 50,
                    fill(Color.rgb(160, 136, 92), 28));
        }
        Paint tape = fill(Color.rgb(222, 214, 160), 150);
        c.save();
        c.rotate(-30, -hw + 10, -hh + 6);
        c.drawRect(-hw - 22, -hh - 4, -hw + 42, -hh + 16, tape);
        c.restore();
        c.save();
        c.rotate(28, hw - 10, -hh + 6);
        c.drawRect(hw - 42, -hh - 4, hw + 22, -hh + 16, tape);
        c.restore();
        // grass
        Paint g = stroke(Color.rgb(40, 120, 40), 230, 5);
        for (float x = -hw + 8; x < hw - 8; x += 9) c.drawLine(x, hh - 30, x + 3, hh - 46 - r.nextFloat() * 8, g);
        // house
        Paint hs = stroke(Color.rgb(150, 60, 30), 230, 5);
        c.drawRect(-128, 20, -60, 92, hs);
        Path roof = new Path();
        roof.moveTo(-136, 22);
        roof.lineTo(-94, -18);
        roof.lineTo(-52, 22);
        c.drawPath(roof, hs);
        // family holding hands
        int[] cols = {Color.rgb(40, 60, 170), Color.rgb(190, 30, 40), Color.rgb(220, 90, 150)};
        float[] hx = {-30, 10, 44};
        float[] ht = {40, 44, 70};
        for (int i = 0; i < 3; i++) {
            Paint fp = stroke(cols[i], 235, 4.5f);
            float top = ht[i], x = hx[i];
            c.drawCircle(x, top, 10, fp);
            c.drawLine(x, top + 10, x, top + 50, fp);
            c.drawLine(x, top + 50, x - 10, top + 76, fp);
            c.drawLine(x, top + 50, x + 10, top + 76, fp);
            c.drawLine(x - 18, top + 26, x + 18, top + 26, fp);
        }
        // the tall one, scribbled hard in black
        Paint bk = stroke(Color.rgb(12, 10, 10), 250, 5);
        Path body = new Path();
        float tx = 108;
        for (int i = 0; i < 40; i++) {
            float y = -120 + i * 6.5f;
            float wdt = 10 + (i > 6 ? 6 : 0);
            body.moveTo(tx - wdt + r.nextFloat() * 4, y);
            body.lineTo(tx + wdt + r.nextFloat() * 4, y + 4);
        }
        c.drawPath(body, bk);
        c.drawOval(tx - 15, -150, tx + 15, -110, fill(Color.rgb(12, 10, 10), 250));
        Paint arm = stroke(Color.rgb(12, 10, 10), 250, 4.5f);
        c.drawLine(tx - 12, -90, tx - 70, 30, arm);
        c.drawLine(tx - 70, 30, tx - 84, 52, arm);
        c.drawLine(tx - 70, 30, tx - 74, 56, arm);
        c.drawLine(tx + 12, -90, tx + 34, 40, arm);
        c.drawLine(tx - 8, 130, tx - 12, 150, arm);
        c.drawLine(tx + 8, 130, tx + 12, 150, arm);
        Paint eye = fill(Color.rgb(250, 250, 250), 255);
        c.drawCircle(tx - 6, -132, 3.5f, eye);
        c.drawCircle(tx + 6, -132, 3.5f, eye);
        // a scrawl across the top
        Paint tp = fill(Color.rgb(170, 20, 20), 230);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setTextSize(25);
        tp.setTextAlign(Paint.Align.CENTER);
        c.drawText("IT LIVES IN THE WALLS", 0, -hh + 50, tp);
        c.restore();
    }

    private static void footprints(Canvas c, int[] rc, Random r) {
        for (int i = 0; i < 6; i++) {
            float side = (i % 2 == 0) ? -1 : 1;
            float x = rc[0] + rc[2] / 2f + side * 20, y = rc[1] + rc[3] - 30 - i * 40;
            int a = 235 - i * 30;
            c.save();
            c.translate(x, y);
            c.rotate(side * 6);
            Paint p = fill(BLOOD, a);
            c.drawOval(-9, -18, 9, 6, p);
            c.drawOval(-7, 6, 7, 18, p);
            for (int t = 0; t < 4; t++) c.drawCircle(-7 + t * 4.6f, -22 + Math.abs(t - 1.5f) * 1.5f, 2.4f, p);
            c.restore();
        }
    }
}
