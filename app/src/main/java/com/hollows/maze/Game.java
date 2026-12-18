package com.hollows.maze;

import com.hollows.maze.gfx.CreaturePose;
import com.hollows.maze.gfx.RenderState;

import java.util.ArrayList;
import java.util.Random;

/**
 * Game state and rules: the player, the keys and batteries, the exit, the thing that hunts you,
 * and a director that keeps the place haunted between encounters (knocks, whispers, footsteps
 * behind you, lights dying, something standing at the end of the corridor, new writing on the
 * wall you just walked past). Positions are in tiles; {@link #rs} is refreshed every frame in
 * metres for the renderer.
 *
 * The story ({@link Story}) runs through it: a card before each chapter, memories with the keys,
 * the words on the walls, and in the last chapter a music box at the bottom of the maze, where
 * the game ends one of two ways.
 */
public final class Game {
    public static final int TITLE = 0, PLAY = 1, CAUGHT = 2, DEAD = 3, ESCAPED = 4, PAUSED = 5, CARD = 6, FINALE = 7,
            ENDING = 8;
    /** The scene at the music box: kneel, wind it, look for her, and how it turns out. */
    public static final int F_KNEEL = 0, F_WIND = 1, F_SEEK = 2, F_FOUND = 3, F_LOST = 4;
    public static final int CMD_PAUSE = 1, CMD_RESUME = 2, CMD_QUIT = 3, CMD_NEW = 4, CMD_CONTINUE = 5;

    public interface Haptics {
        void buzz(long ms, int amplitude);
    }

    /** Touch input: written on the UI thread, drained once per frame on the game thread. */
    public static final class Input {
        public volatile float moveX, moveY; // joystick, -1..1 (moveY < 0 = forward)
        public volatile boolean sprint;
        private float yawAcc, pitchAcc;
        private int taps, toggles, cmd;
        float dyaw, dpitch;
        int tapCount, toggleCount, command;

        /** Queues a menu command (pause, resume, quit) for the game thread. */
        public synchronized void command(int c) {
            cmd = c;
        }

        public synchronized void look(float dyaw, float dpitch) {
            yawAcc += dyaw;
            pitchAcc += dpitch;
        }

        public synchronized void tap() {
            taps++;
        }

        public synchronized void toggleLight() {
            toggles++;
        }

        synchronized void drain() {
            dyaw = yawAcc;
            dpitch = pitchAcc;
            yawAcc = pitchAcc = 0;
            tapCount = taps;
            toggleCount = toggles;
            command = cmd;
            taps = toggles = cmd = 0;
        }
    }

    static final class Item {
        final float x, y;
        final int type;
        boolean alive = true;

        Item(float x, float y, int type) {
            this.x = x;
            this.y = y;
            this.type = type;
        }
    }

    private static final String[] KEY_LINES = {
            "IT HEARS YOUR FOOTSTEPS", "DON'T RUN. IT LIKES IT WHEN YOU RUN", "THE LIGHT SHOWS IT WHERE YOU ARE",
            "IT WAS HERE BEFORE THE WALLS", "YOU HAVE BEEN HERE BEFORE", "IT IS NOT LOST. YOU ARE",
            "THE DOOR WANTS TO BE OPENED", "SOMETHING IS BREATHING NEARBY",
    };

    // creature states
    private static final int C_DORMANT = 0, C_WANDER = 1, C_ALERT = 2, C_STARE = 3, C_HUNT = 4, C_SEARCH = 5;
    // scares
    private static final int S_NONE = 0, S_STEPS = 1, S_PHANTOM = 2, S_BLACKOUT = 3, S_WHISPERS = 4;

    private static final float R = 0.17f;                 // player radius
    private static final float WALK = 1.05f, SPRINT = 1.85f, TIRED = 0.75f;
    private static final float CREATURE_WALK_NOMINAL = 0.6f, CREATURE_RUN_NOMINAL = 1.75f;
    private static final float SHRIEK_TIME = 0.45f;

    public final RenderState rs = new RenderState();
    final Random rnd = new Random();
    private final Sound snd;
    private final Haptics hap;

    // ---------------------------------------------------------------- read by the HUD
    public volatile int state = TITLE;
    public volatile int level = 1, best = 1;
    public volatile int keysGot, keysNeeded;
    public volatile float battery = 1f, stamina = 1f;
    public volatile boolean light = true;
    public volatile String msg = "";
    /** The message split at its line break: a heading, and the line under it (or null). */
    public volatile String msgHead = "", msgBody;
    public volatile float msgT, msgDur = 1f;
    public volatile float stateT;
    public volatile float levelTime;
    public volatile boolean exhausted;
    public volatile int quality = 1;
    public volatile float brightness = 1f;

    // ---------------------------------------------------------------- the story, read by the HUD
    public volatile int chapter;
    /** A page of lines shown one at a time (chapter cards, endings): how many, which are still fading in, since when. */
    public volatile int pageLines, pageFrom;
    public volatile float pageLineT;
    public volatile int finalePhase;
    /** Time in the finale's current phase, and how far the box has played since it was wound. */
    public volatile float finaleT, finaleBoxT = -1f;
    public volatile int ending, endingsFound, lastEnding;
    /** Over the whole story: how many times it caught you, and how long you spent down there. */
    public volatile int catches;
    public volatile float storyTime;

    // ---------------------------------------------------------------- world
    Maze maze;
    Level lvl;
    private float time;
    final ArrayList<Item> items = new ArrayList<>();
    volatile boolean exitOpen;
    private float doorOpen;
    private boolean doorSounded;
    private float lockedT;

    // ---------------------------------------------------------------- player
    private float px, py, pa, pitch, vx, vy;
    private float bobPhase, bobAmt, stepAcc, noise;
    private float beamYaw, beamPitch;
    private float shake, flick = 1f, flashDim = 1f, forcedOff, dipT, dipLevel;
    private float fear, scareFear, staticAmt, redFlash, fade, frameDt;

    // ---------------------------------------------------------------- creature
    private float cx, cy, cyaw;
    private int cs;
    private boolean cJerk;
    private float cTimer, cAnim, cStepAcc, vocalT, lostT, csTime, sinceSeen, lastStareEnd = -99f, calmT;
    private int tgtX, tgtY;
    private int[] distPlayer, distTarget;
    private int distTargetX = -1, distTargetY = -1;
    private float repathT;
    private boolean cSees, cMoving;
    private float cSpeedNow;
    private int animState;
    private float lunge;
    private float caughtYaw0;

    // ---------------------------------------------------------------- director
    private float scareT, ambientT, lastPhantom = -999f, lastWriting = -999f, lastBlackout = -999f, wantPhantomT;
    private boolean tipShown;
    private int scare = S_NONE, writings;
    private float scareTime;
    private boolean musicBoxPlayed;
    private boolean phantomSeen;
    private float phantomX, phantomY, phantomYaw, phantomT, phantomVanish;
    private float stepsX, stepsY, stepsAcc;
    private int stepsLeft;
    private final ArrayList<float[]> hauntWritings = new ArrayList<>(); // x, z (metres), nx, nz, seen

    // title scene
    private float titleFlickT = 4f, titleDist, titleMax;
    private int titleDir;

    // story pages
    private int pageTotal;
    private float pageNext;

    // the last chapter: the music box, the scene in front of it
    private boolean finaleLevel;
    private float boxX, boxY, boxYaw, boxSpin, boxCycleT, boxPlayIn, boxMusicT = 99f, beaconT;
    private float kneelX, kneelY, kneelFromX, kneelFromY, eyeY = 1.62f, fBoxGame, fFoundBox;
    private boolean fShowC, fLookAt, gentleLunge;
    private float fEyeGlow;
    private int fCue;

    public Game(Sound snd, Haptics hap) {
        this.snd = snd;
        this.hap = hap;
        buildTitle();
    }

    // ================================================================ setup

    private void buildTitle() {
        Random r = new Random(1977);
        maze = new Maze(7, 7, r);
        maze.placeExit(maze.bfs(1, 1, null));
        lvl = new Level(maze, r);
        items.clear();
        hauntWritings.clear();
        // stand at the start of the longest straight corridor
        int bx = 1, by = 1, bd = 0, bestLen = 0;
        for (int y = 1; y < maze.h - 1; y++)
            for (int x = 1; x < maze.w - 1; x++) {
                if (maze.solid(x, y)) continue;
                for (int d = 0; d < 4; d++) {
                    int n = 0;
                    while (!maze.solid(x + Level.DIRS[d][0] * (n + 1), y + Level.DIRS[d][1] * (n + 1))) n++;
                    if (n > bestLen) {
                        bestLen = n;
                        bx = x;
                        by = y;
                        bd = d;
                    }
                }
            }
        px = bx + 0.5f;
        py = by + 0.5f;
        titleDir = bd;
        pa = (float) Math.atan2(Level.DIRS[bd][1], Level.DIRS[bd][0]);
        beamYaw = pa;
        pitch = 0f;
        beamPitch = -0.02f;
        titleMax = Math.max(2.5f, Math.min(bestLen, 5) - 0.6f);
        titleDist = titleMax;
        placeTitleCreature();
        cs = C_STARE;
        light = true;
        battery = 1f;
        exitOpen = false;
        doorOpen = 0f;
        fade = 0f;
        fear = 0f;
        lunge = 0f;
        gentleLunge = false;
        redFlash = 0f;
        flashDim = 1f;
        eyeY = 1.62f;
        fShowC = false;
        rs.level = lvl;
    }

    private void placeTitleCreature() {
        cx = px + Level.DIRS[titleDir][0] * titleDist;
        cy = py + Level.DIRS[titleDir][1] * titleDist;
        cyaw = pa + (float) Math.PI;
    }

    public void newGame() {
        level = 1;
        battery = 1f;
        catches = 0;
        storyTime = 0f;
        showCard();
    }

    /** The chapter's card: its paragraphs come up one at a time over black. */
    private void showCard() {
        level = Math.max(1, Math.min(level, Story.CHAPTERS));
        chapter = Story.chapterIndex(level);
        state = CARD;
        stateT = 0f;
        snd.clearVoices();
        snd.master = 1f;
        fade = 1f;
        msgT = 0f;
        startPage(Story.CARDS[chapter].length, 0.9f);
    }

    private void updateCard(float dt, Input in) {
        fade = 1f;
        snd.listener(px, py, pa);
        snd.droneVol = 0.35f;
        snd.windVol = 0.25f;
        snd.tension = 0f;
        snd.heartVol = 0f;
        snd.staticVol = 0f;
        snd.breathVol = 0f;
        snd.humVol = 0f;
        int shown = pageLines;
        if (updatePage(dt, 2.7f, in.tapCount > 0 && stateT > 0.4f)) {
            startLevel();
            return;
        }
        if (shown < pageTotal && pageLines == pageTotal) cardCue();
    }

    private static final int[] CARD_CUES = {Sound.MUSICBOX, Sound.SLAM, Sound.WHISPER, Sound.CLICKS, Sound.CRACK,
            Sound.MUSICBOX, Sound.MUSICBOX};

    /** A sound under the last line of each card: far below, or right behind you. */
    private void cardCue() {
        int s = CARD_CUES[chapter];
        float c = (float) Math.cos(pa), sn = (float) Math.sin(pa);
        if (s == Sound.WHISPER) snd.playAt(s, 0.5f, px - c * 0.8f, py - sn * 0.8f, 0f);
        else if (s == Sound.CRACK) snd.playAt(s, 0.8f, px - sn * 1.5f, py + c * 1.5f, 0.2f);
        else snd.playAt(s, s == Sound.MUSICBOX ? 0.9f : 0.7f, px + c * 4f, py + sn * 4f, 0.7f);
    }

