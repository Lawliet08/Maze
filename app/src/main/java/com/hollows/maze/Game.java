package com.hollows.maze;

import java.util.ArrayList;
import java.util.Random;

/** Game state and rules: the player, the items, and the thing that hunts you. */
final class Game {
    static final int TITLE = 0, PLAY = 1, CAUGHT = 2, DEAD = 3, ESCAPED = 4, PAUSED = 5;

    static final class Item {
        static final int KEY = 0, BATTERY = 1;
        final float x, y;
        final int type;
        boolean alive = true;

        Item(float x, float y, int type) {
            this.x = x;
            this.y = y;
            this.type = type;
        }
    }

    interface Haptics {
        void buzz(long ms, int amplitude);
    }

    static final class Input {
        float moveX, moveY; // joystick, -1..1 (moveY < 0 = forward)
        float turn;         // radians to turn this frame
        boolean sprint;
        boolean toggleLight;
        boolean tap;
    }

    private static final String[] WHISPERS = {
            "IT HEARS YOUR FOOTSTEPS",
            "DON'T RUN. IT LIKES WHEN YOU RUN",
            "THE LIGHT SHOWS IT WHERE YOU ARE",
            "IT WAS HERE BEFORE THE WALLS",
            "YOU HAVE BEEN HERE BEFORE",
            "TURN AROUND",
            "IT IS NOT LOST. YOU ARE",
            "THE DOOR WANTS TO BE OPENED",
    };

    // stalker states
    private static final int S_DORMANT = 0, S_WANDER = 1, S_HUNT = 2;

    final Random rnd = new Random();
    final Sound snd;
    final Haptics hap;

    int state = TITLE;
    int level = 1, best = 1;
    Maze maze;
    float time, stateT;

    // player
    float px, py, pa;
    float bob, bobPhase, stepAcc;
    float battery = 1f, stamina = 1f;
    boolean light = true, sprinting, exhausted;
    float noiseRadius; // how far (in tiles) the stalker can hear you right now
    float flick = 1f, ambient = 0.10f;

    // objective
    int keysNeeded, keysGot;
    boolean exitOpen;
    final ArrayList<Item> items = new ArrayList<>();

    // stalker
    float sx, sy;
    boolean stalkerVisible = true;
    private int sState;
    private float sTimer, sStepAcc, repathT, lostT;
    private int targetX, targetY;
    private int[] distTarget, distPlayer;
    private boolean sees;

    // atmosphere
    float fear, staticAmt, shake;
    String msg = "";
    float msgT;
    private float ambientT = 8f, heartT, lockedMsgT;

    Game(Sound snd, Haptics hap) {
        this.snd = snd;
        this.hap = hap;
        buildDemo();
    }

    // ------------------------------------------------------------------ setup

    private void buildDemo() {
        maze = new Maze(6, 6, rnd);
        int[] d = maze.bfs(1, 1, null);
        maze.placeExit(d, rnd);
        items.clear();
        px = 1.5f;
        py = 1.5f;
        pa = 0;
        sx = -50;
        sy = -50;
        stalkerVisible = false;
        light = true;
        flick = 1f;
        fear = 0;
        staticAmt = 0;
        exitOpen = false;
    }

    void newGame() {
        level = 1;
        battery = 1f;
        startLevel();
    }

