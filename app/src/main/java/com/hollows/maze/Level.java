package com.hollows.maze;

import java.util.ArrayList;
import java.util.Random;

/**
 * Everything placed in a level besides the maze itself: wall lamps, decals (blood writing,
 * handprints, claw marks...), and pipe runs. Pure data, no GL; the renderer builds meshes from it.
 * World units are metres: a tile is {@link #T} wide, walls are {@link #WH} tall, x = east,
 * y = up, z = south (map y).
 */
public final class Level {
    public static final float T = 2f;
    public static final float WH = 2.7f;
    public static final int MAX_LAMPS = 14;

    public static final int LAMP_DEAD = 0, LAMP_FLICKER = 1, LAMP_STEADY = 2;

    public static final class Lamp {
        public float x, y, z, nx, nz; // bulb position and wall normal
        public int type;
        public float seed;
        public float intensity; // updated each frame by the game
        public float blackout;  // >0 while a scare has killed it
    }

    // decal kinds; the atlas rectangles live in DecalAtlas
    public static final int D_WRITING = 0, D_HAND = 1, D_HAND2 = 2, D_SMEAR = 3, D_TALLY = 4, D_CLAW = 5,
            D_POOL = 6, D_SPLATTER = 7, D_DRAWING = 8, D_FOOTPRINTS = 9;

    public static final String[] WRITINGS = {
            "IT SEES YOUR LIGHT", "DON'T RUN", "NO WAY OUT", "IT WAS HERE FIRST",
            "HELP ME", "WHY DID YOU COME BACK", "TURN AROUND", "IT'S BEHIND YOU",
    };
    public static final int HAUNT_WRITING_A = 6, HAUNT_WRITING_B = 7;

    public static final class Decal {
        public int kind, variant;
        public float x, y, z;     // centre
        public float nx, ny, nz;  // surface normal
        public float w, h;        // size in metres
        public float rot;         // rotation for floor decals
    }

    /** One wall face that carries a pipe near the ceiling. */
    public static final class Pipe {
        public int tx, ty, dir;  // floor tile and direction of the wall (0=+x 1=-x 2=+y 3=-y)
        public float radius;
        public boolean capStart, capEnd;
    }

    public final Maze maze;
    public final ArrayList<Lamp> lamps = new ArrayList<>();
    public final ArrayList<Decal> decals = new ArrayList<>();
    public final ArrayList<Pipe> pipes = new ArrayList<>();
    /** Bumped whenever decals change, so the renderer knows to rebuild them. */
    public int decalVersion;
    /** The words painted on this level's walls (eight, indexed by a writing decal's variant). */
    public final String[] writings;
    /** How long the handprints on the walls are, in metres. */
    private final float handSize;

    public static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    public Level(Maze m, Random r) {
        this(m, r, WRITINGS, 0.24f);
    }

    public Level(Maze m, Random r, String[] writings, float handSize) {
        maze = m;
        this.writings = writings;
        this.handSize = handSize;
        placeLamps(r);
        placeDecals(r);
        placePipes(r);
    }

    /** True if the face of floor tile (x,y) in direction d is a plain wall (not open, not the door). */
    public boolean isWallFace(int x, int y, int d) {
        int nx = x + DIRS[d][0], ny = y + DIRS[d][1];
        if (!maze.solid(nx, ny)) return false;
        return !(nx == maze.exitX && ny == maze.exitY);
    }

    /** World-space centre of the wall face of floor tile (x,y) in direction d, at height y. */
    private static float[] faceCentre(int x, int y, int d, float height) {
        float cx = (x + 0.5f) * T + DIRS[d][0] * T * 0.5f;
        float cz = (y + 0.5f) * T + DIRS[d][1] * T * 0.5f;
        return new float[]{cx, height, cz, -DIRS[d][0], -DIRS[d][1]};
    }

