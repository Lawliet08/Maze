package com.hollows.maze;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.Random;

/** All art is generated at startup: no bitmaps ship with the app. */
final class Textures {

    /** A texture: RGB pixels (alpha 0 = transparent for sprites) plus a per-pixel glow level. */
    static final class Tex {
        final int w, h;
        final int[] px;
        final int[] em; // emissive 0..256: how much the pixel glows in the dark

        Tex(int w, int h) {
            this.w = w;
            this.h = h;
            px = new int[w * h];
            em = new int[w * h];
        }
    }

    static final int S = 64;

    final Tex[] walls = new Tex[5]; // index = tile value (1..4)
    final Tex doorLocked, doorOpen, floor, ceil;
    final Tex stalker, key, battery;
    final Bitmap scareFace;

    Textures() {
        Random r = new Random(1337);
        walls[1] = brick(r);
        walls[2] = blood(brick(r), r);
        walls[3] = scratches(brick(r), r);
        walls[4] = handprint(brick(r), r);
        walls[0] = walls[1];
        doorLocked = door(r, Color.rgb(255, 40, 30));
        doorOpen = door(r, Color.rgb(60, 255, 90));
        floor = floor(r);
        ceil = ceiling(r);
        stalker = stalker();
        key = key();
        battery = battery();
        scareFace = scareFace();
    }

    // ---------------------------------------------------------------- noise helpers

