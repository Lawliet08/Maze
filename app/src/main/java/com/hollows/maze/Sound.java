package com.hollows.maze;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Every sound is synthesized live: no samples ship with the game. Sounds can be placed in the
 * maze (positions in tile units), and are then panned, faded with distance, muffled behind walls
 * and behind the listener's head, and sent into a corridor reverb. Under them run continuous
 * layers: a slowly shifting drone with "tension strings", wind, the hum of nearby lamps, the
 * player's heartbeat and breathing, and radio static that leans towards the creature.
 * Headphones make the positioning genuinely useful.
 */
public final class Sound implements Runnable {
    public static final int SR = 44100;

    // one-shot sounds
    public static final int STEP = 0, C_STEP = 1, C_RUN = 2, KEY = 3, BATTERY = 4, SCREAM = 5, SLAM = 6,
            UNLOCK = 7, WHISPER = 8, CLICK = 9, KNOCK = 10, MUSICBOX = 11, GROWL = 12, CLICKS = 13,
            STINGER = 14, BREATH = 15, DRIP = 16, CREAK = 17, SPARK = 18, HOWL = 19, DOOR = 20, LOCKED = 21,
            THUMP = 22, SHRIEK = 23, CRACK = 24, WIND = 25, BOX_FULL = 26, HUM = 27;
    private static final float[] DUR = {0.16f, 0.32f, 0.28f, 0.7f, 0.5f, 1.9f, 2.4f, 1.4f, 1.9f, 0.06f,
            1.3f, 12.2f, 1.6f, 1.5f, 3.2f, 1.7f, 0.9f, 1.4f, 0.9f, 3.2f, 3.2f, 1.1f, 0.9f, 1.3f, 0.6f,
            1.4f, 16f, 2.8f};

    /**
     * The music box runs down on the leading tone, one note short of the end of its tune. The
     * full wind-up ({@link #BOX_FULL}) plays the last note too, but only if this is set by the
     * time the note is due.
     */
    public volatile boolean boxResolve;
    /** The tune's last note, and the note before it (the box always stops there). */
    private static final int LAST_NOTE = 22, SHORT_NOTE = 21;
    private static final float BOX_RATE = 2.6f, FULL_RATE = 3.0f, BOX_SLOW = 1f / 22f, RITARDANDO = 1.1f;

    /** When the full wind-up's last note is due (or would be): seconds after it starts. */
    public static float fullBoxEnd() {
        return noteTime(FULL_RATE, SHORT_NOTE) + RITARDANDO;
    }

    /** When note n starts in a box that starts at rate r0 notes a second and slows steadily. */
    private static float noteTime(float r0, int n) {
        return (1f - (float) Math.sqrt(Math.max(0f, 1f - 2f * BOX_SLOW * n / r0))) / BOX_SLOW;
    }

    private static final class Voice {
        int type;
        float t, dur, vol;
        boolean positional, beacon;
        float x, y, pan, muffle;
        // per-voice synth state
        float ph, ph2, ph3, a, b, c, d, e, f, g;
        int seed;
        // spatial filter state
        float gl, gr, lpL, lpR, send, lpc;
    }

    // ---------------------------------------------------------------- live parameters (game thread)
    public volatile float master = 1f;
    public volatile float droneVol = 0.7f, tension = 0f;
    public volatile float heartBpm = 64f, heartVol = 0f;
    public volatile float breathVol = 0f, breathRate = 0.3f;
    public volatile float staticVol = 0f, staticX, staticY;
    public volatile float windVol = 0.5f;
    public volatile float humVol = 0f, humX, humY;
    /**
     * Where the beacon voices are heard from, how muffled, and a gain on top of the usual fall-off
     * with distance. The game moves it so the music box is heard along the way to it, round the
     * corners, not straight through the walls.
     */
    public volatile float beaconX, beaconY, beaconMuffle, beaconGain = 1f;
    /** How far into the full wind-up the box is (seconds), or -1 while none is playing. */
    public volatile float boxT = -1f;
    private volatile float lx, ly, lyaw;
    private volatile boolean clearRequested;

    private final ConcurrentLinkedQueue<Voice> pending = new ConcurrentLinkedQueue<>();
    private final ArrayList<Voice> voices = new ArrayList<>();
    private volatile boolean running;
    private Thread thread;
    private AudioTrack track;

    /** Where the listener is (tiles) and which way they face (radians, 0 = +x). */
    public void listener(float x, float y, float yaw) {
        lx = x;
        ly = y;
        lyaw = yaw;
    }

    /** A sound in the listener's head, centred. */
    public void play(int type, float vol) {
        play(type, vol, 0f);
    }

    /** A sound in the listener's head, panned -1 (left) .. 1 (right). */
    public void play(int type, float vol, float pan) {
        if (pendingFull()) return;
        Voice v = make(type, vol);
        v.pan = Math.max(-1f, Math.min(1f, pan));
        pending.add(v);
    }

    /** A sound somewhere in the maze. muffle: 0 in plain view .. 1 through walls. */
    public void playAt(int type, float vol, float x, float y, float muffle) {
        if (pendingFull()) return;
        Voice v = make(type, vol);
        v.positional = true;
        v.x = x;
        v.y = y;
        v.muffle = Math.max(0f, Math.min(1f, muffle));
        pending.add(v);
    }

    /** A sound that is heard from wherever the beacon is, for as long as it plays. */
    public void playBeacon(int type, float vol) {
        if (pendingFull()) return;
        Voice v = make(type, vol);
        v.positional = true;
        v.beacon = true;
        v.x = beaconX;
        v.y = beaconY;
        v.muffle = Math.max(0f, Math.min(1f, beaconMuffle));
        pending.add(v);
    }

    private int seeds = 0x1234567;