    private void placeLamps(Random r) {
        Maze m = maze;
        ArrayList<int[]> faces = new ArrayList<>();
        for (int y = 1; y < m.h - 1; y++)
            for (int x = 1; x < m.w - 1; x++) {
                if (m.solid(x, y)) continue;
                for (int d = 0; d < 4; d++) if (isWallFace(x, y, d)) faces.add(new int[]{x, y, d});
            }
        for (int i = faces.size() - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int[] t = faces.get(i);
            faces.set(i, faces.get(j));
            faces.set(j, t);
        }
        ArrayList<int[]> used = new ArrayList<>();
        int working = 0;
        for (int[] f : faces) {
            if (lamps.size() >= MAX_LAMPS) break;
            if (f[0] <= 2 && f[1] <= 2) continue; // not right at the start
            boolean near = false;
            for (int[] u : used) if (Math.abs(u[0] - f[0]) + Math.abs(u[1] - f[1]) < 6) { near = true; break; }
            if (near) continue;
            used.add(f);
            float[] c = faceCentre(f[0], f[1], f[2], 2.12f);
            Lamp l = new Lamp();
            l.nx = c[3];
            l.nz = c[4];
            l.x = c[0] + l.nx * 0.16f;
            l.y = c[1];
            l.z = c[2] + l.nz * 0.16f;
            float p = r.nextFloat();
            l.type = p < 0.45f ? LAMP_DEAD : p < 0.8f ? LAMP_FLICKER : LAMP_STEADY;
            if (l.type != LAMP_DEAD) working++;
            l.seed = r.nextFloat() * 100f;
            lamps.add(l);
        }
        if (working == 0 && !lamps.isEmpty()) lamps.get(0).type = LAMP_FLICKER;
    }

    private Decal wallDecal(int x, int y, int d, float height, int kind, int variant, float w, float h, Random r) {
        float[] c = faceCentre(x, y, d, height);
        Decal dc = new Decal();
        dc.kind = kind;
        dc.variant = variant;
        // slide along the wall a bit so things are not always centred
        float along = (r.nextFloat() - 0.5f) * Math.max(0f, T - w - 0.2f);
        float tx = -c[4], tz = c[3]; // tangent = up x normal
        dc.x = c[0] + c[3] * 0.012f + tx * along;
        dc.y = c[1];
        dc.z = c[2] + c[4] * 0.012f + tz * along;
        dc.nx = c[3];
        dc.ny = 0;
        dc.nz = c[4];
        dc.w = w;
        dc.h = h;
        return dc;
    }