    private static float hash(int x, int y, int seed) {
        int h = x * 374761393 + y * 668265263 + seed * 982451653;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xffffff) / (float) 0xffffff;
    }

    /** Tileable value noise in 0..1. */
    private static float vnoise(float x, float y, int period, int seed) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        int xa = Math.floorMod(x0, period), xb = Math.floorMod(x0 + 1, period);
        int ya = Math.floorMod(y0, period), yb = Math.floorMod(y0 + 1, period);
        float a = hash(xa, ya, seed), b = hash(xb, ya, seed), c = hash(xa, yb, seed), d = hash(xb, yb, seed);
        return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fy;
    }

    private static float fbm(float x, float y, int period, int seed) {
        return vnoise(x, y, period, seed) * 0.55f + vnoise(x * 2, y * 2, period * 2, seed + 7) * 0.3f
                + vnoise(x * 4, y * 4, period * 4, seed + 13) * 0.15f;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }

    private static int rgb(float r, float g, float b) {
        return 0xff000000 | clamp((int) r) << 16 | clamp((int) g) << 8 | clamp((int) b);
    }

    private static int mix(int c, int r, int g, int b, float f) {
        int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
        return rgb(cr + (r - cr) * f, cg + (g - cg) * f, cb + (b - cb) * f);
    }

    // ---------------------------------------------------------------- walls

    private static Tex brick(Random r) {
        Tex t = new Tex(S, S);
        int seed = r.nextInt(1000);
        for (int y = 0; y < S; y++) {
            int row = y / 8;
            int off = (row % 2) * 8;
            for (int x = 0; x < S; x++) {
                int bx = ((x + off) % S) / 16;
                boolean mortar = y % 8 == 0 || (x + off) % 16 == 0;
                float n = hash(x, y, seed) * 14 - 7;
                float stain = fbm(x / 16f, y / 16f, 4, seed);
                float grime = 1f - 0.45f * (y / 64f) * (y / 64f) - 0.35f * Math.max(0, stain - 0.45f);
                int c;
                if (mortar) {
                    c = rgb(30 + n, 28 + n, 25 + n);
                } else {
                    float v = hash(row, bx, seed + 3) * 22 - 11;
                    c = rgb((80 + v + n) * grime, (70 + v + n) * grime, (60 + v * 0.8f + n) * grime);
                    // chipped edges
                    if (hash(x, y, seed + 9) > 0.985f) c = rgb(24, 22, 20);
                }
                t.px[y * S + x] = c;
            }
        }
        return t;
    }

    private static Tex blood(Tex t, Random r) {
        int seed = r.nextInt(1000);
        int cx = 16 + r.nextInt(32), cy = 14 + r.nextInt(16);
        for (int y = 0; y < S; y++) {
            for (int x = 0; x < S; x++) {
                float dx = x - cx, dy = (y - cy) * 1.2f;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                float edge = 9 + fbm(x / 6f, y / 6f, 11, seed) * 9;
                if (d < edge) {
                    float f = 0.75f + 0.25f * hash(x, y, seed);
                    t.px[y * S + x] = mix(t.px[y * S + x], 95, 6, 8, f);
                }
            }
        }
        // drips
        int drips = 4 + r.nextInt(4);
        for (int i = 0; i < drips; i++) {
            int x = cx - 10 + r.nextInt(20);
            int y0 = cy, len = 10 + r.nextInt(34);
            int wdt = r.nextInt(3) == 0 ? 2 : 1;
            for (int y = y0; y < Math.min(S, y0 + len); y++) {
                float f = 0.85f * (1f - (y - y0) / (float) len * 0.5f);
                for (int k = 0; k < wdt; k++) {
                    int xx = Math.floorMod(x + k, S);
                    t.px[y * S + xx] = mix(t.px[y * S + xx], 80, 4, 6, f);
                }
            }
        }
        return t;
    }

    private static Tex scratches(Tex t, Random r) {
        int sets = 2;
        for (int s = 0; s < sets; s++) {
            float x0 = 14 + r.nextInt(30), y0 = 8 + r.nextInt(16);
            float ang = (float) Math.toRadians(70 + r.nextInt(30));
            float len = 22 + r.nextInt(14);
            for (int k = 0; k < 4; k++) {
                float sx = x0 + k * 4, sy = y0 + k * 1.5f;
                for (float l = 0; l < len - k * 2; l += 0.5f) {
                    int x = Math.floorMod((int) (sx + Math.cos(ang) * l), S);
                    int y = (int) (sy + Math.sin(ang) * l);
                    if (y < 0 || y >= S) continue;
                    t.px[y * S + x] = rgb(18, 15, 14);
                    int x2 = Math.floorMod(x + 1, S);
                    t.px[y * S + x2] = mix(t.px[y * S + x2], 140, 128, 112, 0.5f);
                }
            }
        }
        return t;
    }

    private static float segDist(float px, float py, float ax, float ay, float bx, float by) {
        float vx = bx - ax, vy = by - ay;
        float u = ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy);
        u = Math.max(0, Math.min(1, u));
        float dx = px - (ax + vx * u), dy = py - (ay + vy * u);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static Tex handprint(Tex t, Random r) {
        int seed = r.nextInt(1000);
        float cx = 32, cy = 40;
        float[][] fingers = {{-50, 13}, {-22, 15}, {2, 15}, {25, 13}, {68, 10}};
        for (int y = 0; y < S; y++) {
            for (int x = 0; x < S; x++) {
                float dx = (x - cx) / 8f, dy = (y - cy) / 9f;
                boolean in = dx * dx + dy * dy < 1;
                for (float[] f : fingers) {
                    double a = Math.toRadians(f[0] - 90);
                    float bx = cx + (float) Math.cos(a) * 6, by = cy + (float) Math.sin(a) * 7;
                    float ex = cx + (float) Math.cos(a) * (6 + f[1]), ey = cy + (float) Math.sin(a) * (7 + f[1]);
                    if (segDist(x, y, bx, by, ex, ey) < 2.6f) in = true;
                }
                if (in && hash(x, y, seed) > 0.18f) {
                    t.px[y * S + x] = mix(t.px[y * S + x], 85, 8, 8, 0.85f);
                }
                // smear running down
                if (y > cy + 8 && Math.abs(x - cx) < 6 && hash(x, y / 3, seed + 1) > 0.55f) {
                    t.px[y * S + x] = mix(t.px[y * S + x], 70, 6, 6, 0.6f);
                }
            }
        }
        return t;
    }

    private static Tex door(Random r, int signColor) {
        Tex t = new Tex(S, S);
        int seed = r.nextInt(1000);
        for (int y = 0; y < S; y++) {
            for (int x = 0; x < S; x++) {
                float n = fbm(x / 10f, y / 10f, 7, seed);
                float rust = Math.max(0, n - 0.45f) * 2.2f;
                float base = 48 + hash(x, y, seed) * 10;
                int c = rgb(base + rust * 55, base - 2 + rust * 18, base + 2 - rust * 10);
                if (x < 4 || x > 59 || y < 3) c = rgb(20, 18, 17); // frame
                if (y % 16 == 15) c = rgb(28, 26, 25); // plate seams
                if ((x == 8 || x == 55) && y % 8 == 4) c = rgb(110, 100, 90); // rivets
                if (x >= 46 && x <= 50 && y >= 34 && y <= 37) c = rgb(130, 120, 100); // handle
                t.px[y * S + x] = c;
            }
        }
        // illuminated sign
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        p.setTextSize(13);
        p.setTextAlign(Paint.Align.CENTER);
        cv.drawText("EXIT", 32, 21, p);
        int[] m = new int[S * S];
        b.getPixels(m, 0, S, 0, 0, S, S);
        b.recycle();
        int sr = Color.red(signColor), sg = Color.green(signColor), sb = Color.blue(signColor);
        for (int y = 8; y < 26; y++) {
            for (int x = 12; x < 52; x++) {
                int i = y * S + x;
                float a = (m[i] >>> 24) / 255f;
                if (a > 0.1f) {
                    t.px[i] = rgb(sr * a + 20, sg * a + 10, sb * a + 10);
                    t.em[i] = (int) (256 * a);
                } else {
                    t.px[i] = rgb(sr * 0.18f, sg * 0.18f, sb * 0.18f);
                    t.em[i] = 50;
                }
            }
        }
        return t;
    }

    private static Tex floor(Random r) {
        Tex t = new Tex(S, S);
        int seed = r.nextInt(1000);
        for (int y = 0; y < S; y++) {
            for (int x = 0; x < S; x++) {
                float n = hash(x, y, seed) * 12 - 6;
                float puddle = fbm(x / 16f, y / 16f, 4, seed);
                float g = 52 + n - Math.max(0, puddle - 0.5f) * 70;
                int c = rgb(g, g - 2, g - 5);
                if (x % 32 == 0 || y % 32 == 0) c = rgb(22, 21, 20);
                // cracks
                if (Math.abs(fbm(x / 9f, y / 9f, 7, seed + 5) - 0.5f) < 0.015f) c = rgb(18, 17, 16);
                t.px[y * S + x] = c;
            }
        }
        return t;
    }

    private static Tex ceiling(Random r) {
        Tex t = new Tex(S, S);
        int seed = r.nextInt(1000);
        for (int y = 0; y < S; y++) {
            for (int x = 0; x < S; x++) {
                float n = hash(x, y, seed) * 8 - 4;
                float stain = fbm(x / 12f, y / 12f, 5, seed);
                float g = 40 + n - Math.max(0, stain - 0.5f) * 50;
                int c = rgb(g + 2, g, g - 4 + Math.max(0, stain - 0.6f) * 10);
                if (x % 16 == 0 || y % 16 == 0) c = rgb(24, 23, 22);
                t.px[y * S + x] = c;
            }
        }
        return t;
    }

    // ---------------------------------------------------------------- sprites

    private static Tex fromBitmap(Bitmap b) {
        Tex t = new Tex(b.getWidth(), b.getHeight());
        b.getPixels(t.px, 0, t.w, 0, 0, t.w, t.h);
        for (int i = 0; i < t.px.length; i++) {
            if ((t.px[i] >>> 24) < 110) t.px[i] = 0;
            else t.px[i] |= 0xff000000;
        }
        return t;
    }

    private static Tex stalker() {
        int W = 64, H = 128;
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStyle(Paint.Style.STROKE);
        int body = Color.rgb(34, 31, 36);
        int skin = Color.rgb(58, 54, 58);

        // legs
        p.setColor(body);
        p.setStrokeWidth(4.5f);
        c.drawLine(28, 78, 24, 126, p);
        c.drawLine(36, 78, 41, 126, p);
        // arms: far too long, hanging past the knees
        p.setStrokeWidth(3.2f);
        Path arm = new Path();
        arm.moveTo(22, 36);
        arm.quadTo(10, 64, 9, 104);
        c.drawPath(arm, p);
        arm.reset();
        arm.moveTo(42, 36);
        arm.quadTo(55, 62, 57, 100);
        c.drawPath(arm, p);
        // claws
        p.setStrokeWidth(1.4f);
        p.setColor(skin);
        for (int i = -2; i <= 2; i++) {
            c.drawLine(9, 104, 9 + i * 2.2f, 116, p);
            c.drawLine(57, 100, 57 + i * 2.2f, 112, p);
        }
        // torso
        p.setStyle(Paint.Style.FILL);
        p.setColor(body);
        Path torso = new Path();
        torso.moveTo(20, 34);
        torso.lineTo(44, 34);
        torso.lineTo(39, 82);
        torso.lineTo(25, 82);
        torso.close();
        c.drawPath(torso, p);
        // ribs
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f);
        p.setColor(skin);
        for (int i = 0; i < 5; i++) {
            float y = 42 + i * 6;
            c.drawLine(32, y, 23 + i, y + 3, p);
            c.drawLine(32, y, 41 - i, y + 3, p);
        }
        // neck + head (tilted)
        p.setStyle(Paint.Style.FILL);
        p.setColor(body);
        c.drawRect(29, 26, 35, 36, p);
        c.save();
        c.rotate(-14, 32, 18);
        p.setColor(skin);
        c.drawOval(23, 2, 41, 30, p);
        // hollow mouth
        p.setColor(Color.rgb(8, 0, 0));
        c.drawOval(28, 19, 36, 29, p);
        // eyes
        p.setColor(Color.WHITE);
        c.drawCircle(28, 13, 2.4f, p);
        c.drawCircle(36, 13, 2.4f, p);
        c.restore();

        Tex t = fromBitmap(b);
        b.recycle();
        for (int i = 0; i < t.px.length; i++) {
            int px = t.px[i];
            if (px == 0) continue;
            int r = (px >> 16) & 255, g = (px >> 8) & 255, bl = px & 255;
            if (r > 170 && g > 170 && bl > 170) { // eyes glow
                t.em[i] = 320;
                t.px[i] = 0xfff4eedc;
            }
        }
        return t;
    }

    private static Tex key() {
        Bitmap b = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.rgb(212, 170, 70));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3.5f);
        c.drawCircle(10, 16, 6, p);
        p.setStyle(Paint.Style.FILL);
        c.drawRect(15, 14.5f, 30, 18, p);
        c.drawRect(24, 18, 27, 23, p);
        c.drawRect(19, 18, 22, 22, p);
        Tex t = fromBitmap(b);
        b.recycle();
        for (int i = 0; i < t.px.length; i++) if (t.px[i] != 0) t.em[i] = 150;
        return t;
    }

    private static Tex battery() {
        Bitmap b = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.rgb(40, 90, 50));
        c.drawRect(10, 8, 22, 31, p);
        p.setColor(Color.rgb(170, 170, 160));
        c.drawRect(13, 4, 19, 8, p);
        p.setColor(Color.rgb(200, 190, 60));
        c.drawRect(10, 16, 22, 21, p);
        Tex t = fromBitmap(b);
        b.recycle();
        for (int i = 0; i < t.px.length; i++) if (t.px[i] != 0) t.em[i] = 70;
        return t;
    }

    /** The face for the jump scare, drawn once into a bitmap. */
    private static Bitmap scareFace() {
        int S = 512;
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // face: long, pale, sunken
        p.setShader(new RadialGradient(256, 230, 280,
                new int[]{Color.rgb(190, 182, 170), Color.rgb(110, 100, 95), Color.rgb(20, 14, 14)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawOval(86, 10, 426, 520, p);
        p.setShader(null);
        // cheek hollows (soft-edged)
        p.setShader(new RadialGradient(150, 330, 70, new int[]{Color.argb(170, 25, 15, 15), Color.argb(0, 25, 15, 15)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawOval(80, 250, 220, 420, p);
        p.setShader(new RadialGradient(362, 330, 70, new int[]{Color.argb(170, 25, 15, 15), Color.argb(0, 25, 15, 15)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawOval(292, 250, 432, 420, p);
        // deep, bruised eye sockets: black centre fading into the skin
        p.setShader(new RadialGradient(188, 182, 78, new int[]{Color.rgb(0, 0, 0), Color.rgb(0, 0, 0), Color.argb(0, 40, 10, 10)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawOval(100, 100, 276, 264, p);
        p.setShader(new RadialGradient(324, 176, 82, new int[]{Color.rgb(0, 0, 0), Color.rgb(0, 0, 0), Color.argb(0, 40, 10, 10)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawOval(236, 90, 412, 262, p);
        p.setShader(null);
        // mismatched pin-prick pupils
        p.setColor(Color.WHITE);
        c.drawCircle(194, 186, 6, p);
        c.drawCircle(316, 172, 5, p);
        // gaping mouth
        p.setShader(new LinearGradient(0, 280, 0, 500,
                Color.rgb(60, 0, 0), Color.rgb(5, 0, 0), Shader.TileMode.CLAMP));
        Path m = new Path();
        m.moveTo(190, 290);
        m.cubicTo(220, 270, 292, 270, 322, 290);
        m.cubicTo(345, 380, 300, 500, 256, 505);
        m.cubicTo(212, 500, 167, 380, 190, 290);
        c.drawPath(m, p);
        p.setShader(null);
        // teeth
        p.setColor(Color.rgb(200, 190, 160));
        for (int i = 0; i < 7; i++) {
            float x = 200 + i * 16;
            Path tooth = new Path();
            tooth.moveTo(x, 288);
            tooth.lineTo(x + 12, 288);
            tooth.lineTo(x + 6, 318 + (i % 2) * 10);
            tooth.close();
            c.drawPath(tooth, p);
        }
        // cracks
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setStrokeWidth(2);
        p.setColor(Color.argb(110, 40, 10, 10));
        Random r = new Random(7);
        for (int k = 0; k < 9; k++) {
            float x = 120 + r.nextInt(270), y = 40 + r.nextInt(120);
            Path cr = new Path();
            cr.moveTo(x, y);
            for (int s = 0; s < 5; s++) {
                x += r.nextInt(40) - 20;
                y += 14 + r.nextInt(26);
                cr.lineTo(x, y);
            }
            c.drawPath(cr, p);
        }
        // tears of blood from the sockets
        p.setStrokeWidth(6);
        p.setColor(Color.rgb(110, 0, 0));
        c.drawLine(176, 228, 170, 330, p);
        c.drawLine(336, 228, 344, 350, p);
        int[] px = new int[S * S];
        b.getPixels(px, 0, S, 0, 0, S, S);
        for (int i = 0; i < px.length; i++) {
            int a = px[i] >>> 24;
            if (a == 0) continue;
            float n = 0.75f + 0.25f * r.nextFloat();
            int rr = (int) (((px[i] >> 16) & 255) * n), gg = (int) (((px[i] >> 8) & 255) * n), bb = (int) ((px[i] & 255) * n);
            px[i] = a << 24 | rr << 16 | gg << 8 | bb;
        }
        b.setPixels(px, 0, S, 0, 0, S, S);
        return b;
    }
}
