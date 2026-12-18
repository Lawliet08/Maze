import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.BufferedOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * Offline generator for the creature mesh (app/src/main/assets/creature.bin).
 *
 * The body is sculpted as a signed distance field: an emaciated, too-tall humanoid built from
 * rounded cones and ellipsoids blended with smooth unions, with ribs and vertebrae pressing
 * through the skin, overlong arms and clawed fingers, a lipless mouth and sunken eye sockets.
 * The field is meshed with Surface Nets, simplified with quadric error metrics into two LODs,
 * and given skinning weights, ambient occlusion and thickness (for subsurface light). Teeth,
 * claws and eyes are explicit meshes. Run: java -Xmx6g tools/CreatureGen.java [out] [cell_mm]
 */
public class CreatureGen {

    // ================================================================ skeleton

    static final String[] NAMES = {"pelvis", "spine1", "spine2", "chest", "neck", "head", "jaw",
            "clavL", "upperL", "foreL", "handL", "fingL", "clavR", "upperR", "foreR", "handR", "fingR",
            "thighL", "shinL", "footL", "thighR", "shinR", "footR"};
    static final int PELVIS = 0, SPINE1 = 1, SPINE2 = 2, CHEST = 3, NECK = 4, HEAD = 5, JAW = 6,
            CLAV = 7, UPPER = 8, FORE = 9, HAND = 10, FING = 11, THIGH = 17, SHIN = 18, FOOT = 19;
    static final int[] PARENT = {-1, 0, 1, 2, 3, 4, 5, 3, 7, 8, 9, 10, 3, 12, 13, 14, 15, 0, 17, 18, 0, 20, 21};
    static final double[][] JOINT = new double[NAMES.length][];

    /** Bone index for a left-side bone on side s (+1 left, -1 right). */
    static int side(int leftBone, int s) {
        if (s > 0) return leftBone;
        if (leftBone >= CLAV && leftBone <= FING) return leftBone + 5;
        return leftBone + 3; // legs
    }

    static void joints() {
        JOINT[PELVIS] = v(0, 1.08, 0);
        JOINT[SPINE1] = v(0, 1.24, -0.012);
        JOINT[SPINE2] = v(0, 1.44, -0.02);
        JOINT[CHEST] = v(0, 1.64, -0.025);
        JOINT[NECK] = v(0, 1.86, -0.012);
        JOINT[HEAD] = v(0, 2.035, 0.004);
        JOINT[JAW] = v(0, 2.1, 0.006);
        for (int s = -1; s <= 1; s += 2) {
            JOINT[side(CLAV, s)] = v(0.03 * s, 1.8, 0.02);
            JOINT[side(UPPER, s)] = v(0.205 * s, 1.785, -0.01);
            JOINT[side(FORE, s)] = v(0.305 * s, 1.4, -0.03);
            JOINT[side(HAND, s)] = v(0.375 * s, 0.965, 0.0);
            JOINT[side(FING, s)] = v(0.392 * s, 0.862, 0.004);
            JOINT[side(THIGH, s)] = v(0.095 * s, 1.05, 0.0);
            JOINT[side(SHIN, s)] = v(0.115 * s, 0.58, 0.025);
            JOINT[side(FOOT, s)] = v(0.125 * s, 0.105, -0.012);
        }
    }

    // ================================================================ math

    static double[] v(double x, double y, double z) {
        return new double[]{x, y, z};
    }

    static double clamp(double x, double a, double b) {
        return x < a ? a : x > b ? b : x;
    }

    static double smin(double a, double b, double k) {
        if (k <= 0) return Math.min(a, b);
        double h = Math.max(k - Math.abs(a - b), 0) / k;
        return Math.min(a, b) - h * h * k * 0.25;
    }

    static double smax(double a, double b, double k) {
        return -smin(-a, -b, k);
    }

    static double smoothstep(double e0, double e1, double x) {
        double t = clamp((x - e0) / (e1 - e0), 0, 1);
        return t * t * (3 - 2 * t);
    }

    static double hash(int x, int y, int z) {
        int h = x * 374761393 + y * 668265263 + z * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        return ((h ^ (h >>> 16)) & 0xffffff) / (double) 0xffffff;
    }