    private void placeDecals(Random r) {
        Maze m = maze;
        ArrayList<int[]> deadEnds = new ArrayList<>(), walls = new ArrayList<>(), floors = new ArrayList<>();
        for (int y = 1; y < m.h - 1; y++)
            for (int x = 1; x < m.w - 1; x++) {
                if (m.solid(x, y) || (x <= 1 && y <= 1)) continue;
                floors.add(new int[]{x, y});
                int open = -1, walls4 = 0;
                for (int d = 0; d < 4; d++) {
                    if (m.solid(x + DIRS[d][0], y + DIRS[d][1])) walls4++;
                    else open = d;
                }
                if (walls4 == 3) {
                    // the wall facing you as you walk into the dead end
                    int back = open == 0 ? 1 : open == 1 ? 0 : open == 2 ? 3 : 2;
                    if (isWallFace(x, y, back)) deadEnds.add(new int[]{x, y, back});
                }
                for (int d = 0; d < 4; d++) if (isWallFace(x, y, d)) walls.add(new int[]{x, y, d});
            }

        // writing on dead-end walls, plus one or two in corridors
        int[] order = {0, 1, 2, 3, 4, 5};
        for (int i = order.length - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = order[i];
            order[i] = order[j];
            order[j] = t;
        }
        int writings = Math.min(3 + r.nextInt(2), order.length);
        for (int i = 0; i < writings; i++) {
            int[] f = !deadEnds.isEmpty() && i < 3 ? deadEnds.remove(r.nextInt(deadEnds.size()))
                    : walls.get(r.nextInt(walls.size()));
            Decal d = wallDecal(f[0], f[1], f[2], 1.35f + r.nextFloat() * 0.35f, D_WRITING, order[i], 1.75f, 0.33f, r);
            decals.add(d);
        }
        // smaller wall decals
        int n = walls.size();
        for (int i = 0; i < 6 + r.nextInt(4); i++) {
            int[] f = walls.get(r.nextInt(n));
            // a child's hands stay low on the wall; bigger ones reach higher
            float lo = 0.45f + (handSize - 0.15f) * 4.5f;
            decals.add(wallDecal(f[0], f[1], f[2], lo + r.nextFloat() * 0.5f,
                    r.nextBoolean() ? D_HAND : D_HAND2, 0, handSize, handSize, r));
        }
        for (int i = 0; i < 2 + r.nextInt(2); i++) {
            int[] f = walls.get(r.nextInt(n));
            decals.add(wallDecal(f[0], f[1], f[2], 1.0f + r.nextFloat() * 0.5f, D_SMEAR, 0, 0.9f, 0.45f, r));
        }
        for (int i = 0; i < 2; i++) {
            int[] f = walls.get(r.nextInt(n));
            decals.add(wallDecal(f[0], f[1], f[2], 1.0f + r.nextFloat() * 0.5f, D_TALLY, 0, 0.7f, 0.35f, r));
        }
        for (int i = 0; i < 3 + r.nextInt(3); i++) {
            int[] f = walls.get(r.nextInt(n));
            decals.add(wallDecal(f[0], f[1], f[2], 1.3f + r.nextFloat() * 0.8f, D_CLAW, 0, 1.0f, 0.5f, r));
        }
        for (int i = 0; i < 2 + r.nextInt(2); i++) {
            int[] f = walls.get(r.nextInt(n));
            decals.add(wallDecal(f[0], f[1], f[2], 0.5f + r.nextFloat() * 1.2f, D_SPLATTER, 0, 0.9f, 0.9f, r));
        }
        if (r.nextFloat() < 0.8f) {
            int[] f = walls.get(r.nextInt(n));
            decals.add(wallDecal(f[0], f[1], f[2], 1.05f, D_DRAWING, 0, 0.42f, 0.42f, r));
        }
        // floor decals
        for (int i = 0; i < 4 + r.nextInt(3); i++) {
            int[] f = floors.get(r.nextInt(floors.size()));
            Decal d = new Decal();
            d.kind = i == 0 ? D_FOOTPRINTS : D_POOL;
            d.x = (f[0] + 0.25f + r.nextFloat() * 0.5f) * T;
            d.z = (f[1] + 0.25f + r.nextFloat() * 0.5f) * T;
            d.y = 0.006f + i * 0.0015f;
            d.ny = 1;
            float s = d.kind == D_FOOTPRINTS ? 1.3f : 0.9f + r.nextFloat() * 0.9f;
            d.w = s;
            d.h = s;
            d.rot = r.nextFloat() * 6.2832f;
            decals.add(d);
        }
        decalVersion++;
    }

    /** Adds a writing on a wall face of tile (x,y); used by scares. Returns false if no wall there. */
    public boolean addWriting(int x, int y, int d, int variant, Random r) {
        if (!isWallFace(x, y, d)) return false;
        decals.add(wallDecal(x, y, d, 1.45f, D_WRITING, variant, 1.75f, 0.33f, r));
        decalVersion++;
        return true;
    }

    private void placePipes(Random r) {
        Maze m = maze;
        // A pipe runs along a whole straight wall line; decide per line so runs are continuous.
        long salt = r.nextLong();
        for (int y = 1; y < m.h - 1; y++)
            for (int x = 1; x < m.w - 1; x++) {
                if (m.solid(x, y)) continue;
                for (int d = 0; d < 4; d++) {
                    if (!isWallFace(x, y, d)) continue;
                    int line = d < 2 ? x * 2 + d : y * 2 + (d - 2);
                    long hsh = (line * 0x9E3779B97F4A7C15L) ^ (d * 0x632BE59BD9B4E019L) ^ salt;
                    hsh ^= hsh >>> 29;
                    hsh *= 0xBF58476D1CE4E5B9L;
                    hsh ^= hsh >>> 32;
                    if ((hsh & 1023) > 300) continue;
                    if (m.zone[y * m.w + x] == Maze.ZONE_TILES) continue;
                    Pipe p = new Pipe();
                    p.tx = x;
                    p.ty = y;
                    p.dir = d;
                    p.radius = 0.045f + ((hsh >>> 12) & 3) * 0.012f;
                    // does the run continue on either side?
                    int ax = d < 2 ? 0 : 1, ay = d < 2 ? 1 : 0; // along-wall step
                    p.capStart = !(isWallFace(x - ax, y - ay, d) && !m.solid(x - ax, y - ay));
                    p.capEnd = !(isWallFace(x + ax, y + ay, d) && !m.solid(x + ax, y + ay));
                    pipes.add(p);
                }
            }
    }
}