    private void startPage(int total, float firstDelay) {
        pageTotal = total;
        pageLineT = 0f;
        pageFrom = 0;
        pageLines = 0;
        pageNext = firstDelay;
    }

    /**
     * Shows the page's next line when it is due. A tap shows the rest at once; once they are all
     * showing, a tap turns the page (returns true).
     */
    private boolean updatePage(float dt, float interval, boolean tapped) {
        pageLineT += dt;
        pageNext -= dt;
        if (pageLines < pageTotal && pageNext <= 0f) {
            pageLineT = 0f;
            pageFrom = pageLines;
            pageLines++;
            pageNext = interval;
        }
        if (tapped) {
            if (pageLines < pageTotal) {
                pageLineT = 0f;
                pageFrom = pageLines;
                pageLines = pageTotal;
            } else if (pageLineT > 0.6f) return true;
        }
        return false;
    }

    void startLevel() {
        chapter = Story.chapterIndex(level);
        finaleLevel = level >= Story.FINALE;
        int cells = finaleLevel ? 15 : Math.min(5 + level * 2, 17);
        maze = new Maze(cells, cells, rnd);
        int[] d = maze.bfs(1, 1, null);
        maze.placeExit(d);
        lvl = new Level(maze, rnd, Story.WRITINGS[chapter], Story.HANDS[chapter]);
        rs.level = lvl;
        exitOpen = false;
        doorOpen = 0f;
        doorSounded = false;
        keysNeeded = finaleLevel ? 0 : Math.min(2 + level, 6);
        keysGot = 0;
        hauntWritings.clear();
        writings = 0;
        // in the last chapter the only music box is the real one
        musicBoxPlayed = finaleLevel;
        wantPhantomT = 0f;
        eyeY = 1.62f;
        gentleLunge = false;
        fShowC = false;
        snd.boxResolve = false;

        px = 1.5f;
        py = 1.5f;
        pa = !maze.solid(2, 1) ? 0f : (float) (Math.PI / 2);
        pitch = 0f;
        vx = vy = 0f;
        beamYaw = pa;
        beamPitch = 0f;
        stamina = 1f;
        exhausted = false;
        battery = Math.max(battery, 0.7f);
        light = true;
        bobAmt = 0f;
        noise = 0f;

        // keys prefer dead ends a good walk away, spread apart
        items.clear();
        int fx = maze.exitX + Level.DIRS[maze.exitDir][0], fy = maze.exitY + Level.DIRS[maze.exitDir][1];
        ArrayList<Integer> deadEnds = new ArrayList<>(), others = new ArrayList<>();
        int maxD = 0;
        for (int v : d) maxD = Math.max(maxD, v);
        for (int i = 0; i < d.length; i++) {
            if (d[i] < 5) continue;
            int x = i % maze.w, y = i / maze.w;
            if (x == fx && y == fy) continue;
            int walls = (maze.solid(x + 1, y) ? 1 : 0) + (maze.solid(x - 1, y) ? 1 : 0)
                    + (maze.solid(x, y + 1) ? 1 : 0) + (maze.solid(x, y - 1) ? 1 : 0);
            if (walls >= 3) deadEnds.add(i);
            else others.add(i);
        }
        ArrayList<int[]> placed = new ArrayList<>();
        for (int k = 0; k < keysNeeded; k++) {
            int pick = -1;
            for (int attempt = 0; attempt < 60 && pick < 0; attempt++) {
                ArrayList<Integer> pool = !deadEnds.isEmpty() && attempt < 40 ? deadEnds : others;
                if (pool.isEmpty()) pool = deadEnds.isEmpty() ? others : deadEnds;
                if (pool.isEmpty()) break;
                int i = pool.get(rnd.nextInt(pool.size()));
                int x = i % maze.w, y = i / maze.w;
                boolean near = false;
                for (int[] p : placed) if (Math.abs(p[0] - x) + Math.abs(p[1] - y) < 4) near = true;
                if (near && attempt < 50) continue;
                pool.remove(Integer.valueOf(i));
                pick = i;
            }
            if (pick < 0) break;
            placed.add(new int[]{pick % maze.w, pick / maze.w});
            items.add(new Item(pick % maze.w + 0.5f, pick / maze.w + 0.5f, RenderState.ITEM_KEY));
        }
        if (!finaleLevel) keysNeeded = Math.max(1, placed.size());
        int bats = Math.min(2 + level / 2, 4);
        for (int k = 0; k < bats && !others.isEmpty(); k++) {
            int i = others.remove(rnd.nextInt(others.size()));
            items.add(new Item(i % maze.w + 0.5f + (rnd.nextFloat() - 0.5f) * 0.3f,
                    i / maze.w + 0.5f + (rnd.nextFloat() - 0.5f) * 0.3f, RenderState.ITEM_BATTERY));
        }

        if (finaleLevel) {
            // the music box, on the floor in front of the last door, facing back up the corridor
            int edx = Level.DIRS[maze.exitDir][0], edy = Level.DIRS[maze.exitDir][1];
            boxX = fx + 0.5f - edx * 0.3f;
            boxY = fy + 0.5f - edy * 0.3f;
            boxYaw = (float) Math.atan2(edy, edx);
            items.add(new Item(boxX, boxY, RenderState.ITEM_BOX));
            boxCycleT = 3f;
            boxPlayIn = -1f;
            boxMusicT = 99f;
            beaconT = 0f;
            snd.beaconX = boxX;
            snd.beaconY = boxY;
            snd.beaconMuffle = 0.8f;
            snd.beaconGain = 1f;
        }

        // the creature starts far away and lies still for a while
        ArrayList<Integer> far = new ArrayList<>();
        for (int i = 0; i < d.length; i++) if (d[i] >= maxD * 0.6f) far.add(i);
        int si = far.get(rnd.nextInt(far.size()));
        cx = si % maze.w + 0.5f;
        cy = si / maze.w + 0.5f;
        cyaw = rnd.nextFloat() * 6.2832f;
        cs = C_DORMANT;
        cTimer = finaleLevel ? 16f : Math.max(8f, 24f - level * 3f);
        calmT = 0f;
        lastStareEnd = -99f;
        sinceSeen = 99f;
        csTime = 0f;
        tgtX = (int) cx;
        tgtY = (int) cy;
        distTargetX = -1;
        repathT = 0f;
        lunge = 0f;
        animState = CreaturePose.IDLE;

        fear = scareFear = staticAmt = shake = redFlash = 0f;
        fade = 1f;
        flick = 1f;
        flashDim = 1f;
        forcedOff = 0f;
        dipT = 0f;
        scare = S_NONE;
        scareT = 22f + rnd.nextFloat() * 10f;
        ambientT = 4f;
        phantomVanish = 0f;
        snd.clearVoices();
        state = PLAY;
        stateT = 0f;
        levelTime = 0f;
        String head = Story.NUMERALS[chapter] + "   -   " + Story.TITLES[chapter] + "\n";
        say(head + (finaleLevel ? "FOLLOW THE MUSIC" : "FIND " + keysNeeded + " KEYS"), 5f);
    }

    void say(String s, float seconds) {
        int nl = s.indexOf('\n');
        msg = s;
        msgBody = nl < 0 ? null : s.substring(nl + 1);
        msgHead = nl < 0 ? s : s.substring(0, nl);
        msgDur = seconds;
        msgT = seconds;
    }

    public void pause() {
        if (state == PLAY) {
            state = PAUSED;
            snd.master = 0.35f;
        }
    }

    public void resumeFromPause() {
        if (state == PAUSED) {
            state = PLAY;
            snd.master = 1f;
        }
    }

    public void quitToTitle() {
        snd.clearVoices();
        snd.master = 1f;
        snd.boxResolve = false;
        state = TITLE;
        stateT = 0f;
        msgT = 0f;
        buildTitle();
    }

    // ================================================================ update

    public void update(float dt, Input in) {
        in.drain();
        dt = Math.min(dt, 0.05f);
        frameDt = dt;
        if (in.command == CMD_PAUSE) pause();
        else if (in.command == CMD_RESUME) resumeFromPause();
        else if (in.command == CMD_QUIT) quitToTitle();
        else if (in.command == CMD_NEW && state == TITLE) newGame();
        else if (in.command == CMD_CONTINUE && state == TITLE) {
            level = Math.max(1, Math.min(best, Story.CHAPTERS));
            battery = 1f;
            showCard();
        }
        time += dt;
        stateT += dt;
        if (msgT > 0) msgT -= dt;
        rs.quality = quality;
        rs.brightness = brightness;
        switch (state) {
            case TITLE:
                updateTitle(dt, in);
                break;
            case PLAY:
                levelTime += dt;
                storyTime += dt;
                updatePlay(dt, in);
                break;
            case CARD:
                updateCard(dt, in);
                break;
            case FINALE:
                storyTime += dt;
                updateFinale(dt, in);
                break;
            case ENDING:
                updateEnding(dt, in);
                break;
            case CAUGHT:
                updateCaught(dt);
                break;
            case DEAD:
                fade = Math.max(fade, 1f);
                snd.heartVol = 0f;
                snd.staticVol = 0f;
                snd.breathVol = 0f;
                snd.tension = 0f;
                snd.droneVol = 0.45f;
                if (in.tapCount > 0 && stateT > 1.5f) {
                    battery = 1f;
                    startLevel();
                }
                break;
            case ESCAPED:
                fade = Math.min(1f, fade + dt * 0.8f);
                snd.heartVol = 0.12f;
                snd.heartBpm = 66f;
                snd.staticVol = 0f;
                snd.tension = 0f;
                snd.breathVol = 0.2f;
                snd.breathRate = 0.25f;
                walkIntoLight(dt);
                // down the stairs, to the next chapter
                if (stateT > 3.4f || in.tapCount > 0 && stateT > 1.4f) {
                    level++;
                    showCard();
                }
                break;
            case PAUSED:
                if (in.tapCount > 0) resumeFromPause();
                break;
        }
        fillRenderState();
    }

    // ---------------------------------------------------------------- title

    private void updateTitle(float dt, Input in) {
        fade = Math.max(0f, fade - dt * 0.5f);
        // the light wavers in an unsteady hand
        float t = time;
        beamYaw = pa + (float) (Math.sin(t * 0.37) * 0.05 + Math.sin(t * 1.3) * 0.012);
        beamPitch = -0.04f + (float) (Math.sin(t * 0.29) * 0.025);
        rs.roll = (float) Math.sin(t * 0.21) * 0.01f;
        // every so often the light dies for a moment; when it comes back the thing is closer
        // (once you have found her, she only sits there)
        boolean resting = lastEnding == Story.ENDING_FOUND;
        float restAt = Math.min(titleMax, 3f);
        if (resting && titleDist != restAt) {
            titleDist = restAt;
            placeTitleCreature();
        }
        titleFlickT -= dt;
        flick = 1f;
        if (titleFlickT < 0.35f) flick = titleFlickT > 0.25f ? 0.25f : titleFlickT > 0.12f ? 0f : 0.4f;
        if (titleFlickT < 0.2f && titleFlickT + dt >= 0.2f) {
            if (!resting) {
                titleDist -= 0.8f;
                if (titleDist < 1.9f) titleDist = titleMax;
                placeTitleCreature();
            }
            snd.play(Sound.CLICK, 0.25f, 0.3f);
        }
        if (titleFlickT <= 0f) titleFlickT = 5f + rnd.nextFloat() * 4f;
        cAnim += dt;
        animState = resting ? CreaturePose.REST : CreaturePose.STARE;
        boolean close = !resting && titleDist < 3f;
        snd.droneVol = 0.6f;
        snd.windVol = 0.4f;
        snd.tension = close ? 0.5f : 0.1f;
        snd.heartVol = 0f;
        snd.staticVol = close ? 0.15f : 0f;
        snd.staticX = cx;
        snd.staticY = cy;
        snd.breathVol = 0f;
        snd.humVol = 0f;
        snd.listener(px, py, pa);
        updateLamps(dt);
        if (in.tapCount > 0 && stateT > 0.6f) newGame();
    }

