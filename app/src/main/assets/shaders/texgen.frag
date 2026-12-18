#version 300 es
precision highp float;
precision highp int;

// Paints one layer of the material texture arrays (or the macro-noise texture) on the GPU.
uniform int uLayer;
uniform float uSize;

layout(location = 0) out vec4 oAlb;   // rgb = sqrt(albedo), a = roughness
layout(location = 1) out vec4 oNrm;   // rg = tangent normal, b = ao, a = height

struct Surf {
    vec3 alb;
    float rough;
    float h;
    float ao;
};

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

vec2 hash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

// Tileable value noise: lattice wraps every `per` cells.
float vnoise(vec2 p, vec2 per) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash12(mod(i, per));
    float b = hash12(mod(i + vec2(1.0, 0.0), per));
    float c = hash12(mod(i + vec2(0.0, 1.0), per));
    float d = hash12(mod(i + vec2(1.0, 1.0), per));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(vec2 p, vec2 per, int oct) {
    float s = 0.0, a = 0.5, n = 0.0;
    for (int i = 0; i < 8; i++) {
        if (i >= oct) break;
        s += a * vnoise(p, per);
        n += a;
        p *= 2.0;
        per *= 2.0;
        a *= 0.5;
    }
    return s / n;
}

// Tileable Voronoi: x = distance to nearest feature, y = distance to nearest cell edge.
vec2 voronoi(vec2 p, vec2 per) {
    vec2 n = floor(p);
    vec2 f = fract(p);
    vec2 mr = vec2(0.0);
    vec2 mg = vec2(0.0);
    float md = 8.0;
    for (int j = -1; j <= 1; j++)
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 r = g + hash22(mod(n + g, per)) - f;
            float d = dot(r, r);
            if (d < md) { md = d; mr = r; mg = g; }
        }
    float ed = 8.0;
    for (int j = -2; j <= 2; j++)
        for (int i = -2; i <= 2; i++) {
            vec2 g = mg + vec2(float(i), float(j));
            vec2 r = g + hash22(mod(n + g, per)) - f;
            vec2 dd = r - mr;
            if (dot(dd, dd) > 1e-5) ed = min(ed, dot(0.5 * (mr + r), normalize(dd)));
        }
    return vec2(sqrt(md), ed);
}

// Distance from p to segment ab.
float seg(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a, ba = b - a;
    float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);
    return length(pa - ba * h);
}

// ------------------------------------------------------------------ brick (2 m tile)
Surf brick(vec2 uv) {
    Surf s;
    const float COLS = 8.0, ROWS = 28.0;
    vec2 g = vec2(uv.x * COLS, uv.y * ROWS);
    float row = floor(g.y);
    g.x += mod(row, 2.0) * 0.5;
    vec2 cell = floor(g);
    vec2 f = fract(g);
    vec2 id = vec2(mod(cell.x, COLS), mod(cell.y, ROWS));
    float r1 = hash12(id * 1.37 + 3.1), r2 = hash12(id * 2.11 + 7.7), r3 = hash12(id * 5.3 + 1.3);
    vec2 sizeM = vec2(2.0 / COLS, 2.0 / ROWS);
    vec2 dm = min(f, 1.0 - f) * sizeM;
    float edge = min(dm.x, dm.y);
    float chip = (fbm(uv * 72.0, vec2(72.0), 3) - 0.5) * 0.011;
    float e = edge - 0.0055 + chip;
    float mask = smoothstep(0.0, 0.003, e);
    float bevel = smoothstep(0.0, 0.007, e);
    float pits = fbm(uv * 300.0, vec2(300.0), 2);
    float face = fbm(uv * 40.0 + r1 * 13.0, vec2(40.0), 3);
    s.h = mix(0.22 + 0.12 * fbm(uv * 140.0, vec2(140.0), 2),
              0.72 + 0.18 * bevel + 0.1 * face - 0.18 * smoothstep(0.58, 0.8, pits), mask);
    vec3 base = mix(vec3(0.24, 0.10, 0.065), vec3(0.15, 0.075, 0.055), r1);
    base = mix(base, vec3(0.08, 0.05, 0.045), step(0.85, r2));          // over-fired, almost black
    base = mix(base, vec3(0.30, 0.20, 0.15), step(0.92, r3) * 0.8);      // pale salmon brick
    base *= 0.7 + 0.6 * fbm(uv * 180.0, vec2(180.0), 3);
    vec3 mortar = vec3(0.20, 0.19, 0.17) * (0.65 + 0.6 * fbm(uv * 96.0, vec2(96.0), 3));
    vec3 alb = mix(mortar, base, mask);
    float eff = smoothstep(0.6, 0.85, fbm(uv * vec2(5.0, 8.0), vec2(5.0, 8.0), 5));
    alb = mix(alb, vec3(0.42, 0.41, 0.38), eff * (0.65 - mask * 0.3));
    float dirt = fbm(uv * 12.0, vec2(12.0), 4);
    alb *= 0.6 + 0.6 * dirt;
    s.alb = alb;
    s.rough = mix(0.96, 0.84, mask) - 0.2 * smoothstep(0.62, 0.8, dirt);
    s.ao = mix(0.45, 1.0, smoothstep(-0.004, 0.006, e));
    return s;
}