    void startLevel() {
        int cells = Math.min(5 + level * 2, 19);
        maze = new Maze(cells, cells, rnd);
        int[] d = maze.bfs(1, 1, null);
        maze.placeExit(d, rnd);
        exitOpen = false;
        keysNeeded = Math.min(2 + level, 7);
        keysGot = 0;

        px = 1.5f;
        py = 1.5f;
        pa = !maze.solid(2, 1) ? 0f : (float) (Math.PI / 2);
        stamina = 1f;
        exhausted = false;
        battery = Math.max(battery, 0.65f);
        light = true;
        bob = 0;

        // keys prefer dead ends that are a decent walk away
        items.clear();
        ArrayList<Integer> deadEnds = new ArrayList<>(), others = new ArrayList<>();
        int maxD = 0;
        for (int i = 0; i < d.length; i++) maxD = Math.max(maxD, d[i]);
        for (int i = 0; i < d.length; i++) {
            if (d[i] < 5) continue;
            int x = i % maze.w, y = i / maze.w;
            int walls = (maze.solid(x + 1, y) ? 1 : 0) + (maze.solid(x - 1, y) ? 1 : 0)
                    + (maze.solid(x, y + 1) ? 1 : 0) + (maze.solid(x, y - 1) ? 1 : 0);
            if (walls >= 3) deadEnds.add(i); else others.add(i);
        }
        for (int k = 0; k < keysNeeded; k++) {
            ArrayList<Integer> pool = !deadEnds.isEmpty() ? deadEnds : others;
            int i = pool.remove(rnd.nextInt(pool.size()));
            items.add(new Item(i % maze.w + 0.5f, i / maze.w + 0.5f, Item.KEY));
        }
        int bats = 2 + level / 2;
        for (int k = 0; k < bats && !others.isEmpty(); k++) {
            int i = others.remove(rnd.nextInt(others.size()));
            items.add(new Item(i % maze.w + 0.5f, i / maze.w + 0.5f, Item.BATTERY));
        }

        // the stalker starts far away, standing still for a few seconds
        ArrayList<Integer> far = new ArrayList<>();
        for (int i = 0; i < d.length; i++) if (d[i] >= maxD * 0.6f) far.add(i);
        int si = far.get(rnd.nextInt(far.size()));
        sx = si % maze.w + 0.5f;
        sy = si / maze.w + 0.5f;
        sState = S_DORMANT;
        sTimer = Math.max(3f, 8f - level);
        stalkerVisible = true;
        repathT = 0;
        targetX = (int) sx;
        targetY = (int) sy;

        fear = 0;
        staticAmt = 0;
        shake = 0;
        snd.clearVoices();
        state = PLAY;
        stateT = 0;
        say("LEVEL " + level + "  -  FIND " + keysNeeded + " KEYS", 4f);
    }

    void say(String s, float seconds) {
        msg = s;
        msgT = seconds;
    }

    // ------------------------------------------------------------------ update

    void update(float dt, Input in) {
        time += dt;
        stateT += dt;
        if (msgT > 0) msgT -= dt;
        switch (state) {
            case TITLE:
                pa += dt * 0.12f;
                flick = rnd.nextFloat() < 0.04f ? 0.3f : 1f;
                snd.droneVol = 0.5f;
                snd.heartVol = 0f;
                snd.staticVol = 0f;
                snd.breathVol = 0f;
                if (in.tap) newGame();
                break;
            case PLAY:
                updatePlay(dt, in);
                break;
            case CAUGHT:
                shake = Math.max(0, 1.2f - stateT * 0.4f);
                staticAmt = Math.max(0.2f, 1f - stateT * 0.4f);
                if (stateT > 2.3f) {
                    state = DEAD;
                    stateT = 0;
                    shake = 0;
                    staticAmt = 0;
                    snd.staticVol = 0f;
                    snd.heartVol = 0f;
                    snd.breathVol = 0f;
                    snd.droneVol = 0.25f;
                }
                break;
            case DEAD:
                if (in.tap && stateT > 1f) newGame();
                break;
            case ESCAPED:
                snd.heartVol = 0.15f;
                snd.heartBpm = 70f;
                snd.staticVol = 0f;
                if (in.tap && stateT > 1f) startLevel();
                break;
            case PAUSED:
                snd.master = 0f;
                if (in.tap) {
                    state = PLAY;
                    snd.master = 1f;
                }
                break;
        }
        in.tap = false;
        in.toggleLight = false;
        in.turn = 0;
    }

