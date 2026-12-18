package com.hollows.maze.gfx;

import static android.opengl.GLES30.*;

import com.hollows.maze.Level;
import com.hollows.maze.Maze;

import java.nio.ByteBuffer;
import java.util.Random;

/**
 * Draws a frame: flashlight shadow map, the lit world (PBR, parallax, flickering lamps), decals,
 * dust, the creature, volumetric beam, bloom and the final film-like composite. Resolution adapts
 * to keep the frame rate up.
 */
public final class GLRenderer {
    // texture units shared by all lit programs
    static final int U_ALB = 0, U_NRM = 1, U_MACRO = 2, U_SHADOW = 3, U_MAZE = 4, U_AUX = 5, U_AUX2 = 6;

    static final float NEAR = 0.05f, FAR = 60f;
    static final float FLASH_INTENSITY = 10f;
    private static final float[] FLASH_TINT = {1.0f, 0.93f, 0.82f};

    private final Gl.Source src;
    Gl.Program world, depth, texgen, volume, bright, blur, composite, decal, dust, down, up;
    final TextureGen tex = new TextureGen();
    final LevelMesh mesh = new LevelMesh();
    final Props props = new Props();
    final CreatureRenderer creature = new CreatureRenderer();

    private Gl.Target shadow, scene, volA, volB;
    private static final int BLOOM_LEVELS = 5;
    private final Gl.Target[] bloom = new Gl.Target[BLOOM_LEVELS];
    private boolean halfFloat;
    private int emptyVao, dustVao, dustVbo, mazeTex, mazeW = 1, mazeH = 1;
    private Level builtLevel;
    /** The words currently painted into the decal atlas. */
    private String[] atlasWritings;
    private boolean aniso;

    private int screenW = 1, screenH = 1;
    private int targetsQuality = -1, sceneW, sceneH, shadowSize = 1024;
    private float renderScale = 1f;
    /** Off in tests: keeps the resolution fixed. */
    public boolean dynamicResolution = true;
    private long lastFrameNs;
    private float avgMs = 16f, adaptTimer;

    // per-frame state, shared with the creature renderer
    final float[] view = new float[16], proj = new float[16], viewProj = new float[16], invViewProj = new float[16];
    final float[] flashView = new float[16], flashProj = new float[16], flashVP = new float[16];
    final float[] model = new float[16], ident = new float[16];
    private final float[] t0 = new float[16], t1 = new float[16], t2 = new float[16];
    float camX, camY, camZ, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ;
    float flashX, flashY, flashZ, flashDX, flashDY, flashDZ, flashR, flashG, flashB;
    private final float[] lightPos = new float[16], lightCol = new float[12];
    private int lightCount;
    private final float[] emit = new float[48];
    int quality = 1, frame;
    float time;

    private static final int DUST_MAX = 700;

    public GLRenderer(Gl.Source src) {
        this.src = src;
        Mat4.identity(ident, 0);
    }

    /** Call when the GL context is (re)created: every GL object is made fresh. */
    public void init() {
        builtLevel = null;
        targetsQuality = -1;
        shadow = scene = volA = volB = null;
        java.util.Arrays.fill(bloom, null);
        mesh.forget();
        String ext = glGetString(GL_EXTENSIONS);
        aniso = ext != null && ext.contains("GL_EXT_texture_filter_anisotropic");
        halfFloat = ext != null && (ext.contains("GL_EXT_color_buffer_half_float") || ext.contains("GL_EXT_color_buffer_float"));

        world = Gl.program(src, "shaders/world.vert", "shaders/world.frag", null);
        depth = Gl.program(src, "shaders/depth.vert", "shaders/depth.frag", null);
        texgen = Gl.program(src, "shaders/fullscreen.vert", "shaders/texgen.frag", null);
        volume = Gl.program(src, "shaders/fullscreen.vert", "shaders/volume.frag", null);
        bright = Gl.program(src, "shaders/fullscreen.vert", "shaders/bright.frag", null);
        blur = Gl.program(src, "shaders/fullscreen.vert", "shaders/blur.frag", null);
        composite = Gl.program(src, "shaders/fullscreen.vert", "shaders/composite.frag", null);
        decal = Gl.program(src, "shaders/decal.vert", "shaders/decal.frag", null);
        dust = Gl.program(src, "shaders/dust.vert", "shaders/dust.frag", null);
        down = Gl.program(src, "shaders/fullscreen.vert", "shaders/down.frag", null);
        up = Gl.program(src, "shaders/fullscreen.vert", "shaders/up.frag", null);

        emptyVao = Gl.genVao();
        tex.generate(texgen, emptyVao, aniso);
        atlasWritings = Level.WRITINGS;
        props.build();
        buildDust();
        creature.init(src);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    }