    // ---------------------------------------------------------------- play

    private void updatePlay(float dt, Input in) {
        fade = Math.max(0f, fade - dt * 0.6f);
        // ---- look
        pa += in.dyaw;
        pitch = clamp(pitch + in.dpitch, -0.8f, 0.8f);
        if (in.toggleCount % 2 == 1) {
            if (battery > 0f) light = !light;
            snd.play(Sound.CLICK, 0.5f, 0.2f);
            noise = Math.max(noise, 2.5f);
        }

        // ---- move
        float mx = in.moveX, my = in.moveY;
        float mag = (float) Math.sqrt(mx * mx + my * my);
        if (mag > 1f) {
            mx /= mag;
            my /= mag;
            mag = 1f;
        }
        boolean moving = mag > 0.12f;
        if (stamina <= 0.02f) exhausted = true;
        if (exhausted && stamina > 0.35f) exhausted = false;
        boolean sprinting = in.sprint && moving && !exhausted && my < 0.2f;
        if (sprinting) stamina = Math.max(0f, stamina - dt * 0.16f);
        else stamina = Math.min(1f, stamina + dt * (moving ? 0.13f : 0.22f));
        float speed = sprinting ? SPRINT : exhausted ? TIRED : WALK;
        float fwd = -my * (my > 0 ? 0.7f : 1f), strafe = mx * 0.85f;
        float cos = (float) Math.cos(pa), sin = (float) Math.sin(pa);
        float tvx = (cos * fwd - sin * strafe) * speed, tvy = (sin * fwd + cos * strafe) * speed;
        float acc = Math.min(1f, dt * (moving ? 8f : 11f));
        vx += (tvx - vx) * acc;
        vy += (tvy - vy) * acc;
        // the open door draws you into its light
        if (doorOpen > 0.6f) funnel(dt);
        float ox = px, oy = py;
        px += vx * dt;
        py += vy * dt;
        collide();
        float moved = (float) Math.hypot(px - ox, py - oy);
        if (moved > 1e-5f) {
            bobPhase += moved * (sprinting ? 5.2f : 6.0f);
            bobAmt += ((sprinting ? 1f : 0.6f) - bobAmt) * Math.min(1f, dt * 6f);
            stepAcc += moved;
            float stride = sprinting ? 0.48f : 0.38f;
            if (stepAcc > stride) {
                stepAcc = 0f;
                snd.play(Sound.STEP, sprinting ? 0.5f : 0.28f, (rnd.nextFloat() - 0.5f) * 0.25f);
                noise = Math.max(noise, sprinting ? 7f : 2.2f);
            }
        } else {
            bobAmt *= Math.max(0f, 1f - dt * 5f);
        }
        noise = Math.max(0f, noise - dt * 4f);

        // ---- flashlight
        if (light) {
            battery -= dt / 170f;
            if (battery <= 0f) {
                battery = 0f;
                light = false;
                say("THE FLASHLIGHT DIES", 3f);
                snd.play(Sound.CLICK, 0.6f, 0.2f);
            }
        }
        float lag = Math.min(1f, dt * 11f);
        beamYaw += wrap(pa - beamYaw) * lag;
        beamPitch += (pitch - beamPitch) * lag;

        // ---- items
        for (Item it : items) {
            if (!it.alive || it.type == RenderState.ITEM_BOX) continue;
            float dx = it.x - px, dy = it.y - py;
            if (dx * dx + dy * dy > 0.48f * 0.48f) continue;
            it.alive = false;
            if (it.type == RenderState.ITEM_KEY) {
                keysGot++;
                snd.play(Sound.KEY, 0.8f, 0f);
                hap.buzz(40, 120);
                if (keysGot >= keysNeeded) {
                    exitOpen = true;
                    snd.playAt(Sound.UNLOCK, 1f, maze.exitX + 0.5f, maze.exitY + 0.5f, muffleTo(maze.exitX + 0.5f, maze.exitY + 0.5f));
                    say("SOMEWHERE, A BOLT DRAWS BACK.  IT HEARD IT TOO.", 5f);
                    // and it knows where you are
                    if (cs != C_DORMANT) {
                        setCreatureState(C_HUNT);
                        tgtX = (int) px;
                        tgtY = (int) py;
                        lostT = 6f;
                    } else cTimer = Math.min(cTimer, 1f);
                } else {
                    // each key brings something back
                    String[] mem = Story.MEMORIES[chapter];
                    String head = "KEY " + keysGot + " OF " + keysNeeded + "\n";
                    if (keysGot - 1 < mem.length) say(head + mem[keysGot - 1], 7.5f);
                    else say(head + KEY_LINES[rnd.nextInt(KEY_LINES.length)], 4.5f);
                }
            } else {
                battery = Math.min(1f, battery + 0.55f);
                snd.play(Sound.BATTERY, 0.8f, 0f);
                say("BATTERY", 1.5f);
            }
        }

        // ---- the music box, in the last chapter: follow it down, and kneel in front of it
        if (finaleLevel) {
            updateBoxMusic(dt);
            float bdx = boxX - px, bdy = boxY - py;
            if (bdx * bdx + bdy * bdy < 0.75f * 0.75f) {
                startFinale();
                return;
            }
        }

        // ---- the exit
        int edx = Level.DIRS[maze.exitDir][0], edy = Level.DIRS[maze.exitDir][1];
        float faceX = maze.exitX + 0.5f + edx * 0.5f, faceY = maze.exitY + 0.5f + edy * 0.5f;
        float fdx = px - faceX, fdy = py - faceY;
        float fd = (float) Math.sqrt(fdx * fdx + fdy * fdy);
        lockedT -= dt;
        if (exitOpen) {
            if (fd < 1.3f || doorOpen > 0f) {
                if (!doorSounded) {
                    doorSounded = true;
                    snd.playAt(Sound.DOOR, 0.9f, faceX, faceY, 0f);
                }
                doorOpen = Math.min(1f, doorOpen + dt / 2.4f);
            }
            // how far into the passage the player has walked
            float depth = -(fdx * edx + fdy * edy);
            if (doorOpen > 0.6f && depth > 0.3f) {
                escape();
                return;
            }
        } else if (!finaleLevel && fd < 0.75f && lockedT <= 0f) {
            lockedT = 4f;
            snd.playAt(Sound.LOCKED, 0.8f, faceX, faceY, 0f);
            int left = keysNeeded - keysGot;
            say("LOCKED.  " + left + (left == 1 ? " MORE KEY." : " MORE KEYS."), 3f);
        }

        if (!tipShown && level == 1 && levelTime > 7f && msgT <= 0f) {
            tipShown = true;
            say("IT SEES YOUR LIGHT.  IT HEARS YOU RUN.", 4f);
        }

        updateCreature(dt);
        if (state != PLAY) return;
        updateDirector(dt);
        updateLamps(dt);
        updateMood(dt, sprinting);
    }

    private void escape() {
        state = ESCAPED;
        stateT = 0f;
        if (level + 1 > best) best = Math.min(level + 1, Story.CHAPTERS);
        snd.clearVoices();
        snd.play(Sound.DOOR, 0.5f, 0f);
        scare = S_NONE;
        hap.buzz(60, 90);
    }

    /** After escaping: keep walking down the passage while the picture fades out. */
    private void walkIntoLight(float dt) {
        float ax = -Level.DIRS[maze.exitDir][0], ay = -Level.DIRS[maze.exitDir][1];
        float want = (float) Math.atan2(ay, ax);
        pa += wrap(want - pa) * Math.min(1f, dt * 2f);
        pitch += (0f - pitch) * Math.min(1f, dt * 2f);
        beamYaw = pa;
        beamPitch = pitch;
        float sp = 0.5f * Math.max(0f, 1f - stateT / 2.5f);
        float lim = 0.62f; // stop short of the back wall
        float fx = maze.exitX + 0.5f + Level.DIRS[maze.exitDir][0] * 0.5f;
        float fy = maze.exitY + 0.5f + Level.DIRS[maze.exitDir][1] * 0.5f;
        if ((px - fx) * ax + (py - fy) * ay < lim) {
            px += ax * sp * dt;
            py += ay * sp * dt;
            // drift to the centre line of the passage
            float lat = (px - fx) * -ay + (py - fy) * ax;
            px -= -ay * lat * Math.min(1f, dt * 3f);
            py -= ax * lat * Math.min(1f, dt * 3f);
            bobPhase += sp * dt * 6f;
        }
        bobAmt *= Math.max(0f, 1f - dt);
    }

    /** Near the open door, ease the player towards the middle of the doorway. */
    private void funnel(float dt) {
        int edx = Level.DIRS[maze.exitDir][0], edy = Level.DIRS[maze.exitDir][1];
        float faceX = maze.exitX + 0.5f + edx * 0.5f, faceY = maze.exitY + 0.5f + edy * 0.5f;
        float ax = -edx, ay = -edy; // into the passage
        float relx = px - faceX, rely = py - faceY;
        float along = relx * ax + rely * ay;   // < 0 in front of the door
        if (along < -1.2f || along > 0.9f) return;
        float lat = relx * -ay + rely * ax;    // sideways offset from the doorway's centre line
        float towards = vx * ax + vy * ay;
        if (towards <= 0.05f) return;
        float k = Math.min(1f, dt * 6f) * Math.min(1f, towards);
        px -= -ay * lat * k;
        py -= ax * lat * k;
    }

    // ---------------------------------------------------------------- collision

    private void collide() {
        for (int iter = 0; iter < 3; iter++) {
            int tx0 = (int) Math.floor(px) - 1, ty0 = (int) Math.floor(py) - 1;
            for (int ty = ty0; ty <= ty0 + 2; ty++)
                for (int tx = tx0; tx <= tx0 + 2; tx++) {
                    if (!maze.solid(tx, ty)) continue;
                    if (tx == maze.exitX && ty == maze.exitY && doorOpen > 0.6f) {
                        passageWalls(tx, ty);
                        continue;
                    }
                    pushRect(tx, ty, tx + 1, ty + 1);
                }
        }
    }

    private void passageWalls(int ex, int ey) {
        int dx = Level.DIRS[maze.exitDir][0], dy = Level.DIRS[maze.exitDir][1];
        float hw = 0.3f; // half the doorway, in tiles
        if (dx != 0) {
            pushRect(ex, ey, ex + 1, ey + 0.5f - hw);
            pushRect(ex, ey + 0.5f + hw, ex + 1, ey + 1);
            if (dx > 0) pushRect(ex, ey, ex + 0.2f, ey + 1);
            else pushRect(ex + 0.8f, ey, ex + 1, ey + 1);
        } else {
            pushRect(ex, ey, ex + 0.5f - hw, ey + 1);
            pushRect(ex + 0.5f + hw, ey, ex + 1, ey + 1);
            if (dy > 0) pushRect(ex, ey, ex + 1, ey + 0.2f);
            else pushRect(ex, ey + 0.8f, ex + 1, ey + 1);
        }
    }

