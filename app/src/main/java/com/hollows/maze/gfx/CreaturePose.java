package com.hollows.maze.gfx;

/**
 * Procedural animation of the creature's 23-bone skeleton. Produces skinning matrices (model
 * space) for the current state: a crooked, lurking idle, a dragging walk, a sprint on all fours,
 * the stare, and the lunge at the player. The head moves like stop-motion with sudden snaps, the
 * whole body is shaken now and then by spasms, and the jaw can drop right out of its sockets.
 * Whatever it stands on is kept on the floor: its feet, and on all fours the claws of its hands.
 */
public final class CreaturePose {
    public static final int IDLE = 0, WALK = 1, RUN = 2, LUNGE = 3, STARE = 4, REST = 5;

    static final int PELVIS = 0, SPINE1 = 1, SPINE2 = 2, CHEST = 3, NECK = 4, HEAD = 5, JAW = 6,
            CLAV_L = 7, UPPER_L = 8, FORE_L = 9, HAND_L = 10, FING_L = 11,
            CLAV_R = 12, UPPER_R = 13, FORE_R = 14, HAND_R = 15, FING_R = 16,
            THIGH_L = 17, SHIN_L = 18, FOOT_L = 19, THIGH_R = 20, SHIN_R = 21, FOOT_R = 22;

    /** How far below the pelvis joint it sits on (m). */
    private static final float SEAT = 0.1f;
    /** The claw tip of the left middle finger in the bind pose (CreatureGen prints it); the right mirrors it. */
    private static final float TIP_X = 0.2505f, TIP_Y = 0.6439f, TIP_Z = 0.0216f;

    public final int bones;
    final int[] parent;
    final float[] joint;          // bind-pose joint positions
    public final float[] skin;    // bones * 16, model space
    final float[] world;
    /** x, y, z angles per bone, then one more channel: how far the jaw has dropped out of its sockets (m). */
    private final float[] cur, tgt;
    private final int drop;
    private final float[] m0 = new float[16], m1 = new float[16], m2 = new float[16];
    private float lastTime = -1;
    private float heldTime = -1;
    private final float[] held, disp;
    /** How much of the usual head snapping the current state allows. */
    private float snapScale = 1f;
    /** Head turn towards the viewer, radians, set by the renderer. */
    public float lookYaw, lookPitch;
    /** Where the head joint is after posing (model space). */
    public float headX, headY, headZ;

