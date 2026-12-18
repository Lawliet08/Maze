package com.hollows.maze;

import android.content.Context;
import android.content.res.AssetManager;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.view.Surface;
import android.view.SurfaceHolder;

import com.hollows.maze.gfx.GLRenderer;
import com.hollows.maze.gfx.Gl;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** The OpenGL ES 3 view. Runs the game update and the renderer on the GL thread, capped near 60 fps. */
public final class GameSurface extends GLSurfaceView implements GLSurfaceView.Renderer {
    private final Game game;
    private final Game.Input input;
    private final GLRenderer renderer;
    private long lastNs;
    /** Set if the GPU could not run the renderer; the HUD shows it. */
    volatile String error;
    /** Frames drawn since the surface was created; 0 while the first one is being built. */
    volatile int frames;

    public GameSurface(Context ctx, Game game, Game.Input input) {
        super(ctx);
        this.game = game;
        this.input = input;
        renderer = new GLRenderer(new AssetSource(ctx.getAssets()));
        setEGLContextClientVersion(3);
        // Everything renders into off-screen targets; this is the plain, widely supported window format.
        setEGLConfigChooser(8, 8, 8, 0, 16, 0);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
        // no need to draw faster than 60 fps on 90/120 Hz screens: it only heats the phone
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Surface s = holder.getSurface();
                if (s != null && s.isValid()) s.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } catch (Exception ignored) {
            }
        }
        super.surfaceChanged(holder, format, w, h);
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        frames = 0;
        lastNs = 0;
        try {
            renderer.init();
            error = null;
        } catch (Throwable t) {
            error = String.valueOf(t.getMessage());
        }
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int w, int h) {
        renderer.resize(w, h);
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        long now = System.nanoTime();
        if (lastNs != 0) {
            // hold to ~60 fps where the display runs faster and setFrameRate is not honoured
            long elapsed = now - lastNs;
            if (elapsed < 14_500_000L) {
                try {
                    Thread.sleep((16_000_000L - elapsed) / 1_000_000L);
                } catch (InterruptedException ignored) {
                }
                now = System.nanoTime();
            }
        }
        float dt = lastNs == 0 ? 1f / 60f : (now - lastNs) / 1e9f;
        lastNs = now;
        game.update(dt, input);
        if (error != null) return;
        try {
            renderer.draw(game.rs);
            frames++;
        } catch (Throwable t) {
            error = String.valueOf(t.getMessage());
        }
    }

    /** Reads shaders and the creature mesh out of the APK's assets. */
    static final class AssetSource implements Gl.Source {
        private final AssetManager am;

        AssetSource(AssetManager am) {
            this.am = am;
        }

        @Override
        public String read(String path) {
            return new String(readBytes(path), StandardCharsets.UTF_8);
        }

        @Override
        public byte[] readBytes(String path) {
            try (InputStream in = am.open(path)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(4096, in.available()));
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toByteArray();
            } catch (IOException e) {
                throw new RuntimeException("missing asset " + path, e);
            }
        }
    }
}
