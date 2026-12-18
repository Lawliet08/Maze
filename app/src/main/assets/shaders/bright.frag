#version 300 es
precision highp float;
uniform sampler2D uSrc;
uniform vec2 uTexel;
uniform float uThreshold;
uniform float uScale;
in vec2 vUV;
layout(location = 0) out vec4 oColor;

vec3 dec(vec3 e) { return e * e * 4.0; }

void main() {
    vec3 c = dec(texture(uSrc, vUV + uTexel * vec2(-1.0, -1.0)).rgb)
           + dec(texture(uSrc, vUV + uTexel * vec2(1.0, -1.0)).rgb)
           + dec(texture(uSrc, vUV + uTexel * vec2(-1.0, 1.0)).rgb)
           + dec(texture(uSrc, vUV + uTexel * vec2(1.0, 1.0)).rgb);
    c *= 0.25;
    float l = max(c.r, max(c.g, c.b));
    float k = max(l - uThreshold, 0.0) / max(l, 1e-4);
    oColor = vec4(c * k * uScale, 1.0);
}