// ------------------------------------------------------------------ poured concrete (2 m tile)
Surf concrete(vec2 uv) {
    Surf s;
    float n1 = fbm(uv * 8.0, vec2(8.0), 5);
    float n2 = fbm(uv * 64.0, vec2(64.0), 3);
    float fy = fract(uv.y * 4.0), fx = fract(uv.x * 2.0);
    float dj = min(min(fy, 1.0 - fy) * 0.5, min(fx, 1.0 - fx) * 1.0);
    float joint = 1.0 - smoothstep(0.0015, 0.005, dj);
    vec2 th = vec2(fract(uv.x * 4.0), fract(uv.y * 4.0)) - 0.5;
    float tie = 1.0 - smoothstep(0.018, 0.03, length(th));
    vec2 holeId = floor(uv * 4.0);
    float rustStain = exp(-abs(th.x) * 40.0) * smoothstep(0.0, -0.45, th.y) * step(th.y, 0.0)
                      * step(0.4, hash12(holeId + 5.0)) * (1.0 - tie);
    float bug = smoothstep(0.74, 0.86, fbm(uv * 180.0, vec2(180.0), 2)) * step(0.5, n1);
    s.h = 0.62 + 0.1 * n2 - 0.4 * tie - 0.35 * bug + 0.06 * joint;
    vec3 c = vec3(0.22, 0.215, 0.205) * (0.7 + 0.6 * n1) * (0.88 + 0.24 * n2);
    float streak = fbm(vec2(uv.x * 40.0, uv.y * 2.0), vec2(40.0, 2.0), 4);
    c *= 1.0 - smoothstep(0.55, 0.78, streak) * 0.45;
    c = mix(c, vec3(0.16, 0.08, 0.035), rustStain * 0.8);
    float mold = smoothstep(0.62, 0.8, fbm(uv * 9.0 + 3.0, vec2(9.0), 5));
    c = mix(c, vec3(0.035, 0.04, 0.025), mold * 0.85);
    c *= 1.0 - tie * 0.7 - bug * 0.5;
    s.alb = c;
    s.rough = 0.92 - 0.25 * smoothstep(0.55, 0.78, streak);
    s.ao = 1.0 - tie * 0.6 - bug * 0.5 - joint * 0.25;
    return s;
}