    static double noise(double x, double y, double z) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y), zi = (int) Math.floor(z);
        double fx = x - xi, fy = y - yi, fz = z - zi;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        fz = fz * fz * (3 - 2 * fz);
        double a = hash(xi, yi, zi), b = hash(xi + 1, yi, zi), c = hash(xi, yi + 1, zi), d = hash(xi + 1, yi + 1, zi);
        double e = hash(xi, yi, zi + 1), f = hash(xi + 1, yi, zi + 1), g = hash(xi, yi + 1, zi + 1), h = hash(xi + 1, yi + 1, zi + 1);
        double x0 = a + (b - a) * fx, x1 = c + (d - c) * fx, x2 = e + (f - e) * fx, x3 = g + (h - g) * fx;
        double y0 = x0 + (x1 - x0) * fy, y1 = x2 + (x3 - x2) * fy;
        return y0 + (y1 - y0) * fz;
    }

    // ================================================================ primitives

    abstract static class Prim {
        int bone;
        int region;        // 1 = ribcage (ribs show through), 2 = arm (never ribbed), 0 = other
        double k;          // blend radius with what came before
        boolean subtract;
        double minX, minY, minZ, maxX, maxY, maxZ; // bounds (expanded), for quick rejection

        abstract double eval(double x, double y, double z);

        /** Cheap lower bound of the distance (from the bounding box). */
        double bound(double x, double y, double z) {
            double dx = Math.max(Math.max(minX - x, x - maxX), 0);
            double dy = Math.max(Math.max(minY - y, y - maxY), 0);
            double dz = Math.max(Math.max(minZ - z, z - maxZ), 0);
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** Cone with rounded ends: radius r1 at a, r2 at b. */
    static final class RoundCone extends Prim {
        final double ax, ay, az, bx, by, bz, r1, r2, l2, rr, a2, il2;

        RoundCone(double[] a, double[] b, double r1, double r2) {
            ax = a[0]; ay = a[1]; az = a[2];
            bx = b[0]; by = b[1]; bz = b[2];
            this.r1 = r1;
            this.r2 = r2;
            double dx = bx - ax, dy = by - ay, dz = bz - az;
            l2 = dx * dx + dy * dy + dz * dz;
            rr = r1 - r2;
            a2 = l2 - rr * rr;
            il2 = 1.0 / l2;
            double r = Math.max(r1, r2);
            minX = Math.min(ax, bx) - r; maxX = Math.max(ax, bx) + r;
            minY = Math.min(ay, by) - r; maxY = Math.max(ay, by) + r;
            minZ = Math.min(az, bz) - r; maxZ = Math.max(az, bz) + r;
        }

        double eval(double x, double y, double z) {
            // Inigo Quilez's exact round cone
            double bax = bx - ax, bay = by - ay, baz = bz - az;
            double pax = x - ax, pay = y - ay, paz = z - az;
            double yy = pax * bax + pay * bay + paz * baz;
            double zz = yy - l2;
            double qx = pax * l2 - bax * yy, qy = pay * l2 - bay * yy, qz = paz * l2 - baz * yy;
            double x2 = qx * qx + qy * qy + qz * qz;
            double y2 = yy * yy * l2;
            double z2 = zz * zz * l2;
            double kk = Math.signum(rr) * rr * rr * x2;
            if (Math.signum(zz) * a2 * z2 > kk) return Math.sqrt(x2 + z2) * il2 - r2;
            if (Math.signum(yy) * a2 * y2 < kk) return Math.sqrt(x2 + y2) * il2 - r1;
            return (Math.sqrt(x2 * a2 * il2) + yy * rr) * il2 - r1;
        }
    }

    /** Ellipsoid (approximate distance), optionally rotated about z then x. */
    static final class Ellipsoid extends Prim {
        final double cx, cy, cz, rx, ry, rz, cosA, sinA, cosB, sinB;

        Ellipsoid(double[] c, double rx, double ry, double rz, double rollZ, double pitchX) {
            cx = c[0]; cy = c[1]; cz = c[2];
            this.rx = rx; this.ry = ry; this.rz = rz;
            cosA = Math.cos(rollZ); sinA = Math.sin(rollZ);
            cosB = Math.cos(pitchX); sinB = Math.sin(pitchX);
            double r = Math.max(rx, Math.max(ry, rz));
            minX = cx - r; maxX = cx + r;
            minY = cy - r; maxY = cy + r;
            minZ = cz - r; maxZ = cz + r;
        }

        double eval(double x, double y, double z) {
            double px = x - cx, py = y - cy, pz = z - cz;
            double qx = px * cosA + py * sinA, qy = -px * sinA + py * cosA;
            double qy2 = qy * cosB + pz * sinB, qz = -qy * sinB + pz * cosB;
            double k0x = qx / rx, k0y = qy2 / ry, k0z = qz / rz;
            double k1x = qx / (rx * rx), k1y = qy2 / (ry * ry), k1z = qz / (rz * rz);
            double k0 = Math.sqrt(k0x * k0x + k0y * k0y + k0z * k0z);
            double k1 = Math.sqrt(k1x * k1x + k1y * k1y + k1z * k1z);
            if (k1 < 1e-12) return -Math.min(rx, Math.min(ry, rz));
            return k0 * (k0 - 1.0) / k1;
        }
    }

    static final ArrayList<Prim> PRIMS = new ArrayList<>();

    static Prim add(Prim p, int bone, double k) {
        p.bone = bone;
        p.k = k;
        double g = k + 0.004;
        p.minX -= g; p.minY -= g; p.minZ -= g;
        p.maxX += g; p.maxY += g; p.maxZ += g;
        PRIMS.add(p);
        return p;
    }

    static Prim cone(double[] a, double[] b, double r1, double r2, int bone, double k) {
        return add(new RoundCone(a, b, r1, r2), bone, k);
    }

    static Prim ell(double[] c, double rx, double ry, double rz, int bone, double k) {
        return add(new Ellipsoid(c, rx, ry, rz, 0, 0), bone, k);
    }

    static Prim ellR(double[] c, double rx, double ry, double rz, double roll, double pitch, int bone, double k) {
        return add(new Ellipsoid(c, rx, ry, rz, roll, pitch), bone, k);
    }

    static void cut(Prim p, double k) {
        p.subtract = true;
        p.k = k;
    }

    static double[] mx(double[] p, int s) {
        return v(p[0] * s, p[1], p[2]);
    }

    static double[] add3(double[] a, double[] d, double t) {
        return v(a[0] + d[0] * t, a[1] + d[1] * t, a[2] + d[2] * t);
    }

    static double[] norm(double[] d) {
        double l = Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        return v(d[0] / l, d[1] / l, d[2] / l);
    }

    // explicit-part anchors filled while sculpting
    static final ArrayList<double[]> CLAW_BASES = new ArrayList<>(); // x,y,z, dx,dy,dz, len, radius, bone
    static final ArrayList<double[]> EYES = new ArrayList<>();
    /** Eyeballs {x, y, z, r}: left, right. creature.frag knows these centres. */
    static final double[][] EYE = {{0.034, 2.157, 0.077, 0.0108}, {-0.034, 2.162, 0.077, 0.0102}};

    static void sculpt() {
        // ---------------------------------------------------------- pelvis and torso
        ell(v(0, 1.075, -0.008), 0.128, 0.09, 0.088, PELVIS, 0);
        for (int s = -1; s <= 1; s += 2) {
            ellR(v(0.1 * s, 1.15, 0.012), 0.042, 0.026, 0.058, 0.35 * s, 0, PELVIS, 0.02);  // hip crests
            ell(v(0.062 * s, 1.03, -0.058), 0.06, 0.07, 0.055, PELVIS, 0.04);                // wasted buttocks
        }
        Prim belly = cone(v(0, 1.11, 0.0), v(0, 1.37, -0.012), 0.098, 0.092, SPINE1, 0.05);
        cut(ell(v(0, 1.34, 0.128), 0.085, 0.075, 0.055, SPINE1, 0), 0.04);               // sunken belly under the ribs
        ell(v(0, 1.49, -0.004), 0.148, 0.13, 0.108, SPINE2, 0.07).region = 1;            // lower ribcage
        ell(v(0, 1.655, -0.012), 0.158, 0.14, 0.108, CHEST, 0.06).region = 1;            // upper ribcage
        cone(v(0, 1.52, 0.1), v(0, 1.75, 0.09), 0.013, 0.015, CHEST, 0.02);              // sternum
        for (int s = -1; s <= 1; s += 2) {
            ell(v(0.068 * s, 1.715, 0.058), 0.075, 0.055, 0.045, CHEST, 0.04).region = 1;  // flat pectorals
            ell(v(0.088 * s, 1.768, 0.03), 0.082, 0.042, 0.05, CHEST, 0.045);              // upper chest under the collarbone
            ellR(v(0.094 * s, 1.675, -0.096), 0.062, 0.084, 0.02, -0.25 * s, 0.15, CHEST, 0.022);         // shoulder blades
            cone(v(0.0, 1.84, -0.03), v(0.185 * s, 1.795, -0.02), 0.048, 0.04, side(CLAV, s), 0.05);       // trapezius
            cone(v(0.012 * s, 1.93, -0.026), v(0.16 * s, 1.815, -0.012), 0.026, 0.03, side(CLAV, s), 0.05); // trapezius up the neck
            cone(v(0.026 * s, 1.788, 0.066), v(0.175 * s, 1.815, 0.026), 0.0085, 0.009, side(CLAV, s), 0.022); // collarbones
        }
        // vertebrae pressing through the back
        for (int i = 0; i < 17; i++) {
            double t = i / 16.0;
            double y = 1.14 + t * 0.76;
            double z = -0.085 - 0.022 * Math.sin(t * Math.PI) - (y > 1.8 ? (y - 1.8) * -0.3 : 0);
            int bone = y < 1.3 ? SPINE1 : y < 1.52 ? SPINE2 : y < 1.82 ? CHEST : NECK;
            ellR(v(0, y, z), 0.014, 0.017, 0.016, 0, 0.3, bone, 0.016);
        }

        // ---------------------------------------------------------- neck and head
        // a thin neck, all cords: the windpipe and the tendons stand out under the skin
        cone(v(0, 1.8, -0.022), v(0, 2.045, 0.0), 0.038, 0.028, NECK, 0.045);
        cone(v(0, 1.85, 0.028), v(0, 1.995, 0.03), 0.0098, 0.0092, NECK, 0.014);            // windpipe
        ell(v(0, 1.952, 0.036), 0.012, 0.017, 0.0105, NECK, 0.01);                           // larynx
        for (int s = -1; s <= 1; s += 2)
            cone(v(0.041 * s, 2.035, -0.008), v(0.019 * s, 1.815, 0.05), 0.0082, 0.0072, NECK, 0.016); // neck tendons
        // the skin has shrunk onto the skull: a high, long cranium, a heavy brow over deep orbits,
        // the nose rotted back to a hole in the bone, gaunt cheeks under high cheekbones, and a
        // lipless mouth that runs back towards the ears with the gums and teeth bared
        ell(v(0, 2.2, -0.024), 0.072, 0.094, 0.104, HEAD, 0.04);                             // cranium
        ell(v(0, 2.188, -0.072), 0.062, 0.068, 0.062, HEAD, 0.045);                          // back of the skull
        ell(v(0, 2.196, 0.036), 0.058, 0.06, 0.058, HEAD, 0.04);                             // forehead
        ell(v(0, 2.13, 0.036), 0.05, 0.062, 0.056, HEAD, 0.035);                             // middle of the face
        ell(v(0, 2.083, 0.058), 0.044, 0.024, 0.042, HEAD, 0.025);                           // upper jaw
        for (int s = -1; s <= 1; s += 2) {
            cone(v(0.0, 2.186, 0.1), v(0.05 * s, 2.188, 0.082), 0.0115, 0.0095, HEAD, 0.022);       // brow ridge
            cone(v(0.05 * s, 2.188, 0.082), v(0.062 * s, 2.158, 0.068), 0.0095, 0.007, HEAD, 0.016); // outer rim of the orbit
            ellR(v(0.046 * s, 2.132, 0.072), 0.018, 0.01, 0.018, 0.25 * s, 0, HEAD, 0.016);        // cheekbones
            cone(v(0.054 * s, 2.131, 0.05), v(0.057 * s, 2.128, 0.008), 0.0038, 0.0036, HEAD, 0.014); // cheekbone arches
        }
        for (int s = -1; s <= 1; s += 2) {
            cut(ell(v(0.082 * s, 2.195, 0.025), 0.02, 0.036, 0.034, HEAD, 0), 0.022);         // hollow temples
            cut(ell(v(0.034 * s, 2.161, 0.106), 0.0235, 0.0205, 0.028, HEAD, 0), 0.012);      // deep orbits
            cut(ell(v(0.061 * s, 2.09, 0.07), 0.018, 0.025, 0.022, HEAD, 0), 0.016);          // sunken cheeks
            cut(ell(v(0.079 * s, 2.14, 0.002), 0.009, 0.012, 0.009, HEAD, 0), 0.006);         // ear holes
        }
        // the nose has rotted away to the bone: a pear-shaped hole with a thin ridge down it
        cut(ell(v(0, 2.114, 0.104), 0.0125, 0.017, 0.03, HEAD, 0), 0.005);
        cut(ell(v(0, 2.134, 0.1), 0.0068, 0.014, 0.03, HEAD, 0), 0.004);
        cone(v(0, 2.1, 0.088), v(0, 2.112, 0.084), 0.0019, 0.0012, HEAD, 0.003);           // a stub of the septum
        // eyes: small, black and wet, sunk deep under the brow; one sits lower than the other.
        // The lids are a skin shell over each eyeball, slit open in a narrow almond that tilts
        // up at the outer corner.
        for (int s = -1; s <= 1; s += 2) {
            double[] e = EYE[s > 0 ? 0 : 1];
            EYES.add(e);
            double rl = e[3] + 0.0022;
            ell(v(e[0], e[1], e[2]), rl, rl, rl, HEAD, 0.007);
            cut(ellR(v(e[0], e[1] + 0.0006, e[2] + e[3]), e[3] * 1.4, e[3] * 0.62, e[3], 0.26 * s, 0, HEAD, 0), 0.0022);
        }
        // lower jaw: a long, narrow mandible
        for (int s = -1; s <= 1; s += 2) {
            cone(v(0.058 * s, 2.112, 0.0), v(0.047 * s, 2.038, 0.01), 0.0095, 0.0105, JAW, 0.016);
            cone(v(0.047 * s, 2.038, 0.01), v(0.012 * s, 2.024, 0.075), 0.0105, 0.011, JAW, 0.016);
        }
        ell(v(0, 2.018, 0.072), 0.017, 0.015, 0.016, JAW, 0.016);                             // chin
        ell(v(0, 2.037, 0.05), 0.039, 0.016, 0.031, JAW, 0.018);                              // floor of the mouth
        // the mouth runs back under the cheekbones; behind it the throat goes down into the dark
        cut(ell(v(0, 2.058, 0.064), 0.057, 0.0135, 0.056, HEAD, 0), 0.0035);
        cut(cone(v(0, 2.058, 0.03), v(0, 2.0, -0.004), 0.016, 0.012, HEAD, 0), 0.006);

        // ---------------------------------------------------------- arms and hands
        for (int s = -1; s <= 1; s += 2) {
            int up = side(UPPER, s), fo = side(FORE, s), ha = side(HAND, s), fi = side(FING, s);
            ell(v(0.205 * s, 1.788, -0.006), 0.046, 0.05, 0.046, up, 0.04);                    // shoulder
            cone(v(0.205 * s, 1.79, -0.01), v(0.303 * s, 1.405, -0.03), 0.041, 0.031, up, 0.03);
            ellR(v(0.252 * s, 1.6, 0.012), 0.024, 0.085, 0.024, -0.25 * s, 0, up, 0.02);     // stringy biceps
            ell(v(0.308 * s, 1.4, -0.054), 0.025, 0.028, 0.024, fo, 0.02);                    // elbow point
            cone(v(0.303 * s, 1.4, -0.03), v(0.374 * s, 0.965, 0.0), 0.03, 0.02, fo, 0.025);
            ellR(v(0.322 * s, 1.3, -0.012), 0.029, 0.08, 0.029, -0.16 * s, 0, fo, 0.02);
            ell(v(0.385 * s, 0.97, -0.018), 0.012, 0.012, 0.012, ha, 0.01);                   // wrist knob
            ellR(v(0.39 * s, 0.905, 0.006), 0.015, 0.058, 0.038, -0.1 * s, 0, ha, 0.018);    // palm
            for (int f = 0; f < 4; f++)                                                       // tendons down the back of the hand
                cone(v(0.398 * s, 0.95, 0.018 - f * 0.012), v(0.402 * s, 0.868, 0.028 - f * 0.0183), 0.0028, 0.0032, ha, 0.006);
            // four fingers far too long, thin as twigs with knotted knuckles, curled towards the palm
            double[] zs = {0.028, 0.009, -0.01, -0.027};
            double[][] lens = {{0.066, 0.058, 0.049, 0.041}, {0.072, 0.063, 0.053, 0.044}, {0.068, 0.059, 0.05, 0.042}, {0.056, 0.049, 0.042, 0.035}};
            double[] spread = {0.11, 0.03, -0.04, -0.11};
            for (int f = 0; f < 4; f++) {
                double[] p = v(0.393 * s, 0.862, zs[f]);
                double r = 0.0074 - f * 0.0003;
                double curl = 0.0;
                for (int seg = 0; seg < 4; seg++) {
                    curl += seg == 0 ? 0.1 : 0.27;
                    double[] d = norm(v(-Math.sin(curl) * s, -Math.cos(curl), spread[f]));
                    double[] q = add3(p, d, lens[f][seg]);
                    int bone = seg == 0 ? ha : fi;
                    cone(p, q, r, r * 0.84, bone, seg == 0 ? 0.01 : 0.004);
                    ell(p, r * 1.32, r * 1.22, r * 1.32, bone, 0.004);                        // knotted knuckle
                    p = q;
                    r *= 0.87;
                }
                double cl = 0.056 - f * 0.003;
                double[] d = norm(v(-Math.sin(curl + 0.3) * s, -Math.cos(curl + 0.3), spread[f]));
                CLAW_BASES.add(new double[]{p[0], p[1], p[2], d[0], d[1], d[2], cl, r * 1.12, fi, s});
            }
            // thumb
            double[] tp = v(0.384 * s, 0.918, 0.036);
            double[] td = norm(v(-0.25 * s, -0.74, 0.62));
            double[] t1 = add3(tp, td, 0.05);
            cone(tp, t1, 0.0095, 0.008, ha, 0.012);
            ell(t1, 0.0098, 0.009, 0.0098, ha, 0.004);
            double[] td2 = norm(v(-0.4 * s, -0.85, 0.35));
            double[] t2 = add3(t1, td2, 0.042);
            cone(t1, t2, 0.008, 0.0066, ha, 0.004);
            double[] td3 = norm(v(-0.5 * s, -0.85, 0.15));
            CLAW_BASES.add(new double[]{t2[0], t2[1], t2[2], td3[0], td3[1], td3[2], 0.04, 0.0074, ha, s});
        }

        // ---------------------------------------------------------- legs and feet
        for (int s = -1; s <= 1; s += 2) {
            int th = side(THIGH, s), sh = side(SHIN, s), ft = side(FOOT, s);
            cone(v(0.095 * s, 1.06, 0.0), v(0.115 * s, 0.585, 0.025), 0.068, 0.044, th, 0.05);
            ellR(v(0.105 * s, 0.86, 0.028), 0.046, 0.15, 0.046, 0.04 * s, 0, th, 0.03);
            ell(v(0.115 * s, 0.58, 0.02), 0.046, 0.05, 0.044, sh, 0.03);                        // knee
            ell(v(0.117 * s, 0.588, 0.058), 0.026, 0.03, 0.02, sh, 0.012);                       // kneecap
            cone(v(0.115 * s, 0.575, 0.02), v(0.125 * s, 0.11, -0.01), 0.039, 0.025, sh, 0.03);
            cone(v(0.118 * s, 0.55, 0.048), v(0.123 * s, 0.16, 0.022), 0.012, 0.011, sh, 0.012); // shin bone
            ell(v(0.117 * s, 0.42, -0.024), 0.034, 0.1, 0.034, sh, 0.03);                        // calf
            ell(v(0.142 * s, 0.1, -0.012), 0.015, 0.016, 0.015, ft, 0.01);                      // ankle bones
            ell(v(0.108 * s, 0.106, -0.012), 0.015, 0.016, 0.015, ft, 0.01);
            ell(v(0.125 * s, 0.042, -0.045), 0.03, 0.034, 0.034, ft, 0.03);                     // heel
            cone(v(0.125 * s, 0.05, -0.03), v(0.13 * s, 0.03, 0.118), 0.033, 0.022, ft, 0.03);
            double[] tx = {-0.022, -0.007, 0.008, 0.023};
            for (int t = 0; t < 4; t++) {
                double r = t == 0 ? 0.0115 : 0.009 - t * 0.0004;
                double[] p = v((0.13 + tx[t]) * s, 0.026, 0.112 - Math.abs(tx[t]) * 0.4);
                double[] d1 = norm(v(tx[t] * 0.8 * s, -0.2, 1));
                double[] q = add3(p, d1, t == 0 ? 0.036 : 0.031);
                cone(p, q, r, r * 0.9, ft, 0.008);
                double[] d2 = norm(v(tx[t] * 0.8 * s, -0.75, 0.66));
                double[] q2 = add3(q, d2, 0.022);
                cone(q, q2, r * 0.9, r * 0.75, ft, 0.005);
                CLAW_BASES.add(new double[]{q2[0], q2[1], q2[2], 0, -0.85, 0.5, 0.018, r * 0.78, ft, s});
            }
        }
    }

    // ================================================================ the field

    static final ThreadLocal<double[]> SCRATCH = ThreadLocal.withInitial(() -> new double[256]);

    static double sdf(double x, double y, double z) {
        double d = 1e9, dRib = 1e9, dArm = 1e9;
        for (int i = 0; i < PRIMS.size(); i++) {
            Prim p = PRIMS.get(i);
            if (p.subtract) {
                if (p.bound(x, y, z) > p.k + 0.002) continue;
                d = smax(d, -p.eval(x, y, z), p.k);
            } else {
                if (p.region != 1 && p.bound(x, y, z) > d + p.k) continue;
                double e = p.eval(x, y, z);
                if (p.region == 1) dRib = Math.min(dRib, e);
                else if (p.region == 2) dArm = Math.min(dArm, e);
                d = smin(d, e, p.k);
            }
        }
        return d + detail(x, y, z, dRib, dArm);
    }

    /** Surface detail that is easier as displacement: ribs under the skin, lumpy wasted flesh. */
    static double detail(double x, double y, double z, double dRib, double dArm) {
        double dd = 0;
        // ribs: they leave the spine high, sweep down around the flanks and climb back up to the
        // sternum, so from the front they read as chevrons; the lower ones stop at the costal arch
        if (y > 1.3 && y < 1.84 && dRib < 0.03) {
            double a = Math.atan2(x, z + 0.01);            // 0 = front, +-pi = back
            double front = Math.cos(a), side = Math.sin(a);
            double phase = (y + 0.075 * side * side - 0.035 * Math.max(-front, 0)) / 0.039;
            double c = 0.5 + 0.5 * Math.cos(phase * 2 * Math.PI);
            double rib = Math.pow(c, 1.6);
            double arch = 1.5 - 0.95 * Math.abs(x) * Math.max(front, 0) - 0.1 * Math.max(-front, 0); // costal margin
            double mask = smoothstep(arch - 0.015, arch + 0.02, y) * (1 - smoothstep(1.7, 1.79, y));
            mask *= smoothstep(0.014, 0.03, Math.abs(x)) + smoothstep(0.2, -0.4, front); // sternum gap
            mask *= 1 - smoothstep(2.6, 2.95, Math.abs(a));               // not across the spine
            mask *= smoothstep(0.004, 0.024, dArm - dRib);               // only on the ribcage, never the arms
            mask *= 1 - smoothstep(0.012, 0.03, dRib);
            mask = clamp(mask, 0, 1);
            dd -= 0.0044 * rib * mask;
            dd += 0.0015 * (1 - c) * mask;                               // intercostal hollows
        }
        // an uneven, wasted surface everywhere
        double n = noise(x * 22 + 3.1, y * 22, z * 22) - 0.5;
        double n2 = noise(x * 61 + 9.7, y * 61, z * 61) - 0.5;
        dd += 0.0022 * n + 0.0007 * n2;
        return dd;
    }

    /** Per-bone influence from distances to the body parts. */
    static void boneWeights(double x, double y, double z, int[] outB, double[] outW) {
        double[] acc = new double[NAMES.length];
        double best = 1e9;
        double[] ds = SCRATCH.get();
        for (int i = 0; i < PRIMS.size(); i++) {
            Prim p = PRIMS.get(i);
            if (p.subtract) continue;
            ds[i] = p.eval(x, y, z);
            best = Math.min(best, ds[i]);
        }
        for (int i = 0; i < PRIMS.size(); i++) {
            Prim p = PRIMS.get(i);
            if (p.subtract) continue;
            double w = Math.exp(-(ds[i] - best) / 0.013);
            acc[p.bone] = Math.max(acc[p.bone], w);
        }
        int b0 = 0, b1, b2;
        for (int b = 1; b < acc.length; b++) if (acc[b] > acc[b0]) b0 = b;
        b1 = b0 == 0 ? 1 : 0;
        for (int b = 0; b < acc.length; b++) if (b != b0 && acc[b] > acc[b1]) b1 = b;
        b2 = -1;
        for (int b = 0; b < acc.length; b++) if (b != b0 && b != b1 && (b2 < 0 || acc[b] > acc[b2])) b2 = b;
        // only two bones fit in a vertex: measure both against the third, so the second bone's share
        // fades to nothing wherever another could take its place. Otherwise neighbouring vertices
        // that keep different second bones tear apart when a joint bends far.
        double w0 = acc[b0] - acc[b2], w1 = acc[b1] - acc[b2];
        double t = w0 / Math.max(1e-9, w0 + w1);
        // sharpen a little so only joints blend
        t = clamp((t - 0.5) * 1.15 + 0.5, 0.5, 1.0);
        outB[0] = b0;
        outB[1] = b1;
        outW[0] = t;
    }

    static double[] grad(double x, double y, double z) {
        double e = 0.0008;
        double gx = sdf(x + e, y, z) - sdf(x - e, y, z);
        double gy = sdf(x, y + e, z) - sdf(x, y - e, z);
        double gz = sdf(x, y, z + e) - sdf(x, y, z - e);
        double l = Math.sqrt(gx * gx + gy * gy + gz * gz) + 1e-12;
        return v(gx / l, gy / l, gz / l);
    }

    // ================================================================ surface nets

    static final class Mesh {
        double[] p = new double[3 * 1024];
        int vn;
        int[] t = new int[3 * 2048];
        int tn;

        int vert(double x, double y, double z) {
            if (vn * 3 + 3 > p.length) p = Arrays.copyOf(p, p.length * 2);
            p[vn * 3] = x;
            p[vn * 3 + 1] = y;
            p[vn * 3 + 2] = z;
            return vn++;
        }

        void tri(int a, int b, int c) {
            if (tn * 3 + 3 > t.length) t = Arrays.copyOf(t, t.length * 2);
            t[tn * 3] = a;
            t[tn * 3 + 1] = b;
            t[tn * 3 + 2] = c;
            tn++;
        }
    }

    static Mesh surfaceNets(double h) {
        double x0 = -0.48, y0 = -0.012, z0 = -0.17, x1 = 0.48, y1 = 2.38, z1 = 0.25;
        int nx = (int) Math.ceil((x1 - x0) / h) + 1, ny = (int) Math.ceil((y1 - y0) / h) + 1, nz = (int) Math.ceil((z1 - z0) / h) + 1;
        System.out.printf("grid %d x %d x %d = %.1fM samples%n", nx, ny, nz, nx * (double) ny * nz / 1e6);
        // coarse pass to find the narrow band
        double H = h * 6;
        int cx = (int) Math.ceil((x1 - x0) / H) + 2, cy = (int) Math.ceil((y1 - y0) / H) + 2, cz = (int) Math.ceil((z1 - z0) / H) + 2;
        float[] coarse = new float[cx * cy * cz];
        IntStream.range(0, cz).parallel().forEach(k -> {
            for (int j = 0; j < cy; j++)
                for (int i = 0; i < cx; i++)
                    coarse[(k * cy + j) * cx + i] = (float) sdf(x0 + i * H, y0 + j * H, z0 + k * H);
        });
        float[] f = new float[nx * ny * nz];
        long t0 = System.currentTimeMillis();
        IntStream.range(0, nz).parallel().forEach(k -> {
            for (int j = 0; j < ny; j++)
                for (int i = 0; i < nx; i++) {
                    double x = x0 + i * h, y = y0 + j * h, z = z0 + k * h;
                    int ci = (int) Math.round((x - x0) / H), cj = (int) Math.round((y - y0) / H), ck = (int) Math.round((z - z0) / H);
                    float c = coarse[(Math.min(ck, cz - 1) * cy + Math.min(cj, cy - 1)) * cx + Math.min(ci, cx - 1)];
                    f[(k * ny + j) * nx + i] = Math.abs(c) > H * 1.6 ? c : (float) sdf(x, y, z);
                }
        });
        System.out.println("field ms " + (System.currentTimeMillis() - t0));
        Mesh m = new Mesh();
        int[] cell = new int[(nx - 1) * (ny - 1) * (nz - 1)];
        Arrays.fill(cell, -1);
        int[][] corners = {{0, 0, 0}, {1, 0, 0}, {0, 1, 0}, {1, 1, 0}, {0, 0, 1}, {1, 0, 1}, {0, 1, 1}, {1, 1, 1}};
        int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        float[] cv = new float[8];
        for (int k = 0; k < nz - 1; k++)
            for (int j = 0; j < ny - 1; j++)
                for (int i = 0; i < nx - 1; i++) {
                    int mask = 0;
                    for (int c = 0; c < 8; c++) {
                        cv[c] = f[((k + corners[c][2]) * ny + j + corners[c][1]) * nx + i + corners[c][0]];
                        if (cv[c] < 0) mask |= 1 << c;
                    }
                    if (mask == 0 || mask == 255) continue;
                    double sx = 0, sy = 0, sz = 0;
                    int cnt = 0;
                    for (int[] e : edges) {
                        float a = cv[e[0]], b = cv[e[1]];
                        if ((a < 0) == (b < 0)) continue;
                        double t = a / (a - b);
                        sx += corners[e[0]][0] + (corners[e[1]][0] - corners[e[0]][0]) * t;
                        sy += corners[e[0]][1] + (corners[e[1]][1] - corners[e[0]][1]) * t;
                        sz += corners[e[0]][2] + (corners[e[1]][2] - corners[e[0]][2]) * t;
                        cnt++;
                    }
                    cell[(k * (ny - 1) + j) * (nx - 1) + i] = m.vert(x0 + (i + sx / cnt) * h, y0 + (j + sy / cnt) * h, z0 + (k + sz / cnt) * h);
                }
        // quads across every sign-changing grid edge
        for (int k = 1; k < nz - 1; k++)
            for (int j = 1; j < ny - 1; j++)
                for (int i = 1; i < nx - 1; i++) {
                    float a = f[(k * ny + j) * nx + i];
                    for (int axis = 0; axis < 3; axis++) {
                        int di = axis == 0 ? 1 : 0, dj = axis == 1 ? 1 : 0, dk = axis == 2 ? 1 : 0;
                        if (i + di >= nx || j + dj >= ny || k + dk >= nz) continue;
                        float b = f[((k + dk) * ny + j + dj) * nx + i + di];
                        if ((a < 0) == (b < 0)) continue;
                        int[] q = new int[4];
                        // the four cells around this edge
                        int[][] off = axis == 0 ? new int[][]{{0, -1, -1}, {0, 0, -1}, {0, 0, 0}, {0, -1, 0}}
                                : axis == 1 ? new int[][]{{-1, 0, -1}, {-1, 0, 0}, {0, 0, 0}, {0, 0, -1}}
                                : new int[][]{{-1, -1, 0}, {0, -1, 0}, {0, 0, 0}, {-1, 0, 0}};
                        boolean ok = true;
                        for (int c = 0; c < 4; c++) {
                            int ci = i + off[c][0], cj = j + off[c][1], ck = k + off[c][2];
                            q[c] = cell[(ck * (ny - 1) + cj) * (nx - 1) + ci];
                            if (q[c] < 0) ok = false;
                        }
                        if (!ok) continue;
                        if (a < 0) {
                            m.tri(q[0], q[1], q[2]);
                            m.tri(q[0], q[2], q[3]);
                        } else {
                            m.tri(q[0], q[2], q[1]);
                            m.tri(q[0], q[3], q[2]);
                        }
                    }
                }
        // pull every vertex onto the surface
        IntStream.range(0, m.vn).parallel().forEach(vi -> project(m.p, vi, 2));
        System.out.printf("surface nets: %d verts, %d tris%n", m.vn, m.tn);
        return m;
    }

    static void project(double[] p, int vi, int iters) {
        for (int it = 0; it < iters; it++) {
            double x = p[vi * 3], y = p[vi * 3 + 1], z = p[vi * 3 + 2];
            double d = sdf(x, y, z);
            double[] g = grad(x, y, z);
            p[vi * 3] = x - g[0] * d;
            p[vi * 3 + 1] = y - g[1] * d;
            p[vi * 3 + 2] = z - g[2] * d;
        }
    }

    // ================================================================ QEM simplification

    static final class Simplifier {
        final double[] p;
        final double[] q;
        final int nv;
        final int[] t;
        final boolean[] tdead, vdead;
        final int[] ver;
        int[][] vt;
        int[] vtn;
        int live;
        // heap of candidate collapses
        double[] hc = new double[1 << 16];
        int[] ha = new int[1 << 16], hb = new int[1 << 16], hva = new int[1 << 16], hvb = new int[1 << 16];
        int hn;

        Simplifier(Mesh m) {
            nv = m.vn;
            p = Arrays.copyOf(m.p, m.vn * 3);
            t = Arrays.copyOf(m.t, m.tn * 3);
            q = new double[nv * 10];
            tdead = new boolean[m.tn];
            vdead = new boolean[nv];
            ver = new int[nv];
            vtn = new int[nv];
            vt = new int[nv][];
            for (int i = 0; i < nv; i++) vt[i] = new int[8];
            live = m.tn;
            for (int f = 0; f < m.tn; f++) {
                for (int c = 0; c < 3; c++) addVT(t[f * 3 + c], f);
                double[] pl = plane(f);
                if (pl == null) continue;
                double a = pl[0], b = pl[1], c = pl[2], d = pl[3], w = pl[4];
                for (int k = 0; k < 3; k++) {
                    int o = t[f * 3 + k] * 10;
                    q[o] += w * a * a; q[o + 1] += w * a * b; q[o + 2] += w * a * c; q[o + 3] += w * a * d;
                    q[o + 4] += w * b * b; q[o + 5] += w * b * c; q[o + 6] += w * b * d;
                    q[o + 7] += w * c * c; q[o + 8] += w * c * d; q[o + 9] += w * d * d;
                }
            }
            for (int f = 0; f < m.tn; f++)
                for (int c = 0; c < 3; c++) {
                    int a = t[f * 3 + c], b = t[f * 3 + (c + 1) % 3];
                    if (a < b) push(a, b);
                }
        }

        void addVT(int v, int f) {
            if (vtn[v] == vt[v].length) vt[v] = Arrays.copyOf(vt[v], vt[v].length * 2);
            vt[v][vtn[v]++] = f;
        }

        void removeVT(int v, int f) {
            for (int i = 0; i < vtn[v]; i++)
                if (vt[v][i] == f) {
                    vt[v][i] = vt[v][--vtn[v]];
                    return;
                }
        }

        double[] plane(int f) {
            int a = t[f * 3], b = t[f * 3 + 1], c = t[f * 3 + 2];
            double ux = p[b * 3] - p[a * 3], uy = p[b * 3 + 1] - p[a * 3 + 1], uz = p[b * 3 + 2] - p[a * 3 + 2];
            double vx = p[c * 3] - p[a * 3], vy = p[c * 3 + 1] - p[a * 3 + 1], vz = p[c * 3 + 2] - p[a * 3 + 2];
            double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l < 1e-14) return null;
            nx /= l; ny /= l; nz /= l;
            double d = -(nx * p[a * 3] + ny * p[a * 3 + 1] + nz * p[a * 3 + 2]);
            return new double[]{nx, ny, nz, d, l * 0.5};
        }

        final double[] tgt = new double[3];

        double cost(int a, int b) {
            double[] Q = new double[10];
            for (int i = 0; i < 10; i++) Q[i] = q[a * 10 + i] + q[b * 10 + i];
            // solve the 3x3 system for the optimal point
            double a00 = Q[0], a01 = Q[1], a02 = Q[2], a11 = Q[4], a12 = Q[5], a22 = Q[7];
            double b0 = -Q[3], b1 = -Q[6], b2 = -Q[8];
            double det = a00 * (a11 * a22 - a12 * a12) - a01 * (a01 * a22 - a12 * a02) + a02 * (a01 * a12 - a11 * a02);
            double best = Double.MAX_VALUE;
            double mx = (p[a * 3] + p[b * 3]) * 0.5, my = (p[a * 3 + 1] + p[b * 3 + 1]) * 0.5, mz = (p[a * 3 + 2] + p[b * 3 + 2]) * 0.5;
            double el = Math.sqrt(sq(p[a * 3] - p[b * 3]) + sq(p[a * 3 + 1] - p[b * 3 + 1]) + sq(p[a * 3 + 2] - p[b * 3 + 2]));
            if (Math.abs(det) > 1e-18) {
                double x = (b0 * (a11 * a22 - a12 * a12) - a01 * (b1 * a22 - a12 * b2) + a02 * (b1 * a12 - a11 * b2)) / det;
                double y = (a00 * (b1 * a22 - a12 * b2) - b0 * (a01 * a22 - a12 * a02) + a02 * (a01 * b2 - b1 * a02)) / det;
                double z = (a00 * (a11 * b2 - b1 * a12) - a01 * (a01 * b2 - b1 * a02) + b0 * (a01 * a12 - a11 * a02)) / det;
                // keep the optimum near the edge, or it can fly off on flat areas
                if (sq(x - mx) + sq(y - my) + sq(z - mz) < sq(el * 1.5)) {
                    best = eval(Q, x, y, z);
                    tgt[0] = x; tgt[1] = y; tgt[2] = z;
                }
            }
            double[][] cand = {{p[a * 3], p[a * 3 + 1], p[a * 3 + 2]}, {p[b * 3], p[b * 3 + 1], p[b * 3 + 2]}, {mx, my, mz}};
            for (double[] c : cand) {
                double e = eval(Q, c[0], c[1], c[2]);
                if (e < best) {
                    best = e;
                    tgt[0] = c[0]; tgt[1] = c[1]; tgt[2] = c[2];
                }
            }
            // a gentle bias towards short edges keeps triangles well shaped
            return best + el * el * 1e-7;
        }

        static double sq(double x) {
            return x * x;
        }

        static double eval(double[] Q, double x, double y, double z) {
            return Q[0] * x * x + 2 * Q[1] * x * y + 2 * Q[2] * x * z + 2 * Q[3] * x + Q[4] * y * y + 2 * Q[5] * y * z
                    + 2 * Q[6] * y + Q[7] * z * z + 2 * Q[8] * z + Q[9];
        }

        void push(int a, int b) {
            double c = cost(a, b);
            if (hn == hc.length) {
                int n = hn * 2;
                hc = Arrays.copyOf(hc, n); ha = Arrays.copyOf(ha, n); hb = Arrays.copyOf(hb, n);
                hva = Arrays.copyOf(hva, n); hvb = Arrays.copyOf(hvb, n);
            }
            int i = hn++;
            hc[i] = c; ha[i] = a; hb[i] = b; hva[i] = ver[a]; hvb[i] = ver[b];
            while (i > 0) {
                int pp = (i - 1) >> 1;
                if (hc[pp] <= hc[i]) break;
                swap(i, pp);
                i = pp;
            }
        }

        void swap(int i, int j) {
            double c = hc[i]; hc[i] = hc[j]; hc[j] = c;
            int x = ha[i]; ha[i] = ha[j]; ha[j] = x;
            x = hb[i]; hb[i] = hb[j]; hb[j] = x;
            x = hva[i]; hva[i] = hva[j]; hva[j] = x;
            x = hvb[i]; hvb[i] = hvb[j]; hvb[j] = x;
        }

        void popTop() {
            hn--;
            swap(0, hn);
            int i = 0;
            while (true) {
                int l = i * 2 + 1, r = l + 1, s = i;
                if (l < hn && hc[l] < hc[s]) s = l;
                if (r < hn && hc[r] < hc[s]) s = r;
                if (s == i) break;
                swap(i, s);
                i = s;
            }
        }

        int[] neighbours(int v) {
            int[] out = new int[vtn[v] * 2];
            int n = 0;
            for (int i = 0; i < vtn[v]; i++) {
                int f = vt[v][i];
                for (int c = 0; c < 3; c++) {
                    int u = t[f * 3 + c];
                    if (u == v) continue;
                    boolean seen = false;
                    for (int k = 0; k < n; k++) if (out[k] == u) { seen = true; break; }
                    if (!seen) out[n++] = u;
                }
            }
            return Arrays.copyOf(out, n);
        }

        boolean flips(int v, int other, double x, double y, double z) {
            for (int i = 0; i < vtn[v]; i++) {
                int f = vt[v][i];
                int a = t[f * 3], b = t[f * 3 + 1], c = t[f * 3 + 2];
                if (a == other || b == other || c == other) continue; // will be removed
                double[] P = new double[9];
                for (int k = 0; k < 3; k++) {
                    int u = t[f * 3 + k];
                    if (u == v) { P[k * 3] = x; P[k * 3 + 1] = y; P[k * 3 + 2] = z; } else {
                        P[k * 3] = p[u * 3]; P[k * 3 + 1] = p[u * 3 + 1]; P[k * 3 + 2] = p[u * 3 + 2];
                    }
                }
                double[] n0 = normalOf(p[a * 3], p[a * 3 + 1], p[a * 3 + 2], p[b * 3], p[b * 3 + 1], p[b * 3 + 2], p[c * 3], p[c * 3 + 1], p[c * 3 + 2]);
                double[] n1 = normalOf(P[0], P[1], P[2], P[3], P[4], P[5], P[6], P[7], P[8]);
                if (n1 == null || n0 == null) return true;
                if (n0[0] * n1[0] + n0[1] * n1[1] + n0[2] * n1[2] < 0.3) return true;
                // reject slivers
                if (n1[3] < 0.012) return true;
            }
            return false;
        }

        static double[] normalOf(double ax, double ay, double az, double bx, double by, double bz, double cx, double cy, double cz) {
            double ux = bx - ax, uy = by - ay, uz = bz - az, vx = cx - ax, vy = cy - ay, vz = cz - az;
            double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l < 1e-16) return null;
            double e = Math.max(ux * ux + uy * uy + uz * uz, Math.max(vx * vx + vy * vy + vz * vz, sq(cx - bx) + sq(cy - by) + sq(cz - bz)));
            return new double[]{nx / l, ny / l, nz / l, l * 0.5 / e}; // [3] = area / longest edge^2
        }

        void run(int targetTris) {
            while (live > targetTris && hn > 0) {
                int a = ha[0], b = hb[0], va = hva[0], vb = hvb[0];
                popTop();
                if (vdead[a] || vdead[b] || ver[a] != va || ver[b] != vb) continue;
                cost(a, b);
                double x = tgt[0], y = tgt[1], z = tgt[2];
                // link condition: the edge's endpoints share exactly two neighbours
                int[] na = neighbours(a), nb = neighbours(b);
                int shared = 0;
                for (int u : na) for (int w : nb) if (u == w) shared++;
                if (shared != 2) continue;
                if (flips(a, b, x, y, z) || flips(b, a, x, y, z)) continue;
                // collapse b into a
                p[a * 3] = x; p[a * 3 + 1] = y; p[a * 3 + 2] = z;
                for (int i = 0; i < 10; i++) q[a * 10 + i] += q[b * 10 + i];
                int[] fb = Arrays.copyOf(vt[b], vtn[b]);
                for (int f : fb) {
                    boolean hasA = t[f * 3] == a || t[f * 3 + 1] == a || t[f * 3 + 2] == a;
                    if (hasA) {
                        tdead[f] = true;
                        live--;
                        for (int c = 0; c < 3; c++) {
                            int u = t[f * 3 + c];
                            if (u != b) removeVT(u, f);
                        }
                    } else {
                        for (int c = 0; c < 3; c++) if (t[f * 3 + c] == b) t[f * 3 + c] = a;
                        addVT(a, f);
                    }
                }
                vtn[b] = 0;
                vdead[b] = true;
                ver[a]++;
                for (int u : neighbours(a)) push(Math.min(a, u), Math.max(a, u));
            }
        }

        Mesh result() {
            Mesh m = new Mesh();
            int[] remap = new int[nv];
            Arrays.fill(remap, -1);
            for (int f = 0; f < tdead.length; f++) {
                if (tdead[f]) continue;
                int[] id = new int[3];
                for (int c = 0; c < 3; c++) {
                    int u = t[f * 3 + c];
                    if (remap[u] < 0) remap[u] = m.vert(p[u * 3], p[u * 3 + 1], p[u * 3 + 2]);
                    id[c] = remap[u];
                }
                if (id[0] == id[1] || id[1] == id[2] || id[0] == id[2]) continue;
                m.tri(id[0], id[1], id[2]);
            }
            return m;
        }
    }

    // ================================================================ explicit parts

    static final class Part {
        final ArrayList<double[]> verts = new ArrayList<>(); // x,y,z, nx,ny,nz, bone, material, bone b, weight of bone
        final ArrayList<int[]> tris = new ArrayList<>();

        void vert(double[] p, double nx, double ny, double nz, int bone, int mat) {
            verts.add(new double[]{p[0], p[1], p[2], nx, ny, nz, bone, mat, bone, 1});
        }
    }

    static final boolean DEBUG_TEETH = Boolean.getBoolean("debugTeeth");
    static final int MAT_SKIN = 0, MAT_MOUTH = 1, MAT_TOOTH = 2, MAT_CLAW = 3, MAT_EYE = 4, MAT_SPIT = 5, MAT_SINEW = 6;

    /**
     * A curved horn-like spike (teeth, claws): from base along d, curling by `bend` towards
     * curlDir. With `wide` the cross-section is an ellipse, `flat` times as deep across `wide` as
     * along it, and the radius falls off as 1 - t^taper; without, it is round (claws slightly
     * flattened) and falls off almost linearly.
     */
    static void spike(Part part, double[] base, double[] d, double[] curlDir, double len, double r, double bend,
                      int bone, int mat, int seg, double[] wide, double flat, double taper) {
        int rings = 6;
        double[] dd = norm(d);
        double[][] centres = new double[rings + 1][];
        double[][] dirs = new double[rings + 1][];
        double[] pos = base.clone();
        double[] dir = dd.clone();
        for (int i = 0; i <= rings; i++) {
            centres[i] = pos.clone();
            dirs[i] = dir.clone();
            double step = len / rings;
            pos = add3(pos, dir, step);
            dir = norm(add3(dir, curlDir, bend / rings));
        }
        int start = part.verts.size();
        for (int i = 0; i <= rings; i++) {
            double tt = i / (double) rings;
            double rad = (wide != null ? r * (1 - Math.pow(tt, taper)) : r * Math.pow(1 - tt, 0.85)) + (i == rings ? 0 : 0.0002);
            double[] dz = dirs[i];
            double[] ex, ey;
            if (wide != null) {
                double k = wide[0] * dz[0] + wide[1] * dz[1] + wide[2] * dz[2];
                ex = norm(v(wide[0] - dz[0] * k, wide[1] - dz[1] * k, wide[2] - dz[2] * k));
            } else {
                ex = norm(Math.abs(dz[1]) < 0.9 ? cross(dz, v(0, 1, 0)) : cross(dz, v(1, 0, 0)));
            }
            ey = cross(dz, ex);
            for (int s = 0; s < seg; s++) {
                double a = 2 * Math.PI * s / seg;
                double ca = Math.cos(a), sa = Math.sin(a);
                double px, py, pz, nx, ny, nz;
                if (wide != null) {
                    px = (ex[0] * ca + ey[0] * sa * flat) * rad;
                    py = (ex[1] * ca + ey[1] * sa * flat) * rad;
                    pz = (ex[2] * ca + ey[2] * sa * flat) * rad;
                    nx = ex[0] * ca * flat + ey[0] * sa;
                    ny = ex[1] * ca * flat + ey[1] * sa;
                    nz = ex[2] * ca * flat + ey[2] * sa;
                    double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    nx /= l; ny /= l; nz /= l;
                } else {
                    nx = ex[0] * ca + ey[0] * sa;
                    ny = ex[1] * ca + ey[1] * sa;
                    nz = ex[2] * ca + ey[2] * sa;
                    // flatten claws slightly sideways
                    double fl = mat == MAT_CLAW ? (0.75 + 0.25 * Math.abs(sa)) : 1;
                    px = nx * rad * fl;
                    py = ny * rad * fl;
                    pz = nz * rad * fl;
                }
                part.vert(v(centres[i][0] + px, centres[i][1] + py, centres[i][2] + pz),
                        nx * 0.9 + dz[0] * 0.3, ny * 0.9 + dz[1] * 0.3, nz * 0.9 + dz[2] * 0.3, bone, mat);
            }
        }
        int tip = part.verts.size();
        double[] end = add3(centres[rings], dirs[rings], len * 0.02);
        part.vert(end, dirs[rings][0], dirs[rings][1], dirs[rings][2], bone, mat);
        for (int i = 0; i < rings; i++)
            for (int s = 0; s < seg; s++) {
                int a = start + i * seg + s, b = start + i * seg + (s + 1) % seg;
                int c = a + seg, e = b + seg;
                part.tris.add(new int[]{a, b, e});
                part.tris.add(new int[]{a, e, c});
            }
        for (int s = 0; s < seg; s++) {
            int a = start + rings * seg + s, b = start + rings * seg + (s + 1) % seg;
            part.tris.add(new int[]{a, b, tip});
        }
    }

    /**
     * A thread of spit from a (carried by bone ba) to b (carried by bb), thinner in the middle.
     * The weights run linearly from one bone to the other, so when the jaw drops the thread
     * stretches and sags.
     */
    static void strand(Part part, double[] a, double[] b, double r, int ba, int bb, int seg, int mat) {
        int rings = 10;
        double[] dz = norm(v(b[0] - a[0], b[1] - a[1], b[2] - a[2]));
        double[] ex = norm(Math.abs(dz[1]) < 0.9 ? cross(dz, v(0, 1, 0)) : cross(dz, v(1, 0, 0)));
        double[] ey = cross(dz, ex);
        int start = part.verts.size();
        for (int i = 0; i <= rings; i++) {
            double t = i / (double) rings;
            // thinner in the middle, and lumpy
            double rad = r * (0.4 + 0.6 * Math.pow(Math.abs(2 * t - 1), 1.5)) * (0.8 + 0.4 * Math.abs(Math.sin(t * 17 + a[0] * 900)));
            double[] c = v(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t);
            for (int s = 0; s < seg; s++) {
                double ang = 2 * Math.PI * s / seg;
                double nx = ex[0] * Math.cos(ang) + ey[0] * Math.sin(ang);
                double ny = ex[1] * Math.cos(ang) + ey[1] * Math.sin(ang);
                double nz = ex[2] * Math.cos(ang) + ey[2] * Math.sin(ang);
                part.verts.add(new double[]{c[0] + nx * rad, c[1] + ny * rad, c[2] + nz * rad, nx, ny, nz, ba, mat, bb, 1 - t});
            }
        }
        for (int i = 0; i < rings; i++)
            for (int s = 0; s < seg; s++) {
                int p0 = start + i * seg + s, p1 = start + i * seg + (s + 1) % seg;
                part.tris.add(new int[]{p0, p1, p1 + seg});
                part.tris.add(new int[]{p0, p1 + seg, p0 + seg});
            }
    }

    static double[] cross(double[] a, double[] b) {
        return v(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]);
    }

    static void sphere(Part part, double[] c, double r, int bone, int mat) {
        int seg = 12, rings = 8;
        int start = part.verts.size();
        for (int j = 0; j <= rings; j++) {
            double ph = Math.PI * j / rings;
            for (int i = 0; i <= seg; i++) {
                double th = 2 * Math.PI * i / seg;
                double nx = Math.sin(ph) * Math.cos(th), ny = Math.cos(ph), nz = Math.sin(ph) * Math.sin(th);
                part.vert(v(c[0] + nx * r, c[1] + ny * r, c[2] + nz * r), nx, ny, nz, bone, mat);
            }
        }
        for (int j = 0; j < rings; j++)
            for (int i = 0; i < seg; i++) {
                int a = start + j * (seg + 1) + i, b = a + 1, cc = a + seg + 1, d = cc + 1;
                part.tris.add(new int[]{a, d, cc}); // counter-clockwise seen from outside
                part.tris.add(new int[]{a, b, d});
            }
    }

    /** Teeth bases: where a ray from inside the jaw, along d, comes out of the gum. */
    static double[] gumExit(double[] inside, double[] d) {
        if (sdf(inside[0], inside[1], inside[2]) > -0.0005) return null;
        double[] p = inside.clone();
        for (int i = 0; i < 60; i++) {
            p = add3(p, d, 0.0005);
            if (sdf(p[0], p[1], p[2]) > 0) return p;
        }
        return null;
    }

    static Part buildParts(boolean hi) {
        Part part = new Part();
        Random r = new Random(7);
        int seg = hi ? 7 : 5;
        // teeth, bared to the roots by the shrunken gums: crowded, crooked and uneven; some
        // snapped off, a few grown into fangs, and in the upper jaw a shorter row behind the first
        int teeth = 0, lost = 0;
        for (int jaw = 0; jaw < 2; jaw++) {
            boolean up = jaw == 0;
            for (int row = 0; row < (hi && up ? 2 : 1); row++) {
                int n = row == 0 ? (hi ? 17 : 12) : 8;
                for (int i = 0; i < n; i++) {
                    double s = -1 + 2 * (i + 0.5 + (r.nextDouble() - 0.5) * 0.7) / n;
                    s = clamp(s, -0.97, 0.97) * (row == 0 ? 1 : 0.75);
                    double roll = r.nextDouble(), kind = r.nextDouble();
                    double w = up ? 0.041 : 0.037;
                    double x = w * s;
                    double z = (up ? 0.098 : 0.087) - (up ? 0.034 : 0.03) * s * s - row * 0.008;
                    double y = up ? 2.069 - 0.004 * s * s : 2.047 + 0.004 * s * s;
                    boolean fang = row == 0 && kind < 0.2, broken = !fang && kind > 0.86;
                    double len = (up ? 0.014 : 0.011) + 0.007 * r.nextDouble();
                    if (fang) len += 0.011 + 0.01 * r.nextDouble();
                    if (broken) len *= 0.4;
                    if (row == 1) len *= 0.75;
                    double rad = 0.0026 + 0.001 * r.nextDouble() + (fang ? 0.0011 : 0);
                    // crooked: splayed out at the sides, leaning out of the mouth at the front
                    double[] d = norm(v(s * 0.3 + (r.nextDouble() - 0.5) * 0.4, up ? -1 : 1,
                            0.15 + 0.25 * (1 - Math.abs(s)) + (r.nextDouble() - 0.5) * 0.35));
                    double[] wide = norm(v(w, 0, -0.068 * s));
                    double taper = fang ? 0.9 : broken ? 3.5 : 1.3 + r.nextDouble();
                    double bend = 0.15 + r.nextDouble() * 0.3;
                    if (row == 0 && roll < 0.07) { lost++; continue; }              // one fell out
                    double back = up ? 0.012 : 0.014;
                    double[] start = v(x - d[0] * back, y - d[1] * back, z - d[2] * back);
                    double[] base = gumExit(start, d);
                    if (base == null) { lost++; if (DEBUG_TEETH) System.out.printf("  no gum for %s tooth at s %.2f%n", up ? "upper" : "lower", s); continue; }
                    base = add3(base, d, -0.002);                                 // set into the gum
                    spike(part, base, d, v(0, 0, -1), len + 0.002, rad, bend, up ? HEAD : JAW, MAT_TOOTH, seg, wide, 0.62, taper);
                    teeth++;
                }
            }
        }
        // threads of spit between the jaws, out of sight until it opens its mouth
        double[][] spit = {{-0.93, 0.0011}, {-0.42, 0.0008}, {0.3, 0.0009}, {0.95, 0.0012}};
        for (double[] sp : spit) {
            if (!hi && Math.abs(sp[0]) < 0.9) continue;
            double s = sp[0];
            double x = 0.044 * s, z = 0.088 - 0.036 * s * s;
            strand(part, v(x, 2.0705, z - 0.004), v(x * 0.95 + 0.002, 2.0455, z - 0.007), sp[1], HEAD, JAW, hi ? 6 : 4, MAT_SPIT);
        }
        // strings of flesh in the corners of the mouth: when the jaw drops they stretch out thin
        double[][] sinew = {{0.047, 0.061, 0.0026}, {0.043, 0.05, 0.002}};
        for (int s = -1; s <= 1; s += 2)
            for (int i = 0; i < (hi ? sinew.length : 1); i++) {
                double[] sn = sinew[i];
                strand(part, v(sn[0] * s, 2.0695, sn[1]), v(sn[0] * s * 0.96, 2.0465, sn[1] - 0.005), sn[2], HEAD, JAW, hi ? 6 : 4, MAT_SINEW);
            }
        // claws on every finger and toe
        for (double[] c : CLAW_BASES) {
            double[] d = v(c[3], c[4], c[5]);
            double s = c[9];
            // claws hook towards the palm / ground
            double[] curl = norm(v(-s * 0.7, -0.3, 0.2));
            boolean toe = (int) c[8] == side(FOOT, (int) s);
            if (toe) curl = v(0, -1, -0.2);
            spike(part, v(c[0] - d[0] * 0.004, c[1] - d[1] * 0.004, c[2] - d[2] * 0.004), d, curl, c[6], c[7], toe ? 0.9 : 1.2,
                    (int) c[8], MAT_CLAW, seg, null, 1, 0);
            if (hi && c == CLAW_BASES.get(1)) {
                double[] tip = part.verts.get(part.verts.size() - 1);
                System.out.printf("right middle claw tip (%.4f, %.4f, %.4f)%n", tip[0], tip[1], tip[2]);
            }
        }
        for (double[] e : EYES) sphere(part, v(e[0], e[1], e[2]), e[3], HEAD, MAT_EYE);
        System.out.println((hi ? "LOD0" : "LOD1") + " teeth " + teeth + " (" + lost + " missing)");
        return part;
    }

    // ================================================================ baking and output

    static final class Out {
        float[] pos;
        byte[] nrm;
        byte[] skin; // b0, b1, w0, mat
        byte[] extra; // ao, thickness, 0, 0
        int[] idx;
        int vn;
    }

    static Out bake(Mesh body, Part parts) {
        int nb = body.vn, np = parts.verts.size();
        Out o = new Out();
        o.vn = nb + np;
        o.pos = new float[o.vn * 3];
        o.nrm = new byte[o.vn * 4];
        o.skin = new byte[o.vn * 4];
        o.extra = new byte[o.vn * 4];
        o.idx = new int[(body.tn + parts.tris.size()) * 3];
        IntStream.range(0, nb).parallel().forEach(i -> {
            double x = body.p[i * 3], y = body.p[i * 3 + 1], z = body.p[i * 3 + 2];
            double[] g = grad(x, y, z);
            int[] b = new int[2];
            double[] w = new double[1];
            boneWeights(x, y, z, b, w);
            // inside of the mouth and down the throat is wet and dark
            boolean mouth = Math.abs(x) < 0.062 && y > 2.03 && y < 2.085 && z > 0.01 && z < 0.12
                    && g[2] < 0.6 && insideMouth(x, y, z) || inThroat(x, y, z);
            write(o, i, x, y, z, g, b[0], b[1], w[0], mouth ? MAT_MOUTH : MAT_SKIN);
        });
        IntStream.range(0, np).parallel().forEach(k -> {
            double[] pv = parts.verts.get(k);
            double l = Math.sqrt(pv[3] * pv[3] + pv[4] * pv[4] + pv[5] * pv[5]);
            int mat = (int) pv[7];
            write(o, nb + k, pv[0], pv[1], pv[2], v(pv[3] / l, pv[4] / l, pv[5] / l), (int) pv[6], (int) pv[8], pv[9], mat);
            // teeth and spit are baked with the mouth shut, buried in each other: occlusion from
            // the field would leave them black once it opens
            if (mat == MAT_TOOTH) {
                double back = clamp(Math.abs(pv[0]) / 0.045, 0, 1);
                o.extra[(nb + k) * 4] = (byte) Math.round((0.92 - 0.45 * back * back) * 255);
            } else if (mat == MAT_SPIT || mat == MAT_SINEW) {
                o.extra[(nb + k) * 4] = (byte) Math.round(0.75 * 255);
            }
        });
        System.arraycopy(body.t, 0, o.idx, 0, body.tn * 3);
        int at = body.tn * 3;
        for (int[] t : parts.tris) {
            o.idx[at++] = t[0] + nb;
            o.idx[at++] = t[1] + nb;
            o.idx[at++] = t[2] + nb;
        }
        return o;
    }

    static boolean insideMouth(double x, double y, double z) {
        // distance to the mouth cavity ellipsoid
        double ex = x / 0.06, ey = (y - 2.058) / 0.022, ez = (z - 0.064) / 0.06;
        return ex * ex + ey * ey + ez * ez < 1.0;
    }

    static boolean inThroat(double x, double y, double z) {
        // near the axis of the throat, from the back of the mouth down into the neck
        double ax = 0, ay = 2.058, az = 0.03, bx = 0, by = 2.0, bz = -0.004;
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double t = clamp(((x - ax) * dx + (y - ay) * dy + (z - az) * dz) / (dx * dx + dy * dy + dz * dz), 0, 1);
        double qx = x - ax - dx * t, qy = y - ay - dy * t, qz = z - az - dz * t;
        return qx * qx + qy * qy + qz * qz < 0.021 * 0.021;
    }

    static void write(Out o, int i, double x, double y, double z, double[] n, int b0, int b1, double w0, int mat) {
        o.pos[i * 3] = (float) x;
        o.pos[i * 3 + 1] = (float) y;
        o.pos[i * 3 + 2] = (float) z;
        o.nrm[i * 4] = (byte) Math.round(clamp(n[0], -1, 1) * 127);
        o.nrm[i * 4 + 1] = (byte) Math.round(clamp(n[1], -1, 1) * 127);
        o.nrm[i * 4 + 2] = (byte) Math.round(clamp(n[2], -1, 1) * 127);
        o.skin[i * 4] = (byte) b0;
        o.skin[i * 4 + 1] = (byte) b1;
        o.skin[i * 4 + 2] = (byte) Math.round(clamp(w0, 0, 1) * 255);
        o.skin[i * 4 + 3] = (byte) mat;
        // ambient occlusion: how much the body closes in around this point
        double occ = 0;
        double[] steps = {0.006, 0.014, 0.03, 0.06, 0.1};
        double wsum = 0;
        for (int s = 0; s < steps.length; s++) {
            double t = steps[s];
            double d = sdf(x + n[0] * t, y + n[1] * t, z + n[2] * t);
            double wt = 1.0 / (1 + s);
            occ += wt * clamp((t - d) / t, 0, 1);
            wsum += wt;
        }
        double ao = clamp(1 - occ / wsum * 1.6, 0.05, 1);
        // thickness: how quickly we come out the other side going inwards
        double thick = 0;
        double[] in = {0.005, 0.01, 0.02, 0.035};
        for (double t : in) if (sdf(x - n[0] * t, y - n[1] * t, z - n[2] * t) < 0) thick += 0.25;
        o.extra[i * 4] = (byte) Math.round(ao * 255);
        o.extra[i * 4 + 1] = (byte) Math.round(thick * 255);
    }

    public static void main(String[] args) throws Exception {
        String out = args.length > 0 ? args[0] : "app/src/main/assets/creature.bin";
        double cell = (args.length > 1 ? Double.parseDouble(args[1]) : 2.6) / 1000.0;
        int lod0 = args.length > 2 ? Integer.parseInt(args[2]) : 42000;
        int lod1 = args.length > 3 ? Integer.parseInt(args[3]) : 11000;
        joints();
        sculpt();
        // shoulders, arms and hands are never ribbed
        for (Prim p : PRIMS)
            for (int sd = -1; sd <= 1; sd += 2)
                for (int b = CLAV; b <= FING; b++)
                    if (p.bone == side(b, sd) && p.region == 0) p.region = 2;
        System.out.println("primitives " + PRIMS.size());
        long t0 = System.currentTimeMillis();
        Mesh raw = surfaceNets(cell);
        System.out.println("nets ms " + (System.currentTimeMillis() - t0));
        t0 = System.currentTimeMillis();
        Simplifier s = new Simplifier(raw);
        s.run(lod0);
        Mesh m0 = s.result();
        IntStream.range(0, m0.vn).parallel().forEach(vi -> project(m0.p, vi, 1));
        System.out.printf("LOD0 %d verts %d tris (%d ms)%n", m0.vn, m0.tn, System.currentTimeMillis() - t0);
        s.run(lod1);
        Mesh m1 = s.result();
        IntStream.range(0, m1.vn).parallel().forEach(vi -> project(m1.p, vi, 1));
        System.out.printf("LOD1 %d verts %d tris%n", m1.vn, m1.tn);
        Out o0 = bake(m0, buildParts(true)), o1 = bake(m1, buildParts(false));

        try (DataOutputStream d = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            ByteBuffer hdr = ByteBuffer.allocate(8 + NAMES.length * 16).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put(new byte[]{'H', 'C', 'R', '1'});
            hdr.putInt(NAMES.length);
            for (int b = 0; b < NAMES.length; b++) {
                hdr.putInt(PARENT[b]);
                hdr.putFloat((float) JOINT[b][0]);
                hdr.putFloat((float) JOINT[b][1]);
                hdr.putFloat((float) JOINT[b][2]);
            }
            d.write(hdr.array());
            ByteBuffer lc = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(2);
            d.write(lc.array());
            for (Out o : new Out[]{o0, o1}) {
                ByteBuffer b = ByteBuffer.allocate(8 + o.vn * 24 + o.idx.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                b.putInt(o.vn).putInt(o.idx.length);
                for (int i = 0; i < o.vn; i++) {
                    b.putFloat(o.pos[i * 3]).putFloat(o.pos[i * 3 + 1]).putFloat(o.pos[i * 3 + 2]);
                    b.put(o.nrm, i * 4, 4).put(o.skin, i * 4, 4).put(o.extra, i * 4, 4);
                }
                for (int i : o.idx) b.putInt(i);
                d.write(b.array());
            }
        }
        System.out.printf("wrote %s: LOD0 %d verts / %d tris, LOD1 %d verts / %d tris%n", out, o0.vn, o0.idx.length / 3,
                o1.vn, o1.idx.length / 3);
    }
}
