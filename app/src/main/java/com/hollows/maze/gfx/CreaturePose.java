package com.hollows.maze.gfx;

/**
 * Procedural animation of the creature's 23-bone skeleton. Produces skinning matrices (model
 * space) for the current state: lurking idle, a hunched stalking walk, a lurching sprint, and the
 * lunge at the player. The head moves like stop-motion, with sudden snaps; the feet are kept on
 * the floor by lowering the hips.
 */
public final class CreaturePose {
    public static final int IDLE = 0, WALK = 1, RUN = 2, LUNGE = 3, STARE = 4;

    static final int PELVIS = 0, SPINE1 = 1, SPINE2 = 2, CHEST = 3, NECK = 4, HEAD = 5, JAW = 6,
            CLAV_L = 7, UPPER_L = 8, FORE_L = 9, HAND_L = 10, FING_L = 11,
            CLAV_R = 12, UPPER_R = 13, FORE_R = 14, HAND_R = 15, FING_R = 16,
            THIGH_L = 17, SHIN_L = 18, FOOT_L = 19, THIGH_R = 20, SHIN_R = 21, FOOT_R = 22;

    public final int bones;
    final int[] parent;
    final float[] joint;          // bind-pose joint positions
    public final float[] skin;    // bones * 16, model space
    final float[] world;
    private final float[] cur, tgt; // x, y, z angles per bone
    private final float[] m0 = new float[16], m1 = new float[16], m2 = new float[16];
    private float lastTime = -1;
    private float heldTime = -1;
    private final float[] held, disp;
    /** Head turn towards the viewer, radians, set by the renderer. */
    public float lookYaw, lookPitch;
    /** Height of the head joint above the floor after posing (model space). */
    public float headX, headY, headZ;

    public CreaturePose(int[] parent, float[] joint) {
        bones = parent.length;
        this.parent = parent;
        this.joint = joint;
        skin = new float[bones * 16];
        world = new float[bones * 16];
        cur = new float[bones * 3];
        tgt = new float[bones * 3];
        held = new float[bones * 3];
        disp = new float[bones * 3];
    }

    private void set(int b, float x, float y, float z) {
        tgt[b * 3] = x;
        tgt[b * 3 + 1] = y;
        tgt[b * 3 + 2] = z;
    }

    private void addT(int b, float x, float y, float z) {
        tgt[b * 3] += x;
        tgt[b * 3 + 1] += y;
        tgt[b * 3 + 2] += z;
    }

    private static float hash(float n) {
        float s = (float) Math.sin(n * 127.1f + 311.7f) * 43758.547f;
        return s - (float) Math.floor(s);
    }

    private static float sin(float a) {
        return (float) Math.sin(a);
    }

    private static float cos(float a) {
        return (float) Math.cos(a);
    }

    /** Smooth random signal in [-1,1]. */
    private static float wobble(float t, float seed) {
        float i = (float) Math.floor(t), f = t - i;
        float a = hash(i + seed) * 2 - 1, b = hash(i + 1 + seed) * 2 - 1;
        f = f * f * (3 - 2 * f);
        return a + (b - a) * f;
    }

