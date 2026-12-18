#version 300 es
precision highp float;
precision highp int;

// Dust motes drifting around the player; they only show up where the flashlight catches them.
#include "common.glsl"

layout(location = 0) in vec4 aSeed;   // xyz in [0,1), w = random

uniform mat4 uViewProj;
uniform vec3 uBoxOrigin;
uniform float uBoxSize;
uniform float uPointScale;

out float vBright;

void main() {
    vec3 drift = vec3(sin(uTime * 0.11 + aSeed.w * 6.28), -0.35 - aSeed.w * 0.4, cos(uTime * 0.07 + aSeed.w * 9.0)) * 0.05;
    vec3 wob = 0.06 * vec3(sin(uTime * 0.7 + aSeed.w * 40.0), sin(uTime * 0.5 + aSeed.w * 23.0), cos(uTime * 0.6 + aSeed.w * 31.0));
    vec3 local = fract(aSeed.xyz + (drift * uTime - uBoxOrigin) / uBoxSize);
    vec3 P = uBoxOrigin + local * uBoxSize + wob;
    float light = 0.0;
    vec3 lv = uFlashPos - P;
    float d2 = dot(lv, lv);
    vec3 L = lv * inversesqrt(d2);
    float c = dot(-L, uFlashDir);
    if (c > 0.83) {
        vec4 sp = uFlashVP * vec4(P, 1.0);
        vec3 s = sp.xyz / sp.w * 0.5 + 0.5;
        float vis = 0.0;
        if (sp.w > 0.0 && s.x > 0.0 && s.x < 1.0 && s.y > 0.0 && s.y < 1.0)
            vis = texture(uShadowMap, vec3(s.xy, s.z - 0.002));
        light = beamProfile(c) * vis / (d2 + 0.3);
    }
    vec4 clip = uViewProj * vec4(P, 1.0);
    float dist = max(clip.w, 0.05);
    // twinkle as the flakes tumble
    float tw = 0.45 + 0.55 * sin(uTime * (1.5 + aSeed.w * 3.0) + aSeed.w * 50.0);
    vBright = light * tw * smoothstep(0.15, 0.6, dist) * smoothstep(uBoxSize * 0.5, uBoxSize * 0.3, dist);
    gl_PointSize = clamp(uPointScale * (0.004 + 0.004 * aSeed.w) / dist, 1.0, 6.0);
    gl_Position = vBright > 0.0005 ? clip : vec4(2.0, 2.0, 2.0, 1.0);
}
