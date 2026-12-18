package com.hollows.maze.gfx;

import static android.opengl.GLES30.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;

/** Small OpenGL ES 3.0 helpers: shader programs, buffers, textures and framebuffers. */
public final class Gl {
    private Gl() {
    }

    /** Where shader sources come from (APK assets on the phone, files in tests). */
    public interface Source {
        String read(String path);

        byte[] readBytes(String path);
    }

    private static final int[] TMP = new int[4];

    // ------------------------------------------------------------------ programs

    public static final class Program {
        public final int id;
        public final String name;
        private final HashMap<String, Integer> locs = new HashMap<>();

        Program(int id, String name) {
            this.id = id;
            this.name = name;
        }

        public int u(String n) {
            Integer l = locs.get(n);
            if (l == null) {
                l = glGetUniformLocation(id, n);
                locs.put(n, l);
            }
            return l;
        }

        public Program use() {
            glUseProgram(id);
            return this;
        }

        public void set(String n, float x) { glUniform1f(u(n), x); }
        public void set(String n, float x, float y) { glUniform2f(u(n), x, y); }
        public void set(String n, float x, float y, float z) { glUniform3f(u(n), x, y, z); }
        public void set(String n, float x, float y, float z, float w) { glUniform4f(u(n), x, y, z, w); }
        public void seti(String n, int x) { glUniform1i(u(n), x); }
        public void seti(String n, int x, int y) { glUniform2i(u(n), x, y); }
        public void mat(String n, float[] m) { glUniformMatrix4fv(u(n), 1, false, m, 0); }
        public void mats(String n, float[] m, int count) { glUniformMatrix4fv(u(n), count, false, m, 0); }
        public void vec3s(String n, float[] v, int count) { glUniform3fv(u(n), count, v, 0); }
        public void vec4s(String n, float[] v, int count) { glUniform4fv(u(n), count, v, 0); }
    }

    /** Expands #include "file" lines and compiles a program. */
    public static Program program(Source src, String vsPath, String fsPath, String defines) {
        String vs = expand(src, vsPath, defines), fs = expand(src, fsPath, defines);
        int v = shader(GL_VERTEX_SHADER, vs, vsPath);
        int f = shader(GL_FRAGMENT_SHADER, fs, fsPath);
        int p = glCreateProgram();
        glAttachShader(p, v);
        glAttachShader(p, f);
        glLinkProgram(p);
        glGetProgramiv(p, GL_LINK_STATUS, TMP, 0);
        if (TMP[0] == 0) {
            String log = glGetProgramInfoLog(p);
            throw new RuntimeException("link " + vsPath + "+" + fsPath + ": " + log);
        }
        glDeleteShader(v);
        glDeleteShader(f);
        return new Program(p, vsPath + "+" + fsPath);
    }

    public static String expand(Source src, String path, String defines) {
        String text = src.read(path);
        String dir = path.substring(0, path.lastIndexOf('/') + 1);
        StringBuilder out = new StringBuilder(text.length() + 4096);
        boolean versionDone = false;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("#include")) {
                int a = t.indexOf('"'), b = t.lastIndexOf('"');
                out.append(src.read(dir + t.substring(a + 1, b))).append('\n');
            } else {
                out.append(line).append('\n');
                if (!versionDone && t.startsWith("#version")) {
                    versionDone = true;
                    if (defines != null) out.append(defines).append('\n');
                }
            }
        }
        return out.toString();
    }

    static int shader(int type, String code, String name) {
        int s = glCreateShader(type);
        glShaderSource(s, code);
        glCompileShader(s);
        glGetShaderiv(s, GL_COMPILE_STATUS, TMP, 0);
        if (TMP[0] == 0) {
            String log = glGetShaderInfoLog(s);
            throw new RuntimeException("compile " + name + ": " + log);
        }
        return s;
    }

    // ------------------------------------------------------------------ objects

    public static int genBuffer() {
        glGenBuffers(1, TMP, 0);
        return TMP[0];
    }

    public static int genVao() {
        glGenVertexArrays(1, TMP, 0);
        return TMP[0];
    }

    public static int genTexture() {
        glGenTextures(1, TMP, 0);
        return TMP[0];
    }

    public static int genFbo() {
        glGenFramebuffers(1, TMP, 0);
        return TMP[0];
    }

    public static void deleteBuffer(int id) {
        if (id == 0) return;
        TMP[0] = id;
        glDeleteBuffers(1, TMP, 0);
    }

    public static void deleteVao(int id) {
        if (id == 0) return;
        TMP[0] = id;
        glDeleteVertexArrays(1, TMP, 0);
    }

    public static void deleteTexture(int id) {
        if (id == 0) return;
        TMP[0] = id;
        glDeleteTextures(1, TMP, 0);
    }

    public static void deleteFbo(int id) {
        if (id == 0) return;
        TMP[0] = id;
        glDeleteFramebuffers(1, TMP, 0);
    }

    public static ByteBuffer bytes(int n) {
        return ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
    }

    public static FloatBuffer floats(float[] a, int n) {
        FloatBuffer b = bytes(n * 4).asFloatBuffer();
        b.put(a, 0, n).position(0);
        return b;
    }

    public static IntBuffer ints(int[] a, int n) {
        IntBuffer b = bytes(n * 4).asIntBuffer();
        b.put(a, 0, n).position(0);
        return b;
    }

    // ------------------------------------------------------------------ render targets

    /** An offscreen colour (+ optional depth texture) target. */
    public static final class Target {
        public int fbo, color, depth, w, h;

        public void bind() {
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glViewport(0, 0, w, h);
        }

        public void release() {
            deleteFbo(fbo);
            deleteTexture(color);
            deleteTexture(depth);
            fbo = color = depth = 0;
        }
    }

    public static Target target(int w, int h, boolean withDepth, boolean linear) {
        return target(w, h, withDepth, linear, GL_RGBA8);
    }

    public static Target target(int w, int h, boolean withDepth, boolean linear, int format) {
        Target t = new Target();
        t.w = Math.max(1, w);
        t.h = Math.max(1, h);
        t.color = genTexture();
        glBindTexture(GL_TEXTURE_2D, t.color);
        glTexStorage2D(GL_TEXTURE_2D, 1, format, t.w, t.h);
        int filter = linear ? GL_LINEAR : GL_NEAREST;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        t.fbo = genFbo();
        glBindFramebuffer(GL_FRAMEBUFFER, t.fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t.color, 0);
        if (withDepth) {
            t.depth = genTexture();
            glBindTexture(GL_TEXTURE_2D, t.depth);
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_DEPTH_COMPONENT24, t.w, t.h);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, t.depth, 0);
        }
        int st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (st != GL_FRAMEBUFFER_COMPLETE) throw new RuntimeException("fbo incomplete " + Integer.toHexString(st));
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        return t;
    }

    /** Depth-only target sampled with hardware comparison (for shadows). */
    public static Target shadowTarget(int size) {
        Target t = new Target();
        t.w = t.h = size;
        t.depth = genTexture();
        glBindTexture(GL_TEXTURE_2D, t.depth);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_DEPTH_COMPONENT24, size, size);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
        t.fbo = genFbo();
        glBindFramebuffer(GL_FRAMEBUFFER, t.fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, t.depth, 0);
        TMP[0] = GL_NONE;
        glDrawBuffers(1, TMP, 0);
        glReadBuffer(GL_NONE);
        int st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (st != GL_FRAMEBUFFER_COMPLETE) throw new RuntimeException("shadow fbo incomplete " + Integer.toHexString(st));
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        return t;
    }

    public static void bindTex(int unit, int target, int tex) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(target, tex);
    }
}
