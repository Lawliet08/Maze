package com.hollows.maze.gfx;

/**
 * Small hand-modelled props drawn with a flat material override: an old iron key hanging on a
 * string, and a battery cell with a glowing charge band. All parts share one VAO; each part is a
 * range of indices drawn with its own material.
 */
public final class Props {
    public static final int KEY = 0, STRING = 1, BAT_BODY = 2, BAT_METAL = 3, BAT_LED = 4, PARTS = 5;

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
