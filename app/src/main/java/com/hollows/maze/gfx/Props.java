package com.hollows.maze.gfx;

/**
 * Small hand-modelled props drawn with a flat material override: an old iron key hanging on a
 * string, a battery cell with a glowing charge band, and a child's wind-up music box with its lid
 * open and a little china bird on a post inside. All parts share one VAO; each part is a range of
 * indices drawn with its own material.
 */
public final class Props {
    public static final int KEY = 0, STRING = 1, BAT_BODY = 2, BAT_METAL = 3, BAT_LED = 4,
            BOX_WOOD = 5, BOX_VELVET = 6, BOX_BRASS = 7, BOX_BIRD = 8, PARTS = 9;
    /** Where the bird's post stands in the music box (it turns about it). */
    public static final float BIRD_X = 0.03f, BIRD_Z = 0.016f;

    public int vao, vbo, ibo;
    public final int[] start = new int[PARTS], count = new int[PARTS];

    public void build() {
        MeshBuilder m = new MeshBuilder();
        float L = LevelMesh.L_METAL;

        // ---- key: hangs from its origin (top of the bow), shaft pointing down
        begin(m, KEY);
        float ringR = 0.021f, tube = 0.0048f, cy = -ringR - tube;
        int seg = 14;
        for (int i = 0; i < seg; i++) {
            double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg;
            float x0 = (float) Math.cos(a0) * ringR, y0 = cy + (float) Math.sin(a0) * ringR;
            float x1 = (float) Math.cos(a1) * ringR, y1 = cy + (float) Math.sin(a1) * ringR;
            m.cylinder(x0, y0, 0, x1, y1, 0, tube, 7, false, false, L, -1, 1f);
            m.sphere(x0, y0, 0, tube, 7, 4, L, -1);
        }
        // decorative cross-bar inside the bow
        m.cylinder(-ringR, cy, 0, ringR, cy, 0, tube * 0.6f, 6, false, false, L, -1, 1f);
        float shaftTop = cy - ringR, shaftBot = shaftTop - 0.085f;
        m.cylinder(0, shaftTop + 0.002f, 0, 0, shaftBot, 0, 0.0052f, 9, false, true, L, -1, 1f);
        m.cylinder(0, shaftTop - 0.004f, 0, 0, shaftTop - 0.011f, 0, 0.0078f, 9, true, true, L, -1, 1f);
        m.cylinder(0, shaftTop - 0.016f, 0, 0, shaftTop - 0.020f, 0, 0.0068f, 9, true, true, L, -1, 1f);
        // the bit, with wards cut into it
        float[] ax = {1, 0, 0}, ay = {0, 1, 0}, az = {0, 0, 1};
        m.obox(0.011f, shaftBot + 0.017f, 0, ax, ay, az, 0.009f, 0.0045f, 0.0026f, L, -1, 1f, false);
        m.obox(0.011f, shaftBot + 0.0045f, 0, ax, ay, az, 0.009f, 0.0045f, 0.0026f, L, -1, 1f, false);
        m.obox(0.0185f, shaftBot + 0.011f, 0, ax, ay, az, 0.0025f, 0.011f, 0.0026f, L, -1, 1f, false);
        end(m, KEY);

        // ---- string: unit length upwards from the origin, scaled by the model matrix
        begin(m, STRING);
        m.obox(0, 0.5f, 0, ax, ay, az, 0.0012f, 0.5f, 0.0012f, L, -1, 1f, false);
        end(m, STRING);

        // ---- battery cell standing on the floor
        float r = 0.019f, h = 0.068f;
        begin(m, BAT_BODY);
        m.cylinder(0, 0.004f, 0, 0, h * 0.58f, 0, r, 18, false, false, L, -1, 1f);
        m.cylinder(0, h * 0.66f, 0, 0, h - 0.004f, 0, r, 18, false, false, L, -1, 1f);
        end(m, BAT_BODY);
        begin(m, BAT_LED);
        m.cylinder(0, h * 0.58f, 0, 0, h * 0.66f, 0, r * 1.004f, 18, false, false, L, -1, 1f);
        end(m, BAT_LED);
        begin(m, BAT_METAL);
        m.cylinder(0, 0, 0, 0, 0.004f, 0, r * 0.97f, 18, false, false, L, -1, 1f);
        m.cylinder(0, h - 0.004f, 0, 0, h, 0, r * 0.97f, 18, false, true, L, -1, 1f);
        m.cylinder(0, h, 0, 0, h + 0.005f, 0, 0.0055f, 10, false, true, L, -1, 1f);
        end(m, BAT_METAL);

        // ---- the music box, standing on the floor, its front towards +z
        float bx = 0.085f, bh = 0.075f, bz = 0.055f, w = 0.0035f;
        begin(m, BOX_WOOD);
        m.obox(0, 0.004f, 0, ax, ay, az, bx + 0.004f, 0.004f, bz + 0.004f, L, -1, 1f, false);       // plinth
        m.obox(0, bh * 0.5f + 0.004f, bz - w, ax, ay, az, bx, bh * 0.5f - 0.004f, w, L, -1, 1f, true);  // front
        m.obox(0, bh * 0.5f + 0.004f, -bz + w, ax, ay, az, bx, bh * 0.5f - 0.004f, w, L, -1, 1f, true); // back
        m.obox(bx - w, bh * 0.5f + 0.004f, 0, ax, ay, az, w, bh * 0.5f - 0.004f, bz - 2 * w, L, -1, 1f, true);
        m.obox(-bx + w, bh * 0.5f + 0.004f, 0, ax, ay, az, w, bh * 0.5f - 0.004f, bz - 2 * w, L, -1, 1f, true);
        // the lid, hinged along the back edge and thrown open past upright
        float th = (float) Math.toRadians(-108), co = (float) Math.cos(th), si = (float) Math.sin(th);
        float[] lb = {0, co, si}, lc = {0, -si, co};
        float ly = 0.006f, lz = bz + 0.002f;
        float lcy = bh + ly * co - lz * si, lcz = -bz + ly * si + lz * co;
        m.obox(0, lcy, lcz, ax, lb, lc, bx + 0.002f, ly, lz, L, -1, 1f, false);
        end(m, BOX_WOOD);
        begin(m, BOX_VELVET);
        m.obox(0, 0.014f, 0.006f, ax, ay, az, bx - 2 * w, 0.004f, bz - 2 * w - 0.006f, L, -1, 1f, true);
        // and inside the lid
        float iy = -0.0012f;
        m.obox(0, bh + iy * co - lz * si + 0, -bz + iy * si + lz * co, ax, lb, lc, bx - 0.01f, 0.0008f, lz - 0.01f, L, -1, 1f, false);
        end(m, BOX_VELVET);
        begin(m, BOX_BRASS);
        // the drum with its pins, the comb, and the winding key out through the side
        m.cylinder(-0.06f, 0.034f, -bz + 0.022f, 0.012f, 0.034f, -bz + 0.022f, 0.0105f, 14, true, true, L, -1, 1f);
        m.obox(-0.024f, 0.03f, -bz + 0.041f, ax, ay, az, 0.034f, 0.0016f, 0.009f, L, -1, 1f, false);
        m.cylinder(bx, 0.034f, -bz + 0.022f, bx + 0.016f, 0.034f, -bz + 0.022f, 0.0026f, 8, false, true, L, -1, 1f);
        m.obox(bx + 0.018f, 0.034f, -bz + 0.022f, ax, ay, az, 0.0018f, 0.012f, 0.0055f, L, -1, 1f, false);
        // the post the bird turns on
        m.cylinder(BIRD_X, 0.016f, BIRD_Z, BIRD_X, 0.05f, BIRD_Z, 0.0022f, 8, false, true, L, -1, 1f);
        // a little brass lock plate on the front
        m.obox(0, bh - 0.008f, bz + 0.0004f, ax, ay, az, 0.009f, 0.0065f, 0.0008f, L, -1, 1f, false);
        end(m, BOX_BRASS);
        begin(m, BOX_BIRD);
        // a wren: round body, small head, its tail cocked up (built round its post at the origin)
        m.sphere(0, 0.058f, 0, 0.0095f, 12, 8, L, -1);
        m.sphere(0, 0.0675f, 0.0085f, 0.0063f, 10, 7, L, -1);
        m.cylinder(0, 0.0675f, 0.0145f, 0, 0.0668f, 0.0205f, 0.0013f, 6, false, true, L, -1, 1f);
        float tt = (float) Math.toRadians(55);
        float[] tb = {0, (float) Math.cos(tt), (float) -Math.sin(tt)}, tc = {0, (float) Math.sin(tt), (float) Math.cos(tt)};
        m.obox(0, 0.066f, -0.011f, ax, tb, tc, 0.0038f, 0.0011f, 0.0085f, L, -1, 1f, false);
        end(m, BOX_BIRD);

        vao = Gl.genVao();
        vbo = Gl.genBuffer();
        ibo = Gl.genBuffer();
        LevelMesh.upload(vao, vbo, ibo, m, true);
    }

    private void begin(MeshBuilder m, int part) {
        start[part] = m.in;
    }

    private void end(MeshBuilder m, int part) {
        count[part] = m.in - start[part];
    }

    public void release() {
        Gl.deleteVao(vao);
        Gl.deleteBuffer(vbo);
        Gl.deleteBuffer(ibo);
        vao = vbo = ibo = 0;
    }
}
