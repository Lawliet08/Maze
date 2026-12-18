// ---- Shared lighting for every lit surface (world, creature, props, decals) ----
uniform vec3 uCamPos;
uniform vec3 uFlashPos;
uniform vec3 uFlashDir;
uniform vec3 uFlashColor;          // colour * intensity; zero when the light is off
uniform mat4 uFlashVP;
uniform highp sampler2DShadow uShadowMap;
uniform float uShadowTexel;
uniform int uShadowTaps;
uniform vec4 uLightPos[4];         // xyz = position, w = radius (negative: lamp with a shade above it)
uniform vec3 uLightCol[4];
uniform int uLightCount;
uniform mediump sampler2D uMaze;   // 1 = solid tile; lets point lights be blocked by walls
uniform ivec2 uMazeSize;
uniform vec3 uAmbient;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uTime;

const float PI = 3.14159265;

float sat(float x) { return clamp(x, 0.0, 1.0); }

float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}

float noise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash13(i);
    float b = hash13(i + vec3(1.0, 0.0, 0.0));
    float c = hash13(i + vec3(0.0, 1.0, 0.0));
    float d = hash13(i + vec3(1.0, 1.0, 0.0));
    float e = hash13(i + vec3(0.0, 0.0, 1.0));
    float g = hash13(i + vec3(1.0, 0.0, 1.0));
    float h = hash13(i + vec3(0.0, 1.0, 1.0));
    float k = hash13(i + vec3(1.0, 1.0, 1.0));
    return mix(mix(mix(a, b, f.x), mix(c, d, f.x), f.y), mix(mix(e, g, f.x), mix(h, k, f.x), f.y), f.z);
}

float fbm3(vec3 p) {
    return (noise3(p) * 0.5 + noise3(p * 2.03) * 0.25 + noise3(p * 4.07) * 0.125) / 0.875;
}

// Real flashlights have a tight hot spot, a softer main beam, a dim spill and a faint ring.
float flashProfile(float c) {
    float a2 = max(2.0 * (1.0 - c), 0.0); // ~ angle^2
    float hot = exp(-a2 * 120.0);
    float body = exp(-a2 * 14.0);
    float spill = smoothstep(0.34, 0.04, a2);
    float ring = exp(-pow((sqrt(a2) - 0.30) * 24.0, 2.0));
    return hot * 1.0 + body * 0.75 + spill * 0.36 + ring * 0.1;
}

// What the beam looks like in dusty air: mostly the core, fading out smoothly before the cutoff.
float beamProfile(float c) {
    float a2 = max(2.0 * (1.0 - c), 0.0);
    return exp(-a2 * 150.0) + exp(-a2 * 24.0) * 0.55 + exp(-a2 * 8.0) * 0.05;
}

float flashShadow(vec3 P, vec3 Ngeo) {
    vec4 sp = uFlashVP * vec4(P + Ngeo * 0.02, 1.0);
    if (sp.w <= 0.0) return 0.0;
    vec3 s = sp.xyz / sp.w * 0.5 + 0.5;
    if (s.x < 0.0 || s.x > 1.0 || s.y < 0.0 || s.y > 1.0) return 0.0;
    s.z -= 0.0004;
    if (uShadowTaps <= 1) return texture(uShadowMap, s);
    float o = uShadowTexel * 1.3;
    float v = texture(uShadowMap, s + vec3(-o, -o * 0.4, 0.0))
            + texture(uShadowMap, s + vec3(o, o * 0.4, 0.0))
            + texture(uShadowMap, s + vec3(-o * 0.4, o, 0.0))
            + texture(uShadowMap, s + vec3(o * 0.4, -o, 0.0));
    return v * 0.25;
}

float D_GGX(float NoH, float a) {
    float a2 = a * a;
    float f = (NoH * a2 - NoH) * NoH + 1.0;
    return a2 / (PI * f * f);
}

float V_Smith(float NoV, float NoL, float a) {
    float gv = NoL * (NoV * (1.0 - a) + a);
    float gl = NoV * (NoL * (1.0 - a) + a);
    return 0.5 / (gv + gl + 1e-5);
}

