package com.hollows.maze;

import java.util.Arrays;
import java.util.Random;

/**
 * Tile maze. Tiles: 0 = floor, 1 = wall, EXIT = exit door tile (solid until unlocked).
 * Generated with an iterative recursive-backtracker, then "braided" (some walls knocked out)
 * so there are loops to escape through, with a few open rooms carved in.
 */
public final class Maze {
    public static final byte EXIT = 9;
    public static final int ZONE_BRICK = 0, ZONE_CONCRETE = 1, ZONE_TILES = 2;

    public final int w, h;
    public final byte[] t;
    /** Wall material zone per tile. */
    public final byte[] zone;
    public int exitX, exitY;
    /** Direction from the exit tile to the floor tile in front of the door: 0=+x 1=-x 2=+y 3=-y. */
    public int exitDir;

    private int[] queue;

    public Maze(int cellsW, int cellsH, Random r) {
        w = cellsW * 2 + 1;
        h = cellsH * 2 + 1;
        t = new byte[w * h];
        zone = new byte[w * h];
        Arrays.fill(t, (byte) 1);

        boolean[] seen = new boolean[cellsW * cellsH];
        int[] stack = new int[cellsW * cellsH];
        int sp = 0;
        stack[sp++] = 0;
        seen[0] = true;
        open(1, 1);
        int[] dirs = {0, 1, 2, 3};
        while (sp > 0) {
            int c = stack[sp - 1];
            int cx = c % cellsW, cy = c / cellsW;
            shuffle(dirs, r);
            boolean moved = false;
            for (int d : dirs) {
                int nx = cx + (d == 0 ? 1 : d == 1 ? -1 : 0);
                int ny = cy + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= cellsW || ny >= cellsH) continue;
                int n = ny * cellsW + nx;
                if (seen[n]) continue;
                seen[n] = true;
                open(cx * 2 + 1 + (nx - cx), cy * 2 + 1 + (ny - cy));
                open(nx * 2 + 1, ny * 2 + 1);
                stack[sp++] = n;
                moved = true;
                break;
            }
            if (!moved) sp--;
        }

