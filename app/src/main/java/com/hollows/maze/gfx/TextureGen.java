package com.hollows.maze.gfx;

import static android.opengl.GLES30.*;

import android.graphics.Bitmap;

import java.nio.ByteBuffer;

/**
 * Builds every texture at startup on the GPU: two 8-layer texture arrays (albedo+roughness and
 * normal+ao+height) painted by texgen.frag, plus a macro-variation noise texture. The exit sign
 * layer and the decal atlas come from Canvas art.
 */
public final class TextureGen {
    public static final int SIZE = 512, LAYERS = 8, MACRO = 256, SIGN_LAYER = 6;
    private static final int GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE;

    public int alb, nrm, macro, decals;

    public void generate(Gl.Program prog, int emptyVao, boolean aniso) {
        int levels = 1 + (int) (Math.log(SIZE) / Math.log(2));
        alb = arrayTex(levels);
        nrm = arrayTex(levels);

        int fbo = Gl.genFbo();
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        int[] bufs = {GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1};
        glDrawBuffers(2, bufs, 0);
        glViewport(0, 0, SIZE, SIZE);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
        prog.use();
        prog.set("uSize", (float) SIZE);
        glBindVertexArray(emptyVao);
        for (int layer = 0; layer < LAYERS; layer++) {
            glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, alb, 0, layer);
            glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, nrm, 0, layer);
            prog.seti("uLayer", layer);
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }

        // the sign layer is replaced by Canvas art (white text = emissive mask)
        Bitmap sign = Art.sign();
        ByteBuffer px = rgba(sign, 150);
        sign.recycle();
        glBindTexture(GL_TEXTURE_2D_ARRAY, alb);
        glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, SIGN_LAYER, SIZE, SIZE, 1, GL_RGBA, GL_UNSIGNED_BYTE, px);

        for (int t : new int[]{alb, nrm}) {
            glBindTexture(GL_TEXTURE_2D_ARRAY, t);
            glGenerateMipmap(GL_TEXTURE_2D_ARRAY);
            glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_REPEAT);
            if (aniso) glTexParameterf(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAX_ANISOTROPY_EXT, 4f);
        }

        // macro variation noise
        macro = Gl.genTexture();
        int mlevels = 1 + (int) (Math.log(MACRO) / Math.log(2));
        glBindTexture(GL_TEXTURE_2D, macro);
        glTexStorage2D(GL_TEXTURE_2D, mlevels, GL_RGBA8, MACRO, MACRO);
        glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, 0, 0, 0);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, macro, 0);
        int[] one = {GL_COLOR_ATTACHMENT0, GL_NONE};
        glDrawBuffers(2, one, 0);
        glViewport(0, 0, MACRO, MACRO);
        prog.seti("uLayer", 99);
        prog.set("uSize", (float) MACRO);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glBindTexture(GL_TEXTURE_2D, macro);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        Gl.deleteFbo(fbo);

        // decal atlas
        Bitmap atlas = Art.atlas();
        ByteBuffer ap = rgba(atlas, -1);
        atlas.recycle();
        decals = Gl.genTexture();
        glBindTexture(GL_TEXTURE_2D, decals);
        int dl = 1 + (int) (Math.log(Art.ATLAS) / Math.log(2));
        glTexStorage2D(GL_TEXTURE_2D, dl, GL_RGBA8, Art.ATLAS, Art.ATLAS);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, Art.ATLAS, Art.ATLAS, GL_RGBA, GL_UNSIGNED_BYTE, ap);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        if (aniso) glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT, 4f);
    }

    /** Repaints the writings band of the decal atlas with a chapter's words. */
    public void writings(String[] texts) {
        Bitmap b = Art.writings(texts);
        ByteBuffer p = rgba(b, -1);
        b.recycle();
        glBindTexture(GL_TEXTURE_2D, decals);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, Art.ATLAS, Art.WRITING_H, GL_RGBA, GL_UNSIGNED_BYTE, p);
        glGenerateMipmap(GL_TEXTURE_2D);
    }

    private static int arrayTex(int levels) {
        int t = Gl.genTexture();
        glBindTexture(GL_TEXTURE_2D_ARRAY, t);
        glTexStorage3D(GL_TEXTURE_2D_ARRAY, levels, GL_RGBA8, SIZE, SIZE, LAYERS);
        return t;
    }

    /** Bitmap to tightly packed RGBA bytes; alphaOverride >= 0 replaces the alpha channel. */
    static ByteBuffer rgba(Bitmap b, int alphaOverride) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        ByteBuffer out = Gl.bytes(w * h * 4);
        for (int p : px) {
            int a = p >>> 24;
            if (alphaOverride >= 0) {
                // premultiply so antialiased edges fade out, then store a fixed roughness in alpha
                out.put((byte) (((p >> 16) & 255) * a / 255)).put((byte) (((p >> 8) & 255) * a / 255))
                        .put((byte) ((p & 255) * a / 255)).put((byte) alphaOverride);
            } else {
                out.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) a);
            }
        }
        out.position(0);
        return out;
    }

    public void release() {
        Gl.deleteTexture(alb);
        Gl.deleteTexture(nrm);
        Gl.deleteTexture(macro);
        Gl.deleteTexture(decals);
        alb = nrm = macro = decals = 0;
    }
}