    void pause() {
        if (state == PLAY) {
            state = PAUSED;
            snd.master = 0f;
        }
    }

    private void updatePlay(float dt, Input in) {
        // ---- look & move
        pa += in.turn;
        if (in.toggleLight) {
            if (battery > 0) light = !light;
            snd.play(Sound.CLICK, 0.6f, 0f);
        }
        float mx = in.moveX, my = in.moveY;
        float mag = (float) Math.sqrt(mx * mx + my * my);
        if (mag > 1) { mx /= mag; my /= mag; mag = 1; }
        boolean moving = mag > 0.15f;

        if (stamina <= 0.01f) exhausted = true;
        if (exhausted && stamina > 0.35f) exhausted = false;
        sprinting = in.sprint && moving && !exhausted && my < 0.3f;
        if (sprinting) stamina = Math.max(0, stamina - dt * 0.24f);
        else stamina = Math.min(1, stamina + dt * (moving ? 0.10f : 0.17f));

        float speed = (sprinting ? 3.3f : 1.9f) * (exhausted ? 0.75f : 1f);
        float cos = (float) Math.cos(pa), sin = (float) Math.sin(pa);
        float fwd = -my, strafe = mx;
        float vx = (cos * fwd - sin * strafe) * speed, vy = (sin * fwd + cos * strafe) * speed;
        float ox = px, oy = py;
        moveWithCollision(vx * dt, vy * dt);
        float moved = (float) Math.hypot(px - ox, py - oy);

        if (moved > 0.0001f) {
            bobPhase += moved * 4.2f;
            bob = (float) Math.sin(bobPhase) * (sprinting ? 0.018f : 0.010f);
            stepAcc += moved;
            float stride = sprinting ? 0.95f : 0.75f;
            if (stepAcc > stride) {
                stepAcc = 0;
                snd.play(Sound.FOOT, sprinting ? 0.5f : 0.25f, (rnd.nextFloat() - 0.5f) * 0.3f);
                noiseRadius = Math.max(noiseRadius, sprinting ? 10f : 3.5f);
            }
        } else {
            bob *= 0.9f;
        }
        noiseRadius = Math.max(0, noiseRadius - dt * 4f);

        // ---- flashlight
        if (light) {
            battery -= dt / 165f;
            if (battery <= 0) {
                battery = 0;
                light = false;
                say("YOUR FLASHLIGHT DIES", 3f);
                snd.play(Sound.CLICK, 0.6f, 0f);
            }
        }
        float sd = (float) Math.hypot(sx - px, sy - py);
        flick = 1f;
        if (battery < 0.18f && rnd.nextFloat() < 0.12f) flick = rnd.nextFloat() * 0.5f;
        if (sd < 5f && sState != S_DORMANT && rnd.nextFloat() < 0.35f * (1f - sd / 5f)) flick = rnd.nextFloat() * 0.25f;
        if (battery < 0.18f) flick *= 0.6f + battery * 2f;

        // ---- items
        for (Item it : items) {
            if (!it.alive) continue;
            if (Math.abs(it.x - px) < 0.45f && Math.abs(it.y - py) < 0.45f) {
                it.alive = false;
                if (it.type == Item.KEY) {
                    keysGot++;
                    snd.play(Sound.PICKUP, 0.9f, 0f);
                    hap.buzz(40, 120);
                    if (keysGot >= keysNeeded) {
                        exitOpen = true;
                        snd.play(Sound.UNLOCK, 1f, 0f);
                        say("SOMEWHERE, A DOOR GROANS OPEN. IT HEARD IT TOO.", 5f);
                        // it knows where you are
                        sState = S_HUNT;
                        targetX = (int) px;
                        targetY = (int) py;
                        lostT = 5f;
                    } else {
                        say("KEY " + keysGot + "/" + keysNeeded + "   " + WHISPERS[rnd.nextInt(WHISPERS.length)], 4f);
                    }
                } else {
                    battery = Math.min(1f, battery + 0.5f);
                    snd.play(Sound.BATTERY, 0.9f, 0f);
                    say("BATTERY", 1.5f);
                }
            }
        }

        // ---- exit
        float ex = maze.exitX + 0.5f, ey = maze.exitY + 0.5f;
        float exd = (float) Math.hypot(ex - px, ey - py);
        lockedMsgT -= dt;
        if (exd < 0.95f) {
            if (exitOpen) {
                state = ESCAPED;
                stateT = 0;
                level++;
                if (level > best) best = level;
                snd.play(Sound.UNLOCK, 0.8f, 0f);
                return;
            } else if (lockedMsgT <= 0) {
                say("LOCKED. " + (keysNeeded - keysGot) + " MORE KEYS.", 3f);
                snd.play(Sound.CLANG, 0.5f, 0f);
                lockedMsgT = 5f;
            }
        }

        updateStalker(dt);
        if (state != PLAY) return;

        // ---- atmosphere
        int pd = pathDistToStalker();
        float near = pd < 0 ? 0 : Math.max(0, 1f - pd / 14f);
        fear = Math.min(1f, near * near * 1.1f + (sState == S_HUNT ? 0.25f : 0f));
        staticAmt = Math.max(0, 1f - sd / 6f);
        staticAmt *= staticAmt;
        if (sState == S_DORMANT) staticAmt *= 0.3f;

        float rel = (float) Math.atan2(sy - py, sx - px) - pa;
        float pan = (float) Math.sin(rel);
        snd.droneVol = 0.55f + fear * 0.5f;
        snd.heartBpm = 62f + 100f * fear + (sprinting ? 20f : 0f);
        snd.heartVol = 0.15f + 0.85f * fear;
        snd.staticVol = staticAmt;
        snd.staticPan = pan;
        snd.breathVol = (1f - stamina) * 0.8f + fear * 0.3f;

        heartT += dt;
        float hp = 60f / snd.heartBpm;
        if (heartT >= hp) {
            heartT = 0;
            if (fear > 0.55f) hap.buzz(35, (int) (60 + 150 * fear));
        }

        ambientT -= dt;
        if (ambientT <= 0) {
            ambientT = 12f + rnd.nextFloat() * 20f;
            int type = rnd.nextBoolean() ? Sound.CLANG : Sound.WHISPER;
            snd.play(type, type == Sound.CLANG ? 0.35f : 0.6f, rnd.nextFloat() * 2 - 1);
        }
    }

