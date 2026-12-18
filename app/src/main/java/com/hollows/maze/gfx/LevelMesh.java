package com.hollows.maze.gfx;

import static android.opengl.GLES30.*;

import com.hollows.maze.Level;
import com.hollows.maze.Maze;

/** GPU geometry for a level: static world, the exit door panel, and decals. */
public final class LevelMesh {
    // texture-array layers (must match world.frag / texgen.frag)
    public static final float L_BRICK = 0, L_CONC = 1, L_TILE = 2, L_FLOOR = 3, L_CEIL = 4, L_DOOR = 5, L_SIGN = 6, L_METAL = 7;
    public static final int CH_SIGN = 14, CH_PASSAGE = 15;

    public static final float DOOR_HALF_W = 0.6f, DOOR_H = 2.25f, PASSAGE_D = 1.6f;

    public int vao, vbo, ibo, count;
    public int doorVao, doorVbo, doorIbo, doorCount;
    public int decalVao, decalVbo, decalIbo, decalCount, decalVersion = -1;
    public int shadowVao; // same buffers, position only

    /** Door hinge position and closed yaw, in world space. */
    public float hingeX, hingeZ, doorYaw;
    /** Where the exit sign and the passage light sit. */
    public float signX, signY, signZ, passX, passY, passZ;

    private final MeshBuilder mb = new MeshBuilder();

    public void build(Level lvl) {
        release();
        Maze m = lvl.maze;
        float T = Level.T, WH = Level.WH;
        mb.clear();
        for (int y = 0; y < m.h; y++) {
            for (int x = 0; x < m.w; x++) {
                if (m.solid(x, y)) continue;
                float cx = (x + 0.5f) * T, cz = (y + 0.5f) * T;
                float wl = wallLayer(m.zone[y * m.w + x]);
                mb.quad(cx, 0, cz, 0, 1, 0, T / 2, T / 2, L_FLOOR, -1, 2f);
                mb.quad(cx, WH, cz, 0, -1, 0, T / 2, T / 2, L_CEIL, -1, 2f);
                for (int d = 0; d < 4; d++) {
                    int nx = x + Level.DIRS[d][0], ny = y + Level.DIRS[d][1];
                    if (!m.solid(nx, ny)) {
                        // ceiling beam across the opening (only once per pair: +x and +y)
                        if (d == 0 || d == 2) beam(cx + Level.DIRS[d][0] * T / 2, cz + Level.DIRS[d][1] * T / 2, d);
                        continue;
                    }
                    float fnx = -Level.DIRS[d][0], fnz = -Level.DIRS[d][1];
                    float fx = cx - fnx * T / 2, fz = cz - fnz * T / 2;
                    boolean doorFace = nx == m.exitX && ny == m.exitY
                            && x == m.exitX + Level.DIRS[m.exitDir][0] && y == m.exitY + Level.DIRS[m.exitDir][1];
                    if (doorFace) {
                        exitFace(fx, fz, fnx, fnz, wl);
                    } else {
                        mb.quad(fx, WH / 2, fz, fnx, 0, fnz, T / 2, WH / 2, wl, -1, 2f);
                        // skirting
                        mb.obox(fx + fnx * 0.012f, 0.06f, fz + fnz * 0.012f, new float[]{-fnz, 0, fnx},
                                new float[]{0, 1, 0}, new float[]{fnx, 0, fnz}, T / 2, 0.06f, 0.012f,
                                L_CONC, -1, 1f, true);
                    }
                }
            }
        }
        for (Level.Pipe p : lvl.pipes) pipe(p);
        for (int i = 0; i < lvl.lamps.size(); i++) lamp(lvl.lamps.get(i), i);

        vao = Gl.genVao();
        vbo = Gl.genBuffer();
        ibo = Gl.genBuffer();
        upload(vao, vbo, ibo, mb, true);
        count = mb.in;
        shadowVao = Gl.genVao();
        glBindVertexArray(shadowVao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, MeshBuilder.STRIDE * 4, 0);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
        glBindVertexArray(0);

        buildDoor();
    }

