package com.hollows.maze;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Random;

/**
 * Tile maze. Tiles: 0 = floor, 1..4 = wall variants, EXIT = exit door (solid until unlocked).
 * Generated with an iterative recursive-backtracker, then "braided" (some walls knocked out)
 * so there are loops to escape the stalker through.
 */
final class Maze {
    static final byte EXIT = 9;

    final int w, h;
    final byte[] t;
    int exitX, exitY;

    Maze(int cellsW, int cellsH, Random r) {
        w = cellsW * 2 + 1;
        h = cellsH * 2 + 1;
        t = new byte[w * h];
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
                if ((horiz || vert) && r.nextFloat() < 0.10f) open(x, y);
            }
        }

        // Decorate walls with texture variants (mostly plain brick).
        for (int i = 0; i < t.length; i++) {
            if (t[i] == 0) continue;
            float f = r.nextFloat();
            t[i] = (byte) (f < 0.80f ? 1 : f < 0.89f ? 2 : f < 0.95f ? 3 : 4);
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

    int get(int x, int y) {
        if (x < 0 || y < 0 || x >= w || y >= h) return 1;
        return t[y * w + x];
    }

    boolean solid(int x, int y) {
        return get(x, y) != 0;
    }

    boolean solidAt(float x, float y) {
        return solid((int) Math.floor(x), (int) Math.floor(y));
    }

    /** Breadth-first distance (in tiles) from (sx,sy) to every floor tile; -1 = unreachable. */
    int[] bfs(int sx, int sy, int[] out) {
        if (out == null || out.length != w * h) out = new int[w * h];
        Arrays.fill(out, -1);
        if (solid(sx, sy)) return out;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        out[sy * w + sx] = 0;
        q.add(sy * w + sx);
        while (!q.isEmpty()) {
            int c = q.poll();
            int cx = c % w, cy = c / w, d = out[c] + 1;
            if (cx + 1 < w && t[c + 1] == 0 && out[c + 1] < 0) { out[c + 1] = d; q.add(c + 1); }
            if (cx - 1 >= 0 && t[c - 1] == 0 && out[c - 1] < 0) { out[c - 1] = d; q.add(c - 1); }
            if (cy + 1 < h && t[c + w] == 0 && out[c + w] < 0) { out[c + w] = d; q.add(c + w); }
            if (cy - 1 >= 0 && t[c - w] == 0 && out[c - w] < 0) { out[c - w] = d; q.add(c - w); }
        }
        return out;
    }

    /** Places the exit door in a wall next to the floor tile farthest from the start. */
    void placeExit(int[] distFromStart, Random r) {
        int best = -1, bx = 1, by = 1;
        for (int i = 0; i < t.length; i++) {
            if (distFromStart[i] > best) {
                best = distFromStart[i];
                bx = i % w;
                by = i / w;
            }
        }
        int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // Prefer a wall on the outer boundary, otherwise any adjacent wall.
        int ex = -1, ey = -1;
        for (int[] d : nb) {
            int x = bx + d[0], y = by + d[1];
            if (solid(x, y) && (x == 0 || y == 0 || x == w - 1 || y == h - 1)) { ex = x; ey = y; break; }
        }
        if (ex < 0) {
            for (int[] d : nb) {
                int x = bx + d[0], y = by + d[1];
                if (solid(x, y)) { ex = x; ey = y; break; }
            }
        }
        exitX = ex;
        exitY = ey;
        t[ey * w + ex] = EXIT;
    }

    /** True when the straight segment between two points crosses no wall. */
    boolean lineOfSight(float x0, float y0, float x1, float y1) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        int steps = (int) (len / 0.1f) + 1;
        for (int i = 1; i < steps; i++) {
            float f = (float) i / steps;
            if (solidAt(x0 + dx * f, y0 + dy * f)) return false;
        }
        return true;
    }
}
