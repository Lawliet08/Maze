package com.hollows.maze.gfx;

/**
 * Accumulates static-world vertices: position, normal, tangent, uv, (layer, emissive channel).
 * Quads are wound automatically so their front faces point along the requested normal.
 */
public final class MeshBuilder {
    public static final int STRIDE = 13;

    public float[] v = new float[8192 * STRIDE];
    public int vn;
    public int[] idx = new int[16384];
    public int in;

    public void clear() {
        vn = 0;
        in = 0;
    }

    public int vertex(float px, float py, float pz, float nx, float ny, float nz, float tx, float ty, float tz,
                      float u, float vv, float layer, float emit) {
        if ((vn + 1) * STRIDE > v.length) {
            float[] nv = new float[v.length * 2];
            System.arraycopy(v, 0, nv, 0, vn * STRIDE);
            v = nv;
        }
        int o = vn * STRIDE;
        v[o] = px; v[o + 1] = py; v[o + 2] = pz;
        v[o + 3] = nx; v[o + 4] = ny; v[o + 5] = nz;
        v[o + 6] = tx; v[o + 7] = ty; v[o + 8] = tz;
        v[o + 9] = u; v[o + 10] = vv;
        v[o + 11] = layer; v[o + 12] = emit;
        return vn++;
    }

    private void ensureIdx(int n) {
        if (in + n > idx.length) {
            int[] ni = new int[Math.max(idx.length * 2, in + n)];
            System.arraycopy(idx, 0, ni, 0, in);
            idx = ni;
        }
    }

    /** Triangle whose winding is flipped if needed so it faces along (nx,ny,nz). */
    public void tri(int a, int b, int c, float nx, float ny, float nz) {
        int ao = a * STRIDE, bo = b * STRIDE, co = c * STRIDE;
        float e1x = v[bo] - v[ao], e1y = v[bo + 1] - v[ao + 1], e1z = v[bo + 2] - v[ao + 2];
        float e2x = v[co] - v[ao], e2y = v[co + 1] - v[ao + 1], e2z = v[co + 2] - v[ao + 2];
        float cx = e1y * e2z - e1z * e2y, cy = e1z * e2x - e1x * e2z, cz = e1x * e2y - e1y * e2x;
        ensureIdx(3);
        if (cx * nx + cy * ny + cz * nz >= 0) {
            idx[in++] = a; idx[in++] = b; idx[in++] = c;
        } else {
            idx[in++] = a; idx[in++] = c; idx[in++] = b;
        }
    }

    public void quadIdx(int a, int b, int c, int d, float nx, float ny, float nz) {
        tri(a, b, c, nx, ny, nz);
        tri(a, c, d, nx, ny, nz);
    }

    private static final float[] T = new float[3], B = new float[3];

    /** Picks a tangent for a face normal: horizontal along the wall, or +x for floors/ceilings. */
    private static void basis(float nx, float ny, float nz) {
        if (Math.abs(ny) > 0.9f) {
            T[0] = 1; T[1] = 0; T[2] = 0;
        } else {
            // up x n
            float tx = nz, tz = -nx;
            float l = (float) Math.sqrt(tx * tx + tz * tz);
            T[0] = tx / l; T[1] = 0; T[2] = tz / l;
        }
        // B = n x T
        B[0] = ny * T[2] - nz * T[1];
        B[1] = nz * T[0] - nx * T[2];
        B[2] = nx * T[1] - ny * T[0];
    }