// ------------------------------------------------------------------ old ceramic tiles (2 m tile)
Surf tiles(vec2 uv) {
    Surf s;
    const float N = 12.0;
    vec2 g = uv * N;
    vec2 id = mod(floor(g), N);
    vec2 f = fract(g);
    float tm = 2.0 / N;
    vec2 dm = min(f, 1.0 - f) * tm;
    float e = min(dm.x, dm.y) - 0.0022;
    float r1 = hash12(id + 11.3), r2 = hash12(id * 1.7 + 4.1), r3 = hash12(id * 3.3 + 1.9);
    float mask = smoothstep(0.0, 0.001, e);
    float bevel = smoothstep(0.0, 0.005, e);
    vec2 vo = voronoi(uv * N * 1.6, vec2(N * 1.6));
    float crack = r2 < 0.25 ? 1.0 - smoothstep(0.0, 0.03, vo.y) : 0.0;
    vec3 glaze = mix(vec3(0.33, 0.37, 0.31), vec3(0.4, 0.37, 0.27), r3);
    glaze *= 0.88 + 0.12 * fbm(uv * 64.0, vec2(64.0), 3);
    float grime = fbm(uv * 10.0, vec2(10.0), 5);
    vec3 grout = vec3(0.14, 0.125, 0.10) * (0.7 + 0.6 * fbm(uv * 128.0, vec2(128.0), 2));
    if (r1 < 0.07) {
        // tile fell off: combed adhesive on concrete
        s.h = 0.12 + 0.06 * sin((f.x + f.y) * 70.0);
        s.alb = vec3(0.2, 0.19, 0.16) * (0.8 + 0.4 * fbm(uv * 200.0, vec2(200.0), 2));
        s.rough = 0.95;
        s.ao = 0.65;
    } else {
        s.h = mix(0.32, 0.72 + 0.12 * bevel, mask) - crack * 0.25;
        s.alb = mix(grout, glaze, mask);
        s.alb = mix(s.alb, vec3(0.05, 0.04, 0.03), crack * 0.85);
        s.rough = mix(0.92, 0.1 + 0.25 * grime, mask);
        s.ao = mix(0.55, 1.0, bevel);
    }
    s.alb *= 0.5 + 0.6 * grime;
    float stain = smoothstep(0.5, 0.85, fbm(uv * vec2(4.0, 6.0), vec2(4.0, 6.0), 5));
    s.alb = mix(s.alb, s.alb * vec3(0.62, 0.48, 0.3), stain);
    s.rough = mix(s.rough, 0.7, stain * 0.7);
    // grime collects along the grout and in the lower edge of every tile
    float dirt = (1.0 - smoothstep(0.0, 0.03, e)) * mask + smoothstep(0.75, 1.0, 1.0 - f.y) * 0.25;
    s.alb *= 1.0 - 0.35 * dirt * (0.5 + grime);
    s.rough = max(s.rough, 0.22 + 0.2 * grime);
    return s;
}

// ------------------------------------------------------------------ wet concrete floor (2 m tile)
Surf floorTex(vec2 uv) {
    Surf s;
    float n1 = fbm(uv * 6.0, vec2(6.0), 5);
    float n2 = fbm(uv * 96.0, vec2(96.0), 3);
    vec2 fj = min(fract(uv * 2.0), 1.0 - fract(uv * 2.0));
    float j = 1.0 - smoothstep(0.003, 0.008, min(fj.x, fj.y));
    vec2 vo = voronoi(uv * 4.0, vec2(4.0));
    float crack = (1.0 - smoothstep(0.0, 0.014, vo.y + (n2 - 0.5) * 0.012))
                  * step(0.5, fbm(uv * 3.0 + 7.0, vec2(3.0), 3));
    float wetN = fbm(uv * 3.0, vec2(3.0), 5);
    float puddle = smoothstep(0.585, 0.6, wetN);
    float damp = smoothstep(0.46, 0.585, wetN);
    vec3 c = vec3(0.17, 0.165, 0.155) * (0.7 + 0.6 * n1) * (0.85 + 0.3 * n2);
    float grit = smoothstep(0.74, 0.86, fbm(uv * 220.0, vec2(220.0), 2));
    c *= 1.0 - grit * 0.55;
    float st = smoothstep(0.6, 0.82, fbm(uv * 9.0 + 2.0, vec2(9.0), 4));
    c = mix(c, vec3(0.06, 0.035, 0.025), st * 0.6);
    c *= mix(1.0, 0.45, damp);
    s.h = 0.7 + 0.08 * n2 - j * 0.4 - crack * 0.35 - grit * 0.06;
    s.h = mix(s.h, 0.64, puddle);
    s.alb = c * (1.0 - j * 0.5 - crack * 0.6);
    s.rough = mix(mix(0.88, 0.4, damp), 0.03, puddle);
    s.ao = 1.0 - j * 0.45 - crack * 0.45;
    return s;
}