    /**
     * Poses the skeleton. `time` is the clock, `anim` the time inside the current animation,
     * `speed` scales the gait, `lunge` is the progress of the catch (0..1).
     */
    public void update(int state, float time, float anim, float speed, float lunge) {
        float dt = lastTime < 0 ? 1f : Math.max(0f, Math.min(0.1f, time - lastTime));
        lastTime = time;
        for (int i = 0; i < tgt.length; i++) tgt[i] = 0;

        // ---------------------------------------------------------------- body
        switch (state) {
            case WALK: walk(anim * speed); break;
            case RUN: run(anim * speed); break;
            case LUNGE: lunge(time, lunge); break;
            case STARE: stare(time, anim, speed > 1.5f); break;
            default: idle(time); break;
        }

        // ---------------------------------------------------------------- the head, in stop motion
        float step = state == LUNGE ? 1f / 9f : 1f / 13f;
        float tq = (float) Math.floor(time / step) * step;
        float snapSeed = (float) Math.floor(time * 0.45f);
        float snap = hash(snapSeed * 3.1f) < 0.35f ? (hash(snapSeed) * 2 - 1) * 0.55f : 0f;
        float tilt = wobble(tq * 0.8f, 11f) * 0.12f + snap;
        float turn = wobble(tq * 0.6f, 23f) * 0.18f;
        addT(HEAD, wobble(tq * 1.1f, 5f) * 0.06f, turn + lookYaw * 0.6f, tilt);
        addT(NECK, lookPitch * 0.4f, lookYaw * 0.4f, -tilt * 0.3f);
        addT(HEAD, lookPitch * 0.6f, 0, 0);
        // fingers never quite stop moving
        float fl = wobble(tq * 2.3f, 41f) * 0.18f, fr = wobble(tq * 2.1f, 57f) * 0.18f;
        addT(FING_L, 0, 0, -fl);
        addT(FING_R, 0, 0, fr);

        // ---------------------------------------------------------------- blend towards the target
        float k = state == LUNGE ? 1f : Math.min(1f, dt * 9f);
        for (int i = 0; i < cur.length; i++) cur[i] += (tgt[i] - cur[i]) * k;
        // the head and fingers hold their pose between stop-motion frames
        if (tq != heldTime) {
            heldTime = tq;
            System.arraycopy(cur, 0, held, 0, cur.length);
        }
        System.arraycopy(state == LUNGE ? held : cur, 0, disp, 0, cur.length);
        for (int b : STOP_BONES)
            for (int c = 0; c < 3; c++) disp[b * 3 + c] = held[b * 3 + c];
        build(disp);
    }

    private static final int[] STOP_BONES = {NECK, HEAD, JAW, FING_L, FING_R};

    // ---------------------------------------------------------------- states

    private static float smooth(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** Bent over and crooked: the spine curves to one side, one shoulder rides higher. */
    private void hunch(float amount) {
        set(SPINE1, 0.25f * amount, 0.03f * amount, 0.05f * amount);
        set(SPINE2, 0.33f * amount, 0.04f * amount, -0.08f * amount);
        set(CHEST, 0.22f * amount, 0.03f * amount, 0.05f * amount);
        set(NECK, -0.48f * amount, 0, 0);
        set(HEAD, -0.3f * amount, 0, 0);
        set(CLAV_L, 0.12f, 0, 0.1f);
        set(CLAV_R, 0.1f, 0, 0.12f);
    }

    private void idle(float t) {
        hunch(1f);
        // slow, deep breaths that catch
        float br = sin(t * 1.1f) + 0.35f * sin(t * 2.9f);
        addT(CHEST, 0.03f * br, 0, 0);
        addT(SPINE2, 0, 0, 0.03f * sin(t * 0.37f));
        set(PELVIS, 0, 0.05f * sin(t * 0.21f), 0.03f + 0.025f * sin(t * 0.6f));
        // knees bent, the weight on one leg
        for (int s = 0; s < 2; s++) {
            int th = s == 0 ? THIGH_L : THIGH_R, sh = th + 1, ft = th + 2;
            float spread = s == 0 ? 0.07f : -0.06f;
            float bend = s == 0 ? 1.0f : 0.75f;
            set(th, -0.32f * bend, s == 0 ? -0.08f : 0.05f, spread);
            set(sh, 0.6f * bend, 0, 0);
            set(ft, -0.27f * bend, 0, -spread);
        }
        // the arms hang long from the crooked shoulders; one is half-raised, its claws spread
        float sw = sin(t * 0.8f) * 0.04f;
        set(UPPER_L, -0.64f + sw, 0.1f, 0.05f);
        set(FORE_L, -0.2f, 0, 0);
        set(HAND_L, 0.1f, 0, -0.1f);
        set(FING_L, 0, 0, -0.35f);
        set(UPPER_R, -0.82f - sw, -0.12f, -0.1f);
        set(FORE_R, -0.55f, 0.15f, 0);
        set(HAND_R, -0.15f, 0, 0.1f);
        set(FING_R, 0, 0, 0.1f);
        set(JAW, 0.12f + 0.05f * Math.max(0f, br), 0, 0);
        addT(HEAD, 0, 0, 0.2f);
    }

    /**
     * It goes still and leans in, the head cocked right over, and the jaw sags open wider and
     * wider; when it screams the jaw is thrown open at once.
     */
    private void stare(float t, float a, boolean scream) {
        idle(t);
        hunch(0.85f);
        addT(SPINE2, 0.08f, 0, 0);
        addT(HEAD, 0.04f, 0, 0.42f);
        float cyc = a % 7f;
        float open = scream ? 0.75f + 0.5f * smooth(0f, 0.3f, a) : smooth(0.2f, 2.2f, cyc) * (1f - smooth(5.6f, 6.8f, cyc));
        set(JAW, 0.18f + 0.6f * open + 0.035f * sin(t * 23f) * open, 0, 0);
        set(FING_L, 0, 0, 0.2f);
        set(FING_R, 0, 0, -0.25f);
    }

    private void walk(float a) {
        float ph = a * 2f * (float) Math.PI * 0.85f;
        hunch(1.05f);
        float sL = sin(ph), sR = -sL;
        // a lopsided gait: the right leg drags and the body dips over it
        float dip = Math.max(0f, sR);
        set(PELVIS, 0, 0.13f * sL, 0.05f * sL + 0.05f * dip);
        addT(CHEST, 0, -0.18f * sL, -0.04f * sL - 0.05f * dip);
        for (int s = 0; s < 2; s++) {
            float sw = s == 0 ? sL : sR;
            float lift = Math.max(0f, s == 0 ? cos(ph) : -cos(ph)) * (s == 0 ? 1f : 0.45f);
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, -0.3f - 0.42f * sw * (s == 0 ? 1f : 0.75f), 0, s == 0 ? 0.04f : -0.04f);
            set(th + 1, 0.42f + 0.75f * lift, 0, 0);
            set(th + 2, -0.15f + 0.3f * sw - 0.3f * lift, 0, 0);
        }
        // arms swing loosely against the legs
        set(UPPER_L, -0.62f + 0.3f * sR, 0.1f, 0.05f);
        set(UPPER_R, -0.62f + 0.22f * sL, -0.1f, -0.05f);
        set(FORE_L, -0.32f - 0.15f * Math.max(0, sR), 0, 0);
        set(FORE_R, -0.38f - 0.15f * Math.max(0, sL), 0, 0);
        set(HAND_L, 0.15f, 0, -0.1f);
        set(HAND_R, 0.15f, 0, 0.1f);
        set(FING_L, 0, 0, -0.3f);
        set(FING_R, 0, 0, 0.3f);
        set(JAW, 0.15f, 0, 0);
        addT(HEAD, 0.05f * cos(ph * 2), 0, 0.15f);
    }