    private void pushRect(float x0, float y0, float x1, float y1) {
        float qx = clamp(px, x0, x1), qy = clamp(py, y0, y1);
        float dx = px - qx, dy = py - qy;
        float d2 = dx * dx + dy * dy;
        if (d2 >= R * R) return;
        if (d2 < 1e-12f) {
            float l = px - x0, r = x1 - px, u = py - y0, dn = y1 - py;
            float m = Math.min(Math.min(l, r), Math.min(u, dn));
            if (m == l) px = x0 - R;
            else if (m == r) px = x1 + R;
            else if (m == u) py = y0 - R;
            else py = y1 + R;
            return;
        }
        float d = (float) Math.sqrt(d2);
        px = qx + dx / d * R;
        py = qy + dy / d * R;
        // lose the velocity going into the wall
        float nx = dx / d, ny = dy / d, vn = vx * nx + vy * ny;
        if (vn < 0) {
            vx -= nx * vn;
            vy -= ny * vn;
        }
    }

    // ---------------------------------------------------------------- the creature

    private void setCreatureState(int s) {
        if (cs == s) return;
        cs = s;
        csTime = 0f;
    }

    private float muffleTo(float x, float y) {
        return maze.lineOfSight(px, py, x, y) ? 0f : 0.8f;
    }

    private int pathDist(float x, float y) {
        int ix = (int) x, iy = (int) y;
        if (distPlayer == null || ix < 0 || iy < 0 || ix >= maze.w || iy >= maze.h) return -1;
        return distPlayer[iy * maze.w + ix];
    }

    private void updateCreature(float dt) {
        csTime += dt;
        calmT -= dt;
        int ptx = (int) px, pty = (int) py;
        repathT -= dt;
        if (repathT <= 0f || distPlayer == null) {
            repathT = 0.25f;
            distPlayer = maze.bfs(ptx, pty, distPlayer);
        }
        float dx = px - cx, dy = py - cy;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        int pd = pathDist(cx, cy);

        if (cs == C_DORMANT) {
            cTimer -= dt;
            animState = CreaturePose.IDLE;
            cMoving = false;
            if (cTimer <= 0f) {
                setCreatureState(C_WANDER);
                pickWanderTarget();
                snd.playAt(Sound.HOWL, 0.55f, cx, cy, muffleTo(cx, cy));
            }
            cAnim += dt;
            return;
        }

        // ---- perception
        boolean los = d < 14f && maze.lineOfSight(cx, cy, px, py);
        // your light is what it sees first; it sees much farther if the beam is on it
        float range = light ? 8.5f : 2.6f;
        if (light) {
            float toC = (float) Math.atan2(cy - py, cx - px);
            if (Math.abs(wrap(toC - beamYaw)) < 0.45f) range = 12f;
        }
        float facing = Math.abs(wrap((float) Math.atan2(dy, dx) - cyaw));
        cSees = los && d < range && (facing < 1.35f || d < 1.6f);
        boolean hears = pd >= 0 && pd <= noise;
        sinceSeen = cSees ? 0f : sinceSeen + dt;

        switch (cs) {
            case C_WANDER:
            case C_ALERT:
            case C_SEARCH:
                if (cSees) {
                    setCreatureState(C_STARE);
                    // the second time it catches sight of you, it does not wait as long
                    cTimer = time - lastStareEnd < 10f ? 0.3f : 0.7f + rnd.nextFloat() * 0.7f - Math.min(0.4f, level * 0.05f);
                    tgtX = ptx;
                    tgtY = pty;
                    snd.playAt(Sound.CLICKS, 0.9f, cx, cy, 0f);
                    scareFear = Math.max(scareFear, 0.6f);
                } else if (hears && cs != C_SEARCH) {
                    setCreatureState(C_ALERT);
                    tgtX = ptx;
                    tgtY = pty;
                } else if (cs == C_SEARCH && csTime > cTimer) {
                    setCreatureState(C_WANDER);
                    pickWanderTarget();
                } else if (hears && cs == C_SEARCH) {
                    setCreatureState(C_ALERT);
                    tgtX = ptx;
                    tgtY = pty;
                }
                break;
            case C_STARE:
                tgtX = ptx;
                tgtY = pty;
                if (csTime > cTimer || d < 2.2f) {
                    lastStareEnd = time;
                    setCreatureState(C_HUNT);
                    lostT = 4f;
                    snd.playAt(Sound.SHRIEK, 1f, cx, cy, los ? 0f : 0.6f);
                    snd.play(Sound.STINGER, 0.55f);
                    hap.buzz(120, 200);
                    scareFear = 1f;
                    shake = Math.max(shake, 0.35f);
                } else if (!los && csTime > 0.4f) {
                    lastStareEnd = time;
                    setCreatureState(C_ALERT);
                }
                break;
            case C_HUNT:
                // it follows the sound of you only while the sight of you is fresh
                if (cSees || (hears && sinceSeen < 3.5f + Math.min(1.5f, level * 0.25f))) {
                    tgtX = ptx;
                    tgtY = pty;
                    lostT = cSees ? 4f : 2.5f;
                }
                if ((int) cx == tgtX && (int) cy == tgtY && !cSees) {
                    lostT -= dt;
                    if (lostT <= 0f) {
                        setCreatureState(C_SEARCH);
                        cTimer = 3f + rnd.nextFloat() * 3f;
                        calmT = Math.max(14f, 34f - level * 2f);
                    }
                }
                break;
        }
        if (cs == C_ALERT && (int) cx == tgtX && (int) cy == tgtY) {
            setCreatureState(C_SEARCH);
            cTimer = 2.5f + rnd.nextFloat() * 2f;
        }
        if (cs == C_WANDER && (int) cx == tgtX && (int) cy == tgtY) {
            if (rnd.nextFloat() < 0.3f) {
                setCreatureState(C_SEARCH);
                cTimer = 2f + rnd.nextFloat() * 3f;
            } else pickWanderTarget();
        }

        // ---- movement
        float speed;
        switch (cs) {
            case C_WANDER: speed = 0.5f + 0.03f * level; break;
            case C_ALERT: speed = 0.72f + 0.03f * level; break;
            case C_HUNT: speed = Math.min(1.25f + 0.07f * level, 1.75f); break;
            default: speed = 0f;
        }
        boolean shrieking = cs == C_HUNT && csTime < SHRIEK_TIME;
        if (shrieking) speed = 0f; // it screams first, then comes
        float step = speed * dt;
        float ox = cx, oy = cy;
        if (step > 0f) {
            // the last stretch is a straight lunge, but only down the same corridor: across a corner
            // it would flip between lunging and path-following and stand still
            boolean sameLine = (int) cx == ptx || (int) cy == pty;
            if (cs == C_HUNT && cSees && d < 1.8f && sameLine) {
                cx += dx / d * Math.min(step, d);
                cy += dy / d * Math.min(step, d);
            } else moveAlongPath(step);
        }
        float moved = (float) Math.hypot(cx - ox, cy - oy);
        cMoving = moved > 1e-5f;
        cSpeedNow = dt > 0 ? moved / dt : 0f;

        // ---- facing
        float want;
        if (cs == C_STARE || (cs == C_HUNT && cSees)) want = (float) Math.atan2(dy, dx);
        else if (cMoving) want = (float) Math.atan2(cy - oy, cx - ox);
        else if (cs == C_SEARCH) want = cyaw + (float) Math.sin(csTime * 0.9f) * 0.02f;
        else want = cyaw;
        float turn = (cs == C_HUNT ? 9f : 4.5f) * dt;
        cyaw += clamp(wrap(want - cyaw), -turn, turn);

        // ---- animation
        if (cs == C_STARE || shrieking) {
            if (animState != CreaturePose.STARE) cAnim = 0f;
            animState = CreaturePose.STARE;
            cAnim += dt;
        } else if (cMoving && cs == C_HUNT) {
            if (animState != CreaturePose.RUN) cAnim = 0f;
            animState = CreaturePose.RUN;
            cAnim += dt * clamp(cSpeedNow / CREATURE_RUN_NOMINAL, 0.6f, 1.3f);
        } else if (cMoving) {
            if (animState != CreaturePose.WALK) cAnim = 0f;
            animState = CreaturePose.WALK;
            cAnim += dt * clamp(cSpeedNow / CREATURE_WALK_NOMINAL, 0.6f, 1.5f);
        } else {
            animState = CreaturePose.IDLE;
            cAnim += dt;
        }

        // ---- its footsteps, and its voice
        cStepAcc += moved;
        float stride = cs == C_HUNT ? 0.6f : 0.35f;
        if (cStepAcc > stride) {
            cStepAcc = 0f;
            if (pd >= 0 && pd < 18) {
                float v = 1f - pd / 18f;
                snd.playAt(cs == C_HUNT ? Sound.C_RUN : Sound.C_STEP, 0.35f + 0.65f * v, cx, cy, los ? 0f : 0.7f);
                if (cs == C_HUNT && d < 6f) shake = Math.max(shake, 0.05f * (1f - d / 6f));
            }
        }
        vocalT -= dt;
        if (vocalT <= 0f) {
            if (cs == C_HUNT) {
                vocalT = 1.6f + rnd.nextFloat() * 1.6f;
                snd.playAt(Sound.GROWL, 0.85f, cx, cy, los ? 0f : 0.6f);
            } else if (pd >= 0 && pd < 11) {
                vocalT = 6f + rnd.nextFloat() * 7f;
                snd.playAt(rnd.nextFloat() < 0.7f ? Sound.CLICKS : Sound.BREATH, 0.7f, cx, cy, los ? 0f : 0.75f);
            } else vocalT = 3f;
        }
        // its joints crack each time it jerks (the same clock that drives the jerks in its pose)
        boolean jerking = CreaturePose.spasm(time) > 0f;
        if (jerking && !cJerk && pd >= 0 && pd < 12)
            snd.playAt(Sound.CRACK, 0.9f, cx, cy, los ? 0f : 0.65f);
        cJerk = jerking;

        // ---- the catch
        if (d < (cs == C_HUNT ? 0.45f : 0.34f)) caught();
    }

    private void moveAlongPath(float step) {
        int stx = (int) cx, sty = (int) cy;
        if (tgtX != distTargetX || tgtY != distTargetY || distTarget == null) {
            distTarget = maze.bfs(tgtX, tgtY, distTarget);
            distTargetX = tgtX;
            distTargetY = tgtY;
        }
        int here = distTarget[sty * maze.w + stx];
        int bx = stx, by = sty;
        if (here > 0) {
            for (int[] o : Level.DIRS) {
                int nx = stx + o[0], ny = sty + o[1];
                if (maze.solid(nx, ny)) continue;
                int v = distTarget[ny * maze.w + nx];
                if (v >= 0 && v < here) {
                    bx = nx;
                    by = ny;
                    break;
                }
            }
        }
        float wx = bx + 0.5f, wy = by + 0.5f;
        // keep to the middle of the corridor before turning a corner
        float ccx = stx + 0.5f, ccy = sty + 0.5f;
        if (bx != stx && Math.abs(cy - ccy) > 0.05f) {
            wx = ccx;
            wy = ccy;
        }
        if (by != sty && Math.abs(cx - ccx) > 0.05f) {
            wx = ccx;
            wy = ccy;
        }
        float mx = wx - cx, my = wy - cy;
        float ml = (float) Math.sqrt(mx * mx + my * my);
        if (ml > 1e-4f) {
            float s = Math.min(step, ml);
            cx += mx / ml * s;
            cy += my / ml * s;
        }
    }