    public void resize(int w, int h) {
        screenW = Math.max(1, w);
        screenH = Math.max(1, h);
        targetsQuality = -1;
    }

    // ------------------------------------------------------------------ resources

    private void buildDust() {
        Random r = new Random(7);
        float[] d = new float[DUST_MAX * 4];
        for (int i = 0; i < d.length; i++) d[i] = r.nextFloat();
        dustVao = Gl.genVao();
        dustVbo = Gl.genBuffer();
        glBindVertexArray(dustVao);
        glBindBuffer(GL_ARRAY_BUFFER, dustVbo);
        glBufferData(GL_ARRAY_BUFFER, d.length * 4, Gl.floats(d, d.length), GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 4, GL_FLOAT, false, 16, 0);
        glBindVertexArray(0);
    }

    private void buildLevel(Level lvl) {
        mesh.build(lvl);
        mesh.buildDecals(lvl);
        Maze m = lvl.maze;
        mazeW = m.w;
        mazeH = m.h;
        ByteBuffer b = Gl.bytes(m.w * m.h);
        for (int y = 0; y < m.h; y++)
            for (int x = 0; x < m.w; x++) b.put((byte) (m.solid(x, y) ? 255 : 0));
        b.position(0);
        Gl.deleteTexture(mazeTex);
        mazeTex = Gl.genTexture();
        glBindTexture(GL_TEXTURE_2D, mazeTex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, m.w, m.h, 0, GL_RED, GL_UNSIGNED_BYTE, b);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        builtLevel = lvl;
    }

    /** Render height for each quality level before dynamic scaling. */
    private static int baseHeight(int q) {
        return q <= 0 ? 480 : q == 1 ? 640 : 860;
    }

    private void ensureTargets() {
        int h = Math.min(screenH, Math.round(baseHeight(quality) * renderScale));
        h = Math.max(240, h);
        int w = Math.max(1, Math.round(h * (float) screenW / screenH));
        int ss = quality <= 0 ? 512 : 1024;
        if (targetsQuality == quality && w == sceneW && h == sceneH && shadow != null && ss == shadowSize) return;
        releaseTargets();
        sceneW = w;
        sceneH = h;
        shadowSize = ss;
        shadow = Gl.shadowTarget(ss);
        scene = Gl.target(w, h, true, true);
        volA = Gl.target(w / 2, h / 2, false, true);
        volB = Gl.target(w / 2, h / 2, false, true);
        for (int i = 0; i < BLOOM_LEVELS; i++) {
            int bw = Math.max(2, w >> (i + 1)), bh = Math.max(2, h >> (i + 1));
            Gl.Target t = null;
            if (halfFloat) {
                try {
                    t = Gl.target(bw, bh, false, true, GL_RGBA16F);
                } catch (RuntimeException e) {
                    halfFloat = false; // not renderable after all
                }
            }
            if (t == null) t = Gl.target(bw, bh, false, true);
            bloom[i] = t;
        }
        targetsQuality = quality;
    }

    private void releaseTargets() {
        for (Gl.Target t : new Gl.Target[]{shadow, scene, volA, volB}) if (t != null) t.release();
        for (int i = 0; i < BLOOM_LEVELS; i++) {
            if (bloom[i] != null) bloom[i].release();
            bloom[i] = null;
        }
        shadow = scene = volA = volB = null;
    }

    /** Lowers or raises the render resolution to hold the frame rate. */
    private void adaptResolution() {
        long now = System.nanoTime();
        if (lastFrameNs != 0) {
            float ms = (now - lastFrameNs) / 1e6f;
            if (ms < 250f) {
                avgMs += (ms - avgMs) * 0.06f;
                adaptTimer += ms / 1000f;
            }
        }
        lastFrameNs = now;
        if (!dynamicResolution) return;
        if (adaptTimer > 1.5f) {
            if (avgMs > 24f && renderScale > 0.62f) {
                renderScale = Math.max(0.6f, renderScale - 0.1f);
                adaptTimer = 0;
            } else if (avgMs < 17.6f && renderScale < 1f && adaptTimer > 4f) {
                renderScale = Math.min(1f, renderScale + 0.1f);
                adaptTimer = 0;
            } else if (adaptTimer > 4f) {
                adaptTimer = 0;
            }
        }
    }