    /**
     * Quad centred at c with normal n, spanning +-hu along tangent and +-hv along bitangent (n x tangent).
     * UVs are world-projected (metres / uvScale), so neighbouring faces line up.
     */
    public void quad(float cx, float cy, float cz, float nx, float ny, float nz, float hu, float hv,
                     float layer, float emit, float uvScale) {
        basis(nx, ny, nz);
        int[] ids = new int[4];
        float[][] s = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int k = 0; k < 4; k++) {
            float px = cx + T[0] * hu * s[k][0] + B[0] * hv * s[k][1];
            float py = cy + T[1] * hu * s[k][0] + B[1] * hv * s[k][1];
            float pz = cz + T[2] * hu * s[k][0] + B[2] * hv * s[k][1];
            float u = (px * T[0] + py * T[1] + pz * T[2]) / uvScale;
            float vv = (px * B[0] + py * B[1] + pz * B[2]) / uvScale;
            ids[k] = vertex(px, py, pz, nx, ny, nz, T[0], T[1], T[2], u, vv, layer, emit);
        }
        quadIdx(ids[0], ids[1], ids[2], ids[3], nx, ny, nz);
    }

    /** Quad with explicit uv rectangle: (u0,v0) at -hu,-hv and (u1,v1) at +hu,+hv. */
    public void quadUV(float cx, float cy, float cz, float nx, float ny, float nz, float hu, float hv,
                       float u0, float v0, float u1, float v1, float layer, float emit) {
        basis(nx, ny, nz);
        float[][] s = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        int[] ids = new int[4];
        for (int k = 0; k < 4; k++) {
            float px = cx + T[0] * hu * s[k][0] + B[0] * hv * s[k][1];
            float py = cy + T[1] * hu * s[k][0] + B[1] * hv * s[k][1];
            float pz = cz + T[2] * hu * s[k][0] + B[2] * hv * s[k][1];
            float u = s[k][0] < 0 ? u0 : u1, vv = s[k][1] < 0 ? v0 : v1;
            ids[k] = vertex(px, py, pz, nx, ny, nz, T[0], T[1], T[2], u, vv, layer, emit);
        }
        quadIdx(ids[0], ids[1], ids[2], ids[3], nx, ny, nz);
    }

    /** Box with arbitrary orthonormal axes a (x), b (y), c (z) and half extents. */
    public void obox(float cx, float cy, float cz, float[] a, float[] b, float[] c, float ha, float hb, float hc,
                     float layer, float emit, float uvScale, boolean skipBottom) {
        float[][] ax = {a, b, c};
        float[] he = {ha, hb, hc};
        for (int k = 0; k < 3; k++) {
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                float[] n = ax[k];
                float nx = n[0] * sgn, ny = n[1] * sgn, nz = n[2] * sgn;
                if (skipBottom && ny < -0.9f) continue;
                float fx = cx + nx * he[k], fy = cy + ny * he[k], fz = cz + nz * he[k];
                float[] p = ax[(k + 1) % 3], q = ax[(k + 2) % 3];
                float hp = he[(k + 1) % 3], hq = he[(k + 2) % 3];
                basis(nx, ny, nz);
                int[] ids = new int[4];
                float[][] s = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
                for (int i = 0; i < 4; i++) {
                    float px = fx + p[0] * hp * s[i][0] + q[0] * hq * s[i][1];
                    float py = fy + p[1] * hp * s[i][0] + q[1] * hq * s[i][1];
                    float pz = fz + p[2] * hp * s[i][0] + q[2] * hq * s[i][1];
                    float u = (px * T[0] + py * T[1] + pz * T[2]) / uvScale;
                    float vv = (px * B[0] + py * B[1] + pz * B[2]) / uvScale;
                    ids[i] = vertex(px, py, pz, nx, ny, nz, T[0], T[1], T[2], u, vv, layer, emit);
                }
                quadIdx(ids[0], ids[1], ids[2], ids[3], nx, ny, nz);
            }
        }
    }

    public void box(float x0, float y0, float z0, float x1, float y1, float z1, float layer, float emit, float uvScale) {
        obox((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, (z0 + z1) * 0.5f, new float[]{1, 0, 0}, new float[]{0, 1, 0},
                new float[]{0, 0, 1}, (x1 - x0) * 0.5f, (y1 - y0) * 0.5f, (z1 - z0) * 0.5f, layer, emit, uvScale, false);
    }

    /** Cylinder from point a to point b. */
    public void cylinder(float ax, float ay, float az, float bx, float by, float bz, float r, int seg,
                         boolean capA, boolean capB, float layer, float emit, float uvScale) {
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= len;
        dy /= len;
        dz /= len;
        // e1 perpendicular to d, e2 = d x e1
        float ex, ey, ez;
        if (Math.abs(dy) < 0.9f) { ex = -dz; ey = 0; ez = dx; } else { ex = 1; ey = 0; ez = 0; }
        float el = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
        ex /= el;
        ey /= el;
        ez /= el;
        float fx = dy * ez - dz * ey, fy = dz * ex - dx * ez, fz = dx * ey - dy * ex;
        int base = vn;
        for (int i = 0; i <= seg; i++) {
            double th = Math.PI * 2 * i / seg;
            float c = (float) Math.cos(th), s = (float) Math.sin(th);
            float rx = ex * c + fx * s, ry = ey * c + fy * s, rz = ez * c + fz * s;
            float tx = -ex * s + fx * c, ty = -ey * s + fy * c, tz = -ez * s + fz * c;
            float u = (float) (th * r / uvScale);
            vertex(ax + rx * r, ay + ry * r, az + rz * r, rx, ry, rz, tx, ty, tz, u, 0, layer, emit);
            vertex(bx + rx * r, by + ry * r, bz + rz * r, rx, ry, rz, tx, ty, tz, u, len / uvScale, layer, emit);
        }
        for (int i = 0; i < seg; i++) {
            int a0 = base + i * 2, b0 = a0 + 1, a1 = a0 + 2, b1 = a0 + 3;
            int o = a0 * STRIDE, o1 = a1 * STRIDE;
            float nx = v[o + 3] + v[o1 + 3], ny = v[o + 4] + v[o1 + 4], nz = v[o + 5] + v[o1 + 5];
            quadIdx(a0, a1, b1, b0, nx, ny, nz);
        }
        if (capA) disc(ax, ay, az, -dx, -dy, -dz, ex, ey, ez, fx, fy, fz, r, seg, layer, emit, uvScale);
        if (capB) disc(bx, by, bz, dx, dy, dz, ex, ey, ez, fx, fy, fz, r, seg, layer, emit, uvScale);
    }

    private void disc(float cx, float cy, float cz, float nx, float ny, float nz, float ex, float ey, float ez,
                      float fx, float fy, float fz, float r, int seg, float layer, float emit, float uvScale) {
        int c = vertex(cx, cy, cz, nx, ny, nz, ex, ey, ez, 0, 0, layer, emit);
        int first = vn;
        for (int i = 0; i <= seg; i++) {
            double th = Math.PI * 2 * i / seg;
            float co = (float) Math.cos(th), s = (float) Math.sin(th);
            vertex(cx + (ex * co + fx * s) * r, cy + (ey * co + fy * s) * r, cz + (ez * co + fz * s) * r,
                    nx, ny, nz, ex, ey, ez, co * r / uvScale, s * r / uvScale, layer, emit);
        }
        for (int i = 0; i < seg; i++) tri(c, first + i, first + i + 1, nx, ny, nz);
    }

    public void sphere(float cx, float cy, float cz, float r, int seg, int rings, float layer, float emit) {
        int base = vn;
        for (int j = 0; j <= rings; j++) {
            double ph = Math.PI * j / rings;
            for (int i = 0; i <= seg; i++) {
                double th = Math.PI * 2 * i / seg;
                float nx = (float) (Math.sin(ph) * Math.cos(th)), ny = (float) Math.cos(ph), nz = (float) (Math.sin(ph) * Math.sin(th));
                vertex(cx + nx * r, cy + ny * r, cz + nz * r, nx, ny, nz, (float) -Math.sin(th), 0, (float) Math.cos(th),
                        (float) i / seg, (float) j / rings, layer, emit);
            }
        }
        for (int j = 0; j < rings; j++)
            for (int i = 0; i < seg; i++) {
                int a = base + j * (seg + 1) + i, b = a + 1, c = a + seg + 1, d = c + 1;
                int o = a * STRIDE, o2 = d * STRIDE;
                quadIdx(a, b, d, c, v[o + 3] + v[o2 + 3], v[o + 4] + v[o2 + 4], v[o + 5] + v[o2 + 5]);
            }
    }
}
