package com.hollows.maze.gfx;

import com.hollows.maze.Level;

/** Everything the renderer needs for one frame. Filled by the game, read by GLRenderer. */
public final class RenderState {
    public static final int MAX_ITEMS = 32;
    public static final int ITEM_KEY = 0, ITEM_BATTERY = 1, ITEM_BOX = 2;

    public Level level;
    public float time;

    // camera (metres / radians)
    public float camX, camY = 1.62f, camZ, yaw, pitch, roll;
    public float fovY = 58f;

    // flashlight
    public boolean flashOn = true;
    public float flashPower = 1f;          // battery * flicker
    public float beamYaw, beamPitch;       // lags behind the camera like a real hand

    // the creature (and its phantom double used for scares)
    public boolean creatureVisible;
    public float creatureX, creatureZ, creatureYaw;
    public int animState;
    public float animTime, animSpeed = 1f, eyeGlow = 1f;
    public boolean creatureLookAt;
    public float lunge;                    // 0..1 progress of the catch animation
    public boolean phantomVisible;
    public float phantomX, phantomZ, phantomYaw, phantomTime;

    // pickups
    public int itemCount;
    public final float[] itemX = new float[MAX_ITEMS], itemZ = new float[MAX_ITEMS];
    public final int[] itemType = new int[MAX_ITEMS];
    /** The music box: the world angle its front faces (0 = +x), and how far round its little bird has turned. */
    public float boxYaw, boxSpin;

    // exit
    public float doorOpen;                 // 0..1
    public boolean exitUnlocked;

    // mood
    public float fear, staticAmt, fade, redFlash;
    public float brightness = 1f;          // user setting, 0.6..1.6
    public int quality = 1;                // 0 low, 1 medium, 2 high
}