    public float renderScale() {
        return renderScale;
    }

    public int sceneHeight() {
        return sceneH;
    }

    // ------------------------------------------------------------------ frame

    public void draw(RenderState rs) {
        if (rs.level == null) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glViewport(0, 0, screenW, screenH);
            glClearColor(0, 0, 0, 1);
            glClear(GL_COLOR_BUFFER_BIT);
            return;
        }
        time = rs.time;
        quality = Math.max(0, Math.min(2, rs.quality));
        adaptResolution();
        ensureTargets();
        if (rs.level != builtLevel) buildLevel(rs.level);
        if (rs.level.writings != atlasWritings) {
            tex.writings(rs.level.writings);
            atlasWritings = rs.level.writings;
        }
        if (rs.level.decalVersion != mesh.decalVersion) mesh.buildDecals(rs.level);

        setupCamera(rs);
        creature.update(rs, this);
        setupFlash(rs);
        setupLights(rs);

        shadowPass(rs);
        scenePass(rs);
        volumePass(rs);
        bloomPass();
        compositePass(rs);
        frame++;
    }

    private void setupCamera(RenderState rs) {
        float cp = (float) Math.cos(rs.pitch), sp = (float) Math.sin(rs.pitch);
        float cy = (float) Math.cos(rs.yaw), sy = (float) Math.sin(rs.yaw);
        camX = rs.camX;
        camY = rs.camY;
        camZ = rs.camZ;
        fwdX = cp * cy;
        fwdY = sp;
        fwdZ = cp * sy;
        // right = fwd x up, up = right x fwd
        float rx = -fwdZ, rz = fwdX, rl = (float) Math.sqrt(rx * rx + rz * rz);
        rightX = rx / rl;
        rightY = 0;
        rightZ = rz / rl;
        float ux = rightY * fwdZ - rightZ * fwdY, uy = rightZ * fwdX - rightX * fwdZ, uz = rightX * fwdY - rightY * fwdX;
        float cr = (float) Math.cos(rs.roll), sr = (float) Math.sin(rs.roll);
        upX = ux * cr + rightX * sr;
        upY = uy * cr + rightY * sr;
        upZ = uz * cr + rightZ * sr;
        Mat4.lookDir(view, camX, camY, camZ, fwdX, fwdY, fwdZ, upX, upY, upZ);
        Mat4.perspective(proj, rs.fovY, (float) sceneW / sceneH, NEAR, FAR);
        Mat4.mul(viewProj, 0, proj, 0, view, 0);
        Mat4.invert(invViewProj, viewProj);
        // keep the un-rolled up for placing the hand
        upX = ux;
        upY = uy;
        upZ = uz;
    }

    private void setupFlash(RenderState rs) {
        // held low and to the right, aimed where the player looks a few metres ahead
        flashX = camX + rightX * 0.17f - upX * 0.21f + fwdX * 0.18f;
        flashY = camY + rightY * 0.17f - upY * 0.21f + fwdY * 0.18f;
        flashZ = camZ + rightZ * 0.17f - upZ * 0.21f + fwdZ * 0.18f;
        float bp = rs.beamPitch, by = rs.beamYaw;
        float bx = (float) (Math.cos(bp) * Math.cos(by)), byy = (float) Math.sin(bp), bz = (float) (Math.cos(bp) * Math.sin(by));
        // people point a torch slightly down at the floor ahead
        float aim = 5f;
        float tx = camX + bx * aim, ty = camY + byy * aim - 0.45f, tz = camZ + bz * aim;
        if (rs.lunge > 0f) {
            // when it comes for you, the torch comes up into its face
            float w = Math.min(1f, rs.lunge * 3f);
            w = w * w * (3 - 2 * w);
            tx += (creature.faceX - tx) * w;
            ty += (creature.faceY - ty) * w;
            tz += (creature.faceZ - tz) * w;
        }
        float dx = tx - flashX, dy = ty - flashY, dz = tz - flashZ;
        float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        flashDX = dx / l;
        flashDY = dy / l;
        flashDZ = dz / l;
        float p = rs.flashOn ? rs.flashPower * FLASH_INTENSITY : 0f;
        flashR = FLASH_TINT[0] * p;
        flashG = FLASH_TINT[1] * p;
        flashB = FLASH_TINT[2] * p;
        boolean vertical = Math.abs(flashDY) > 0.97f;
        Mat4.lookDir(flashView, flashX, flashY, flashZ, flashDX, flashDY, flashDZ, vertical ? 1 : 0, vertical ? 0 : 1, 0);
        Mat4.perspective(flashProj, 72f, 1f, 0.08f, 30f);
        Mat4.mul(flashVP, 0, flashProj, 0, flashView, 0);
    }

    private void addLight(float x, float y, float z, float radius, float r, float g, float b) {
        if (lightCount >= 4) return;
        int i = lightCount++;
        lightPos[i * 4] = x;
        lightPos[i * 4 + 1] = y;
        lightPos[i * 4 + 2] = z;
        lightPos[i * 4 + 3] = radius;
        lightCol[i * 3] = r;
        lightCol[i * 3 + 1] = g;
        lightCol[i * 3 + 2] = b;
    }

    private final int[] lampOrder = new int[Level.MAX_LAMPS];
    private final float[] lampScore = new float[Level.MAX_LAMPS];

    private void setupLights(RenderState rs) {
        Level lvl = rs.level;
        Maze m = lvl.maze;
        lightCount = 0;
        int maxLights = quality <= 0 ? 3 : 4;

        // light bouncing off whatever the flashlight hits fills the corridor around the player
        if (flashR > 0f) {
            float hx = flashDX, hz = flashDZ, hl = (float) Math.sqrt(hx * hx + hz * hz);
            float t = 14f;
            if (hl > 0.05f) {
                float d2 = m.rayDistance(flashX / Level.T, flashZ / Level.T, hx, hz, 7f) * Level.T;
                t = Math.min(t, d2 / hl);
            }
            if (flashDY < -0.01f) t = Math.min(t, -flashY / flashDY);
            if (flashDY > 0.01f) t = Math.min(t, (Level.WH - flashY) / flashDY);
            float back = Math.min(0.45f, t * 0.35f);
            float k = 0.05f * (0.55f + 0.45f * Math.min(1f, 3f / (t + 0.5f)));
            addLight(flashX + flashDX * (t - back), flashY + flashDY * (t - back), flashZ + flashDZ * (t - back), 8f,
                    flashR * k * 0.95f, flashG * k * 0.86f, flashB * k * 0.78f);
        }

        // exit sign: red while locked, green once every key is found
        float doorNx = (float) Math.sin(mesh.doorYaw), doorNz = (float) Math.cos(mesh.doorYaw);
        float sdx = mesh.signX - camX, sdz = mesh.signZ - camZ;
        if (sdx * sdx + sdz * sdz < 16f * 16f) {
            float k = 0.35f;
            if (rs.exitUnlocked) addLight(mesh.signX + doorNx * 0.3f, mesh.signY - 0.1f, mesh.signZ + doorNz * 0.3f, 5f, 0.08f * k, 0.9f * k, 0.3f * k);
            else addLight(mesh.signX + doorNx * 0.3f, mesh.signY - 0.1f, mesh.signZ + doorNz * 0.3f, 5f, 1.0f * k, 0.07f * k, 0.04f * k);
        }
        if (rs.doorOpen > 0.01f) {
            float o = rs.doorOpen * rs.doorOpen * 4f;
            addLight(mesh.passX + doorNx * 1.3f, 1.5f, mesh.passZ + doorNz * 1.3f, 9f, 0.75f * o, 0.85f * o, 1.0f * o);
        }

        // the closest working lamps
        int n = 0;
        for (int i = 0; i < lvl.lamps.size(); i++) {
            Level.Lamp l = lvl.lamps.get(i);
            if (l.type == Level.LAMP_DEAD || l.intensity <= 0.02f) continue;
            float dx = l.x - camX, dz = l.z - camZ, d2 = dx * dx + dz * dz;
            if (d2 > 18f * 18f) continue;
            lampOrder[n] = i;
            lampScore[n] = l.intensity / (1f + d2 * 0.08f);
            n++;
        }
        for (int a = 1; a < n; a++) { // insertion sort, n is tiny
            int oi = lampOrder[a];
            float os = lampScore[a];
            int b = a - 1;
            while (b >= 0 && lampScore[b] < os) {
                lampOrder[b + 1] = lampOrder[b];
                lampScore[b + 1] = lampScore[b];
                b--;
            }
            lampOrder[b + 1] = oi;
            lampScore[b + 1] = os;
        }
        for (int a = 0; a < n && lightCount < maxLights; a++) {
            Level.Lamp l = lvl.lamps.get(lampOrder[a]);
            float k = l.intensity * 2.4f;
            addLight(l.x, l.y - 0.03f, l.z, -7.5f, 1.0f * k, 0.6f * k, 0.3f * k);
        }

        // emissive channels: bulbs, the sign, the light at the end of the passage
        for (int i = 0; i < 48; i++) emit[i] = 0f;
        for (int i = 0; i < lvl.lamps.size() && i < 14; i++) {
            Level.Lamp l = lvl.lamps.get(i);
            float k = l.type == Level.LAMP_DEAD ? 0f : l.intensity * 9f;
            emit[i * 3] = 1.0f * k;
            emit[i * 3 + 1] = 0.72f * k;
            emit[i * 3 + 2] = 0.45f * k;
        }
        int s = LevelMesh.CH_SIGN * 3;
        if (rs.exitUnlocked) {
            emit[s] = 0.15f * 2.6f;
            emit[s + 1] = 1.0f * 2.6f;
            emit[s + 2] = 0.4f * 2.6f;
        } else {
            emit[s] = 1.0f * 2.8f;
            emit[s + 1] = 0.08f * 2.8f;
            emit[s + 2] = 0.05f * 2.8f;
        }
        int p = LevelMesh.CH_PASSAGE * 3;
        float po = 10f * rs.doorOpen;
        emit[p] = 0.85f * po;
        emit[p + 1] = 0.92f * po;
        emit[p + 2] = 1.0f * po;
    }

    /** Uploads the lighting uniforms every lit program shares (common.glsl). */
    void setCommon(Gl.Program p, RenderState rs) {
        p.set("uCamPos", camX, camY, camZ);
        p.set("uFlashPos", flashX, flashY, flashZ);
        p.set("uFlashDir", flashDX, flashDY, flashDZ);
        p.set("uFlashColor", flashR, flashG, flashB);
        p.mat("uFlashVP", flashVP);
        p.seti("uShadowMap", U_SHADOW);
        p.set("uShadowTexel", 1f / shadowSize);
        p.seti("uShadowTaps", quality >= 1 ? 4 : 1);
        p.vec4s("uLightPos", lightPos, 4);
        p.vec3s("uLightCol", lightCol, 4);
        p.seti("uLightCount", lightCount);
        p.seti("uMaze", U_MAZE);
        p.seti("uMazeSize", mazeW, mazeH);
        float b = rs.brightness;
        p.set("uAmbient", 0.0065f * b, 0.0072f * b, 0.0095f * b);
        p.set("uFogColor", 0.0025f, 0.0028f, 0.0036f);
        p.set("uFogDensity", 0.045f);
        p.set("uTime", time);
    }

    private void doorModel(RenderState rs, float[] out) {
        Mat4.translation(t0, 0, mesh.hingeX, 0, mesh.hingeZ);
        Mat4.rotationYXZ(t1, 0, mesh.doorYaw + rs.doorOpen * 1.5f, 0, 0);
        Mat4.mul(out, 0, t0, 0, t1, 0);
    }

    /** Pendulum transform for item i hanging from the ceiling, ending at `len` below it. */
    private void hangModel(int i, float x, float z, float len, float spin, float[] out) {
        float sx = (float) Math.sin(time * 1.1f + i * 1.7f) * 0.035f, sz = (float) Math.sin(time * 0.83f + i * 2.9f) * 0.03f;
        Mat4.translation(t0, 0, x, Level.WH, z);
        Mat4.rotationYXZ(t1, 0, 0, sx, sz);
        Mat4.mul(t2, 0, t0, 0, t1, 0);
        Mat4.translation(t0, 0, 0, -len, 0);
        Mat4.mul(t1, 0, t2, 0, t0, 0);
        Mat4.rotationYXZ(t0, 0, spin, 0, 0);
        Mat4.mul(out, 0, t1, 0, t0, 0);
    }

    private static final float KEY_LEN = 1.15f;

    private void drawProps(RenderState rs, Gl.Program p, boolean shadowPass) {
        if (rs.itemCount == 0) return;
        glBindVertexArray(props.vao);
        for (int i = 0; i < rs.itemCount; i++) {
            float x = rs.itemX[i], z = rs.itemZ[i];
            float dx = x - camX, dz = z - camZ;
            if (dx * dx + dz * dz > 30f * 30f) continue;
            if (rs.itemType[i] == RenderState.ITEM_KEY) {
                float spin = (float) Math.sin(time * 0.4f + i * 1.3f) * 1.4f;
                hangModel(i, x, z, KEY_LEN, spin, model);
                float glow = 0.012f + 0.01f * (float) Math.sin(time * 2.2f + i);
                part(p, shadowPass, Props.KEY, 0.5f, 0.34f, 0.22f, 0.42f, 1f, glow * 1.6f, glow * 1.1f, glow * 0.5f);
                // the string, scaled to reach the ceiling
                hangModel(i, x, z, KEY_LEN, spin, t2);
                Mat4.identity(t0, 0);
                t0[5] = KEY_LEN;
                Mat4.mul(model, 0, t2, 0, t0, 0);
                part(p, shadowPass, Props.STRING, 0.05f, 0.045f, 0.04f, 0.9f, 0f, 0, 0, 0);
            } else if (rs.itemType[i] == RenderState.ITEM_BOX) {
                Mat4.translation(t0, 0, x, 0, z);
                Mat4.rotationYXZ(t1, 0, (float) (Math.PI / 2 - rs.boxYaw), 0, 0);
                Mat4.mul(t2, 0, t0, 0, t1, 0);
                System.arraycopy(t2, 0, model, 0, 16);
                part(p, shadowPass, Props.BOX_WOOD, 0.075f, 0.034f, 0.016f, 0.4f, 0f, 0, 0, 0);
                part(p, shadowPass, Props.BOX_VELVET, 0.13f, 0.008f, 0.012f, 0.95f, 0f, 0, 0, 0);
                part(p, shadowPass, Props.BOX_BRASS, 0.62f, 0.46f, 0.2f, 0.32f, 1f, 0, 0, 0);
                Mat4.translation(t0, 0, Props.BIRD_X, 0, Props.BIRD_Z);
                Mat4.mul(t1, 0, t2, 0, t0, 0);
                Mat4.rotationYXZ(t0, 0, rs.boxSpin, 0, 0);
                Mat4.mul(model, 0, t1, 0, t0, 0);
                part(p, shadowPass, Props.BOX_BIRD, 0.42f, 0.39f, 0.34f, 0.35f, 0f, 0, 0, 0);
            } else {
                Mat4.translation(t0, 0, x, 0, z);
                Mat4.rotationYXZ(t1, 0, i * 2.4f, 0, 0);
                Mat4.mul(model, 0, t0, 0, t1, 0);
                part(p, shadowPass, Props.BAT_BODY, 0.025f, 0.03f, 0.035f, 0.38f, 0f, 0, 0, 0);
                part(p, shadowPass, Props.BAT_METAL, 0.62f, 0.6f, 0.58f, 0.3f, 1f, 0, 0, 0);
                float pulse = 0.55f + 0.45f * (float) Math.sin(time * 3f + i);
                part(p, shadowPass, Props.BAT_LED, 0.05f, 0.3f, 0.1f, 0.3f, 0f, 0.12f * pulse, 1.1f * pulse, 0.35f * pulse);
            }
        }
    }

    private void part(Gl.Program p, boolean shadowPass, int part, float ar, float ag, float ab, float rough, float metal,
                      float er, float eg, float eb) {
        p.mat("uModel", model);
        if (!shadowPass) {
            p.set("uOverride", 1f, rough, metal);
            p.set("uOvAlbedo", ar, ag, ab);
            p.set("uOvEmit", er, eg, eb);
        }
        glDrawElements(GL_TRIANGLES, props.count[part], GL_UNSIGNED_INT, props.start[part] * 4);
    }

    private void shadowPass(RenderState rs) {
        Gl.bindTex(U_SHADOW, GL_TEXTURE_2D, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, shadow.fbo);
        glViewport(0, 0, shadowSize, shadowSize);
        glDepthMask(true);
        glClear(GL_DEPTH_BUFFER_BIT);
        if (flashR <= 0f) return;
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDisable(GL_CULL_FACE); // walls are single-sided
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(1.6f, 3f);
        depth.use();
        depth.mat("uViewProj", flashVP);
        depth.mat("uModel", ident);
        glBindVertexArray(mesh.shadowVao);
        glDrawElements(GL_TRIANGLES, mesh.count, GL_UNSIGNED_INT, 0);
        doorModel(rs, model);
        depth.mat("uModel", model);
        glBindVertexArray(mesh.doorVao);
        glDrawElements(GL_TRIANGLES, mesh.doorCount, GL_UNSIGNED_INT, 0);
        drawProps(rs, depth, true);
        creature.drawShadow(this, rs);
        glDisable(GL_POLYGON_OFFSET_FILL);
    }

    private void scenePass(RenderState rs) {
        scene.bind();
        glClearColor(0f, 0f, 0f, 1f);
        glDepthMask(true);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glEnable(GL_CULL_FACE);
        glCullFace(GL_BACK);
        glDisable(GL_BLEND);

        Gl.bindTex(U_ALB, GL_TEXTURE_2D_ARRAY, tex.alb);
        Gl.bindTex(U_NRM, GL_TEXTURE_2D_ARRAY, tex.nrm);
        Gl.bindTex(U_MACRO, GL_TEXTURE_2D, tex.macro);
        Gl.bindTex(U_SHADOW, GL_TEXTURE_2D, shadow.depth);
        Gl.bindTex(U_MAZE, GL_TEXTURE_2D, mazeTex);

        Gl.Program p = world.use();
        setCommon(p, rs);
        p.mat("uViewProj", viewProj);
        p.mat("uModel", ident);
        p.seti("uAlb", U_ALB);
        p.seti("uNrm", U_NRM);
        p.seti("uMacro", U_MACRO);
        p.seti("uPomSteps", quality <= 0 ? 0 : quality == 1 ? 10 : 16);
        p.vec3s("uEmit", emit, 16);
        p.set("uOverride", 0f, 0f, 0f);
        glBindVertexArray(mesh.vao);
        glDrawElements(GL_TRIANGLES, mesh.count, GL_UNSIGNED_INT, 0);

        doorModel(rs, model);
        p.mat("uModel", model);
        glBindVertexArray(mesh.doorVao);
        glDrawElements(GL_TRIANGLES, mesh.doorCount, GL_UNSIGNED_INT, 0);

        drawProps(rs, p, false);
        p.set("uOverride", 0f, 0f, 0f);

        creature.draw(this, rs);

        // decals: blended over the walls and floor
        if (mesh.decalCount > 0) {
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glDepthMask(false);
            glDepthFunc(GL_LEQUAL);
            glEnable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(-1f, -2f);
            Gl.Program d = decal.use();
            setCommon(d, rs);
            d.mat("uViewProj", viewProj);
            Gl.bindTex(U_AUX, GL_TEXTURE_2D, tex.decals);
            d.seti("uDecals", U_AUX);
            d.seti("uNrm", U_NRM);
            glBindVertexArray(mesh.decalVao);
            glDrawElements(GL_TRIANGLES, mesh.decalCount, GL_UNSIGNED_INT, 0);
            glDisable(GL_POLYGON_OFFSET_FILL);
        }

        // dust motes in the beam
        if (flashR > 0f) {
            glEnable(GL_BLEND);
            glBlendFunc(GL_ONE, GL_ONE);
            glDepthMask(false);
            glDepthFunc(GL_LEQUAL);
            Gl.Program d = dust.use();
            setCommon(d, rs);
            d.mat("uViewProj", viewProj);
            float box = 7f;
            d.set("uBoxOrigin", camX - box / 2, camY - box / 2, camZ - box / 2);
            d.set("uBoxSize", box);
            d.set("uPointScale", proj[5] * sceneH * 0.5f);
            float k = 0.02f;
            d.set("uDustColor", flashR * k, flashG * k, flashB * k);
            glBindVertexArray(dustVao);
            glDrawArrays(GL_POINTS, 0, quality <= 0 ? 220 : quality == 1 ? 450 : DUST_MAX);
        }
        glDisable(GL_BLEND);
        glDepthMask(true);
        glDepthFunc(GL_LESS);
    }

    private void fullscreen() {
        glBindVertexArray(emptyVao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private void blurPass(Gl.Target from, Gl.Target to, float dx, float dy) {
        to.bind();
        Gl.Program b = blur.use();
        Gl.bindTex(0, GL_TEXTURE_2D, from.color);
        b.seti("uSrc", 0);
        b.set("uDir", dx / from.w, dy / from.h);
        fullscreen();
    }

    private void volumePass(RenderState rs) {
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        volA.bind();
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        if (flashR <= 0f) return;
        Gl.Program v = volume.use();
        setCommon(v, rs);
        Gl.bindTex(U_SHADOW, GL_TEXTURE_2D, shadow.depth);
        Gl.bindTex(U_AUX, GL_TEXTURE_2D, scene.depth);
        v.seti("uDepth", U_AUX);
        v.mat("uInvViewProj", invViewProj);
        v.seti("uSteps", quality <= 0 ? 8 : quality == 1 ? 12 : 16);
        v.set("uFrame", (float) (frame % 64));
        v.set("uVolScale", 0.12f);
        fullscreen();
        blurPass(volA, volB, 1f, 0f);
        blurPass(volB, volA, 0f, 1f);
    }

    /** Bright parts of the scene, blurred through a chain of ever smaller targets and back up. */
    private void bloomPass() {
        bloom[0].bind();
        Gl.Program b = bright.use();
        Gl.bindTex(0, GL_TEXTURE_2D, scene.color);
        b.seti("uSrc", 0);
        b.set("uTexel", 1f / sceneW, 1f / sceneH);
        b.set("uThreshold", 0.8f);
        b.set("uScale", halfFloat ? 1f : 0.125f);
        fullscreen();
        Gl.Program d = down.use();
        d.seti("uSrc", 0);
        for (int i = 1; i < BLOOM_LEVELS; i++) {
            bloom[i].bind();
            Gl.bindTex(0, GL_TEXTURE_2D, bloom[i - 1].color);
            d.set("uHalf", 0.5f / bloom[i - 1].w, 0.5f / bloom[i - 1].h);
            fullscreen();
        }
        Gl.Program u = up.use();
        u.seti("uSrc", 0);
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE);
        for (int i = BLOOM_LEVELS - 1; i > 0; i--) {
            bloom[i - 1].bind();
            Gl.bindTex(0, GL_TEXTURE_2D, bloom[i].color);
            u.set("uHalf", 0.5f / bloom[i].w, 0.5f / bloom[i].h);
            fullscreen();
        }
        glDisable(GL_BLEND);
    }

    private void compositePass(RenderState rs) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, screenW, screenH);
        Gl.Program c = composite.use();
        Gl.bindTex(0, GL_TEXTURE_2D, scene.color);
        Gl.bindTex(1, GL_TEXTURE_2D, bloom[0].color);
        Gl.bindTex(3, GL_TEXTURE_2D, volA.color);
        c.seti("uScene", 0);
        c.seti("uBloom1", 1);
        c.seti("uVol", 3);
        float vk = 0.16f * (flashR > 0 ? rs.flashPower : 0f);
        c.set("uVolColor", FLASH_TINT[0] * vk, FLASH_TINT[1] * vk, FLASH_TINT[2] * vk);
        c.set("uBloom", (halfFloat ? 1f : 8f) * 0.07f);
        c.set("uExposure", 1.3f * rs.brightness);
        c.set("uTime", time);
        c.set("uFear", rs.fear);
        c.set("uStatic", rs.staticAmt);
        c.set("uFade", rs.fade);
        c.set("uFlash", rs.redFlash * 0.55f, rs.redFlash * 0.02f, rs.redFlash * 0.01f);
        c.set("uRes", screenW, screenH);
        fullscreen();
    }

    public void release() {
        releaseTargets();
        mesh.release();
        props.release();
        tex.release();
        creature.release();
        Gl.deleteTexture(mazeTex);
        Gl.deleteVao(emptyVao);
        Gl.deleteVao(dustVao);
        Gl.deleteBuffer(dustVbo);
        mazeTex = emptyVao = dustVao = dustVbo = 0;
        builtLevel = null;
    }
}
