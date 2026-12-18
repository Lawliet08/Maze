#version 300 es
precision mediump float;
uniform vec3 uDustColor;
in float vBright;
layout(location = 0) out vec4 oColor;

void main() {
    vec2 p = gl_PointCoord * 2.0 - 1.0;
    float a = max(1.0 - dot(p, p), 0.0);
    oColor = vec4(uDustColor * vBright * a * a, 1.0);
}