    public CreaturePose(int[] parent, float[] joint) {
        bones = parent.length;
        this.parent = parent;
        this.joint = joint;
        skin = new float[bones * 16];
        world = new float[bones * 16];
        drop = bones * 3;
        cur = new float[drop + 1];
        tgt = new float[drop + 1];
        held = new float[drop + 1];
        disp = new float[drop + 1];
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

    /** Straight onto the displayed pose, skipping the blend: for jerks. */
    private void jerk(int b, float x, float y, float z) {
        disp[b * 3] += x;
        disp[b * 3 + 1] += y;
        disp[b * 3 + 2] += z;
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
     * Spasms: every few seconds, for a fraction of a second, the creature jerks all over. Returns 1
     * during one, else 0. The game keeps the same clock to time the crack of its joints.
     */
    public static float spasm(float time) {
        final float w = 1.9f;
        float i = (float) Math.floor(time / w);
        if (hash(i * 0.731f + 4.17f) > 0.42f) return 0f;
        float start = i * w + 0.1f + hash(i * 0.391f + 7.3f) * (w - 0.7f);
        float len = 0.22f + 0.22f * hash(i * 0.517f + 2.9f);
        float u = (time - start) / len;
        return u >= 0f && u < 1f ? 1f : 0f;
    }

    /**
     * Poses the skeleton. `time` is the clock, `anim` the time inside the current animation,
     * `speed` scales the gait (in the stare, a speed over 1.5 makes it scream), `lunge` is the
     * progress of the catch (0..1).
     */
    public void update(int state, float time, float anim, float speed, float lunge) {
        float dt = lastTime < 0 ? 1f : Math.max(0f, Math.min(0.1f, time - lastTime));
        lastTime = time;
        for (int i = 0; i < tgt.length; i++) tgt[i] = 0;
        snapScale = 1f;
        boolean scream = state == STARE && speed > 1.5f;
        // the lunge played slowly is a different thing altogether
        boolean gentle = state == LUNGE && speed < 0.5f;

        // ---------------------------------------------------------------- body
        switch (state) {
            case WALK: walk(anim * speed); break;
            case RUN: run(anim * speed); break;
            case LUNGE:
                if (gentle) reachGently(lunge);
                else lunge(time, lunge);
                break;
            case STARE: stare(time, anim, scream); break;
            case REST: rest(time); break;
            default: idle(time); break;
        }

        // ---------------------------------------------------------------- the head, in stop motion
        float step = state == LUNGE ? 1f / 9f : 1f / 13f;
        float tq = (float) Math.floor(time / step) * step;
        float snapSeed = (float) Math.floor(time * 0.45f);
        float snap = hash(snapSeed * 3.1f) < 0.35f ? (hash(snapSeed) * 2 - 1) * 0.55f * snapScale : 0f;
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
        // (it sinks down to sit slowly, all its joints folding at once)
        float k = state == LUNGE ? 1f : Math.min(1f, dt * (state == REST ? 1.4f : 9f));
        for (int i = 0; i < cur.length; i++) cur[i] += (tgt[i] - cur[i]) * k;
        // the head, the jaw and the fingers hold their pose between stop-motion frames
        if (tq != heldTime) {
            heldTime = tq;
            System.arraycopy(cur, 0, held, 0, cur.length);
        }
        System.arraycopy(state == LUNGE && !gentle ? held : cur, 0, disp, 0, cur.length);
        for (int b : STOP_BONES)
            for (int c = 0; c < 3; c++) disp[b * 3 + c] = held[b * 3 + c];
        disp[drop] = held[drop];

        // ---------------------------------------------------------------- spasms
        // a new jerk every fifteenth of a second while one lasts: the head wrenched about, the
        // shoulders hitched, the claws clenching
        float sp = scream ? 0.8f : state == LUNGE ? 0f : spasm(time) * (state == RUN ? 0.6f : state == REST ? 0.15f : 1f);
        if (sp > 0f) {
            float f = (float) Math.floor(time * 15f) * 1.618f;
            jerk(HEAD, (hash(f + 0.13f) - 0.5f) * 0.7f * sp, (hash(f + 0.27f) - 0.5f) * 1.1f * sp, (hash(f + 0.41f) - 0.5f) * 1.2f * sp);
            jerk(NECK, (hash(f + 0.53f) - 0.5f) * 0.4f * sp, (hash(f + 0.67f) - 0.5f) * 0.5f * sp, (hash(f + 0.71f) - 0.5f) * 0.5f * sp);
            jerk(CLAV_L, 0, 0, hash(f + 0.83f) * 0.2f * sp);
            jerk(CLAV_R, 0, 0, -hash(f + 0.97f) * 0.2f * sp);
            jerk(SPINE2, (hash(f + 1.09f) - 0.5f) * 0.22f * sp, 0, (hash(f + 1.21f) - 0.5f) * 0.22f * sp);
            jerk(UPPER_L, 0, 0, hash(f + 1.33f) * 0.25f * sp);
            jerk(UPPER_R, 0, 0, -hash(f + 1.47f) * 0.25f * sp);
            jerk(FING_L, 0, 0, -hash(f + 1.59f) * 0.6f * sp);
            jerk(FING_R, 0, 0, hash(f + 1.73f) * 0.6f * sp);
            jerk(JAW, hash(f + 1.87f) * 0.35f * sp, (hash(f + 1.91f) - 0.5f) * 0.2f * sp, 0);
        }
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
     * It goes still and leans in. The head jerks over as it sees you and keeps creeping further
     * over, past where any neck could bend; every so often it snaps back upright and starts again.
     * The jaw sags open, crooked, wider and wider. When it screams the head is thrown back, the
     * arms fling out and the jaw drops out of its sockets.
     */
    private void stare(float t, float a, boolean scream) {
        idle(t);
        hunch(0.85f);
        addT(SPINE2, 0.08f, 0, 0);
        float cyc = a % 6.5f;
        float roll = 0.45f * smooth(0.05f, 0.18f, cyc) + 0.55f * smooth(0.35f, 2.8f, cyc);
        roll *= 1f - smooth(5.7f, 5.78f, cyc);
        snapScale = 1f - 0.8f * roll;
        float hitch = 0.16f * smooth(0.5f, 3f, cyc);
        float open = smooth(0.2f, 2.2f, cyc) * (1f - smooth(5.6f, 6.4f, cyc));
        if (scream) {
            roll *= 0.3f;
            open = 1.2f;
            addT(NECK, -0.2f, 0, 0);
            addT(HEAD, -0.35f, 0, 0);
            // the clawed hands come up beside its head, elbows out
            reach(0.65f);
        }
        addT(NECK, 0.05f, 0, 0.3f * roll);
        addT(HEAD, 0.04f, 0, 0.42f + 0.75f * roll);
        addT(CLAV_L, 0, 0, hitch);
        addT(CLAV_R, 0, 0, -hitch * 0.7f);
        // the jaw hangs crooked as it sags
        set(JAW, 0.18f + 0.6f * open + 0.035f * sin(t * 23f) * open, 0.1f * open, 0.07f * open);
        tgt[drop] = scream ? 0.024f : 0.012f * open;
        set(FING_L, 0, 0, scream ? 0.3f : 0.2f);
        set(FING_R, 0, 0, scream ? -0.3f : -0.25f);
    }

    /**
     * Sitting on the floor with its knees drawn up and its arms wrapped round them, the way a
     * small child sits, its cheek on its knees. It rocks, very slightly.
     */
    private void rest(float t) {
        float rock = sin(t * 2.1f) * 0.035f;
        set(PELVIS, RS[0] + rock, 0, 0);
        set(SPINE1, RS[1], 0, 0.02f);
        set(SPINE2, RS[2], 0.03f, -0.03f);
        set(CHEST, RS[3], 0, 0);
        set(NECK, RS[4], 0, 0);
        set(HEAD, RS[5], 0.1f, RS[6]);
        set(JAW, 0.08f, 0, 0);
        for (int s = 0; s < 2; s++) {
            float side = s == 0 ? 1f : -1f;
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, RS[7], 0, side * RS[8]);
            set(th + 1, RS[9], 0, 0);
            set(th + 2, RS[10], 0, 0);
            int up = s == 0 ? UPPER_L : UPPER_R;
            set(s == 0 ? CLAV_L : CLAV_R, 0.12f, 0, side * 0.04f);
            set(up, RS[11], side * RS[12], side * RS[13]);
            set(up + 1, RS[14], side * RS[15], 0);
            set(up + 2, RS[16], 0, side * RS[17]);
            set(up + 3, 0, 0, -side * RS[18]);
        }
    }

    /** The sitting pose (tuned by eye in renders). */
    static final float[] RS = {
            -0.25f, 0.4f, 0.45f, 0.3f, 0.15f, -0.45f, 0.5f,   // pelvis, spine1, spine2, chest, neck, head pitch, head roll
            -2.05f, 0.1f, 1.95f, 0.35f,                       // thigh, its spread, shin, foot
            -1.25f, -0.3f, 0.06f, -1.35f, -0.65f,             // upper arm, its turn, its spread, forearm, its turn
            0.3f, 0.2f, 0.55f,                                // wrist bend, wrist turn, finger curl
    };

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

    /**
     * Down on all fours: the hind legs crouched under it, the long arms reaching out ahead and
     * coming down on their claws, the back bunching and stretching with each bound, and the head
     * craned up to keep its eyes on you, the jaw hanging open.
     */
    private void run(float a) {
        float ph = a * 2f * (float) Math.PI * RUN_HZ;
        float pi = (float) Math.PI;
        float bound = cos(ph);
        set(PELVIS, CR[0] + 0.04f * bound, 0.06f * sin(ph), 0.04f * sin(ph + 0.6f));
        set(SPINE1, CR[1] + 0.06f * bound, 0, 0);
        set(SPINE2, CR[2] + 0.05f * cos(ph + 0.5f), 0.05f * sin(ph), 0);
        set(CHEST, CR[3] + 0.03f * cos(ph + 1f), -0.08f * sin(ph + pi), 0.05f * sin(ph + pi));
        // the neck works against the bounding so the head stays level, eyes on you
        set(NECK, CR[4] - 0.1f * bound, 0, 0);
        set(HEAD, CR[5] - 0.04f * bound, 0, 0);
        // hind legs: thrust back together, a beat apart
        for (int s = 0; s < 2; s++) {
            float h = ph + (s == 0 ? 0f : 0.55f);
            float lift = Math.max(0f, cos(h));
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, CR[6] - CR[7] * sin(h), 0, s == 0 ? 0.08f : -0.08f);
            set(th + 1, CR[8] + CR[9] * lift, 0, 0);
            set(th + 2, CR[10] + 0.3f * sin(h) - 0.25f * lift, 0, 0);
        }
        // the arms: reach, come down on the claws, drag back, lift with the elbow folding
        for (int s = 0; s < 2; s++) {
            float f = ph + FORE_LAG + (s == 0 ? 0f : 0.6f);
            float lift = Math.max(0f, cos(f));
            float side = s == 0 ? 1f : -1f;
            int up = s == 0 ? UPPER_L : UPPER_R;
            set(s == 0 ? CLAV_L : CLAV_R, 0.05f, 0, side * (0.06f + 0.06f * sin(f)));
            set(up, CR[11] - CR[12] * sin(f), side * 0.1f, side * CR[13]);
            set(up + 1, CR[14] - CR[15] * lift, 0, 0);
            set(up + 2, CR[16] + 0.25f * lift, 0, side * CR[17]);
            set(up + 3, 0, 0, -side * (0.15f + 0.3f * (1f - lift)));
        }
        set(JAW, 0.55f + 0.15f * sin(ph * 2), 0.05f, 0);
        tgt[drop] = 0.008f;
    }

    static final float RUN_HZ = 1.9f, FORE_LAG = 2.4f;
    /** The crouched sprint's posture (tuned with a probe of where the hands and feet land). */
    static final float[] CR = {
            1.0f, 0.15f, 0.15f, 0.1f, -0.8f, -0.6f,   // pelvis, spine1, spine2, chest, neck, head pitch
            -1.6f, 0.38f, 1.1f, 0.6f, -0.5f,          // thigh, its swing, shin, knee lift, foot
            -1.7f, 0.38f, -0.05f, -0.15f, 0.6f,       // upper arm, its swing, its spread, forearm, elbow lift
            0.2f, 0.4f,                               // wrist bend, wrist turn (claws down)
    };

    private void lunge(float t, float p) {
        // comes at the face with the jaw unhinged, the head thrown back and shaking, and both
        // clawed hands reaching in at you from the sides
        float e = Math.min(1f, p * 1.4f);
        set(SPINE1, 0.3f * e, 0, 0);
        set(SPINE2, 0.25f * e, 0, 0);
        set(CHEST, -0.1f + 0.2f * e, 0, 0);
        set(NECK, -0.48f * e, 0, 0);
        set(HEAD, -0.28f * e + (hash(t * 9f) - 0.5f) * 0.16f, (hash(t * 7f) - 0.5f) * 0.3f, (hash(t * 5f) - 0.5f) * 0.5f);
        set(JAW, 0.2f + 0.85f * e, 0, 0);
        tgt[drop] = 0.03f * e;
        // the arms come up first
        reach(Math.min(1f, p * 1.8f));
        for (int s = 0; s < 2; s++) {
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, -0.6f, 0, s == 0 ? 0.12f : -0.12f);
            set(th + 1, 0.9f, 0, 0);
            set(th + 2, -0.3f, 0, 0);
        }
    }

