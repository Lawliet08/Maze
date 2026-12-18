#version 300 es
precision highp float;
precision highp int;

#include "common.glsl"

uniform mediump sampler2D uDecals;
uniform highp sampler2DArray uNrm;

in vec3 vPos;
in vec3 vNormal;
in vec2 vUV;
flat in vec2 vMat;

layout(location = 0) out vec4 oColor;

void main() {
    vec4 t = texture(uDecals, vUV);
    if (t.a < 0.02) discard;
    vec3 albedo = t.rgb * t.rgb;
    vec3 N = normalize(vNormal);
    // follow the relief of the surface underneath (same projection LevelMesh uses for its UVs)
    vec3 T;
    vec2 suv;
    if (abs(N.y) > 0.5) {
        T = vec3(1.0, 0.0, 0.0);
        suv = vec2(vPos.x, -vPos.z * sign(N.y)) * 0.5;
    } else {
        T = normalize(vec3(N.z, 0.0, -N.x));
        suv = vec2(dot(vPos, T), vPos.y) * 0.5;
    }
    vec3 B = cross(N, T);
    vec4 nm = texture(uNrm, vec3(suv, vMat.y));
    vec3 nt;
    nt.xy = nm.xy * 2.0 - 1.0;
    nt.z = sqrt(sat(1.0 - dot(nt.xy, nt.xy)));
    vec3 Nn = normalize(T * nt.x + B * nt.y + N * nt.z);
    vec3 V = normalize(uCamPos - vPos);
    vec3 col = shadeSurface(vPos, Nn, V, albedo, vMat.x, 0.0, nm.b, N);
    col = applyFog(col, vPos);
    oColor = vec4(encodeColor(col, gl_FragCoord.xy).rgb, t.a);
}