    private void pickWanderTarget() {
        // it drifts towards you over time, except for a while after a chase
        boolean calm = calmT > 0f;
        boolean nearPlayer = !calm && rnd.nextFloat() < 0.25f + 0.04f * level;
        for (int tries = 0; tries < 200; tries++) {
            int x = 1 + rnd.nextInt(maze.w - 2), y = 1 + rnd.nextInt(maze.h - 2);
            if (maze.solid(x, y)) continue;
            if (distPlayer != null && tries < 150) {
                int v = distPlayer[y * maze.w + x];
                if (v < 0) continue;
                if (nearPlayer && v > 7) continue;
                if (calm && v < 9) continue;
            }
            tgtX = x;
            tgtY = y;
            return;
        }
    }

    private void caught() {
        state = CAUGHT;
        stateT = 0f;
        catches++;
        light = true;
        lunge = 0.001f;
        caughtYaw0 = pa;
        snd.clearVoices();
        snd.play(Sound.SCREAM, 1f);
        snd.play(Sound.STINGER, 0.8f);
        snd.staticVol = 1f;
        snd.staticX = cx;
        snd.staticY = cy;
        snd.heartVol = 0f;
        snd.tension = 0f;
        hap.buzz(900, 255);
        scare = S_NONE;
        phantomT = 0f;
        flashDim = 1f;
        forcedOff = 0f;
    }

    private void updateCaught(float dt) {
        // the view is wrenched round to face it
        float want = (float) Math.atan2(cy - py, cx - px);
        pa += wrap(want - pa) * Math.min(1f, dt * 14f);
        pitch += (0.05f - pitch) * Math.min(1f, dt * 10f);
        beamYaw = pa;
        beamPitch = pitch;
        lunge = Math.min(1f, stateT / 0.55f);
        lunge = lunge * lunge * (3 - 2 * lunge);
        float j = stateT < 0.9f ? 1f : 0f;
        shake = 0.45f * j;
        // the face has to be seen: a short red hit, light interference, then a burst at the cut
        staticAmt = stateT < 0.78f ? 0.22f + 0.18f * (float) Math.abs(Math.sin(stateT * 23f)) : j;
        redFlash = stateT < 0.1f ? 0.6f : stateT < 0.9f ? 0.1f + 0.08f * (float) Math.abs(Math.sin(stateT * 31f)) : 0f;
        flick = stateT > 0.6f && stateT < 0.9f && rnd.nextFloat() < 0.35f ? 0.15f : 1f;
        animState = CreaturePose.LUNGE;
        cAnim += dt;
        if (stateT > 0.95f) {
            // cut to black and silence
            fade = 1f;
            snd.clearVoices();
            snd.staticVol = 0f;
            snd.droneVol = 0f;
            snd.windVol = 0f;
            snd.breathVol = 0f;
            snd.humVol = 0f;
            shake = 0f;
            redFlash = 0f;
            staticAmt = 0f;
        }
        if (stateT > 2.4f) {
            state = DEAD;
            stateT = 0f;
            lunge = 0f;
            snd.droneVol = 0.45f;
            snd.windVol = 0.3f;
        }
    }

    // ---------------------------------------------------------------- the director

    private void updateDirector(float dt) {
        boolean chase = cs == C_HUNT || cs == C_STARE;
        scareT -= dt * (chase ? 0f : 1f);
        ambientT -= dt;

        // small ambient sounds that keep the place alive
        if (ambientT <= 0f) {
            ambientT = 5f + rnd.nextFloat() * 9f;
            float a = rnd.nextFloat() * 6.2832f, r = 2f + rnd.nextFloat() * 5f;
            float sx = px + (float) Math.cos(a) * r, sy = py + (float) Math.sin(a) * r;
            int type = rnd.nextFloat() < 0.55f ? Sound.DRIP : Sound.CREAK;
            snd.playAt(type, type == Sound.DRIP ? 0.5f : 0.45f, sx, sy, muffleTo(sx, sy));
        }

        // an active scare runs its course
        switch (scare) {
            case S_STEPS:
                runSteps(dt);
                break;
            case S_PHANTOM:
                runPhantom(dt);
                break;
            case S_BLACKOUT:
                scareTime -= dt;
                flashDim = 0.35f + (rnd.nextFloat() < 0.1f ? 0.4f : 0f);
                if (scareTime <= 0f) {
                    scare = S_NONE;
                    flashDim = 1f;
                    // when the lights come back, it is standing under one of them
                    if (rnd.nextFloat() < 0.5f) tryPhantomUnderLamp();
                }
                break;
            case S_WHISPERS:
                scareTime -= dt;
                if (scareTime <= 0f) scare = S_NONE;
                break;
        }

        // writings appear behind you; the director waits for you to see them
        for (float[] w : hauntWritings) {
            if (w[4] > 0f) continue;
            float wx = w[0] / Level.T, wy = w[1] / Level.T;
            float ddx = wx - px, ddy = wy - py;
            float dist = (float) Math.sqrt(ddx * ddx + ddy * ddy);
            if (dist > 6f) continue;
            float ang = Math.abs(wrap((float) Math.atan2(ddy, ddx) - pa));
            boolean faces = ddx * w[2] + ddy * w[3] < 0f;
            if (ang < 0.45f && faces && light && maze.lineOfSight(px, py, wx - w[2] * 0.05f, wy - w[3] * 0.05f)) {
                w[4] = 1f;
                snd.play(Sound.STINGER, 0.5f);
                scareFear = Math.max(scareFear, 0.7f);
                hap.buzz(60, 140);
            }
        }

        // a phantom was chosen: it appears the next time the player looks down a long corridor
        if (wantPhantomT > 0f) {
            wantPhantomT -= dt;
            if (scare == S_NONE && !chase && light && startPhantom()) wantPhantomT = 0f;
        }

        if (scare != S_NONE || chase || scareT > 0f || wantPhantomT > 0f || cs == C_DORMANT && levelTime < 25f) return;
        scareT = (16f + rnd.nextFloat() * 20f) * Math.max(0.55f, 1f - level * 0.06f);

        // pick something that fits the moment
        float wKnock = 1f, wWhisper = 0.9f, wSteps = 1f, wSlam = 0.6f, wHowl = 0.5f;
        float wMusic = musicBoxPlayed ? 0f : 0.6f;
        float wBlackout = time - lastBlackout > 60f && nearestLitLamp(9f) >= 0 ? 0.8f : 0f;
        float wPhantom = light && time - lastPhantom > 70f ? 1.3f : 0f;
        float wWriting = writings < 2 && time - lastWriting > 90f ? 0.9f : 0f;
        float wBurst = nearestLitLamp(5f) >= 0 ? 0.35f : 0f;
        float total = wKnock + wWhisper + wSteps + wSlam + wHowl + wMusic + wBlackout + wPhantom + wWriting + wBurst;
        float pick = rnd.nextFloat() * total;
        if ((pick -= wPhantom) < 0f) {
            if (!startPhantom()) wantPhantomT = 12f;
            return;
        }
        if ((pick -= wWriting) < 0f && startWriting()) return;
        if ((pick -= wBlackout) < 0f && startBlackout()) return;
        if ((pick -= wMusic) < 0f && startMusicBox()) return;
        if ((pick -= wBurst) < 0f && burstLamp()) return;
        if ((pick -= wSteps) < 0f) {
            startSteps();
            return;
        }
        if ((pick -= wHowl) < 0f && pathDist(cx, cy) > 8) {
            snd.playAt(Sound.HOWL, 0.6f, cx, cy, muffleTo(cx, cy));
            return;
        }
        if ((pick -= wSlam) < 0f) {
            float a = rnd.nextFloat() * 6.2832f, r = 5f + rnd.nextFloat() * 5f;
            snd.playAt(Sound.SLAM, 0.8f, px + (float) Math.cos(a) * r, py + (float) Math.sin(a) * r, 1f);
            return;
        }
        if ((pick -= wWhisper) < 0f) {
            startWhispers();
            return;
        }
        knock();
    }

    private void knock() {
        // from inside a wall right beside you
        int tx = (int) px, ty = (int) py;
        for (int k = 0; k < 8; k++) {
            int d = rnd.nextInt(4);
            if (maze.solid(tx + Level.DIRS[d][0], ty + Level.DIRS[d][1])) {
                float kx = tx + 0.5f + Level.DIRS[d][0] * 0.6f, ky = ty + 0.5f + Level.DIRS[d][1] * 0.6f;
                snd.playAt(Sound.KNOCK, 0.9f, kx, ky, 0.2f);
                scareFear = Math.max(scareFear, 0.35f);
                return;
            }
        }
        snd.playAt(Sound.THUMP, 0.8f, px - (float) Math.cos(pa) * 2f, py - (float) Math.sin(pa) * 2f, 0.6f);
    }

    private void startWhispers() {
        scare = S_WHISPERS;
        scareTime = 4f;
        // circling your head: one ear, then the other
        float side = rnd.nextBoolean() ? 1f : -1f;
        snd.play(Sound.WHISPER, 0.5f, 0.8f * side);
        snd.playAt(Sound.WHISPER, 0.45f, px - (float) Math.cos(pa) * 0.7f, py - (float) Math.sin(pa) * 0.7f, 0f);
        if (rnd.nextFloat() < 0.6f) say(whisperLine(), 2.8f);
        scareFear = Math.max(scareFear, 0.3f);
    }

    /** Hide and seek: warmer when you are close to something worth finding, colder when far away. */
    private String whisperLine() {
        int near = nearestGoal();
        if (near >= 0 && rnd.nextBoolean()) {
            if (near <= 6) return "warmer...";
            if (near >= 16) return "colder...";
        }
        return Story.WHISPERS[rnd.nextInt(Story.WHISPERS.length)];
    }

    /** Path distance (tiles) to the nearest key, the open door or the music box; -1 if none. */
    private int nearestGoal() {
        if (distPlayer == null) return -1;
        int best = -1;
        for (Item it : items) {
            if (!it.alive || it.type == RenderState.ITEM_BATTERY) continue;
            int v = distPlayer[(int) it.y * maze.w + (int) it.x];
            if (v >= 0 && (best < 0 || v < best)) best = v;
        }
        if (exitOpen) {
            int fx = maze.exitX + Level.DIRS[maze.exitDir][0], fy = maze.exitY + Level.DIRS[maze.exitDir][1];
            int v = distPlayer[fy * maze.w + fx];
            if (v >= 0 && (best < 0 || v < best)) best = v;
        }
        return best;
    }

    private void startSteps() {
        // something follows a few paces behind you, and stops when you stop
        scare = S_STEPS;
        stepsLeft = 5 + rnd.nextInt(4);
        stepsAcc = 0f;
        stepsX = px - (float) Math.cos(pa) * 2.4f;
        stepsY = py - (float) Math.sin(pa) * 2.4f;
        scareTime = 12f;
    }