    /** Nothing drains the queue while the audio thread is stopped; don't let it grow. */
    private boolean pendingFull() {
        int n = 0;
        for (Voice ignored : pending) if (++n >= 48) return true;
        return false;
    }

    private Voice make(int type, float vol) {
        Voice v = new Voice();
        v.type = type;
        v.vol = vol;
        v.dur = DUR[type];
        seeds = seeds * 1103515245 + 12345;
        v.seed = seeds | 1;
        return v;
    }

    public void clearVoices() {
        pending.clear();
        clearRequested = true;
    }

    public synchronized void start() {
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
                    .setBufferSizeInBytes(Math.max(min, 8192))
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

    public synchronized void stop() {
        running = false;
        if (thread != null) {
            try {
                thread.join(600);
            } catch (InterruptedException ignored) {
            }
            thread = null;
        }
        if (track != null) {
            try {
                track.stop();
            } catch (Exception ignored) {
            }
            track.release();
            track = null;
        }
    }

    // ================================================================ DSP helpers (audio thread)

    private static final int SIN_N = 4096;
    private static final float[] SIN = new float[SIN_N + 1];

    static {
        for (int i = 0; i <= SIN_N; i++) SIN[i] = (float) Math.sin(2 * Math.PI * i / SIN_N);
    }

    /** sin(2*pi*p) for a phase in cycles. */
    private static float sn(float p) {
        p -= (float) Math.floor(p);
        float f = p * SIN_N;
        int i = (int) f;
        float fr = f - i;
        return SIN[i] + (SIN[i + 1] - SIN[i]) * fr;
    }

    private int rng = 0x2545F491;

    private float noise() {
        rng ^= rng << 13;
        rng ^= rng >>> 17;
        rng ^= rng << 5;
        return rng * (1f / 2147483648f);
    }

    private static float frac(float x) {
        return x - (float) Math.floor(x);
    }

    private static float vnoise(Voice v) {
        v.seed ^= v.seed << 13;
        v.seed ^= v.seed >>> 17;
        v.seed ^= v.seed << 5;
        return v.seed * (1f / 2147483648f);
    }

    /** A 2-pole resonator (band-pass) on a 3-slot state: returns the filtered sample. */
    private static final class Reso {
        float y1, y2, a1, a2, g;

        void set(float freq, float q) {
            float w = (float) (2 * Math.PI * freq / SR);
            float r = (float) Math.exp(-w / (2 * q));
            a1 = 2 * r * (float) Math.cos(w);
            a2 = -r * r;
            g = (1 - r);
        }

        float run(float x) {
            float y = g * x + a1 * y1 + a2 * y2;
            y2 = y1;
            y1 = y;
            return y;
        }
    }

    // reverb: a small Freeverb (lowpass-feedback combs into allpasses), stereo by offset lengths
    private static final int[] COMB = {1116, 1188, 1277, 1356, 1422, 1491};
    private static final int[] ALLP = {556, 441};
    private final float[][] combL = new float[6][], combR = new float[6][];
    private final int[] combIdxL = new int[6], combIdxR = new int[6];
    private final float[] combLpL = new float[6], combLpR = new float[6];
    private final float[][] apL = new float[2][], apR = new float[2][];
    private final int[] apIdxL = new int[2], apIdxR = new int[2];

    private void initReverb() {
        for (int i = 0; i < 6; i++) {
            combL[i] = new float[COMB[i]];
            combR[i] = new float[COMB[i] + 23];
        }
        for (int i = 0; i < 2; i++) {
            apL[i] = new float[ALLP[i]];
            apR[i] = new float[ALLP[i] + 23];
        }
    }

    private float revOutL, revOutR;

    private void reverb(float inL, float inR) {
        final float fb = 0.86f, damp = 0.42f;
        float oL = 0, oR = 0;
        for (int i = 0; i < 6; i++) {
            float[] bl = combL[i];
            int il = combIdxL[i];
            float yl = bl[il];
            combLpL[i] = yl * (1 - damp) + combLpL[i] * damp;
            bl[il] = inL + combLpL[i] * fb;
            combIdxL[i] = ++il >= bl.length ? 0 : il;
            oL += yl;
            float[] br = combR[i];
            int ir = combIdxR[i];
            float yr = br[ir];
            combLpR[i] = yr * (1 - damp) + combLpR[i] * damp;
            br[ir] = inR + combLpR[i] * fb;
            combIdxR[i] = ++ir >= br.length ? 0 : ir;
            oR += yr;
        }
        for (int i = 0; i < 2; i++) {
            float[] bl = apL[i];
            int il = apIdxL[i];
            float bo = bl[il];
            bl[il] = oL + bo * 0.5f;
            oL = bo - oL;
            apIdxL[i] = ++il >= bl.length ? 0 : il;
            float[] br = apR[i];
            int ir = apIdxR[i];
            float bor = br[ir];
            br[ir] = oR + bor * 0.5f;
            oR = bor - oR;
            apIdxR[i] = ++ir >= br.length ? 0 : ir;
        }
        revOutL = oL;
        revOutR = oR;
    }

    // ================================================================ continuous layers state

    private float dPh1, dPh2, dPh3, dPh4, lfo1, lfo2, rumble, airLp1, airLp2;
    private float tPh1, tPh2, tPh3, tTrem;
    private float hbT, hbPh1, hbPh2;
    private float brPh, brLp1, brLp2, brLp3;
    private float stHold, stLp;
    private int stCount;
    private float wLpL, wLpR, wLp2L, wLp2R, gust, gustT;
    private float humPh;
    private float sDrone, sTension, sHeart, sBreath, sStatic, sWind, sHum, sMaster = 1f;
    private final Reso brF1 = new Reso(), brF2 = new Reso();

    private boolean dspReady;

    @Override
    public void run() {
        final int N = 256;
        short[] buf = new short[N * 2];
        while (running) {
            render(buf, N);
            AudioTrack tr = track;
            if (tr == null) break;
            try {
                tr.write(buf, 0, buf.length);
            } catch (Exception e) {
                break;
            }
        }
    }

    /** Synthesizes N stereo frames into buf (interleaved). Audio thread only (or a test). */
    /** Clean below 0.6, then a smooth knee that never quite reaches full scale: no hard clipping. */
    private static float saturate(float x) {
        float a = Math.abs(x);
        if (a <= 0.6f) return x;
        float u = (a - 0.6f) * 2.5f;
        float y = 0.6f + 0.4f * u / (1f + u);
        return x < 0 ? -y : y;
    }

    void render(short[] buf, int N) {
        if (!dspReady) {
            initReverb();
            brF1.set(620, 3);
            brF2.set(1650, 4);
            dspReady = true;
        }
        final float dt = 1f / SR;
        {
            if (clearRequested) {
                voices.clear();
                clearRequested = false;
            }
            Voice nv;
            while ((nv = pending.poll()) != null) if (voices.size() < 40) voices.add(nv);

            // block-rate spatial parameters for positional voices
            float Lx = lx, Ly = ly, yaw = lyaw;
            float fx = (float) Math.cos(yaw), fy = (float) Math.sin(yaw);
            float rx = -fy, ry = fx;
            float bt = -1f;
            for (int k = 0; k < voices.size(); k++) {
                Voice v = voices.get(k);
                float pan, gain = 1f, behind = 0f, send = 0.22f;
                if (v.type == BOX_FULL) bt = Math.max(bt, v.t);
                if (v.beacon) {
                    v.x = beaconX;
                    v.y = beaconY;
                    v.muffle = Math.max(0f, Math.min(1f, beaconMuffle));
                    gain = Math.max(0f, Math.min(4f, beaconGain));
                }
                if (v.positional) {
                    float dx = v.x - Lx, dy = v.y - Ly;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d > 1e-3f) {
                        pan = (dx * rx + dy * ry) / d;
                        behind = Math.max(0f, -(dx * fx + dy * fy) / d);
                    } else pan = 0f;
                    pan *= Math.min(0.85f, d * 1.5f); // a little of everything reaches both ears
                    gain *= 1f / (float) Math.sqrt(1f + 0.28f * d * d);
                    gain *= 1f - 0.45f * v.muffle;
                    send = 0.2f + Math.min(0.55f, d * 0.05f) + v.muffle * 0.35f;
                } else pan = Math.max(-0.9f, Math.min(0.9f, v.pan));
                float gl = (float) Math.sqrt(0.5f * (1f - pan)), gr = (float) Math.sqrt(0.5f * (1f + pan));
                v.gl = gl * gain * 1.41f;
                v.gr = gr * gain * 1.41f;
                // low-pass coefficient: walls, the back of the head
                v.muffle = v.positional ? v.muffle : 0f;
                v.send = send;
                v.lpc = Math.max(0.04f, 1f - 0.85f * v.muffle - 0.35f * behind);
            }
            boxT = bt;

            float tDrone = droneVol, tTen = tension, tHeart = heartVol, tBreath = breathVol, tStatic = staticVol,
                    tWind = windVol, tHum = humVol, tMaster = master;
            float bpm = Math.max(30f, heartBpm), bRate = Math.max(0.1f, breathRate);
            // static and hum are placed too
            float sdx = staticX - Lx, sdy = staticY - Ly, sd = (float) Math.sqrt(sdx * sdx + sdy * sdy) + 1e-3f;
            float stPan = (sdx * rx + sdy * ry) / sd;
            float stGl = (float) Math.sqrt(0.5f * (1f - stPan)), stGr = (float) Math.sqrt(0.5f * (1f + stPan));
            float hdx = humX - Lx, hdy = humY - Ly, hd = (float) Math.sqrt(hdx * hdx + hdy * hdy) + 1e-3f;
            float huPan = (hdx * rx + hdy * ry) / hd;
            float huGl = (float) Math.sqrt(0.5f * (1f - huPan)), huGr = (float) Math.sqrt(0.5f * (1f + huPan));

            for (int i = 0; i < N; i++) {
                sDrone += (tDrone - sDrone) * 0.0002f;
                sTension += (tTen - sTension) * 0.00008f;
                sHeart += (tHeart - sHeart) * 0.0006f;
                sBreath += (tBreath - sBreath) * 0.0004f;
                sStatic += (tStatic - sStatic) * 0.001f;
                sWind += (tWind - sWind) * 0.0002f;
                sHum += (tHum - sHum) * 0.0006f;
                sMaster += (tMaster - sMaster) * 0.002f;

                float L = 0, R = 0, sendL = 0, sendR = 0;
                float n = noise();

                // ---- drone: two detuned low tones a tritone apart, a sub, and dark air
                lfo1 += 0.031f * dt;
                lfo2 += 0.0137f * dt;
                if (lfo1 > 1) lfo1 -= 1;
                if (lfo2 > 1) lfo2 -= 1;
                float drift = sn(lfo2) * 0.6f;
                dPh1 += (41.2f + drift) * dt;
                dPh2 += (41.45f - drift) * dt;
                dPh3 += 58.27f * dt;
                dPh4 += 20.6f * dt;
                if (dPh1 > 1) dPh1 -= 1;
                if (dPh2 > 1) dPh2 -= 1;
                if (dPh3 > 1) dPh3 -= 1;
                if (dPh4 > 1) dPh4 -= 1;
                rumble += (n - rumble) * 0.008f;
                airLp1 += (n - airLp1) * 0.05f;
                airLp2 += (airLp1 - airLp2) * 0.05f;
                float sw = 0.5f + 0.5f * sn(lfo1);
                float drone = (sn(dPh1) + sn(dPh2)) * 0.28f + sn(dPh3) * 0.11f * sw + sn(dPh4) * 0.2f
                        + rumble * 2.2f + (airLp1 - airLp2) * 0.5f * (1 - sw);
                drone *= sDrone * 0.3f;
                L += drone * (0.85f + 0.15f * sn(lfo1 * 3));
                R += drone * (0.85f + 0.15f * sn(lfo1 * 3 + 0.25f));

                // ---- tension strings: a dissonant high cluster with a nervous tremolo
                if (sTension > 0.002f) {
                    tPh1 += 1244.5f * dt;
                    tPh2 += 1318.5f * dt;
                    tPh3 += 932.3f * dt;
                    tTrem += (6.5f + sTension * 5f) * dt;
                    if (tPh1 > 1) tPh1 -= 1;
                    if (tPh2 > 1) tPh2 -= 1;
                    if (tPh3 > 1) tPh3 -= 1;
                    if (tTrem > 1) tTrem -= 1;
                    float trem = 0.6f + 0.4f * sn(tTrem);
                    float str = (sn(tPh1) * 0.5f + sn(tPh2) * 0.4f + sn(tPh3) * 0.35f) * trem * sTension * sTension * 0.05f;
                    L += str * 0.8f;
                    R += str;
                    sendL += str;
                    sendR += str;
                }

                // ---- wind moving through the corridors
                gustT -= dt;
                if (gustT <= 0) gustT = 0.05f;
                gust += ((0.4f + 0.6f * sn(lfo2 * 7 + 0.3f) * sn(lfo1 * 2)) - gust) * 0.00005f;
                float nR = noise();
                wLpL += (n - wLpL) * 0.012f;
                wLpR += (nR - wLpR) * 0.012f;
                wLp2L += (wLpL - wLp2L) * 0.03f;
                wLp2R += (wLpR - wLp2R) * 0.03f;
                float wv = sWind * (0.3f + 0.7f * Math.abs(gust)) * 1.6f;
                L += (wLpL - wLp2L * 0.6f) * wv;
                R += (wLpR - wLp2R * 0.6f) * wv;

                // ---- lamp hum: mains buzz with harmonics, from the nearest lit lamp
                if (sHum > 0.001f) {
                    humPh += 100f * dt;
                    if (humPh > 1) humPh -= 1;
                    float h = sn(humPh) * 0.5f + sn(humPh * 2) * 0.3f + sn(humPh * 3) * 0.25f + sn(humPh * 5) * 0.12f;
                    h *= sHum * 0.035f;
                    L += h * huGl;
                    R += h * huGr;
                }

                // ---- heartbeat: lub ... dub
                hbT += dt;
                float period = 60f / bpm;
                if (hbT >= period) {
                    hbT -= period;
                    hbPh1 = 0;
                    hbPh2 = 0;
                }
                if (sHeart > 0.001f) {
                    float hb = 0;
                    if (hbT < 0.16f) {
                        hbPh1 += (58f - hbT * 110f) * dt;
                        hb += (sn(hbPh1) + 0.3f * sn(hbPh1 * 2)) * (float) Math.exp(-hbT * 26f);
                    }
                    float t2 = hbT - Math.min(0.24f, period * 0.32f);
                    if (t2 >= 0 && t2 < 0.16f) {
                        hbPh2 += (52f - t2 * 90f) * dt;
                        hb += 0.7f * (sn(hbPh2) + 0.3f * sn(hbPh2 * 2)) * (float) Math.exp(-t2 * 28f);
                    }
                    hb *= sHeart * 0.8f;
                    L += hb;
                    R += hb;
                }

                // ---- the player's breathing: in through the nose, out through the mouth
                if (sBreath > 0.002f) {
                    brPh += bRate * dt;
                    if (brPh > 1) brPh -= 1;
                    float env;
                    if (brPh < 0.4f) env = sn(brPh / 0.4f * 0.5f) * 0.55f;          // in
                    else if (brPh < 0.85f) env = sn((brPh - 0.4f) / 0.45f * 0.5f);  // out
                    else env = 0f;
                    env *= env;
                    float hiss = brF1.run(n) * 0.9f + brF2.run(n) * 0.6f;
                    brLp1 += (n - brLp1) * 0.3f;
                    brLp2 += (brLp1 - brLp2) * 0.3f;
                    float br = (hiss + (brLp1 - brLp2) * 0.4f) * env * sBreath * 0.5f;
                    L += br;
                    R += br;
                }

                // ---- static: crackling radio noise that leans towards the creature
                if (sStatic > 0.001f) {
                    if (--stCount <= 0) {
                        stCount = 80 + (int) ((noise() + 1) * 900);
                        stHold = noise() > 0.15f ? 1f : 0.15f;
                    }
                    stLp += (noise() - stLp) * 0.6f;
                    float crack = noise() > 0.995f ? noise() * 3f : 0f;
                    float st = (stLp * stHold + crack) * sStatic * 0.2f;
                    L += st * stGl;
                    R += st * stGr;
                }

                // ---- one-shot voices
                for (int k = voices.size() - 1; k >= 0; k--) {
                    Voice v = voices.get(k);
                    float s = voice(v, dt) * v.vol;
                    // muffle: one-pole low-pass per ear (the far ear a little more)
                    float c = v.lpc;
                    float cl = v.gl < v.gr ? c * 0.75f : c, cr = v.gr < v.gl ? c * 0.75f : c;
                    v.lpL += (s - v.lpL) * cl;
                    v.lpR += (s - v.lpR) * cr;
                    float ol = v.lpL * v.gl, or = v.lpR * v.gr;
                    L += ol;
                    R += or;
                    sendL += ol * v.send;
                    sendR += or * v.send;
                    v.t += dt;
                    if (v.t >= v.dur) voices.remove(k);
                }

                reverb(sendL * 0.12f, sendR * 0.12f);
                L += revOutL;
                R += revOutR;

                L *= sMaster;
                R *= sMaster;
                buf[i * 2] = (short) (saturate(L) * 32000);
                buf[i * 2 + 1] = (short) (saturate(R) * 32000);
            }
        }
    }