        // Braid: knock out some interior walls that separate two corridors.
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                if (t[y * w + x] == 0) continue;
                boolean horiz = get(x - 1, y) == 0 && get(x + 1, y) == 0 && get(x, y - 1) != 0 && get(x, y + 1) != 0;
                boolean vert = get(x, y - 1) == 0 && get(x, y + 1) == 0 && get(x - 1, y) != 0 && get(x + 1, y) != 0;
                if ((horiz || vert) && r.nextFloat() < 0.09f) open(x, y);
            }
        }

        // A few open rooms (3x3 tiles) for variety and for losing the creature.
        int rooms = Math.max(1, (cellsW * cellsH) / 28);
        for (int k = 0; k < rooms; k++) {
            int cx = r.nextInt(Math.max(1, cellsW - 1)), cy = r.nextInt(Math.max(1, cellsH - 1));
            if (cx == 0 && cy == 0) continue; // keep the start a corridor
            for (int y = cy * 2 + 1; y <= cy * 2 + 3 && y < h - 1; y++)
                for (int x = cx * 2 + 1; x <= cx * 2 + 3 && x < w - 1; x++) open(x, y);
        }

        // Material zones: coherent regions of brick, concrete and old tiles.
        int zs = 5;
        int zw = w / zs + 2, zh = h / zs + 2;
        byte[] zcell = new byte[zw * zh];
        for (int i = 0; i < zcell.length; i++) {
            float f = r.nextFloat();
            zcell[i] = (byte) (f < 0.45f ? ZONE_BRICK : f < 0.75f ? ZONE_CONCRETE : ZONE_TILES);
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                // jitter the zone lookup so borders are not on a grid
                int jx = (x + (int) (r.nextFloat() * 2)) / zs, jy = (y + (int) (r.nextFloat() * 2)) / zs;
                zone[y * w + x] = zcell[Math.min(zh - 1, jy) * zw + Math.min(zw - 1, jx)];
            }
        }
    }

    private void open(int x, int y) {
        t[y * w + x] = 0;
    }

    private static void shuffle(int[] a, Random r) {
        for (int i = a.length - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int tmp = a[i];
            a[i] = a[j];
            a[j] = tmp;
        }
    }

    public int get(int x, int y) {
        if (x < 0 || y < 0 || x >= w || y >= h) return 1;
        return t[y * w + x];
    }

    public boolean solid(int x, int y) {
        return get(x, y) != 0;
    }

    public boolean solidAt(float x, float y) {
        return solid((int) Math.floor(x), (int) Math.floor(y));
    }

    /** Breadth-first distance (in tiles) from (sx,sy) to every floor tile; -1 = unreachable. */
    public int[] bfs(int sx, int sy, int[] out) {
        if (out == null || out.length != w * h) out = new int[w * h];
        Arrays.fill(out, -1);
        if (sx < 0 || sy < 0 || sx >= w || sy >= h || solid(sx, sy)) return out;
        if (queue == null || queue.length != w * h) queue = new int[w * h];
        int[] q = queue;
        int head = 0, tail = 0;
        out[sy * w + sx] = 0;
        q[tail++] = sy * w + sx;
        while (head < tail) {
            int c = q[head++];
            int cx = c % w, cy = c / w, d = out[c] + 1;
            if (cx + 1 < w && t[c + 1] == 0 && out[c + 1] < 0) { out[c + 1] = d; q[tail++] = c + 1; }
            if (cx - 1 >= 0 && t[c - 1] == 0 && out[c - 1] < 0) { out[c - 1] = d; q[tail++] = c - 1; }
            if (cy + 1 < h && t[c + w] == 0 && out[c + w] < 0) { out[c + w] = d; q[tail++] = c + w; }
            if (cy - 1 >= 0 && t[c - w] == 0 && out[c - w] < 0) { out[c - w] = d; q[tail++] = c - w; }
        }
        return out;
    }

    /** Places the exit door in a wall next to the floor tile farthest from the start. */
    public void placeExit(int[] distFromStart) {
        int best = -1, bx = 1, by = 1;
        for (int i = 0; i < t.length; i++) {
            if (distFromStart[i] > best) {
                // the door needs a solid wall tile behind it to hold the escape passage
                int x = i % w, y = i / w;
                if (!hasWallNeighbour(x, y)) continue;
                best = distFromStart[i];
                bx = x;
                by = y;
            }
        }
        int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int ex = -1, ey = -1, ed = 0;
        // Prefer a wall on the outer boundary, otherwise any adjacent wall.
        for (int pass = 0; pass < 2 && ex < 0; pass++) {
            for (int d = 0; d < 4; d++) {
                int x = bx + nb[d][0], y = by + nb[d][1];
                boolean border = x == 0 || y == 0 || x == w - 1 || y == h - 1;
                if (solid(x, y) && (pass == 1 || border)) {
                    ex = x;
                    ey = y;
                    ed = d;
                    break;
                }
            }
        }
        exitX = ex;
        exitY = ey;
        // direction from exit tile back towards the floor tile
        exitDir = ed == 0 ? 1 : ed == 1 ? 0 : ed == 2 ? 3 : 2;
        t[ey * w + ex] = EXIT;
    }

    private boolean hasWallNeighbour(int x, int y) {
        return solid(x + 1, y) || solid(x - 1, y) || solid(x, y + 1) || solid(x, y - 1);
    }

    /** True when the straight segment between two points crosses no wall. */
    public boolean lineOfSight(float x0, float y0, float x1, float y1) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        int steps = (int) (len / 0.1f) + 1;
        for (int i = 1; i < steps; i++) {
            float f = (float) i / steps;
            if (solidAt(x0 + dx * f, y0 + dy * f)) return false;
        }
        return true;
    }

    /** Distance (tiles) a ray travels before hitting a wall, capped at max. */
    public float rayDistance(float x0, float y0, float dx, float dy, float max) {
        float l = (float) Math.sqrt(dx * dx + dy * dy);
        dx /= l;
        dy /= l;
        for (float d = 0.05f; d < max; d += 0.05f) {
            if (solidAt(x0 + dx * d, y0 + dy * d)) return d;
        }
        return max;
    }
}