    private void runSteps(float dt) {
        scareTime -= dt;
        // trail the player at a fixed distance behind
        float bx = px - (float) Math.cos(pa) * 2.2f, by = py - (float) Math.sin(pa) * 2.2f;
        float ddx = bx - stepsX, ddy = by - stepsY, dl = (float) Math.sqrt(ddx * ddx + ddy * ddy);
        float sp = Math.min(dl, 1.2f * dt);
        if (dl > 1e-3f) {
            stepsX += ddx / dl * sp;
            stepsY += ddy / dl * sp;
        }
        stepsAcc += sp;
        if (stepsAcc > 0.4f && stepsLeft > 0) {
            stepsAcc = 0f;
            stepsLeft--;
            snd.playAt(Sound.C_STEP, 0.6f, stepsX, stepsY, 0.15f);
            if (stepsLeft == 0) {
                // the last one: a breath on your neck
                snd.playAt(Sound.BREATH, 0.8f, px - (float) Math.cos(pa) * 0.5f, py - (float) Math.sin(pa) * 0.5f, 0f);
                scareFear = Math.max(scareFear, 0.6f);
                hap.buzz(50, 100);
            }
        }
        if (stepsLeft <= 0 || scareTime <= 0f) scare = S_NONE;
    }

    /** Something stands at the end of the corridor you are looking down. */
    private boolean startPhantom() {
        // the corridor axis closest to the view direction
        int best = -1;
        float bestA = 0.35f;
        for (int d = 0; d < 4; d++) {
            float a = Math.abs(wrap((float) Math.atan2(Level.DIRS[d][1], Level.DIRS[d][0]) - pa));
            if (a < bestA) {
                bestA = a;
                best = d;
            }
        }
        if (best < 0) return false;
        int tx = (int) px, ty = (int) py, n = 0;
        while (n < 9 && !maze.solid(tx + Level.DIRS[best][0] * (n + 1), ty + Level.DIRS[best][1] * (n + 1))) n++;
        if (n < 4) return false;
        int at = Math.min(n, 4 + rnd.nextInt(3));
        float fx = tx + 0.5f + Level.DIRS[best][0] * at, fy = ty + 0.5f + Level.DIRS[best][1] * at;
        // not where the real one is
        if (Math.hypot(fx - cx, fy - cy) < 3f) return false;
        phantomX = fx;
        phantomY = fy;
        phantomYaw = (float) Math.atan2(py - fy, px - fx);
        phantomT = 0f;
        phantomSeen = false;
        phantomVanish = 0f;
        scare = S_PHANTOM;
        lastPhantom = time;
        return true;
    }

    private void tryPhantomUnderLamp() {
        int li = nearestLitLamp(7f);
        if (li < 0) return;
        Level.Lamp l = lvl.lamps.get(li);
        float lx = l.x / Level.T + l.nx * 0.18f, ly = l.z / Level.T + l.nz * 0.18f;
        if (Math.hypot(lx - px, ly - py) < 2.5f || !maze.lineOfSight(px, py, lx, ly)) return;
        phantomX = lx;
        phantomY = ly;
        phantomYaw = (float) Math.atan2(py - ly, px - lx);
        phantomT = 0f;
        phantomSeen = true; // seen the moment the lights return: short and sharp
        phantomVanish = 0.7f;
        scare = S_PHANTOM;
        snd.play(Sound.STINGER, 0.55f);
        scareFear = Math.max(scareFear, 0.8f);
        lastPhantom = time;
    }

    private void runPhantom(float dt) {
        phantomT += dt;
        float ddx = phantomX - px, ddy = phantomY - py;
        float dist = (float) Math.sqrt(ddx * ddx + ddy * ddy);
        float ang = Math.abs(wrap((float) Math.atan2(ddy, ddx) - pa));
        if (!phantomSeen && ang < 0.3f && dist < 9f && light && maze.lineOfSight(px, py, phantomX, phantomY)) {
            phantomSeen = true;
            phantomVanish = 0.8f + rnd.nextFloat() * 0.5f;
            snd.play(Sound.STINGER, 0.6f);
            snd.playAt(Sound.CLICKS, 0.6f, phantomX, phantomY, 0f);
            scareFear = Math.max(scareFear, 0.85f);
            hap.buzz(80, 160);
        }
        boolean gone = false;
        if (phantomSeen) {
            phantomVanish -= dt;
            // the light stutters, and it is gone
            if (phantomVanish < 0.2f) forcedOff = Math.max(forcedOff, 0.22f);
            if (phantomVanish <= 0f) gone = true;
        } else if (phantomT > 6f || dist < 2.5f) {
            gone = true;
            if (dist < 2.5f) forcedOff = Math.max(forcedOff, 0.25f);
        }
        if (gone) scare = S_NONE;
    }

    private boolean startWriting() {
        // a wall behind you, one or two tiles back, that faces where you are
        float bx = -(float) Math.cos(pa), by = -(float) Math.sin(pa);
        int tx = (int) px, ty = (int) py;
        for (int back = 0; back <= 2; back++) {
            int sx = (int) Math.floor(px + bx * back), sy = (int) Math.floor(py + by * back);
            if (maze.solid(sx, sy)) continue;
            for (int d = 0; d < 4; d++) {
                if (!lvl.isWallFace(sx, sy, d)) continue;
                // the face must point back towards the player, and be behind them
                float fcx = sx + 0.5f + Level.DIRS[d][0] * 0.5f, fcy = sy + 0.5f + Level.DIRS[d][1] * 0.5f;
                float ang = Math.abs(wrap((float) Math.atan2(fcy - py, fcx - px) - pa));
                if (ang < 1.9f) continue;
                if (sx == tx && sy == ty && back > 0) continue;
                if (!maze.lineOfSight(px, py, fcx - Level.DIRS[d][0] * 0.05f, fcy - Level.DIRS[d][1] * 0.05f)) continue;
                int variant = writings == 0 ? Level.HAUNT_WRITING_A : Level.HAUNT_WRITING_B;
                if (!lvl.addWriting(sx, sy, d, variant, rnd)) continue;
                Level.Decal dc = lvl.decals.get(lvl.decals.size() - 1);
                hauntWritings.add(new float[]{dc.x, dc.z, dc.nx, dc.nz, 0f});
                writings++;
                lastWriting = time;
                snd.playAt(Sound.CREAK, 0.5f, fcx, fcy, 0f);
                snd.playAt(Sound.WHISPER, 0.35f, fcx, fcy, 0f);
                return true;
            }
        }
        return false;
    }

    private boolean startBlackout() {
        int li = nearestLitLamp(9f);
        if (li < 0) return false;
        Level.Lamp near = lvl.lamps.get(li);
        snd.playAt(Sound.SPARK, 0.5f, near.x / Level.T, near.z / Level.T, muffleTo(near.x / Level.T, near.z / Level.T));
        float dur = 4f + rnd.nextFloat() * 1.5f;
        for (Level.Lamp l : lvl.lamps) {
            if (l.type == Level.LAMP_DEAD) continue;
            float lx = l.x / Level.T, ly = l.z / Level.T;
            if (Math.hypot(lx - px, ly - py) < 10f) l.blackout = dur + rnd.nextFloat() * 0.3f;
        }
        snd.playAt(Sound.THUMP, 0.7f, px + 4f, py - 3f, 1f);
        scare = S_BLACKOUT;
        scareTime = dur + 0.4f;
        lastBlackout = time;
        scareFear = Math.max(scareFear, 0.45f);
        return true;
    }

    private boolean startMusicBox() {
        if (distPlayer == null) return false;
        for (int tries = 0; tries < 80; tries++) {
            int x = 1 + rnd.nextInt(maze.w - 2), y = 1 + rnd.nextInt(maze.h - 2);
            if (maze.solid(x, y)) continue;
            int v = distPlayer[y * maze.w + x];
            if (v < 5 || v > 10) continue;
            snd.playAt(Sound.MUSICBOX, 0.6f, x + 0.5f, y + 0.5f, muffleTo(x + 0.5f, y + 0.5f));
            musicBoxPlayed = true;
            return true;
        }
        return false;
    }

    private boolean burstLamp() {
        int li = nearestLitLamp(5f);
        if (li < 0) return false;
        Level.Lamp l = lvl.lamps.get(li);
        l.type = Level.LAMP_DEAD;
        snd.playAt(Sound.SPARK, 0.9f, l.x / Level.T, l.z / Level.T, 0f);
        scareFear = Math.max(scareFear, 0.4f);
        return true;
    }

