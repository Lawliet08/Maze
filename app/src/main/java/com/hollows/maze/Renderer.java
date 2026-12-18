package com.hollows.maze;

/**
 * Software raycaster. Draws the first-person view into an int[] framebuffer at low resolution
 * (scaled up on screen for a gritty look). Lighting is a flashlight cone plus a faint ambient
 * glow, both fading into black with distance.
 */
final class Renderer {
    static final float PLANE = 0.72f; // camera plane half-width: ~72 degree horizontal FOV
    static final int MAX_SPRITES = 32;

    final Textures tex;
    int W, H;
    int[] buf;
    private float[] zbuf;
    private int[] flashMask; // 0..256 cone of the flashlight
    private int[] vigMask;   // 0..256 vignette for ambient light
    private float P;         // projection scale: pixels per world unit at distance 1
    private int seed = 0x1234567;

    // per-frame grading
    private int rm, gm, bm;

    // sprite scratch
    private final float[] sX = new float[MAX_SPRITES], sY = new float[MAX_SPRITES];
    private final float[] sH = new float[MAX_SPRITES], sZ = new float[MAX_SPRITES], sD = new float[MAX_SPRITES];
    private final Textures.Tex[] sT = new Textures.Tex[MAX_SPRITES];
    private int sN;

    Renderer(Textures tex) {
        this.tex = tex;
    }