    private static float wallLayer(int zone) {
        return zone == Maze.ZONE_BRICK ? L_BRICK : zone == Maze.ZONE_CONCRETE ? L_CONC : L_TILE;
    }

    static void upload(int vao, int vbo, int ibo, MeshBuilder mb, boolean full) {
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, mb.vn * MeshBuilder.STRIDE * 4, Gl.floats(mb.v, mb.vn * MeshBuilder.STRIDE), GL_STATIC_DRAW);
        int s = MeshBuilder.STRIDE * 4;
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, s, 0);
        if (full) {
            glEnableVertexAttribArray(1);
            glVertexAttribPointer(1, 3, GL_FLOAT, false, s, 12);
            glEnableVertexAttribArray(2);
            glVertexAttribPointer(2, 3, GL_FLOAT, false, s, 24);
            glEnableVertexAttribArray(3);
            glVertexAttribPointer(3, 2, GL_FLOAT, false, s, 36);
            glEnableVertexAttribArray(4);
            glVertexAttribPointer(4, 2, GL_FLOAT, false, s, 44);
        }
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, mb.in * 4, Gl.ints(mb.idx, mb.in), GL_STATIC_DRAW);
        glBindVertexArray(0);
    }

    private void beam(float x, float z, int d) {
        float WH = Level.WH, T = Level.T;
        if (d == 0) mb.box(x - 0.11f, WH - 0.2f, z - T / 2, x + 0.11f, WH, z + T / 2, L_CONC, -1, 1f);
        else mb.box(x - T / 2, WH - 0.2f, z - 0.11f, x + T / 2, WH, z + 0.11f, L_CONC, -1, 1f);
    }

    private void pipe(Level.Pipe p) {
        float T = Level.T, WH = Level.WH;
        float cx = (p.tx + 0.5f) * T, cz = (p.ty + 0.5f) * T;
        float wnx = Level.DIRS[p.dir][0], wnz = Level.DIRS[p.dir][1]; // towards the wall
        float off = T / 2 - p.radius - 0.05f;
        float px = cx + wnx * off, pz = cz + wnz * off, py = WH - 0.34f - p.radius;
        float tx = -wnz, tz = wnx; // along the wall
        float ax = px - tx * T / 2, az = pz - tz * T / 2, bx = px + tx * T / 2, bz = pz + tz * T / 2;
        mb.cylinder(ax, py, az, bx, py, bz, p.radius, 10, false, false, L_METAL, -1, 1f);
        if (p.capStart) {
            mb.cylinder(ax, py, az, ax, WH, az, p.radius, 10, false, false, L_METAL, -1, 1f);
            mb.sphere(ax, py, az, p.radius * 1.15f, 10, 6, L_METAL, -1);
        }
        if (p.capEnd) {
            mb.cylinder(bx, py, bz, bx, WH, bz, p.radius, 10, false, false, L_METAL, -1, 1f);
            mb.sphere(bx, py, bz, p.radius * 1.15f, 10, 6, L_METAL, -1);
        }
        // a strap holding it to the wall
        float sx = cx + wnx * (T / 2 - 0.03f), sz = cz + wnz * (T / 2 - 0.03f);
        mb.obox((sx + px) * 0.5f, py, (sz + pz) * 0.5f, new float[]{tx, 0, tz}, new float[]{0, 1, 0},
                new float[]{wnx, 0, wnz}, 0.02f, 0.012f, Math.abs(off - (T / 2 - 0.03f)) * 0.5f + 0.02f, L_METAL, -1, 1f, false);
    }

    private void lamp(Level.Lamp l, int ch) {
        float nx = l.nx, nz = l.nz;
        float[] t = {-nz, 0, nx}, up = {0, 1, 0}, n = {nx, 0, nz};
        float wx = l.x - nx * 0.16f, wz = l.z - nz * 0.16f; // point on the wall
        // back plate and arm
        mb.obox(wx + nx * 0.012f, l.y + 0.02f, wz + nz * 0.012f, t, up, n, 0.06f, 0.09f, 0.012f, L_METAL, -1, 0.5f, false);
        mb.obox(wx + nx * 0.07f, l.y + 0.07f, wz + nz * 0.07f, t, up, n, 0.012f, 0.012f, 0.06f, L_METAL, -1, 0.5f, false);
        // shade above the bulb
        mb.obox(l.x, l.y + 0.075f, l.z, t, up, n, 0.065f, 0.012f, 0.065f, L_METAL, -1, 0.5f, false);
        // cage bars
        float r = 0.058f;
        for (int k = 0; k < 4; k++) {
            double a = Math.PI / 4 + k * Math.PI / 2;
            float ox = (float) (Math.cos(a) * r), oz = (float) (Math.sin(a) * r);
            float bx = l.x + t[0] * ox + nx * oz, bz = l.z + t[2] * ox + nz * oz;
            mb.obox(bx, l.y - 0.005f, bz, t, up, n, 0.005f, 0.07f, 0.005f, L_METAL, -1, 0.5f, false);
        }
        mb.obox(l.x, l.y - 0.075f, l.z, t, up, n, r, 0.005f, r, L_METAL, -1, 0.5f, false);
        // the bulb itself glows through emissive channel `ch`
        mb.sphere(l.x, l.y, l.z, 0.042f, 10, 7, L_METAL, l.type == Level.LAMP_DEAD ? -1 : ch);
    }

    private void exitFace(float fx, float fz, float nx, float nz, float wl) {
        float T = Level.T, WH = Level.WH, hw = DOOR_HALF_W, dh = DOOR_H, pd = PASSAGE_D;
        float tx = nz, tz = -nx; // up x n: the viewer's right
        // wall around the hole
        float sideW = (T / 2 - hw) / 2;
        mb.quad(fx - tx * (hw + sideW), WH / 2, fz - tz * (hw + sideW), nx, 0, nz, sideW, WH / 2, wl, -1, 2f);
        mb.quad(fx + tx * (hw + sideW), WH / 2, fz + tz * (hw + sideW), nx, 0, nz, sideW, WH / 2, wl, -1, 2f);
        mb.quad(fx, (WH + dh) / 2, fz, nx, 0, nz, hw, (WH - dh) / 2, wl, -1, 2f);
        // passage behind the door
        float px = fx - nx * pd / 2, pz = fz - nz * pd / 2;
        float[] tt = {tx, 0, tz}, up = {0, 1, 0}, nn = {nx, 0, nz};
        mb.quad(px, 0, pz, 0, 1, 0, Math.abs(tx) > 0.5f ? hw : pd / 2, Math.abs(tx) > 0.5f ? pd / 2 : hw, L_FLOOR, -1, 2f);
        mb.quad(px, dh, pz, 0, -1, 0, Math.abs(tx) > 0.5f ? hw : pd / 2, Math.abs(tx) > 0.5f ? pd / 2 : hw, L_CONC, -1, 2f);
        mb.quad(px - tx * hw, dh / 2, pz - tz * hw, tx, 0, tz, pd / 2, dh / 2, L_CONC, -1, 2f);
        mb.quad(px + tx * hw, dh / 2, pz + tz * hw, -tx, 0, -tz, pd / 2, dh / 2, L_CONC, -1, 2f);
        // the far end is pure light once the door opens
        mb.quad(fx - nx * pd, dh / 2, fz - nz * pd, nx, 0, nz, hw, dh / 2, L_CONC, CH_PASSAGE, 2f);
        // frame
        float fd = 0.14f;
        mb.obox(fx - tx * (hw + 0.035f) - nx * (fd / 2 - 0.02f), dh / 2, fz - tz * (hw + 0.035f) - nz * (fd / 2 - 0.02f),
                tt, up, nn, 0.035f, dh / 2, fd / 2, L_METAL, -1, 1f, true);
        mb.obox(fx + tx * (hw + 0.035f) - nx * (fd / 2 - 0.02f), dh / 2, fz + tz * (hw + 0.035f) - nz * (fd / 2 - 0.02f),
                tt, up, nn, 0.035f, dh / 2, fd / 2, L_METAL, -1, 1f, true);
        mb.obox(fx - nx * (fd / 2 - 0.02f), dh + 0.035f, fz - nz * (fd / 2 - 0.02f), tt, up, nn, hw + 0.07f, 0.035f, fd / 2,
                L_METAL, -1, 1f, false);
        // exit sign box above the door
        signX = fx + nx * 0.06f;
        signY = dh + 0.24f;
        signZ = fz + nz * 0.06f;
        mb.obox(signX, signY, signZ, tt, up, nn, 0.3f, 0.1f, 0.05f, L_METAL, -1, 0.5f, false);
        mb.quadUV(signX + nx * 0.052f, signY, signZ + nz * 0.052f, nx, 0, nz, 0.27f, 0.085f,
                0f, 1f, 1f, 0f, L_SIGN, CH_SIGN);
        passX = fx - nx * 0.9f;
        passY = 1.4f;
        passZ = fz - nz * 0.9f;
        hingeX = fx - tx * (hw - 0.02f) - nx * 0.1f;
        hingeZ = fz - tz * (hw - 0.02f) - nz * 0.1f;
        doorYaw = (float) Math.atan2(nx, nz);
    }

    /** Rebuilds the decal quads (blood, writing, marks) whenever the level's decals change. */
    public void buildDecals(Level lvl) {
        Gl.deleteVao(decalVao);
        Gl.deleteBuffer(decalVbo);
        Gl.deleteBuffer(decalIbo);
        decalVao = decalVbo = decalIbo = decalCount = 0;
        decalVersion = lvl.decalVersion;
        int n = lvl.decals.size();
        if (n == 0) return;
        final int S = DECAL_STRIDE;
        float[] v = new float[n * 4 * S];
        int[] id = new int[n * 6];
        Maze m = lvl.maze;
        float inv = 1f / Art.ATLAS;
        for (int i = 0; i < n; i++) {
            Level.Decal d = lvl.decals.get(i);
            float ux, uy, uz, vx, vy, vz; // half axes: u to the right, v up the texture
            float layer;
            if (Math.abs(d.ny) > 0.5f) {
                float c = (float) Math.cos(d.rot), s = (float) Math.sin(d.rot);
                ux = c; uy = 0; uz = s;
                vx = -s; vy = 0; vz = c;
                layer = L_FLOOR;
            } else {
                ux = d.nz; uy = 0; uz = -d.nx; // the viewer's right
                vx = 0; vy = 1; vz = 0;
                int tx = (int) Math.floor((d.x + d.nx * 0.2f) / Level.T), ty = (int) Math.floor((d.z + d.nz * 0.2f) / Level.T);
                tx = Math.max(0, Math.min(m.w - 1, tx));
                ty = Math.max(0, Math.min(m.h - 1, ty));
                layer = wallLayer(m.zone[ty * m.w + tx]);
            }
            int[] rc = Art.rect(d.kind, d.variant);
            float u0 = (rc[0] + 1.5f) * inv, u1 = (rc[0] + rc[2] - 1.5f) * inv;
            float vTop = (rc[1] + 1.5f) * inv, vBot = (rc[1] + rc[3] - 1.5f) * inv;
            float rough = Art.roughness(d.kind);
            float hw = d.w * 0.5f, hh = d.h * 0.5f;
            float[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
            for (int k = 0; k < 4; k++) {
                float su = corners[k][0], sv = corners[k][1];
                int o = (i * 4 + k) * S;
                v[o] = d.x + ux * su * hw + vx * sv * hh;
                v[o + 1] = d.y + uy * su * hw + vy * sv * hh;
                v[o + 2] = d.z + uz * su * hw + vz * sv * hh;
                v[o + 3] = d.nx;
                v[o + 4] = d.ny;
                v[o + 5] = d.nz;
                v[o + 6] = su < 0 ? u0 : u1;
                v[o + 7] = sv > 0 ? vTop : vBot;
                v[o + 8] = rough;
                v[o + 9] = layer;
            }
            // wind counter-clockwise as seen from the front: (u x v) must point along the normal
            float cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
            boolean ccw = cx * d.nx + cy * d.ny + cz * d.nz >= 0;
            int b = i * 4, o = i * 6;
            if (ccw) {
                id[o] = b; id[o + 1] = b + 1; id[o + 2] = b + 2;
                id[o + 3] = b; id[o + 4] = b + 2; id[o + 5] = b + 3;
            } else {
                id[o] = b; id[o + 1] = b + 2; id[o + 2] = b + 1;
                id[o + 3] = b; id[o + 4] = b + 3; id[o + 5] = b + 2;
            }
        }
        decalVao = Gl.genVao();
        decalVbo = Gl.genBuffer();
        decalIbo = Gl.genBuffer();
        glBindVertexArray(decalVao);
        glBindBuffer(GL_ARRAY_BUFFER, decalVbo);
        glBufferData(GL_ARRAY_BUFFER, v.length * 4, Gl.floats(v, v.length), GL_STATIC_DRAW);
        int st = S * 4;
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, st, 0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 3, GL_FLOAT, false, st, 12);
        glEnableVertexAttribArray(2);
        glVertexAttribPointer(2, 2, GL_FLOAT, false, st, 24);
        glEnableVertexAttribArray(3);
        glVertexAttribPointer(3, 2, GL_FLOAT, false, st, 32);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, decalIbo);
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, id.length * 4, Gl.ints(id, id.length), GL_STATIC_DRAW);
        glBindVertexArray(0);
        decalCount = id.length;
    }

    private static final int DECAL_STRIDE = 10;

    private void buildDoor() {
        MeshBuilder d = new MeshBuilder();
        float w = DOOR_HALF_W * 2 - 0.04f, h = DOOR_H - 0.03f, th = 0.025f;
        float[] ax = {1, 0, 0}, ay = {0, 1, 0}, az = {0, 0, 1};
        // front and back faces with the door texture, edges in metal
        d.quadUV(w / 2, h / 2, th, 0, 0, 1, w / 2, h / 2, 0f, 0f, 1f, 1f, L_DOOR, -1);
        d.quadUV(w / 2, h / 2, -th, 0, 0, -1, w / 2, h / 2, 0f, 0f, 1f, 1f, L_DOOR, -1);
        d.quad(0, h / 2, 0, -1, 0, 0, th, h / 2, L_METAL, -1, 1f);
        d.quad(w, h / 2, 0, 1, 0, 0, th, h / 2, L_METAL, -1, 1f);
        d.quad(w / 2, h, 0, 0, 1, 0, w / 2, th, L_METAL, -1, 1f);
        // push handle
        d.obox(w - 0.12f, 1.05f, th + 0.03f, ax, ay, az, 0.015f, 0.09f, 0.015f, L_METAL, -1, 0.3f, false);
        d.obox(w - 0.12f, 1.12f, th + 0.015f, ax, ay, az, 0.012f, 0.012f, 0.02f, L_METAL, -1, 0.3f, false);
        d.obox(w - 0.12f, 0.98f, th + 0.015f, ax, ay, az, 0.012f, 0.012f, 0.02f, L_METAL, -1, 0.3f, false);
        doorVao = Gl.genVao();
        doorVbo = Gl.genBuffer();
        doorIbo = Gl.genBuffer();
        upload(doorVao, doorVbo, doorIbo, d, true);
        doorCount = d.in;
    }

    /** Drops all GL names without deleting them (after the GL context was lost). */
    public void forget() {
        vao = shadowVao = vbo = ibo = doorVao = doorVbo = doorIbo = decalVao = decalVbo = decalIbo = 0;
        count = doorCount = decalCount = 0;
        decalVersion = -1;
    }

    public void release() {
        Gl.deleteVao(vao);
        Gl.deleteVao(shadowVao);
        Gl.deleteBuffer(vbo);
        Gl.deleteBuffer(ibo);
        Gl.deleteVao(doorVao);
        Gl.deleteBuffer(doorVbo);
        Gl.deleteBuffer(doorIbo);
        Gl.deleteVao(decalVao);
        Gl.deleteBuffer(decalVbo);
        Gl.deleteBuffer(decalIbo);
        vao = shadowVao = vbo = ibo = doorVao = doorVbo = doorIbo = decalVao = decalVbo = decalIbo = 0;
        count = doorCount = decalCount = 0;
        decalVersion = -1;
    }
}