// ------------------------------------------------------------------ board-formed ceiling (2 m tile)
Surf ceilTex(vec2 uv) {
    Surf s;
    float bf = fract(uv.y * 12.0);
    float line = 1.0 - smoothstep(0.0, 0.05, min(bf, 1.0 - bf));
    float grain = fbm(vec2(uv.x * 6.0, uv.y * 120.0), vec2(6.0, 120.0), 4);
    vec3 c = vec3(0.19, 0.185, 0.175) * (0.7 + 0.45 * grain);
    float wd = fbm(uv * 3.0, vec2(3.0), 5);
    float ring = smoothstep(0.025, 0.0, abs(wd - 0.6)) * 0.8 + smoothstep(0.6, 0.72, wd) * 0.5;
    c = mix(c, vec3(0.13, 0.08, 0.04), ring * 0.7);
    float mold = smoothstep(0.64, 0.8, fbm(uv * 12.0 + 4.0, vec2(12.0), 5));
    c = mix(c, vec3(0.02, 0.022, 0.015), mold);
    s.alb = c;
    s.h = 0.6 + 0.1 * grain - line * 0.2;
    s.rough = 0.93;
    s.ao = 1.0 - line * 0.35;
    return s;
}

// ------------------------------------------------------------------ steel door (uv covers 1.1 x 2.2 m)
float boxDist(vec2 p, vec2 a, vec2 b) {
    vec2 d = min(p - a, b - p);
    return min(d.x, d.y);
}

Surf doorTex(vec2 uv) {
    Surf s;
    vec2 m = uv * vec2(1.1, 2.2);
    float n = fbm(m * 6.0, vec2(60.0), 5);
    float fine = fbm(m * 60.0, vec2(600.0), 3);
    float dU = boxDist(m, vec2(0.13, 1.2), vec2(0.97, 2.02));
    float dL = boxDist(m, vec2(0.13, 0.35), vec2(0.97, 1.03));
    float panel = max(smoothstep(0.0, 0.025, dU), smoothstep(0.0, 0.025, dL));
    float kick = step(m.y, 0.26);
    float chips = smoothstep(0.6, 0.64, fbm(m * vec2(7.0, 7.0) + 9.0, vec2(70.0), 5));
    // claw gouges across the upper panel
    float gouge = 0.0;
    for (int k = 0; k < 4; k++) {
        vec2 a = vec2(0.32 + float(k) * 0.075, 1.95 - float(k) * 0.03);
        vec2 b = a + vec2(0.2, -0.82 + float(k) * 0.05);
        float d = seg(m, a, b) + (fine - 0.5) * 0.006;
        gouge = max(gouge, 1.0 - smoothstep(0.003, 0.011, d));
    }
    vec3 paint = vec3(0.085, 0.105, 0.09) * (0.8 + 0.4 * n);
    vec3 rust = vec3(0.075, 0.032, 0.014) * (0.6 + 0.8 * fine);
    vec3 bare = vec3(0.16, 0.16, 0.155);
    vec3 c = mix(paint, rust, chips);
    c = mix(c, bare * (0.6 + 0.4 * fine), kick);
    // gouges: dark torn grooves with a thin bright lip
    c = mix(c, vec3(0.03, 0.025, 0.02), gouge);
    // rust streaks running down from the chips
    float streak = fbm(vec2(m.x * 30.0, m.y * 1.5), vec2(330.0, 33.0), 4);
    c = mix(c, rust * 0.8, smoothstep(0.6, 0.8, streak) * 0.5);
    // rivets along the vertical edges
    vec2 rv = vec2(abs(m.x - 0.055) < 0.5 ? m.x - 0.055 : m.x - 1.045, mod(m.y, 0.15) - 0.075);
    float rivet = 1.0 - smoothstep(0.006, 0.01, length(rv));
    // handle plate
    float plate = step(0.0, boxDist(m, vec2(0.9, 0.98), vec2(1.02, 1.22)));
    c = mix(c, vec3(0.11, 0.105, 0.1) * (0.7 + 0.5 * fine), max(plate, rivet));
    s.alb = c * (0.8 + 0.3 * n);
    s.h = 0.6 + 0.25 * (1.0 - panel) - 0.08 * chips - 0.35 * gouge + 0.25 * rivet + 0.1 * plate
          + 0.03 * fine;
    s.rough = mix(0.55, 0.9, chips) - kick * 0.15 + gouge * 0.1;
    s.ao = 1.0 - 0.3 * (1.0 - smoothstep(-0.01, 0.02, min(abs(dU), abs(dL)))) - gouge * 0.4;
    return s;
}