    private void moveWithCollision(float dx, float dy) {
        final float r = 0.22f;
        float nx = px + dx;
        if (!maze.solidAt(nx + Math.signum(dx) * r, py - r * 0.9f) && !maze.solidAt(nx + Math.signum(dx) * r, py + r * 0.9f)) px = nx;
        float ny = py + dy;
        if (!maze.solidAt(px - r * 0.9f, ny + Math.signum(dy) * r) && !maze.solidAt(px + r * 0.9f, ny + Math.signum(dy) * r)) py = ny;
    }

    // ------------------------------------------------------------------ stalker

    private int pathDistToStalker() {
        int x = (int) sx, y = (int) sy;
        if (distPlayer == null || x < 0 || y < 0 || x >= maze.w || y >= maze.h) return -1;
        return distPlayer[y * maze.w + x];
    }

    private void updateStalker(float dt) {
        int ptx = (int) px, pty = (int) py;
        repathT -= dt;
        if (repathT <= 0) {
            repathT = 0.25f;
            distPlayer = maze.bfs(ptx, pty, distPlayer);
        }
        float dx = px - sx, dy = py - sy;
        float d = (float) Math.sqrt(dx * dx + dy * dy);

        if (sState == S_DORMANT) {
            sTimer -= dt;
            if (sTimer <= 0) {
                sState = S_WANDER;
                snd.play(Sound.WHISPER, 0.8f, 0f);
            }
            return;
        }

        // perception: it sees your light from far away, and you up close
        float sightRange = light ? 11f : 3.2f;
        sees = d < sightRange && maze.lineOfSight(sx, sy, px, py);
        int pd = pathDistToStalker();
        boolean hears = pd >= 0 && pd <= noiseRadius;
        if (sees || hears) {
            if (sState != S_HUNT && sees) {
                snd.play(Sound.WHISPER, 0.9f, (float) Math.sin(Math.atan2(sy - py, sx - px) - pa));
            }
            sState = S_HUNT;
            targetX = ptx;
            targetY = pty;
            lostT = sees ? 4f : 2.5f;
        }

        int stx = (int) sx, sty = (int) sy;
        if (sState == S_HUNT) {
            if (stx == targetX && sty == targetY && !sees) {
                lostT -= dt;
                if (lostT <= 0) {
                    sState = S_WANDER;
                    pickWanderTarget();
                }
            }
        } else if (stx == targetX && sty == targetY) {
            pickWanderTarget();
        }

        // move
        float speed = sState == S_HUNT ? Math.min(2.25f + 0.13f * level, 3.15f) : 1.0f + 0.08f * level;
        float step = speed * dt;
        if (sees && d < 1.6f) {
            sx += dx / d * step;
            sy += dy / d * step;
        } else {
            distTarget = maze.bfs(targetX, targetY, distTarget);
            int here = distTarget[sty * maze.w + stx];
            int bx = stx, by = sty;
            if (here > 0) {
                int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] o : nb) {
                    int nx = stx + o[0], ny = sty + o[1];
                    if (maze.solid(nx, ny)) continue;
                    int v = distTarget[ny * maze.w + nx];
                    if (v >= 0 && v < here) { bx = nx; by = ny; break; }
                }
            }
            float wx = bx + 0.5f, wy = by + 0.5f;
            // re-centre in the corridor before turning a corner
            float cx = stx + 0.5f, cy = sty + 0.5f;
            if (bx != stx && Math.abs(sy - cy) > 0.06f) { wx = cx; wy = cy; }
            if (by != sty && Math.abs(sx - cx) > 0.06f) { wx = cx; wy = cy; }
            float mx = wx - sx, my = wy - sy;
            float ml = (float) Math.sqrt(mx * mx + my * my);
            if (ml > 0.001f) {
                float s = Math.min(step, ml);
                sx += mx / ml * s;
                sy += my / ml * s;
            }
        }

        // footsteps you can hear through the walls
        sStepAcc += step;
        if (sStepAcc > 0.85f) {
            sStepAcc = 0;
            int p = pathDistToStalker();
            if (p >= 0 && p < 16) {
                float v = 1f - p / 16f;
                float pan = (float) Math.sin(Math.atan2(sy - py, sx - px) - pa);
                snd.play(Sound.THUD, v * v * 0.9f, pan);
            }
        }

        if (d < 0.5f) caught();
    }

    private void pickWanderTarget() {
        // it drifts towards you over time
        boolean nearPlayer = rnd.nextFloat() < 0.45f + 0.05f * level;
        for (int tries = 0; tries < 200; tries++) {
            int x = 1 + rnd.nextInt(maze.w - 2), y = 1 + rnd.nextInt(maze.h - 2);
            if (maze.solid(x, y)) continue;
            if (nearPlayer && distPlayer != null) {
                int v = distPlayer[y * maze.w + x];
                if (v < 0 || v > 7) continue;
            }
            targetX = x;
            targetY = y;
            return;
        }
    }

    private void caught() {
        state = CAUGHT;
        stateT = 0;
        light = true;
        flick = 1f;
        // snap the view onto it
        pa = (float) Math.atan2(sy - py, sx - px);
        snd.clearVoices();
        snd.play(Sound.SCREAM, 1f, 0f);
        snd.staticVol = 1f;
        snd.heartVol = 0f;
        hap.buzz(900, 255);
    }
}
