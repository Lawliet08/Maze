package com.hollows.maze;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Every sound is synthesized live in stereo: a low drone, a heartbeat that speeds up as the
 * stalker closes in, radio-like static panned towards it, its footsteps, breathing, and one-shot
 * effects. Headphones make the panning useful for locating the creature.
 */
final class Sound implements Runnable {
    static final int SR = 22050;
    private static final float TAU = (float) (Math.PI * 2);

    static final int FOOT = 0, THUD = 1, PICKUP = 2, BATTERY = 3, SCREAM = 4, CLANG = 5, UNLOCK = 6,
            WHISPER = 7, CLICK = 8;

    private static final class Voice {
        int type;
        float t, dur, vol, pan, ph, ph2, lp, lp2;
    }

    // live parameters, written by the game thread
    volatile float droneVol = 0.6f, heartBpm = 62f, heartVol = 0f, staticVol = 0f, staticPan = 0f,
            breathVol = 0f, master = 1f;

    private final ConcurrentLinkedQueue<Voice> pending = new ConcurrentLinkedQueue<>();
    private final ArrayList<Voice> voices = new ArrayList<>();
    private volatile boolean running;
    private Thread thread;
    private AudioTrack track;

    // synth state (audio thread only)
    private int rng = 0x2545F491;
    private float dPh1, dPh2, dPh3, lfo, rumble, stHold, bLp1, bLp2, breathPh;
    private int stCount;
    private float hbT, hbPh1, hbPh2;
    private float sDroneVol, sHeartVol, sStaticVol, sBreathVol, sPan;