    private void run(float a) {
        float ph = a * 2f * (float) Math.PI * 1.45f;
        float sL = sin(ph), sR = -sL;
        set(SPINE1, 0.42f, 0, 0);
        set(SPINE2, 0.36f, 0, 0);
        set(CHEST, 0.18f + 0.06f * cos(ph * 2), 0, 0);
        set(NECK, -0.62f, 0, 0);
        set(HEAD, -0.42f, 0, 0);
        set(PELVIS, 0.08f, 0.16f * sL, 0.06f * sL);
        addT(CHEST, 0, -0.25f * sL, 0);
        for (int s = 0; s < 2; s++) {
            float sw = s == 0 ? sL : sR;
            float lift = Math.max(0f, s == 0 ? cos(ph) : -cos(ph));
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, -0.45f - 0.75f * sw, 0, s == 0 ? 0.05f : -0.05f);
            set(th + 1, 0.5f + 1.3f * lift, 0, 0);
            set(th + 2, -0.2f + 0.45f * sw - 0.4f * lift, 0, 0);
        }
        // arms reach forward, clawing at the air
        set(CLAV_L, 0.25f, 0, 0.1f);
        set(CLAV_R, 0.25f, 0, -0.1f);
        set(UPPER_L, -1.25f + 0.55f * sR, 0.15f, 0.25f);
        set(UPPER_R, -1.25f + 0.55f * sL, -0.15f, -0.25f);
        set(FORE_L, -0.45f - 0.3f * Math.max(0, -sR), 0, 0);
        set(FORE_R, -0.45f - 0.3f * Math.max(0, -sL), 0, 0);
        set(HAND_L, -0.2f, 0, -0.15f);
        set(HAND_R, -0.2f, 0, 0.15f);
        set(FING_L, 0, 0, 0.15f);
        set(FING_R, 0, 0, -0.15f);
        set(JAW, 0.5f + 0.15f * sin(ph * 2), 0, 0);
    }

    private void lunge(float t, float p) {
        // comes at the face with the jaw unhinged, the head thrown back and shaking, and both
        // clawed hands reaching in at you from the sides
        float e = Math.min(1f, p * 1.4f);
        set(SPINE1, 0.3f * e, 0, 0);
        set(SPINE2, 0.25f * e, 0, 0);
        set(CHEST, -0.1f + 0.2f * e, 0, 0);
        set(NECK, -0.48f * e, 0, 0);
        set(HEAD, -0.28f * e + (hash(t * 9f) - 0.5f) * 0.16f, (hash(t * 7f) - 0.5f) * 0.3f, (hash(t * 5f) - 0.5f) * 0.5f);
        set(JAW, 0.2f + 0.9f * e, 0, 0);
        // the arms come up first: elbows thrown out wide, forearms folded up so the hands close
        // in on either side of the face with the claws turned at you
        float ea = Math.min(1f, p * 1.8f);
        set(CLAV_L, 0.3f * ea, 0, 0.22f * ea);
        set(CLAV_R, 0.3f * ea, 0, -0.22f * ea);
        set(UPPER_L, -1.91f * ea, 0.31f * ea, 0.68f * ea);
        set(UPPER_R, -1.91f * ea, -0.31f * ea, -0.68f * ea);
        set(FORE_L, -2.3f * ea, -0.25f * ea, 0);
        set(FORE_R, -2.3f * ea, 0.25f * ea, 0);
        set(HAND_L, 1.2f * ea, 0.45f * ea, -0.17f * ea);
        set(HAND_R, 1.2f * ea, -0.45f * ea, 0.17f * ea);
        set(FING_L, 0, 0, 0.12f);
        set(FING_R, 0, 0, -0.12f);
        for (int s = 0; s < 2; s++) {
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, -0.6f, 0, s == 0 ? 0.12f : -0.12f);
            set(th + 1, 0.9f, 0, 0);
            set(th + 2, -0.3f, 0, 0);
        }
    }

    // ---------------------------------------------------------------- skinning matrices

    private void build(float[] ang) {
        for (int b = 0; b < bones; b++) {
            int p = parent[b];
            float jx = joint[b * 3], jy = joint[b * 3 + 1], jz = joint[b * 3 + 2];
            if (p >= 0) {
                jx -= joint[p * 3];
                jy -= joint[p * 3 + 1];
                jz -= joint[p * 3 + 2];
            }
            Mat4.translation(m0, 0, jx, jy, jz);
            Mat4.rotationYXZ(m1, 0, ang[b * 3 + 1], ang[b * 3], ang[b * 3 + 2]);
            if (p < 0) {
                Mat4.mul(world, b * 16, m0, 0, m1, 0);
            } else {
                Mat4.mul(m2, 0, m0, 0, m1, 0);
                Mat4.mul(world, b * 16, world, p * 16, m2, 0);
            }
        }
        // keep the lower foot on the floor
        float ankleRest = joint[FOOT_L * 3 + 1];
        float lowest = Math.min(world[FOOT_L * 16 + 13], world[FOOT_R * 16 + 13]);
        float dy = ankleRest - lowest;
        for (int b = 0; b < bones; b++) {
            world[b * 16 + 13] += dy;
            Mat4.translation(m0, 0, -joint[b * 3], -joint[b * 3 + 1], -joint[b * 3 + 2]);
            Mat4.mul(skin, b * 16, world, b * 16, m0, 0);
        }
        headX = world[HEAD * 16 + 12];
        headY = world[HEAD * 16 + 13];
        headZ = world[HEAD * 16 + 14];
    }

    /** Where a bind-pose point carried by bone b is now (model space). */
    public void posed(int b, float x, float y, float z, float[] out) {
        int o = b * 16;
        out[0] = skin[o] * x + skin[o + 4] * y + skin[o + 8] * z + skin[o + 12];
        out[1] = skin[o + 1] * x + skin[o + 5] * y + skin[o + 9] * z + skin[o + 13];
        out[2] = skin[o + 2] * x + skin[o + 6] * y + skin[o + 10] * z + skin[o + 14];
    }

    /** World-space position of a bone's joint (model space). */
    public void jointPos(int b, float[] out) {
        out[0] = world[b * 16 + 12];
        out[1] = world[b * 16 + 13];
        out[2] = world[b * 16 + 14];
    }
}