// ------------------------------------------------------------------ rusty painted metal (1 m tile)
Surf metalTex(vec2 uv) {
    Surf s;
    float n = fbm(uv * 8.0, vec2(8.0), 5);
    float fine = fbm(uv * 80.0, vec2(80.0), 3);
    float rust = smoothstep(0.48, 0.62, n);
    vec3 paint = vec3(0.07, 0.085, 0.095) * (0.8 + 0.4 * fine);
    vec3 r = vec3(0.16, 0.06, 0.022) * (0.6 + 0.8 * fine);
    s.alb = mix(paint, r, rust);
    s.h = 0.5 + 0.2 * rust * fine;
    s.rough = mix(0.5, 0.92, rust);
    s.ao = 1.0;
    return s;
}

Surf surf(vec2 uv) {
    if (uLayer == 0) return brick(uv);
    if (uLayer == 1) return concrete(uv);
    if (uLayer == 2) return tiles(uv);
    if (uLayer == 3) return floorTex(uv);
    if (uLayer == 4) return ceilTex(uv);
    if (uLayer == 5) return doorTex(uv);
    if (uLayer == 7) return metalTex(uv);
    Surf s;
    s.alb = vec3(0.0);
    s.rough = 0.5;
    s.h = 0.5;
    s.ao = 1.0;
    return s;
}

void main() {
    vec2 uv = gl_FragCoord.xy / uSize;
    if (uLayer == 99) {
        // macro variation: four independent tileable noises
        oAlb = vec4(fbm(uv * 4.0, vec2(4.0), 5), fbm(uv * 8.0 + 3.0, vec2(8.0), 5),
                    fbm(uv * 3.0 + 7.0, vec2(3.0), 4), fbm(vec2(uv.x * 24.0, uv.y * 3.0), vec2(24.0, 3.0), 4));
        oNrm = vec4(0.5, 0.5, 1.0, 1.0);
        return;
    }
    float e = 1.0 / uSize;
    Surf s = surf(uv);
    Surf sx = surf(uv + vec2(e, 0.0));
    Surf sy = surf(uv + vec2(0.0, e));
    float metresPerPixel = (uLayer == 5 ? 2.2 : uLayer == 7 ? 1.0 : 2.0) / uSize;
    float depth = uLayer == 5 ? 0.012 : 0.018;
    vec3 n = normalize(vec3(-(sx.h - s.h) * depth / metresPerPixel, -(sy.h - s.h) * depth / metresPerPixel, 1.0));
    oAlb = vec4(sqrt(clamp(s.alb, 0.0, 1.0)), clamp(s.rough, 0.03, 1.0));
    oNrm = vec4(n.xy * 0.5 + 0.5, clamp(s.ao, 0.0, 1.0), clamp(s.h, 0.0, 1.0));
}