    private int nearestLitLamp(float within) {
        int best = -1;
        float bd = within;
        for (int i = 0; i < lvl.lamps.size(); i++) {
            Level.Lamp l = lvl.lamps.get(i);
            if (l.type == Level.LAMP_DEAD || l.blackout > 0f) continue;
            float d = (float) Math.hypot(l.x / Level.T - px, l.z / Level.T - py);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- lamps

    private static float hash(int n) {
        n = (n << 13) ^ n;
        n = n * (n * n * 15731 + 789221) + 1376312589;
        return (n & 0x7fffffff) / (float) 0x7fffffff;
    }

    private void updateLamps(float dt) {
        float nearHum = 0f, humX = 0f, humY = 0f;
        boolean creatureActive = state == PLAY && cs != C_DORMANT;
        for (int i = 0; i < lvl.lamps.size(); i++) {
            Level.Lamp l = lvl.lamps.get(i);
            float v;
            int sd = (int) (l.seed * 1000f);
            if (l.type == Level.LAMP_DEAD) v = 0f;
            else if (l.type == Level.LAMP_STEADY) v = 0.97f + 0.03f * hash((int) (time * 50f) + sd);
            else {
                float u = time * 9f + l.seed;
                int k = (int) u;
                v = hash(k + sd) < 0.2f ? 0.06f : 1f;
                // now and then it strobes, or browns out for a while
                if (hash((int) (time * 0.45f + l.seed) * 7 + sd) < 0.25f) v *= hash((int) (time * 28f) + sd) < 0.5f ? 0.08f : 1f;
                if (hash((int) (time * 0.2f + l.seed * 3f) + sd * 3) < 0.15f) v *= 0.35f;
                v *= 0.88f + 0.12f * hash(k * 31 + sd);
            }
            if (l.blackout > 0f) {
                l.blackout -= dt;
                // it sputters back
                v *= l.blackout < 0.6f ? (hash((int) (time * 30f) + sd) < 0.5f ? 0.5f : 0f) : 0f;
            }
            if (creatureActive && v > 0f) {
                float d = (float) Math.hypot(l.x / Level.T - cx, l.z / Level.T - cy);
                if (d < 3.5f && hash((int) (time * 22f) + sd) < 0.6f * (1f - d / 3.5f)) v *= 0.05f;
            }
            l.intensity = v;
            if (v > 0.05f) {
                float d = (float) Math.hypot(l.x / Level.T - px, l.z / Level.T - py);
                float h = v / (1f + d * d * 0.6f);
                if (h > nearHum) {
                    nearHum = h;
                    humX = l.x / Level.T;
                    humY = l.z / Level.T;
                }
            }
        }
        snd.humVol = nearHum;
        snd.humX = humX;
        snd.humY = humY;
    }

    // ---------------------------------------------------------------- mood

    private void updateMood(float dt, boolean sprinting) {
        int pd = pathDist(cx, cy);
        float d = (float) Math.hypot(cx - px, cy - py);
        float near = cs == C_DORMANT || pd < 0 ? 0f : Math.max(0f, 1f - pd / 14f);
        float hunt = cs == C_HUNT ? 0.55f + 0.45f * near : cs == C_STARE ? 0.7f : 0f;
        scareFear = Math.max(0f, scareFear - dt * 0.12f);
        float target = Math.min(1f, Math.max(Math.max(near * near * 1.1f, hunt), scareFear));
        fear += (target - fear) * Math.min(1f, dt * (target > fear ? 3f : 0.6f));
        float st = cs == C_DORMANT ? 0f : Math.max(0f, 1f - d / 6f);
        staticAmt = st * st;

        // flashlight: low battery, interference when it is close, scripted stutters
        flick = 1f;
        if (dipT > 0f) {
            dipT -= dt;
            flick = dipLevel;
        } else {
            float rate = 0f; // dips per second
            if (battery < 0.2f) rate += (0.2f - battery) * 10f;
            if (cs != C_DORMANT && d < 6f) rate += 1.8f * (1f - d / 6f);
            boolean showIt = cs == C_STARE && csTime < 0.7f || cs == C_HUNT && csTime < SHRIEK_TIME + 0.15f;
            if (showIt) rate = 0f;
            if (rnd.nextFloat() < rate * dt) {
                dipT = 0.04f + rnd.nextFloat() * 0.16f;
                dipLevel = rnd.nextFloat() * 0.35f;
            }
        }
        if (forcedOff > 0f) {
            forcedOff -= dt;
            flick = 0f;
        }
        shake = Math.max(0f, shake - dt * 1.5f);

        snd.listener(px, py, pa);
        snd.droneVol = (finaleLevel ? 0.32f : 0.6f) + 0.4f * fear;
        snd.tension = fear;
        snd.heartBpm = 62f + 105f * fear + (sprinting ? 18f : 0f);
        snd.heartVol = 0.1f + 0.85f * fear;
        snd.staticVol = staticAmt;
        snd.staticX = cx;
        snd.staticY = cy;
        snd.breathVol = (1f - stamina) * 0.9f + fear * 0.35f;
        snd.breathRate = 0.28f + 0.5f * (1f - stamina) + 0.35f * fear;
        snd.windVol = finaleLevel ? 0.3f : 0.45f;
        if (fear > 0.75f && ((int) (time * snd.heartBpm / 60f)) != ((int) ((time - dt) * snd.heartBpm / 60f)))
            hap.buzz(30, (int) (50 + 150 * fear));
    }

    // ================================================================ the last chapter

    /** Someone winds the box at the bottom of the maze, over and over, and it plays until it runs down. */
    private void updateBoxMusic(float dt) {
        beaconT -= dt;
        if (beaconT <= 0f) {
            beaconT = 0.2f;
            updateBeacon();
        }
        boxCycleT -= dt;
        if (boxCycleT <= 0f) {
            boxCycleT = 17.5f;
            snd.playBeacon(Sound.WIND, 0.8f);
            boxPlayIn = 1.6f;
        }
        if (boxPlayIn > 0f) {
            boxPlayIn -= dt;
            if (boxPlayIn <= 0f) {
                snd.playBeacon(Sound.MUSICBOX, 1f);
                boxMusicT = 0f;
            }
        }
        spinBird(dt);
    }

    /** The little bird on the box turns while the tune plays, slowing as the spring runs down. */
    private void spinBird(float dt) {
        boxMusicT += dt;
        if (boxMusicT < 11.8f) boxSpin += dt * 2.4f * (1f - boxMusicT / 14f);
    }

    /**
     * Where the music box is heard from: straight from the box when you can see it, otherwise
     * from as far along the path to it as you can see, as loud as the length of that path allows.
     * Sound goes round the corners of the maze, so following it leads you there.
     */
    private void updateBeacon() {
        float sx = boxX, sy = boxY, path, muffle;
        boolean direct = maze.lineOfSight(px, py, boxX, boxY);
        int w = maze.w;
        int pd = distPlayer == null ? -1 : distPlayer[(int) boxY * w + (int) boxX];
        if (direct || pd < 0) {
            path = (float) Math.hypot(boxX - px, boxY - py);
            muffle = direct ? 0f : 0.8f;
        } else {
            int x = (int) boxX, y = (int) boxY;
            for (int guard = 0; guard < w * maze.h; guard++) {
                int here = distPlayer[y * w + x];
                if (here <= 1) break;
                int nx = x, ny = y;
                for (int[] o : Level.DIRS) {
                    int ax = x + o[0], ay = y + o[1];
                    if (maze.solid(ax, ay)) continue;
                    int v = distPlayer[ay * w + ax];
                    if (v >= 0 && v < here) {
                        nx = ax;
                        ny = ay;
                        break;
                    }
                }
                if (nx == x && ny == y) break;
                x = nx;
                y = ny;
                if (maze.lineOfSight(px, py, x + 0.5f, y + 0.5f)) break;
            }
            sx = x + 0.5f;
            sy = y + 0.5f;
            path = pd;
            muffle = 0.35f;
        }
        float los = (float) Math.hypot(sx - px, sy - py);
        // it falls off with the length of the path, and more gently than other sounds: it carries
        float want = 1f / (float) Math.sqrt(1f + 0.05f * path * path);
        float have = 1f / (float) Math.sqrt(1f + 0.28f * los * los);
        snd.beaconX = sx;
        snd.beaconY = sy;
        snd.beaconMuffle = muffle;
        snd.beaconGain = Math.min(4f, want / have);
    }

    /** At the box: on your knees, the light on it. */
    private void startFinale() {
        state = FINALE;
        stateT = 0f;
        finalePhase = F_KNEEL;
        finaleT = 0f;
        finaleBoxT = -1f;
        fBoxGame = 0f;
        snd.clearVoices();
        snd.boxResolve = false;
        snd.beaconX = boxX;
        snd.beaconY = boxY;
        snd.beaconMuffle = 0f;
        snd.beaconGain = 1f;
        boxMusicT = 99f;
        light = true;
        battery = Math.max(battery, 0.5f);
        vx = vy = 0f;
        scare = S_NONE;
        forcedOff = 0f;
        flashDim = 1f;
        dipT = 0f;
        phantomVanish = 0f;
        msgT = 0f;
        lunge = 0f;
        gentleLunge = false;
        fShowC = false;
        fLookAt = true;
        fEyeGlow = 0.7f;
        fCue = 0;
        int edx = Level.DIRS[maze.exitDir][0], edy = Level.DIRS[maze.exitDir][1];
        kneelFromX = px;
        kneelFromY = py;
        kneelX = boxX + edx * 0.4f;
        kneelY = boxY + edy * 0.4f;
        hap.buzz(40, 80);
    }

    private void updateFinale(float dt, Input in) {
        finaleT += dt;
        fade = Math.max(0f, fade - dt * 0.6f);
        flick = 1f;
        // no walking now: only looking
        if (finalePhase != F_LOST || finaleT < 2.6f) {
            pa += in.dyaw;
            pitch = clamp(pitch + in.dpitch, -0.95f, 0.6f);
        }
        float k = smooth(0f, 1.6f, stateT);
        px = kneelFromX + (kneelX - kneelFromX) * k;
        py = kneelFromY + (kneelY - kneelFromY) * k;
        eyeY += (1.08f - eyeY) * Math.min(1f, dt * 2.2f);
        bobAmt *= Math.max(0f, 1f - dt * 5f);
        light = true;
        battery = Math.max(battery, 0.5f);
        shake = Math.max(0f, shake - dt * 1.5f);
        staticAmt = 0f;

        switch (finalePhase) {
            case F_KNEEL:
                if (stateT < 2f) {
                    // the eyes go down to it
                    float want = (float) Math.atan2(boxY - kneelY, boxX - kneelX), a = Math.min(1f, dt * 3f);
                    pa += wrap(want - pa) * a;
                    pitch += (-0.82f - pitch) * a;
                }
                fear += (0.25f - fear) * Math.min(1f, dt);
                if (finaleT > 1.4f && in.tapCount > 0) {
                    finalePhase = F_WIND;
                    finaleT = 0f;
                    snd.playAt(Sound.WIND, 0.9f, boxX, boxY, 0f);
                    hap.buzz(30, 60);
                    placeSeeker();
                }
                break;
            case F_WIND:
                if (finaleT > 1.5f) {
                    finalePhase = F_SEEK;
                    finaleT = 0f;
                    fBoxGame = 0f;
                    finaleBoxT = 0f;
                    snd.boxResolve = false;
                    snd.playAt(Sound.BOX_FULL, 0.9f, boxX, boxY, 0f);
                    boxMusicT = 0f;
                    fShowC = true;
                }
                break;
            case F_SEEK:
                seek(dt);
                break;
            case F_FOUND:
                foundHer(dt);
                break;
            case F_LOST:
                lostHer(dt);
                break;
        }
        if (state != FINALE) return;
        spinBird(dt);
        beamYaw += wrap(pa - beamYaw) * Math.min(1f, dt * 11f);
        beamPitch += (pitch - beamPitch) * Math.min(1f, dt * 11f);
        updateLamps(dt);
        snd.listener(px, py, pa);
        boolean tense = finalePhase == F_SEEK || finalePhase == F_LOST;
        snd.droneVol = 0.25f + 0.3f * fear;
        snd.windVol = 0.2f;
        snd.tension = tense ? 0.25f + 0.4f * fear : 0f;
        snd.heartVol = tense ? 0.2f + 0.5f * fear : 0.1f;
        snd.heartBpm = 64f + 70f * fear;
        snd.staticVol = 0f;
        snd.breathVol = 0.12f + 0.2f * fear;
        snd.breathRate = 0.25f + 0.3f * fear;
    }

    /**
     * She comes to stand behind you while you wind it: a few steps back the way you came, where you
     * could see her if you turned round (and not where you are looking now).
     */
    private void placeSeeker() {
        int kx = (int) kneelX, ky = (int) kneelY;
        int[] dk = maze.bfs(kx, ky, null);
        float bdx = boxX - kneelX, bdy = boxY - kneelY, bl = (float) Math.hypot(bdx, bdy);
        bdx /= bl;
        bdy /= bl;
        float vx0 = (float) Math.cos(pa), vy0 = (float) Math.sin(pa);
        float bestScore = -1e9f, bx = -1f, by = -1f;
        for (int y = 1; y < maze.h - 1; y++)
            for (int x = 1; x < maze.w - 1; x++) {
                int v = dk[y * maze.w + x];
                if (v < 1 || v > 3) continue;
                float tx = x + 0.5f, ty = y + 0.5f;
                float dx = tx - kneelX, dy = ty - kneelY, d = (float) Math.hypot(dx, dy);
                if (d < 0.85f || !maze.lineOfSight(kneelX, kneelY, tx, ty)) continue;
                float behind = -(dx * bdx + dy * bdy) / d;
                float inView = (dx * vx0 + dy * vy0) / d;
                float score = behind * 2f - Math.abs(d - 2.2f) - Math.max(0f, inView - 0.5f) * 3f;
                if (score > bestScore) {
                    bestScore = score;
                    bx = tx;
                    by = ty;
                }
            }
        if (bx < 0f) {
            // nowhere in sight: the nearest open way out of here
            bx = kneelX - bdx;
            by = kneelY - bdy;
            float bs = -9f;
            for (int[] o : Level.DIRS) {
                if (maze.solid(kx + o[0], ky + o[1])) continue;
                float sc = -(o[0] * bdx + o[1] * bdy);
                if (sc > bs) {
                    bs = sc;
                    bx = kx + o[0] + 0.5f;
                    by = ky + o[1] + 0.5f;
                }
            }
        }
        cx = bx;
        cy = by;
        cyaw = (float) Math.atan2(kneelY - cy, kneelX - cx);
        animState = CreaturePose.STARE;
        cAnim = 0f;
    }

    /** A step closer, while you aren't looking. */
    private void creep() {
        float dx = kneelX - cx, dy = kneelY - cy, d = (float) Math.hypot(dx, dy);
        float step = Math.min(0.4f, d - 1.25f);
        if (step > 0f) {
            cx += dx / d * step;
            cy += dy / d * step;
        }
        cyaw = (float) Math.atan2(kneelY - cy, kneelX - cx);
        snd.playAt(Sound.C_STEP, 0.8f, cx, cy, 0f);
    }

    private void advanceBox(float dt) {
        fBoxGame += dt;
        // the audio's own clock wins if it runs ahead (the decision has to come before the note)
        finaleBoxT = Math.max(fBoxGame, snd.boxT);
    }

    /** The box is playing and she is behind you, counting. Turn round and look at her before it runs down. */
    private void seek(float dt) {
        advanceBox(dt);
        float bt = finaleBoxT;
        cAnim += dt;
        animState = CreaturePose.STARE;
        if (fCue == 0 && bt > 2.5f) {
            fCue = 1;
            snd.playAt(Sound.BREATH, 0.7f, cx, cy, 0f);
        }
        if (fCue == 1 && bt > 4.5f) {
            fCue = 2;
            creep();
        }
        if (fCue == 2 && bt > 5.5f) {
            fCue = 3;
            snd.playAt(Sound.WHISPER, 0.5f, px + (cx - px) * 0.25f, py + (cy - py) * 0.25f, 0f);
        }
        if (fCue == 3 && bt > 7f) {
            fCue = 4;
            creep();
        }
        fear = 0.35f + 0.5f * Math.min(1f, bt / 9f);
        float dx = cx - px, dy = cy - py, d = (float) Math.hypot(dx, dy);
        float ang = Math.abs(wrap((float) Math.atan2(dy, dx) - pa));
        if (ang < 0.4f && pitch > -0.55f && d < 4f && maze.lineOfSight(px, py, cx, cy)) {
            // found you
            finalePhase = F_FOUND;
            finaleT = 0f;
            fFoundBox = bt;
            snd.boxResolve = true;
            hap.buzz(60, 70);
            return;
        }
        if (bt >= Sound.fullBoxEnd() - 0.3f) {
            finalePhase = F_LOST;
            finaleT = 0f;
            fCue = 10;
            snd.boxResolve = false;
        }
    }

    /** She sits down where she is. The box plays its last note. Then the light goes out. */
    private void foundHer(float dt) {
        advanceBox(dt);
        float t = finaleT;
        cAnim += dt;
        if (t > 1.2f) {
            animState = CreaturePose.REST;
            fLookAt = false;
        }
        fEyeGlow += ((t > 1.2f ? 0.2f : 0.55f) - fEyeGlow) * Math.min(1f, dt * 1.5f);
        if (t < 4.5f) {
            // watch her sit down
            float want = (float) Math.atan2(cy - py, cx - px);
            pa += wrap(want - pa) * Math.min(1f, dt * 1.2f);
            pitch += (-0.12f - pitch) * Math.min(1f, dt);
        }
        fear += (0.04f - fear) * Math.min(1f, dt * 0.5f);
        float endAt = Math.max(11.5f, 13.6f - fFoundBox);
        if (t > endAt) {
            float f = (t - endAt) / 2.5f;
            flashDim = Math.max(0f, 1f - f);
            fade = Math.max(fade, smooth(0.3f, 1f, f));
            if (f >= 1.3f) startEnding(Story.ENDING_FOUND);
        }
    }

    /** It runs down one note short. She sings the last note, and then her hands are very gentle. */
    private void lostHer(float dt) {
        advanceBox(dt);
        float t = finaleT;
        cAnim += dt;
        fear += (0.95f - fear) * Math.min(1f, dt * 0.8f);
        if (fCue == 10 && t > 1.9f) {
            fCue = 11;
            snd.playAt(Sound.HUM, 0.9f, cx, cy, 0f);
        }
        if (t > 2.6f) {
            // the view turns to her, slowly, and then it is held there
            float want = (float) Math.atan2(cy - py, cx - px);
            float a = Math.min(1f, dt * (t < 4f ? 2.2f : 5f));
            pa += wrap(want - pa) * a;
            pitch += (0.02f - pitch) * a;
        }
        if (t > 4f) {
            if (!gentleLunge) catches++;
            gentleLunge = true;
            float l = Math.min(1f, (t - 4f) / 2.6f);
            lunge = 0.86f * l * l * (3 - 2 * l);
            fLookAt = false;
        }
        if (fCue == 11 && t > 5.2f) {
            fCue = 12;
            snd.play(Sound.BREATH, 0.45f, 0f);
        }
        if (t > 5.6f) flick = rnd.nextFloat() < 0.3f ? 0.2f : 1f;
        if (t > 6.9f) {
            fade = 1f;
            if (fCue == 12) {
                fCue = 13;
                snd.clearVoices();
            }
        }
        if (t > 8.2f) startEnding(Story.ENDING_LOST);
    }

    // ---------------------------------------------------------------- the endings

    private void startEnding(int e) {
        ending = e;
        endingsFound |= e;
        lastEnding = e;
        state = ENDING;
        stateT = 0f;
        fade = 1f;
        lunge = 0f;
        gentleLunge = false;
        fShowC = false;
        flashDim = 1f;
        snd.boxResolve = false;
        startPage(Story.ENDINGS[e].length + 2, 1.6f);
    }

    /** The ending's lines, then its name, then what it cost. */
    private void updateEnding(float dt, Input in) {
        fade = 1f;
        snd.listener(px, py, pa);
        snd.droneVol = 0.3f;
        snd.windVol = 0.2f;
        snd.tension = 0f;
        snd.heartVol = 0f;
        snd.staticVol = 0f;
        snd.breathVol = 0f;
        snd.humVol = 0f;
        int n = Story.ENDINGS[ending].length, shown = pageLines;
        boolean done = updatePage(dt, 3.6f, in.tapCount > 0 && stateT > 1f);
        if (pageLines != shown) {
            if (pageLines == n) pageNext = 3.4f;          // the last line, then the title
            else if (pageLines == n + 1) pageNext = 1.6f; // the title, then the count
            if (shown < n && pageLines >= n) endingCue();
        }
        if (done) quitToTitle();
    }

    private void endingCue() {
        if (ending == Story.ENDING_FOUND) {
            // all the way to the end
            snd.boxResolve = true;
            snd.play(Sound.BOX_FULL, 0.45f, 0f);
        } else {
            // far above you
            snd.playAt(Sound.MUSICBOX, 0.9f, px + (float) Math.cos(pa) * 7f, py + (float) Math.sin(pa) * 7f, 1f);
            snd.play(Sound.STINGER, 0.5f);
        }
    }

    // ================================================================ render state

    private void fillRenderState() {
        RenderState r = rs;
        r.level = lvl;
        r.time = time;
        float T = Level.T;
        // camera: bob and sway while walking, shake when something big is near
        float bob = (float) Math.sin(bobPhase * 2f) * 0.028f * bobAmt;
        float sway = (float) Math.sin(bobPhase) * bobAmt;
        float sh = shake * shake;
        float shx = (float) (Math.sin(time * 37.0) * 0.6 + Math.sin(time * 23.0) * 0.4) * sh;
        float shy = (float) (Math.sin(time * 41.0) * 0.6 + Math.sin(time * 17.0) * 0.4) * sh;
        r.camX = px * T;
        r.camZ = py * T;
        r.camY = (state == FINALE ? eyeY : 1.62f) + bob + (exhausted && state == PLAY ? -0.05f : 0f);
        r.yaw = pa + shx * 0.05f;
        r.pitch = pitch + shy * 0.04f + (float) Math.cos(bobPhase * 2f) * 0.004f * bobAmt;
        r.roll = state == TITLE ? r.roll : sway * 0.007f + shx * 0.03f;
        float fovTarget = state == CAUGHT || gentleLunge ? 50f : (vx * vx + vy * vy > 2.6f ? 62f : 58f);
        r.fovY += (fovTarget - r.fovY) * 0.15f;

        // flashlight
        float bcurve = 0.35f + 0.65f * smooth(0f, 0.35f, battery);
        r.flashOn = light && battery > 0f || state == CAUGHT || state == TITLE || state == FINALE;
        r.flashPower = (state == TITLE ? 1f : state == CAUGHT ? 0.7f : bcurve) * flick * flashDim;
        float sway2 = (float) Math.sin(bobPhase * 0.5f) * 0.012f * bobAmt;
        r.beamYaw = beamYaw + sway2;
        r.beamPitch = beamPitch - Math.abs((float) Math.sin(bobPhase)) * 0.012f * bobAmt;

        // the creature
        boolean showC = state == TITLE || state == CAUGHT || (state == PLAY || state == PAUSED) && cs != C_DORMANT
                || state == FINALE && fShowC;
        r.creatureVisible = showC;
        r.creatureX = cx * T;
        r.creatureZ = cy * T;
        r.creatureYaw = cyaw;
        r.animState = animState;
        r.animTime = cAnim;
        // the scream at the start of a hunt throws the jaw open
        // (and slowed right down, it becomes something else)
        r.animSpeed = gentleLunge ? 0.3f : state == PLAY && cs == C_HUNT && csTime < SHRIEK_TIME ? 4f : 1f;
        boolean resting = animState == CreaturePose.REST;
        r.eyeGlow = state == FINALE ? fEyeGlow : state == TITLE ? (resting ? 0.2f : 0.5f)
                : cs == C_HUNT ? 1f : cs == C_STARE ? 0.7f : 0.15f;
        r.creatureLookAt = !resting && (state == FINALE ? fLookAt
                : state == TITLE || cs == C_STARE || cs == C_HUNT && cSees || cs == C_SEARCH);
        r.lunge = state == CAUGHT || state == FINALE && gentleLunge ? Math.max(0.001f, lunge) : 0f;

        // the apparition
        r.phantomVisible = scare == S_PHANTOM && flick > 0.05f && (state == PLAY || state == PAUSED);
        r.phantomX = phantomX * T;
        r.phantomZ = phantomY * T;
        r.phantomYaw = phantomYaw;
        r.phantomTime = Math.min(phantomT, 2f);

        // pickups
        int n = 0;
        if (state != TITLE)
            for (Item it : items) {
                if (!it.alive || n >= RenderState.MAX_ITEMS) continue;
                r.itemX[n] = it.x * T;
                r.itemZ[n] = it.y * T;
                r.itemType[n] = it.type;
                n++;
            }
        r.itemCount = n;
        r.boxYaw = boxYaw;
        r.boxSpin = boxSpin;

        r.doorOpen = doorOpen;
        r.exitUnlocked = exitOpen;
        r.fear = state == CAUGHT ? 1f : fear;
        r.staticAmt = state == CAUGHT ? staticAmt : staticAmt * 0.9f;
        r.fade = fade;
        r.redFlash = redFlash;
        redFlash = Math.max(0f, redFlash - frameDt * 3f);
    }

    // ================================================================ helpers

    private static float clamp(float x, float a, float b) {
        return x < a ? a : x > b ? b : x;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = clamp((x - e0) / (e1 - e0), 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    private static float wrap(float a) {
        while (a > Math.PI) a -= (float) (2 * Math.PI);
        while (a < -Math.PI) a += (float) (2 * Math.PI);
        return a;
    }
}