vec3 lightBRDF(vec3 N, vec3 V, vec3 L, vec3 albedo, float rough, float metal) {
    float NoL = sat(dot(N, L));
    if (NoL <= 0.0) return vec3(0.0);
    vec3 H = normalize(V + L);
    float NoV = max(dot(N, V), 1e-3);
    float NoH = sat(dot(N, H));
    float VoH = sat(dot(V, H));
    float a = max(rough * rough, 0.003);
    vec3 f0 = mix(vec3(0.04), albedo, metal);
    vec3 F = f0 + (1.0 - f0) * pow(1.0 - VoH, 5.0);
    vec3 spec = D_GGX(NoH, a) * V_Smith(NoV, NoL, a) * F;
    vec3 diff = (1.0 - F) * (1.0 - metal) * albedo / PI;
    return (diff + spec) * NoL;
}

// Flashlight radiance arriving at P (cone, distance falloff, shadow). L is returned.
vec3 flashRadiance(vec3 P, vec3 Ngeo, out vec3 L) {
    vec3 lv = uFlashPos - P;
    float d2 = dot(lv, lv);
    L = lv * inversesqrt(d2);
    float c = dot(-L, uFlashDir);
    if (c < 0.83 || dot(uFlashColor, uFlashColor) <= 0.0) return vec3(0.0);
    return uFlashColor * flashProfile(c) * flashShadow(P, Ngeo) / (d2 + 0.3);
}

// Walls are whole tiles that reach the ceiling, so a 2D walk through the grid is an exact
// occlusion test for point lights: no light leaks into the next corridor.
float mazeVisible(vec2 a, vec2 b) {
    a *= 0.5;
    b *= 0.5;
    ivec2 cell = ivec2(floor(a));
    ivec2 last = ivec2(floor(b));
    vec2 d = b - a;
    ivec2 stp = ivec2(d.x >= 0.0 ? 1 : -1, d.y >= 0.0 ? 1 : -1);
    vec2 inv = 1.0 / max(abs(d), vec2(1e-6));
    vec2 fr = a - floor(a);
    vec2 tMax = vec2(stp.x > 0 ? 1.0 - fr.x : fr.x, stp.y > 0 ? 1.0 - fr.y : fr.y) * inv;
    for (int i = 0; i < 10; i++) {
        if (cell == last || min(tMax.x, tMax.y) > 1.0) return 1.0;
        if (tMax.x < tMax.y) {
            cell.x += stp.x;
            tMax.x += inv.x;
        } else {
            cell.y += stp.y;
            tMax.y += inv.y;
        }
        if (texelFetch(uMaze, clamp(cell, ivec2(0), uMazeSize - 1), 0).r > 0.5) return 0.0;
    }
    return 1.0;
}

vec3 pointRadiance(int i, vec3 P, vec3 Ngeo, out vec3 L) {
    vec3 lv = uLightPos[i].xyz - P;
    float d2 = dot(lv, lv);
    float r = abs(uLightPos[i].w);
    float fall = sat(1.0 - d2 / (r * r));
    L = lv * inversesqrt(d2);
    if (fall <= 0.0) return vec3(0.0);
    float vis = mazeVisible(P.xz + Ngeo.xz * 0.06, uLightPos[i].xz);
    // a metal shade above wall lamps throws the light downwards
    float shade = uLightPos[i].w < 0.0 ? mix(0.22, 1.0, smoothstep(-0.25, 0.3, L.y)) : 1.0;
    return uLightCol[i] * (fall * fall * vis * shade / (d2 + 0.4));
}

vec3 shadeSurface(vec3 P, vec3 N, vec3 V, vec3 albedo, float rough, float metal, float ao, vec3 Ngeo) {
    vec3 L;
    vec3 col = flashRadiance(P, Ngeo, L) * lightBRDF(N, V, L, albedo, rough, metal);
    for (int i = 0; i < 4; i++) {
        if (i >= uLightCount) break;
        vec3 rad = pointRadiance(i, P, Ngeo, L);
        col += rad * lightBRDF(N, V, L, albedo, rough, metal);
    }
    col += uAmbient * albedo * ao * (0.75 + 0.25 * N.y);
    return col;
}

vec3 applyFog(vec3 col, vec3 P) {
    float d = length(P - uCamPos);
    return mix(uFogColor, col, exp(-d * uFogDensity));
}

// Scene buffer is RGBA8 holding sqrt(colour / 4): cheap HDR with good precision in the dark.
vec4 encodeColor(vec3 col, vec2 fragCoord) {
    vec3 e = sqrt(max(col, vec3(0.0)) * 0.25);
    float n = fract(52.9829189 * fract(dot(fragCoord, vec2(0.06711056, 0.00583715))));
    return vec4(e + (n - 0.5) / 255.0, 1.0);
}