    // ================================================================ the sounds

    private static final float[] RUN_CLAWS = {0.03f, 0.055f, 0.07f}, WALK_CLAWS = {0.06f, 0.1f};
    private static final float[] KEY_HITS = {0f, 0.07f, 0.15f, 0.21f};
    private static final float[] SLAM_FR = {287f, 431f, 562f, 790f};
    private static final float[] UNLOCK_AT = {0f, 0.55f};
    private static final float[] KNOCK_AT = {0f, 0.36f, 0.72f};
    private static final float[] STING_FR = {130.8f, 138.6f, 185f, 392f, 554.4f, 587.3f};
    private static final float[] LOCKED_AT = {0f, 0.14f, 0.3f, 0.52f};

    private static final float[] MELODY = { // a lullaby that never resolves (semitones from A4, -99 = rest)
            7, 3, 0, 2, 3, 2, -1, 0, -99, 7, 8, 7, 3, 5, 3, 2, -99, 0, 2, 3, -2, -1, 0};

    private float voice(Voice v, float dt) {
        float t = v.t, s = 0;
        switch (v.type) {
            case STEP: { // a boot on old boards and grit
                if (t == 0) {
                    v.a = 70f + 25f * vnoise(v);
                    v.b = 0.6f + 0.4f * Math.abs(vnoise(v));
                }
                v.ph += v.a * (1f - t * 2f) * dt;
                v.c += (vnoise(v) - v.c) * 0.35f;
                v.d += (v.c - v.d) * 0.08f;
                float thump = sn(v.ph) * (float) Math.exp(-t * 38f);
                float scuff = (v.c - v.d) * (float) Math.exp(-t * 55f) * 1.6f;
                float grit = vnoise(v) > 0.93f ? vnoise(v) * (float) Math.exp(-t * 20f) * 0.5f : 0f;
                s = (thump * 0.9f + scuff * v.b + grit) * Math.min(1f, t * 900f);
                break;
            }
            case C_STEP: case C_RUN: { // something heavy, barefoot, with claws that click on the floor
                boolean run = v.type == C_RUN;
                v.ph += (42f + 30f * (float) Math.exp(-t * 20f)) * dt;
                v.c += (vnoise(v) - v.c) * 0.1f;
                float thud = sn(v.ph) * (float) Math.exp(-t * (run ? 16f : 11f)) + v.c * 1.4f * (float) Math.exp(-t * 30f);
                float click = 0f;
                float[] at = run ? RUN_CLAWS : WALK_CLAWS;
                for (float a : at) {
                    float u = t - a;
                    if (u > 0 && u < 0.02f) click += vnoise(v) * (float) Math.exp(-u * 600f) * 0.9f;
                }
                s = (thud * (run ? 1.1f : 0.9f) + click) * Math.min(1f, t * 400f);
                break;
            }
            case KEY: { // a ring of old keys
                if (t == 0) {
                    v.a = 2300f + 900f * vnoise(v);
                    v.b = 3410f + 700f * vnoise(v);
                    v.c = 4870f + 900f * vnoise(v);
                }
                float[] hits = KEY_HITS;
                for (int i = 0; i < hits.length; i++) {
                    float u = t - hits[i];
                    if (u < 0) continue;
                    float e = (float) Math.exp(-u * (14f + i * 4f)) * (1f - i * 0.18f);
                    s += (sn(v.a * (1 + i * 0.07f) * u) + 0.7f * sn(v.b * (1 - i * 0.05f) * u) + 0.4f * sn(v.c * u)) * e;
                }
                s *= 0.18f;
                break;
            }
            case BATTERY: { // a click, then the flashlight whines up to full
                float click = vnoise(v) * (float) Math.exp(-t * 300f);
                float f = 900f + 2600f * Math.min(1f, t * 3f);
                v.ph += f * dt;
                float whine = sn(v.ph) * 0.06f * Math.min(1f, t * 10f) * Math.max(0f, 1f - t / v.dur);
                s = click * 0.6f + whine;
                break;
            }
            case SCREAM: { // the thing, in your face: a shriek over a roar, all of it clipping
                float env = Math.min(1f, t * 30f) * (float) Math.pow(Math.max(0f, 1f - t / v.dur), 0.6);
                float f = 520f + 160f * (float) Math.exp(-t * 3f) - 120f * t + 45f * sn(7.7f * t);
                v.ph += f * dt;
                v.ph2 += (f * 0.505f + 3f * sn(13f * t)) * dt;
                v.ph3 += (88f - 20f * t) * dt;
                float saw = 2f * (v.ph - (float) Math.floor(v.ph)) - 1f;
                float saw2 = 2f * (v.ph2 - (float) Math.floor(v.ph2)) - 1f;
                float roar = 2f * (v.ph3 - (float) Math.floor(v.ph3)) - 1f;
                v.c += (vnoise(v) - v.c) * 0.55f;
                // vowel formants turn the saws into a throat
                v.d += (saw * 0.6f + saw2 * 0.5f - v.d) * 0.35f;
                s = (v.d * 1.4f + roar * 0.7f + v.c * 1.1f) * env * 2.6f;
                s = s > 1 ? 1 : s < -1 ? -1 : s;
                s *= 0.95f;
                break;
            }
            case SLAM: { // a heavy door slammed somewhere
                v.ph += (48f - t * 10f) * dt;
                v.c += (vnoise(v) - v.c) * 0.5f;
                float crack = v.c * (float) Math.exp(-t * 60f) * 1.5f;
                float body = sn(v.ph) * (float) Math.exp(-t * 7f) * 1.2f;
                float rattle = 0;
                float[] fr = SLAM_FR;
                for (int i = 0; i < fr.length; i++) rattle += sn(fr[i] * t) * (float) Math.exp(-t * (5f + i * 3f));
                rattle *= 0.25f * (0.6f + 0.4f * sn(23f * t));
                s = (crack + body + rattle) * Math.min(1f, t * 2000f);
                break;
            }
            case UNLOCK: { // a heavy bolt draws back
                v.ph += (55f + 20f * t) * dt;
                v.c += (vnoise(v) - v.c) * 0.04f;
                float clunk = 0;
                for (float a : UNLOCK_AT) {
                    float u = t - a;
                    if (u > 0) clunk += (sn(v.ph * 1.5f) * 0.8f + vnoise(v) * 0.6f) * (float) Math.exp(-u * 18f);
                }
                float scrape = v.c * 3f * Math.max(0f, 1f - Math.abs(t - 0.3f) * 4f);
                float ring = sn(1650f * t) * 0.08f * (float) Math.exp(-Math.max(0f, t - 0.55f) * 6f) * (t > 0.55f ? 1 : 0);
                s = clunk + scrape + ring;
                break;
            }
            case WHISPER: { // breathy syllables with no words in them
                if (t == 0) {
                    v.a = 3.6f + 2.2f * Math.abs(vnoise(v)); // syllable rate
                }
                float syl = t * v.a;
                int si = (int) syl;
                float sp = syl - si;
                int h = si * 374761393 + v.seed;
                h = (h ^ (h >>> 13)) * 1274126177;
                float r1 = ((h >>> 8) & 255) / 255f, r2 = ((h >>> 16) & 255) / 255f;
                float f1 = 350f + r1 * 600f, f2 = 1100f + r2 * 1300f;
                float nn = vnoise(v);
                // two formants by state-variable-ish resonators kept in voice fields
                float w1 = 2f * (float) Math.sin(Math.PI * f1 / SR), w2 = 2f * (float) Math.sin(Math.PI * f2 / SR);
                v.b += w1 * v.c;
                v.c += w1 * (nn - v.b - v.c * 0.12f);
                v.d += w2 * v.e;
                v.e += w2 * (nn - v.d - v.e * 0.15f);
                float voiced = v.c * 0.9f + v.e * 0.6f;
                float hiss = (nn - v.g) * (r2 > 0.6f && sp < 0.3f ? 1.3f : 0.15f); // "s" and "sh"
                v.g += (nn - v.g) * 0.5f;
                float env = sn(Math.min(1f, sp * 1.2f) * 0.5f);
                float win = sn(t / v.dur * 0.5f);
                s = (voiced * 0.45f + hiss * 0.35f) * env * win * 1.4f;
                break;
            }
            case CLICK: {
                s = vnoise(v) * (float) Math.exp(-t * 260f) * 0.6f + sn(2900f * t) * (float) Math.exp(-t * 400f) * 0.3f;
                break;
            }
            case KNOCK: { // three knocks from inside the wall
                for (float a : KNOCK_AT) {
                    float u = t - a;
                    if (u < 0 || u > 0.25f) continue;
                    s += (sn(185f * u) * 0.9f + sn(420f * u) * 0.45f + sn(760f * u) * 0.2f) * (float) Math.exp(-u * 26f);
                    if (u < 0.004f) s += vnoise(v) * 0.8f;
                }
                s *= 0.9f;
                break;
            }
            case MUSICBOX:   // a wind-up box running down, and stopping one note short
            case BOX_FULL: { // wound all the way: it gets to the last note, if it is let
                boolean full = v.type == BOX_FULL;
                float rate = (full ? FULL_RATE : BOX_RATE) * (1f - t * BOX_SLOW); // notes per second, slowing
                // the last note comes late, after a held breath
                if (v.a >= SHORT_NOTE + 1 - 1e-4f) rate = 0f;
                v.a = Math.min(v.a + rate * dt, SHORT_NOTE + 0.999f);
                if (full && v.a >= SHORT_NOTE && v.e == 0f) {
                    v.e = 1f;
                    v.f = t + RITARDANDO;                            // when the last note is due
                }
                int ni = (int) v.a;
                if (full && v.e == 1f && t >= v.f) {
                    v.e = 2f;
                    if (boxResolve) v.g = 1f;
                    else v.dur = Math.min(v.dur, t + 1.2f);          // nothing: it has run down
                }
                if (v.g == 1f) ni = LAST_NOTE;
                if (ni != (int) v.b) {                               // new note
                    v.b = ni;
                    v.c = 0;                                         // time in note
                    float semi = MELODY[ni % MELODY.length];
                    v.d = semi < -50 ? 0f : 440f * (float) Math.pow(2, (semi + 12) / 12f) * (1f - t * 0.004f);
                }
                v.c += dt;
                if (v.d > 0) {
                    float u = v.c, f = v.d * (1f + 0.004f * sn(5.1f * t)); // a warped drum
                    float tine = sn(f * u) + 0.4f * sn(f * 2.76f * u) * (float) Math.exp(-u * 6f)
                            + 0.2f * sn(f * 5.4f * u) * (float) Math.exp(-u * 12f);
                    // the very last note is allowed to ring out
                    float decay = ni == LAST_NOTE ? 0.75f : 3.2f;
                    s = tine * (float) Math.exp(-u * decay) * Math.min(1f, u * 3000f) * 0.32f;
                }
                s *= Math.min(1f, (v.dur - t) * 2.5f);
                break;
            }
            case WIND: { // a key turned in a music box: the ratchet, and the spring tightening
                float acc = 0, tt = 0.05f, gap = 0.1f;
                for (int i = 0; i < 11 && tt < v.dur; i++) {
                    float w = t - tt;
                    if (w >= 0f && w < 0.03f)
                        acc += (vnoise(v) * 0.7f + sn((3100f + i * 60f) * w) * 0.9f) * (float) Math.exp(-w * 380f);
                    tt += gap;
                    gap *= 1.04f;
                }
                v.c += (vnoise(v) - v.c) * 0.08f;
                float spring = v.c * 0.25f * sn(t * 0.7f) * Math.min(1f, (v.dur - t) * 3f);
                s = acc * 0.55f + spring;
                break;
            }
            case HUM: { // the last note, sung by something that used to be a little girl
                float env = Math.min(1f, t * 6f) * Math.min(1f, (v.dur - t) * 1.6f);
                float crack = Math.max(0f, Math.min(1f, (t - 1.7f) / 0.6f));    // and at the end the voice breaks
                // in tune with the box, whose spring has sagged by the time it stops
                float f = 424f * (1f + 0.004f * sn(5.6f * t) + 0.002f * vnoise(v))
                        * (1f - 0.025f * (float) Math.exp(-t * 9f))              // scooping up into the note
                        * (1f - 0.06f * crack);
                v.ph += f * dt;
                float p = v.ph;
                float hum = sn(p) + 0.45f * sn(2f * p) + 0.2f * sn(3f * p) + 0.08f * sn(4f * p);
                v.c += (hum - v.c) * 0.25f;                                     // through closed lips
                // another voice under it, two octaves down, rattling in a throat
                v.ph2 += f * 0.25f * (1f + 0.01f * vnoise(v)) * dt;
                float pulse = (v.ph2 - (float) Math.floor(v.ph2)) < 0.18f ? 1f : -0.2f;
                v.d += (pulse - v.d) * 0.06f;
                v.e += (vnoise(v) - v.e) * 0.06f;                                // breath
                s = (v.c * 0.55f + v.d * (0.3f + 0.5f * crack) + v.e * (0.1f + 0.3f * crack)) * env * 0.6f;
                break;
            }
            case GROWL: { // a wet rattle low in a throat
                float env = sn(Math.min(1f, t / v.dur) * 0.5f);
                float f0 = 38f + 12f * sn(2.3f * t) + 6f * vnoise(v);
                v.ph += f0 * dt;
                float pulse = (v.ph - (float) Math.floor(v.ph)) < 0.12f ? 1f : -0.14f;
                v.c += (pulse - v.c) * 0.08f;
                v.d += (v.c - v.d) * 0.03f;
                v.e += (vnoise(v) - v.e) * 0.2f;
                s = ((v.c - v.d) * 1.6f + v.e * 0.4f) * env * 1.3f;
                break;
            }
            case CLICKS: { // throat clicks, speeding up
                float u = t;
                float acc = 0;
                float tt = 0, gap = 0.16f;
                for (int i = 0; i < 11 && tt < v.dur; i++) {
                    float w = u - tt;
                    if (w >= 0 && w < 0.03f) acc += (sn((1350f + i * 40f) * w) * 0.8f + vnoise(v) * 0.4f) * (float) Math.exp(-w * 220f);
                    tt += gap;
                    gap *= 0.86f;
                }
                s = acc * 0.9f;
                break;
            }
            case STINGER: { // strings bowed hard into a dissonant cluster, and a boom under it
                float env = Math.min(1f, t * 18f) * (float) Math.exp(-t * 0.9f);
                float[] fr = STING_FR;
                float acc = 0;
                for (int i = 0; i < fr.length; i++) {
                    float p = fr[i] * (1f + 0.003f * sn(5.5f * t + i * 0.37f)) * t;
                    float saw = 2f * (p - (float) Math.floor(p)) - 1f;
                    acc += saw * (i < 3 ? 0.3f : 0.18f);
                }
                float cut = 0.05f + 0.25f * (float) Math.exp(-t * 2.5f);
                v.c += (acc - v.c) * cut;
                v.d += (v.c - v.d) * cut;
                v.ph += (55f - 25f * Math.min(1f, t)) * dt;
                float boom = sn(v.ph) * (float) Math.exp(-t * 2.2f) * 0.9f;
                s = (v.d * 0.8f * env + boom) * 1.1f;
                break;
            }
            case BREATH: { // a long exhale right next to your ear
                float env = (float) Math.pow(sn(Math.min(1f, t / v.dur) * 0.5f), 1.5);
                float nn = vnoise(v);
                v.c += (nn - v.c) * 0.25f;
                v.d += (v.c - v.d) * 0.06f;
                v.ph += (31f + 4f * sn(3f * t)) * dt;
                float rasp = ((v.ph - (float) Math.floor(v.ph)) < 0.1f ? 1f : 0f) * 0.25f;
                s = ((v.c - v.d) * 1.5f + rasp * (v.c - v.d) * 4f) * env;
                break;
            }
            case DRIP: {
                float f = 700f + 1500f * Math.min(1f, t * 45f);
                v.ph += f * dt;
                s = sn(v.ph) * (float) Math.exp(-t * 32f) * 0.5f;
                break;
            }
            case CREAK: { // old wood under weight
                float env = sn(Math.min(1f, t / v.dur) * 0.5f);
                float rate = 55f + 45f * sn(0.7f * t + 0.2f) + 4f * vnoise(v);
                v.ph += rate * dt;
                float imp = 0f;
                if (v.ph >= 1f) {
                    v.ph -= 1f;
                    imp = 1f + 0.3f * vnoise(v);
                }
                // resonances of the boards
                v.b += 0.12f * v.c;
                v.c += 0.12f * (imp - v.b - v.c * 0.04f);
                v.d += 0.27f * v.e;
                v.e += 0.27f * (imp - v.d - v.e * 0.05f);
                s = (v.c * 0.7f + v.e * 0.4f) * env * 4f;
                break;
            }
            case SPARK: { // a bulb pops
                float pop = vnoise(v) * (float) Math.exp(-t * 90f) * 1.4f;
                v.ph += 60f * dt;
                float thump = sn(v.ph) * (float) Math.exp(-t * 30f) * 0.6f;
                float crackle = vnoise(v) > 0.97f - t * 0.1f ? vnoise(v) * (float) Math.exp(-t * 6f) : 0f;
                s = pop + thump + crackle * 0.8f;
                break;
            }
            case HOWL: { // far off, it calls
                float env = (float) Math.pow(sn(Math.min(1f, t / v.dur) * 0.5f), 0.8);
                float f = 190f + 70f * sn(Math.min(1f, t / v.dur) * 0.5f) + 6f * sn(5.3f * t);
                v.ph += f * dt;
                v.ph2 += f * 1.007f * dt;
                float saw = 2f * (v.ph - (float) Math.floor(v.ph)) - 1f + 2f * (v.ph2 - (float) Math.floor(v.ph2)) - 1f;
                // vowel from "oo" to "aa"
                float k = 0.04f + 0.08f * Math.min(1f, t / v.dur * 1.5f);
                v.c += (saw - v.c) * k;
                v.d += (v.c - v.d) * k;
                v.e += (vnoise(v) - v.e) * 0.3f;
                s = (v.d * 1.2f + v.e * 0.15f) * env;
                break;
            }
            case DOOR: { // a heavy door swinging open on rusted hinges
                float env = Math.min(1f, t * 4f) * Math.max(0f, 1f - t / v.dur);
                float rate = 38f + 70f * sn(0.23f * t) * sn(0.23f * t) + 25f * sn(1.7f * t);
                v.ph += rate * dt;
                float imp = 0f;
                if (v.ph >= 1f) {
                    v.ph -= 1f;
                    imp = 1f + 0.3f * vnoise(v);
                }
                v.b += 0.1f * v.c;
                v.c += 0.1f * (imp - v.b - v.c * 0.03f);
                v.d += 0.21f * v.e;
                v.e += 0.21f * (imp - v.d - v.e * 0.04f);
                v.ph2 += 36f * dt;
                s = ((v.c * 0.8f + v.e * 0.5f) * 3f + sn(v.ph2) * 0.2f) * env;
                break;
            }
            case LOCKED: { // the handle rattles; nothing gives
                float[] at = LOCKED_AT;
                for (int i = 0; i < at.length; i++) {
                    float u = t - at[i];
                    if (u < 0 || u > 0.3f) continue;
                    s += (sn(640f * u) * 0.5f + sn(1530f * u) * 0.35f + vnoise(v) * 0.4f) * (float) Math.exp(-u * 30f);
                }
                v.ph += 50f * dt;
                float thud = t > 0.52f ? sn(v.ph) * (float) Math.exp(-(t - 0.52f) * 12f) * 0.7f : 0f;
                s = s * 0.7f + thud;
                break;
            }
            case THUMP: { // something big hits a wall
                v.ph += (40f + 30f * (float) Math.exp(-t * 15f)) * dt;
                v.c += (vnoise(v) - v.c) * 0.15f;
                s = (sn(v.ph) * 1.3f + v.c * 1.8f * (float) Math.exp(-t * 18f)) * (float) Math.exp(-t * 6f);
                break;
            }
            case CRACK: { // its joints give: a run of dry pops, bone on bone, and a crunch through them
                if (v.g == 0f) {
                    v.g = 1f;
                    v.a = 3f + (float) Math.floor(Math.abs(vnoise(v)) * 3.99f);
                    v.b = Math.abs(vnoise(v));
                }
                float acc = 0, tt = 0;
                for (int i = 0; i < (int) v.a; i++) {
                    float w = t - tt;
                    if (w >= 0f && w < 0.05f) {
                        float big = i == 0 ? 1f : 0.5f + 0.5f * frac(i * 0.754877f + v.b * 3.1f);
                        float f = 1600f + 1600f * frac(i * 0.618034f + v.b);
                        acc += big * (vnoise(v) * (float) Math.exp(-w * 900f) * 1.2f
                                + sn(f * w) * (float) Math.exp(-w * 260f) * 0.7f
                                + sn(160f * w) * (float) Math.exp(-w * 70f) * (i == 0 ? 0.9f : 0.3f));
                    }
                    tt += 0.035f + 0.07f * frac(i * 0.381966f + v.b * 7.7f);
                }
                float grit = vnoise(v) > 0.92f ? vnoise(v) : 0f;
                v.c += (grit - v.c) * 0.3f;
                s = acc * 0.7f + v.c * 1.3f * (float) Math.exp(-t * 10f);
                break;
            }
            case SHRIEK: { // it has seen you
                float env = Math.min(1f, t * 25f) * (float) Math.pow(Math.max(0f, 1f - t / v.dur), 0.8);
                float f = 980f + 240f * sn(Math.min(1f, t / v.dur) * 0.5f) + 60f * sn(11f * t);
                v.ph += f * dt;
                v.ph2 += f * 1.5f * dt;
                float a = sn(v.ph) + 0.6f * sn(v.ph2) + 0.3f * sn(v.ph * 3.01f);
                v.c += (vnoise(v) - v.c) * 0.7f;
                s = (a * 0.6f + v.c * 0.35f) * env * 1.3f;
                s = s > 0.9f ? 0.9f : s < -0.9f ? -0.9f : s;
                break;
            }
        }
        return s;
    }
}
