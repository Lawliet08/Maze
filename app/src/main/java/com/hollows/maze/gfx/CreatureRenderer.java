package com.hollows.maze.gfx;

import static android.opengl.GLES30.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Loads the sculpted creature (creature.bin: skeleton + two LODs) and draws it skinned on the
 * GPU: the stalker itself, its phantom double for apparitions, and the lunge at the camera.
 */
public final class CreatureRenderer {
    private Gl.Program prog, depthProg;
    private final int[] vao = new int[2], vbo = new int[2], ibo = new int[2], count = new int[2];
    private CreaturePose pose, phantomPose;
    private int[] parent;
    private float[] joint;
    private boolean loaded;
    private final float[] model = new float[16], phantomModel = new float[16];
    private final float[] t0 = new float[16], t1 = new float[16];
    private boolean drawMain, drawPhantom;
    private int lodMain, lodPhantom;
    private float dissolve, eyeGlow;
    /** World position of the main creature's face (between the eyes and the mouth), valid while drawn. */
    float faceX, faceY, faceZ;
    /** The middle of the face in the bind pose, between the eyes and the mouth. */
    private static final float FACE_Y = 2.11f, FACE_Z = 0.09f;
    private final float[] tmp3 = new float[3];

    public void init(Gl.Source src) {
        loaded = false;
        prog = Gl.program(src, "shaders/creature.vert", "shaders/creature.frag", null);
        depthProg = Gl.program(src, "shaders/creature_depth.vert", "shaders/depth.frag", null);
        ByteBuffer b = ByteBuffer.wrap(src.readBytes("creature.bin")).order(ByteOrder.LITTLE_ENDIAN);
        if (b.get() != 'H' || b.get() != 'C' || b.get() != 'R' || b.get() != '1') throw new RuntimeException("bad creature.bin");
        int bones = b.getInt();
        parent = new int[bones];
        joint = new float[bones * 3];
        for (int i = 0; i < bones; i++) {
            parent[i] = b.getInt();
            joint[i * 3] = b.getFloat();
            joint[i * 3 + 1] = b.getFloat();
            joint[i * 3 + 2] = b.getFloat();
        }
        int lods = b.getInt();
        for (int l = 0; l < Math.min(2, lods); l++) {
            int vn = b.getInt(), in = b.getInt();
            ByteBuffer verts = Gl.bytes(vn * 24);
            byte[] tmp = new byte[vn * 24];
            b.get(tmp);
            verts.put(tmp).position(0);
            ByteBuffer idx = Gl.bytes(in * 4);
            byte[] itmp = new byte[in * 4];
            b.get(itmp);
            // the file is little-endian; so is every Android device, but be safe
            ByteBuffer src4 = ByteBuffer.wrap(itmp).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < in; i++) idx.putInt(src4.getInt());
            idx.position(0);
            if (ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
                // swap the float positions
                ByteBuffer le = ByteBuffer.wrap(tmp).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < vn; i++)
                    for (int c = 0; c < 3; c++) verts.putFloat(i * 24 + c * 4, le.getFloat(i * 24 + c * 4));
            }
            vao[l] = Gl.genVao();
            vbo[l] = Gl.genBuffer();
            ibo[l] = Gl.genBuffer();
            glBindVertexArray(vao[l]);
            glBindBuffer(GL_ARRAY_BUFFER, vbo[l]);
            glBufferData(GL_ARRAY_BUFFER, vn * 24, verts, GL_STATIC_DRAW);
            glEnableVertexAttribArray(0);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0);
            glEnableVertexAttribArray(1);
            glVertexAttribPointer(1, 3, GL_BYTE, true, 24, 12);
            glEnableVertexAttribArray(2);
            glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, false, 24, 16);
            glEnableVertexAttribArray(3);
            glVertexAttribPointer(3, 4, GL_UNSIGNED_BYTE, true, 24, 20);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo[l]);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, in * 4, idx, GL_STATIC_DRAW);
            glBindVertexArray(0);
            count[l] = in;
        }
        pose = new CreaturePose(parent, joint);
        phantomPose = new CreaturePose(parent, joint);
        loaded = true;
    }

    /** Places the model: standing at (x,z) facing direction `yaw` (world angle, 0 = +x). */
    private void place(float[] out, float x, float y, float z, float yaw) {
        Mat4.translation(t0, 0, x, y, z);
        Mat4.rotationYXZ(t1, 0, (float) (Math.PI / 2 - yaw), 0, 0);
        Mat4.mul(out, 0, t0, 0, t1, 0);
    }

    void update(RenderState rs, GLRenderer r) {
        drawMain = drawPhantom = false;
        if (!loaded) return;
        if (rs.creatureVisible || rs.lunge > 0f) {
            int state = rs.lunge > 0f ? CreaturePose.LUNGE : rs.animState;
            float x = rs.creatureX, z = rs.creatureZ, yaw = rs.creatureYaw;
            // turn the head towards the player when it is watching
            float dx = r.camX - x, dz = r.camZ - z;
            float toCam = (float) Math.atan2(dz, dx);
            float rel = wrap(toCam - yaw);
            if (rs.creatureLookAt && Math.abs(rel) < 2.0f) {
                pose.lookYaw = -clamp(rel, -1.1f, 1.1f);
                float dist = (float) Math.sqrt(dx * dx + dz * dz);
                // from wherever its head is: high when it stands, low when it comes on all fours
                pose.lookPitch = clamp((float) Math.atan2(pose.headY - 0.035f - r.camY, Math.max(dist, 0.5f)) * 0.8f, -0.5f, 0.5f);
            } else {
                pose.lookYaw *= 0.9f;
                pose.lookPitch *= 0.9f;
            }
            pose.update(state, rs.time, rs.animTime, rs.animSpeed, rs.lunge);
            if (rs.lunge > 0f) {
                // comes straight at the face: put its face just in front of the camera
                float l = Math.min(1f, rs.lunge);
                float d = 2.3f - 2.04f * (float) Math.pow(l, 0.8);
                float faceYaw = (float) Math.atan2(-r.fwdZ, -r.fwdX);
                pose.posed(CreaturePose.HEAD, 0f, FACE_Y, FACE_Z, tmp3);
                float tx = r.camX + r.fwdX * d, ty = r.camY + r.fwdY * d - 0.015f - 0.05f * (1 - l), tz = r.camZ + r.fwdZ * d;
                float my = (float) (Math.PI / 2 - faceYaw);
                float cy = (float) Math.cos(my), sy = (float) Math.sin(my);
                float ox = cy * tmp3[0] + sy * tmp3[2], oz = -sy * tmp3[0] + cy * tmp3[2];
                place(model, tx - ox, ty - tmp3[1], tz - oz, faceYaw);
            } else {
                place(model, x, 0f, z, yaw);
            }
            float d2 = dx * dx + dz * dz;
            lodMain = d2 > 7.5f * 7.5f && rs.lunge <= 0f ? 1 : 0;
            drawMain = true;
            pose.posed(CreaturePose.HEAD, 0f, FACE_Y, FACE_Z, tmp3);
            float fx = tmp3[0], fy = tmp3[1], fz = tmp3[2];
            faceX = model[0] * fx + model[4] * fy + model[8] * fz + model[12];
            faceY = model[1] * fx + model[5] * fy + model[9] * fz + model[13];
            faceZ = model[2] * fx + model[6] * fy + model[10] * fz + model[14];
        }
        if (rs.phantomVisible) {
            phantomPose.lookYaw = 0;
            phantomPose.update(CreaturePose.STARE, rs.time, rs.phantomTime, 1f, 0f);
            place(phantomModel, rs.phantomX, 0f, rs.phantomZ, rs.phantomYaw);
            float dx = r.camX - rs.phantomX, dz = r.camZ - rs.phantomZ;
            lodPhantom = dx * dx + dz * dz > 7.5f * 7.5f ? 1 : 0;
            drawPhantom = true;
        }
        eyeGlow = rs.eyeGlow;
        dissolve = rs.phantomVisible ? Math.max(0f, rs.phantomTime - 2.2f) : 0f;
    }

    private static float wrap(float a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }

    private static float clamp(float x, float a, float b) {
        return x < a ? a : x > b ? b : x;
    }

    void drawShadow(GLRenderer r, RenderState rs) {
        if (!drawMain && !drawPhantom) return;
        depthProg.use();
        depthProg.mat("uViewProj", r.flashVP);
        if (drawMain) drawWith(depthProg, pose, model, lodMain);
        if (drawPhantom) drawWith(depthProg, phantomPose, phantomModel, lodPhantom);
    }

    void draw(GLRenderer r, RenderState rs) {
        if (!drawMain && !drawPhantom) return;
        Gl.Program p = prog.use();
        r.setCommon(p, rs);
        p.mat("uViewProj", r.viewProj);
        p.set("uDetail", r.quality <= 0 ? 0.4f : 1f);
        if (drawMain) {
            p.set("uEyeGlow", eyeGlow);
            p.set("uDissolve", 0f);
            // the lunge is in your face: squeeze its depth in front of everything so a wall
            // beside the camera can never cut through it, and later depth tests still order it
            boolean lunge = rs.lunge > 0f;
            if (lunge) glDepthRangef(0f, 0.05f);
            drawWith(p, pose, model, lodMain);
            if (lunge) glDepthRangef(0f, 1f);
        }
        if (drawPhantom) {
            p.set("uEyeGlow", 0.4f);
            p.set("uDissolve", dissolve);
            drawWith(p, phantomPose, phantomModel, lodPhantom);
        }
    }

    private void drawWith(Gl.Program p, CreaturePose ps, float[] m, int lod) {
        p.mats("uBones", ps.skin, ps.bones);
        p.mat("uModel", m);
        glBindVertexArray(vao[lod]);
        glDrawElements(GL_TRIANGLES, count[lod], GL_UNSIGNED_INT, 0);
    }

    public void release() {
        for (int l = 0; l < 2; l++) {
            Gl.deleteVao(vao[l]);
            Gl.deleteBuffer(vbo[l]);
            Gl.deleteBuffer(ibo[l]);
            vao[l] = vbo[l] = ibo[l] = 0;
        }
        loaded = false;
    }
}