    void resize(int w, int h) {
        W = w;
        H = h;
        buf = new int[w * h];
        zbuf = new float[w];
        flashMask = new int[w * h];
        vigMask = new int[w * h];
        P = W / (2f * PLANE);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float dx = (x - w * 0.5f) / (h * 0.62f);
                float dy = (y - h * 0.53f) / (h * 0.58f);
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                float m = Math.max(0f, Math.min(1f, 1.25f - r * 1.15f));
                m = m * m * (3 - 2 * m);
                m += 0.45f * (float) Math.exp(-r * r * 7f); // hot spot
                // faint ring in the beam, like a cheap reflector
                m += 0.06f * (float) Math.exp(-(r - 0.72f) * (r - 0.72f) * 90f);
                flashMask[y * w + x] = (int) (m * 256);
                float vx = (x - w * 0.5f) / (w * 0.5f), vy = (y - h * 0.5f) / (h * 0.5f);
                float v = Math.max(0f, 1f - 0.55f * (vx * vx + vy * vy));
                vigMask[y * w + x] = (int) (v * 256);
            }
        }
    }

    private static int att(float d) {
        return (int) (256f / (1f + 0.095f * d * d));
    }

    private static int attE(float d) {
        return (int) (256f / (1f + 0.012f * d * d));
    }

    private int shade(int c, int l) {
        int r = ((((c >> 16) & 255) * l) >> 8) * rm >> 8;
        int g = ((((c >> 8) & 255) * l) >> 8) * gm >> 8;
        int b = (((c & 255) * l) >> 8) * bm >> 8;
        if (r > 255) r = 255;
        if (g > 255) g = 255;
        if (b > 255) b = 255;
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    void render(Game g) {
        Maze m = g.maze;
        float px = g.px, py = g.py;
        float dirX = (float) Math.cos(g.pa), dirY = (float) Math.sin(g.pa);
        float planeX = -dirY * PLANE, planeY = dirX * PLANE;
        int shakeOff = g.shake > 0 ? (int) ((Math.random() - 0.5) * g.shake * H * 0.12f) : 0;
        int hor = H / 2 + (int) (g.bob * H) + shakeOff;

        float fp = g.light ? 1.85f * g.flick : 0f;
        float amb = g.ambient;
        int fpI = (int) (fp * 256), ambI = (int) (amb * 256);

        float d = g.fear;
        rm = (int) (228 + 70 * d);
        gm = (int) (236 - 80 * d);
        bm = (int) (256 - 70 * d);

        Textures.Tex fT = tex.floor, cT = tex.ceil;
        int[] fm = flashMask, vm = vigMask, out = buf;

        // ---------------------------------------------------------- floor & ceiling
        float rdx0 = dirX - planeX, rdy0 = dirY - planeY;
        float rdx1 = dirX + planeX, rdy1 = dirY + planeY;
        for (int y = 0; y < H; y++) {
            boolean isFloor = y > hor;
            int p = isFloor ? y - hor : hor - y;
            int row = y * W;
            if (p == 0) {
                for (int x = 0; x < W; x++) out[row + x] = 0xff000000;
                continue;
            }
            float rowDist = P * 0.5f / p;
            float stepX = rowDist * (rdx1 - rdx0) / W, stepY = rowDist * (rdy1 - rdy0) / W;
            float fx = px + rowDist * rdx0, fy = py + rowDist * rdy0;
            int a = att(rowDist);
            Textures.Tex t = isFloor ? fT : cT;
            int[] tp = t.px;
            for (int x = 0; x < W; x++) {
                int tx = (int) (fx * 64) & 63, ty = (int) (fy * 64) & 63;
                fx += stepX;
                fy += stepY;
                int i = row + x;
                int l = ((fm[i] * fpI + vm[i] * ambI) >> 8) * a >> 8;
                out[i] = shade(tp[ty * 64 + tx], l);
            }
        }

        // ---------------------------------------------------------- walls
        for (int x = 0; x < W; x++) {
            float camX = 2f * x / W - 1f;
            float rdx = dirX + planeX * camX, rdy = dirY + planeY * camX;
            int mx = (int) px, my = (int) py;
            float ddx = rdx == 0 ? 1e30f : Math.abs(1f / rdx);
            float ddy = rdy == 0 ? 1e30f : Math.abs(1f / rdy);
            int stepX, stepY;
            float sdx, sdy;
            if (rdx < 0) { stepX = -1; sdx = (px - mx) * ddx; } else { stepX = 1; sdx = (mx + 1f - px) * ddx; }
            if (rdy < 0) { stepY = -1; sdy = (py - my) * ddy; } else { stepY = 1; sdy = (my + 1f - py) * ddy; }
            int side = 0, tile = 1;
            for (int it = 0; it < 128; it++) {
                if (sdx < sdy) { sdx += ddx; mx += stepX; side = 0; } else { sdy += ddy; my += stepY; side = 1; }
                tile = m.get(mx, my);
                if (tile != 0) break;
            }
            float perp = side == 0 ? sdx - ddx : sdy - ddy;
            if (perp < 0.01f) perp = 0.01f;
            zbuf[x] = perp;
            float wallX = side == 0 ? py + perp * rdy : px + perp * rdx;
            wallX -= (float) Math.floor(wallX);
            int texX = (int) (wallX * 64);
            if (side == 0 && rdx < 0) texX = 63 - texX;
            if (side == 1 && rdy > 0) texX = 63 - texX;
            texX &= 63;

            Textures.Tex t = tile == Maze.EXIT ? (g.exitOpen ? tex.doorOpen : tex.doorLocked)
                    : tex.walls[Math.min(tile, 4)];
            float lineH = P / perp;
            float top = hor - lineH * 0.5f;
            int y0 = Math.max(0, (int) Math.ceil(top));
            int y1 = Math.min(H - 1, (int) (hor + lineH * 0.5f));
            int a = att(perp);
            if (side == 1) a = a * 200 >> 8;
            int ae = attE(perp);
            float tstep = 64f / lineH;
            float tpos = (y0 - top) * tstep;
            int[] tp = t.px, te = t.em;
            for (int y = y0; y <= y1; y++) {
                int ty = (int) tpos & 63;
                tpos += tstep;
                int i = y * W + x;
                int ti = ty * 64 + texX;
                int l = ((fm[i] * fpI + vm[i] * ambI) >> 8) * a >> 8;
                int e = te[ti];
                if (e != 0) { e = e * ae >> 8; if (e > l) l = e; }
                out[i] = shade(tp[ti], l);
            }
        }

        // ---------------------------------------------------------- sprites
        sN = 0;
        for (Game.Item it : g.items) {
            if (!it.alive) continue;
            if (it.type == Game.Item.KEY) addSprite(it.x, it.y, tex.key, 0.22f, 0.28f + 0.04f * (float) Math.sin(g.time * 2.2f + it.x));
            else addSprite(it.x, it.y, tex.battery, 0.2f, 0f);
        }
        if (g.stalkerVisible) addSprite(g.sx, g.sy, tex.stalker, 0.96f, 0f);
        for (int i = 0; i < sN; i++) {
            float dx = sX[i] - px, dy = sY[i] - py;
            sD[i] = dx * dx + dy * dy;
        }
        // far to near
        for (int i = 1; i < sN; i++) {
            for (int j = i; j > 0 && sD[j] > sD[j - 1]; j--) swap(j, j - 1);
        }
        float invDet = 1f / (planeX * dirY - dirX * planeY);
        for (int s = 0; s < sN; s++) {
            float rx = sX[s] - px, ry = sY[s] - py;
            float tX = invDet * (dirY * rx - dirX * ry);
            float tY = invDet * (-planeY * rx + planeX * ry);
            if (tY < 0.15f) continue;
            Textures.Tex t = sT[s];
            int screenX = (int) (W * 0.5f * (1f + tX / tY));
            float sh = sH[s] * P / tY;
            float sw = sh * t.w / t.h;
            float topY = hor + (0.5f - (sZ[s] + sH[s])) * P / tY;
            int x0 = (int) (screenX - sw * 0.5f), x1 = (int) (screenX + sw * 0.5f);
            int y0 = Math.max(0, (int) topY), y1 = Math.min(H - 1, (int) (topY + sh));
            int a = att(tY), ae = attE(tY);
            for (int x = Math.max(0, x0); x <= Math.min(W - 1, x1); x++) {
                if (tY >= zbuf[x]) continue;
                int tx = (int) ((x - (screenX - sw * 0.5f)) * t.w / sw);
                if (tx < 0 || tx >= t.w) continue;
                for (int y = y0; y <= y1; y++) {
                    int ty = (int) ((y - topY) * t.h / sh);
                    if (ty < 0 || ty >= t.h) continue;
                    int ti = ty * t.w + tx;
                    int c = t.px[ti];
                    if (c == 0) continue;
                    int i = y * W + x;
                    int l = ((fm[i] * fpI + vm[i] * ambI) >> 8) * a >> 8;
                    int e = t.em[ti];
                    if (e != 0) { e = e * ae >> 8; if (e > l) l = e; }
                    out[i] = shade(c, l);
                }
            }
        }

        // ---------------------------------------------------------- film grain + static
        int grain = (int) (14 + 70 * g.staticAmt);
        int half = grain >> 1;
        int sd = seed;
        boolean tear = g.staticAmt > 0.35f;
        for (int y = 0; y < H; y++) {
            int row = y * W;
            int rowNoise = 0;
            if (tear) {
                sd ^= sd << 13; sd ^= sd >>> 17; sd ^= sd << 5;
                if ((sd & 255) < (int) (g.staticAmt * 40)) rowNoise = (int) (g.staticAmt * 60);
            }
            for (int x = 0; x < W; x++) {
                sd ^= sd << 13; sd ^= sd >>> 17; sd ^= sd << 5;
                int n = (((sd >>> 24) * grain) >> 8) - half + rowNoise;
                int c = out[row + x];
                int r = ((c >> 16) & 255) + n, gg = ((c >> 8) & 255) + n, b = (c & 255) + n;
                r = r < 0 ? 0 : r > 255 ? 255 : r;
                gg = gg < 0 ? 0 : gg > 255 ? 255 : gg;
                b = b < 0 ? 0 : b > 255 ? 255 : b;
                out[row + x] = 0xff000000 | r << 16 | gg << 8 | b;
            }
        }
        seed = sd;
    }

    private void addSprite(float x, float y, Textures.Tex t, float h, float z) {
        if (sN >= MAX_SPRITES) return;
        sX[sN] = x;
        sY[sN] = y;
        sT[sN] = t;
        sH[sN] = h;
        sZ[sN] = z;
        sN++;
    }

    private void swap(int a, int b) {
        float f;
        f = sX[a]; sX[a] = sX[b]; sX[b] = f;
        f = sY[a]; sY[a] = sY[b]; sY[b] = f;
        f = sH[a]; sH[a] = sH[b]; sH[b] = f;
        f = sZ[a]; sZ[a] = sZ[b]; sZ[b] = f;
        f = sD[a]; sD[a] = sD[b]; sD[b] = f;
        Textures.Tex t = sT[a]; sT[a] = sT[b]; sT[b] = t;
    }
}
