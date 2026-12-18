#version 300 es
precision highp float;
precision highp int;

#include "common.glsl"

uniform highp sampler2DArray uAlb;   // rgb = sqrt(albedo), a = roughness
uniform highp sampler2DArray uNrm;   // rg = tangent normal, b = ao, a = height
uniform mediump sampler2D uMacro;    // large-scale variation noise
uniform int uPomSteps;
uniform vec3 uEmit[16];
// material override for props: x = enabled, y = roughness, z = metalness
uniform vec3 uOverride;
uniform vec3 uOvAlbedo;
uniform vec3 uOvEmit;

in vec3 vPos;
in vec3 vNormal;
in vec3 vTangent;
in vec2 vUV;
flat in float vLayer;
flat in float vEmit;

layout(location = 0) out vec4 oColor;

const float L_BRICK = 0.0, L_CONC = 1.0, L_TILE = 2.0, L_FLOOR = 3.0, L_CEIL = 4.0, L_DOOR = 5.0,
            L_SIGN = 6.0, L_METAL = 7.0;

vec2 parallax(vec2 uv, vec3 vt, float layer, vec2 dx, vec2 dy) {
    float depth = layer == L_FLOOR ? 0.012 : 0.022;
    int steps = uPomSteps;
    float stepD = 1.0 / float(steps);
    vec2 dUV = vt.xy / max(vt.z, 0.3) * depth * stepD;
    float cur = 0.0;
    vec2 p = uv;
    float h = 1.0 - textureGrad(uNrm, vec3(p, layer), dx, dy).a;
    for (int i = 0; i < 24; i++) {
        if (i >= steps || cur >= h) break;
        p -= dUV;
        cur += stepD;
        h = 1.0 - textureGrad(uNrm, vec3(p, layer), dx, dy).a;
    }
    vec2 prev = p + dUV;
    float after = h - cur;
    float before = 1.0 - textureGrad(uNrm, vec3(prev, layer), dx, dy).a - (cur - stepD);
    float w = after / (after - before + 1e-5);
    return mix(p, prev, clamp(w, 0.0, 1.0));
}

void main() {
    vec3 N = normalize(vNormal);
    vec3 V = normalize(uCamPos - vPos);
    vec3 albedo;
    float rough, metal = 0.0, ao = 1.0;
    vec3 Nn = N;
    vec3 emissive = vec3(0.0);
    float layer = vLayer;

    if (uOverride.x > 0.5) {
        albedo = uOvAlbedo;
        rough = uOverride.y;
        metal = uOverride.z;
        emissive = uOvEmit;
    } else {
        vec3 T = normalize(vTangent - N * dot(N, vTangent));
        vec3 B = cross(N, T);
        vec2 uv = vUV;
        vec2 dx = dFdx(vUV), dy = dFdy(vUV);
        if (uPomSteps > 0 && layer < 3.5) {
            vec3 vt = vec3(dot(V, T), dot(V, B), dot(V, N));
            uv = parallax(uv, vt, layer, dx, dy);
        }
        vec4 a = textureGrad(uAlb, vec3(uv, layer), dx, dy);
        vec4 nm = textureGrad(uNrm, vec3(uv, layer), dx, dy);
        albedo = a.rgb * a.rgb;
        rough = a.a;
        ao = nm.b;
        vec3 nt;
        nt.xy = nm.xy * 2.0 - 1.0;
        nt.z = sqrt(sat(1.0 - dot(nt.xy, nt.xy)));
        Nn = normalize(T * nt.x + B * nt.y + N * nt.z);

        float h = vPos.y;
        if (abs(N.y) < 0.5 && layer < 2.5) {
            // walls: rising damp, algae at the base, soot near the ceiling, streaks, macro variation
            float along = vPos.x + vPos.z;
            vec4 mac = texture(uMacro, vec2(along, h * 1.3) * 0.11);
            float line = 0.3 + 0.55 * mac.r;
            float damp = smoothstep(line, line - 0.3, h);
            albedo *= mix(1.0, 0.42, damp);
            rough = mix(rough, 0.28, damp * 0.85);
            albedo *= mix(vec3(1.0), vec3(0.8, 0.95, 0.72), smoothstep(0.18, 0.0, h) * 0.8);
            float soot = smoothstep(1.9, 2.7, h) * (0.4 + 0.6 * mac.g);
            albedo *= 1.0 - soot * 0.6;
            albedo *= 0.7 + 0.6 * mac.b;
            float streak = texture(uMacro, vec2(along * 0.37, h * 0.02 + 0.5)).a;
            albedo *= 1.0 - smoothstep(0.58, 0.85, streak) * smoothstep(0.5, 2.4, h) * 0.5;
        } else if (layer == L_FLOOR || layer == L_CEIL) {
            vec4 mac = texture(uMacro, vPos.xz * 0.045);
            albedo *= 0.7 + 0.6 * mac.b;
            if (layer == L_FLOOR) {
                // puddles collect near the walls
                vec2 f = fract(vPos.xz / 2.0);
                float edge = min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y));
                float wet = smoothstep(0.62, 0.82, mac.r + (0.25 - edge) * 0.6);
                albedo *= mix(1.0, 0.55, wet);
                rough = mix(rough, 0.08, wet);
                Nn = normalize(mix(Nn, N, wet));
            }
        }
        if (vEmit >= 0.0) {
            int ch = int(vEmit + 0.5);
            float m = layer == L_SIGN ? a.r * a.r : 1.0;
            emissive = uEmit[ch] * m;
            if (layer == L_SIGN) albedo = vec3(0.015);
        }
    }

    vec3 col = shadeSurface(vPos, Nn, V, albedo, rough, metal, ao, N);
    col += emissive;
    col = applyFog(col, vPos);
    oColor = encodeColor(col, gl_FragCoord.xy);
}