    synchronized void start() {
        if (running) return;
        try {
            int min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SR)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(Math.max(min, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();
        } catch (Exception e) {
            track = null;
            return;
        }
        running = true;
        thread = new Thread(this, "hollows-audio");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    synchronized void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(500); } catch (InterruptedException ignored) { }
            thread = null;
        }
        if (track != null) {
            try { track.stop(); } catch (Exception ignored) { }
            track.release();
            track = null;
        }
    }

    void play(int type, float vol, float pan) {
        Voice v = new Voice();
        v.type = type;
        v.vol = vol;
        v.pan = Math.max(-1f, Math.min(1f, pan));
        switch (type) {
            case FOOT: v.dur = 0.11f; break;
            case THUD: v.dur = 0.4f; break;
            case PICKUP: v.dur = 2.2f; break;
            case BATTERY: v.dur = 0.25f; break;
            case SCREAM: v.dur = 2.2f; break;
            case CLANG: v.dur = 3.5f; break;
            case UNLOCK: v.dur = 3f; break;
            case WHISPER: v.dur = 1.8f; break;
            case CLICK: v.dur = 0.05f; break;
        }
        pending.add(v);
    }

    void clearVoices() {
        pending.clear();
        clearRequested = true;
    }

    private volatile boolean clearRequested;

    private float noise() {
        rng ^= rng << 13;
        rng ^= rng >>> 17;
        rng ^= rng << 5;
        return rng * (1f / 2147483648f);
    }

    @Override
    public void run() {
        final int N = 256;
        short[] buf = new short[N * 2];
        final float dt = 1f / SR;
        while (running) {
            if (clearRequested) { voices.clear(); clearRequested = false; }
            Voice nv;
            while ((nv = pending.poll()) != null) voices.add(nv);

            float tDrone = droneVol, tHeart = heartVol, tStatic = staticVol, tBreath = breathVol, tPan = staticPan;
            float bpm = Math.max(30f, heartBpm), mv = master;
            for (int i = 0; i < N; i++) {
                // smooth parameter changes to avoid clicks
                sDroneVol += (tDrone - sDroneVol) * 0.0005f;
                sHeartVol += (tHeart - sHeartVol) * 0.001f;
                sStaticVol += (tStatic - sStaticVol) * 0.002f;
                sBreathVol += (tBreath - sBreathVol) * 0.001f;
                sPan += (tPan - sPan) * 0.002f;

                float L = 0, R = 0;

                // drone: detuned low sines + a tritone above + sub rumble
                dPh1 += TAU * 55f * dt;
                dPh2 += TAU * 55.35f * dt;
                dPh3 += TAU * 77.78f * dt;
                lfo += TAU * 0.06f * dt;
                if (dPh1 > TAU) dPh1 -= TAU;
                if (dPh2 > TAU) dPh2 -= TAU;
                if (dPh3 > TAU) dPh3 -= TAU;
                if (lfo > TAU) lfo -= TAU;
                float n = noise();
                rumble += (n - rumble) * 0.015f;
                float drone = ((float) Math.sin(dPh1) + (float) Math.sin(dPh2)) * 0.32f
                        + (float) Math.sin(dPh3) * 0.16f * (0.5f + 0.5f * (float) Math.sin(lfo))
                        + rumble * 1.6f;
                drone *= sDroneVol * 0.32f;
                L += drone * (0.9f + 0.1f * (float) Math.sin(lfo * 3));
                R += drone * (0.9f + 0.1f * (float) Math.cos(lfo * 3));

                // heartbeat: lub ... dub
                hbT += dt;
                float period = 60f / bpm;
                if (hbT >= period) { hbT -= period; hbPh1 = 0; hbPh2 = 0; }
                float hb = 0;
                if (hbT < 0.16f) {
                    hbPh1 += TAU * (62f - hbT * 120f) * dt;
                    hb += ((float) Math.sin(hbPh1) + 0.35f * (float) Math.sin(hbPh1 * 2)) * (float) Math.exp(-hbT * 28f);
                }
                float t2 = hbT - Math.min(0.24f, period * 0.32f);
                if (t2 >= 0 && t2 < 0.16f) {
                    hbPh2 += TAU * (56f - t2 * 100f) * dt;
                    hb += 0.7f * ((float) Math.sin(hbPh2) + 0.35f * (float) Math.sin(hbPh2 * 2)) * (float) Math.exp(-t2 * 30f);
                }
                hb *= sHeartVol * 0.75f;
                L += hb;
                R += hb;

                // static: crackling noise, panned towards the stalker
                if (--stCount <= 0) {
                    stCount = 60 + (int) ((noise() + 1) * 400);
                    stHold = noise() > 0.2f ? 1f : 0.25f;
                }
                float st = noise() * stHold * sStaticVol * 0.32f;
                float gl = (float) Math.sqrt(0.5f * (1f - sPan)), gr = (float) Math.sqrt(0.5f * (1f + sPan));
                L += st * gl;
                R += st * gr;

                // breathing: band-passed noise with a slow in/out envelope
                breathPh += 0.55f * dt * (1f + sBreathVol);
                if (breathPh > 1) breathPh -= 1;
                bLp1 += (n - bLp1) * 0.12f;
                bLp2 += (bLp1 - bLp2) * 0.02f;
                float env = (float) Math.sin(breathPh * Math.PI);
                float br = (bLp1 - bLp2) * env * env * sBreathVol * 0.9f;
                L += br;
                R += br;

                // one-shot voices
                for (int k = voices.size() - 1; k >= 0; k--) {
                    Voice v = voices.get(k);
                    float s = voice(v, dt);
                    float vl = (float) Math.sqrt(0.5f * (1f - v.pan)), vr = (float) Math.sqrt(0.5f * (1f + v.pan));
                    L += s * vl * 1.41f;
                    R += s * vr * 1.41f;
                    v.t += dt;
                    if (v.t >= v.dur) voices.remove(k);
                }

                L *= mv;
                R *= mv;
                L = L > 1 ? 1 : L < -1 ? -1 : L;
                R = R > 1 ? 1 : R < -1 ? -1 : R;
                buf[i * 2] = (short) (L * 32000);
                buf[i * 2 + 1] = (short) (R * 32000);
            }
            AudioTrack tr = track;
            if (tr == null) break;
            try {
                tr.write(buf, 0, buf.length);
            } catch (Exception e) {
                break;
            }
        }
    }

    private float voice(Voice v, float dt) {
        float t = v.t, s = 0;
        switch (v.type) {
            case FOOT: {
                v.lp += (noise() - v.lp) * 0.25f;
                s = v.lp * (float) Math.exp(-t * 45f) * 1.4f;
                break;
            }
            case THUD: {
                float f = 48f + 70f * (float) Math.exp(-t * 18f);
                v.ph += TAU * f * dt;
                v.lp += (noise() - v.lp) * 0.08f;
                s = (float) Math.sin(v.ph) * (float) Math.exp(-t * 10f) + v.lp * 2f * (float) Math.exp(-t * 22f);
                s += 0.4f * (float) Math.sin(v.ph * 2.01f) * (float) Math.exp(-t * 14f);
                break;
            }
            case PICKUP: {
                float e = (float) Math.exp(-t * 2.2f) * Math.min(1f, t * 200f);
                s = ((float) Math.sin(TAU * 523.25f * t) + 0.7f * (float) Math.sin(TAU * 739.99f * t)
                        + 0.3f * (float) Math.sin(TAU * 1046.5f * 1.007f * t)) * e * 0.22f;
                break;
            }
            case BATTERY: {
                float f = t < 0.08f ? 1400f : 2100f;
                v.ph += f * dt;
                s = ((v.ph % 1f) < 0.5f ? 0.12f : -0.12f) * (float) Math.exp(-t * 14f);
                break;
            }
            case SCREAM: {
                float env = Math.min(1f, t * 40f) * Math.max(0f, 1f - t / v.dur);
                float f = 820f - 260f * t + 55f * (float) Math.sin(TAU * 7.3f * t);
                v.ph += f * dt;
                v.ph2 += f * 1.41f * dt;
                float saw = 2f * (v.ph - (float) Math.floor(v.ph)) - 1f;
                float saw2 = 2f * (v.ph2 - (float) Math.floor(v.ph2)) - 1f;
                v.lp += (noise() - v.lp) * 0.5f;
                s = (saw * 0.55f + saw2 * 0.4f + v.lp * 0.9f) * env * 2.4f;
                s = s > 1 ? 1 : s < -1 ? -1 : s; // distortion
                s *= 0.85f;
                break;
            }
            case CLANG: {
                float[] fr = {211f, 347f, 563f, 787f, 1033f, 1419f};
                for (int i = 0; i < fr.length; i++) {
                    s += (float) Math.sin(TAU * fr[i] * t) * (float) Math.exp(-t * (1.2f + i * 0.6f)) / (1 + i * 0.6f);
                }
                s *= 0.16f * Math.min(1f, t * 300f);
                break;
            }
            case UNLOCK: {
                float f = 38f + 30f * t;
                v.ph += TAU * f * dt;
                v.lp += (noise() - v.lp) * 0.02f;
                float e = Math.min(1f, t * 3f) * Math.max(0f, 1f - t / v.dur);
                float screech = (float) Math.sin(TAU * (900f + 200f * (float) Math.sin(TAU * 3f * t)) * t) * 0.05f
                        * Math.max(0f, 1f - Math.abs(t - 1.2f) * 2f);
                s = ((float) Math.sin(v.ph) * 0.5f + v.lp * 3f) * e + screech;
                break;
            }
            case WHISPER: {
                float nn = noise();
                v.lp += (nn - v.lp) * 0.35f;
                v.lp2 += (v.lp - v.lp2) * 0.05f;
                float band = v.lp - v.lp2;
                float am = 0.5f + 0.5f * (float) Math.sin(TAU * 5.3f * t + 2f * (float) Math.sin(TAU * 1.1f * t));
                float win = (float) Math.sin(Math.PI * t / v.dur);
                s = band * am * win * 1.2f;
                break;
            }
            case CLICK: {
                s = noise() * (float) Math.exp(-t * 200f) * 0.5f;
                break;
            }
        }
        return s * v.vol;
    }
}
