#version 300 es
precision highp float;
precision highp int;

// Light scattered by dust inside the flashlight beam, with shadows: ray-marched at quarter res.
#include "common.glsl"

uniform highp sampler2D uDepth;
uniform mat4 uInvViewProj;
uniform int uSteps;
uniform float uFrame;
uniform float uVolScale;

in vec2 vUV;
layout(location = 0) out vec4 oColor;

void main() {
    float d = texture(uDepth, vUV).r;
    vec4 wp = uInvViewProj * vec4(vUV * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    vec3 P = wp.xyz / wp.w;
    vec3 ray = P - uCamPos;
    float len = min(length(ray), 16.0);
    vec3 dir = normalize(ray);
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy + uFrame * vec2(37.0, 17.0), vec2(0.06711056, 0.00583715))));
    float stepLen = len / float(uSteps);
    float sum = 0.0;
    for (int i = 0; i < 32; i++) {
        if (i >= uSteps) break;
        vec3 X = uCamPos + dir * (stepLen * (float(i) + jitter));
        vec3 lv = uFlashPos - X;
        float d2 = dot(lv, lv);
        vec3 L = lv * inversesqrt(d2);
        float c = dot(-L, uFlashDir);
        if (c > 0.83) {
            vec4 sp = uFlashVP * vec4(X, 1.0);
            vec3 s = sp.xyz / sp.w * 0.5 + 0.5;
            float vis = 0.0;
            if (sp.w > 0.0 && s.x > 0.0 && s.x < 1.0 && s.y > 0.0 && s.y < 1.0)
                vis = texture(uShadowMap, vec3(s.xy, s.z - 0.0015));
            float dens = 0.45 + 1.1 * noise3(X * 1.7 + vec3(0.0, uTime * 0.06, uTime * 0.04));
            sum += beamProfile(c) * vis * dens / (d2 + 0.8);
        }
    }
    oColor = vec4(sum * stepLen * uVolScale, 0.0, 0.0, 1.0);
}