    /**
     * No scream: it leans in with its head on one side, the way a child looks at something it
     * has found, and its hands come up either side of your face.
     */
    private void reachGently(float p) {
        snapScale = 0.25f;
        set(SPINE1, 0.22f * p, 0, 0);
        set(SPINE2, 0.18f * p, 0, 0);
        set(CHEST, -0.05f + 0.12f * p, 0, 0);
        set(NECK, -0.2f * p, 0, 0.12f * p);
        set(HEAD, 0.08f * p, 0, 0.45f * p);
        set(JAW, 0.1f, 0, 0);
        reach(Math.min(1f, p * 1.25f));
        for (int s = 0; s < 2; s++) {
            int th = s == 0 ? THIGH_L : THIGH_R;
            set(th, -0.5f, 0, s == 0 ? 0.1f : -0.1f);
            set(th + 1, 0.75f, 0, 0);
            set(th + 2, -0.25f, 0, 0);
        }
    }

    /**
     * Elbows thrown out wide, forearms folded up so the hands close in on either side of the face
     * with the claws turned at you (angles from a search for where the hands should land).
     */
    private void reach(float ea) {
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
            if (b == JAW) {
                // dislocated: the whole jaw slides down out of its sockets
                jy -= ang[drop];
                jz += ang[drop] * 0.3f;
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
        // whatever it stands on stays on the floor: the lower foot, or on all fours a claw
        float ankleRest = joint[FOOT_L * 3 + 1];
        float lowest = Math.min(world[FOOT_L * 16 + 13], world[FOOT_R * 16 + 13]) - ankleRest;
        lowest = Math.min(lowest, tipY(FING_L, 1f) - 0.006f);
        lowest = Math.min(lowest, tipY(FING_R, -1f) - 0.006f);
        // and sitting, its seat
        lowest = Math.min(lowest, world[PELVIS * 16 + 13] - SEAT);
        // on all fours its body reaches far out ahead of its feet: pull it back so that its head
        // stays near where it is
        float dz = -Math.max(0f, world[NECK * 16 + 14] - 0.4f);
        for (int b = 0; b < bones; b++) {
            world[b * 16 + 13] -= lowest;
            world[b * 16 + 14] += dz;
            Mat4.translation(m0, 0, -joint[b * 3], -joint[b * 3 + 1], -joint[b * 3 + 2]);
            Mat4.mul(skin, b * 16, world, b * 16, m0, 0);
        }
        headX = world[HEAD * 16 + 12];
        headY = world[HEAD * 16 + 13];
        headZ = world[HEAD * 16 + 14];
    }

    /** Height of a middle-finger claw tip, from the world matrices (before the floor correction). */
    private float tipY(int fing, float side) {
        int o = fing * 16;
        float x = TIP_X * side - joint[fing * 3], y = TIP_Y - joint[fing * 3 + 1], z = TIP_Z - joint[fing * 3 + 2];
        return world[o + 1] * x + world[o + 5] * y + world[o + 9] * z + world[o + 13];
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
