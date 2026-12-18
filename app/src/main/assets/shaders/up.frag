#version 300 es
precision mediump float;
// Dual-filter upsample: a tent of eight taps around the pixel, added onto the larger level.
uniform sampler2D uSrc;
uniform vec2 uHalf;   // half a texel of the (smaller) source
in vec2 vUV;
layout(location = 0) out vec4 oColor;

void main() {
    vec4 s = texture(uSrc, vUV + vec2(-uHalf.x * 2.0, 0.0));
    s += texture(uSrc, vUV + vec2(-uHalf.x, uHalf.y)) * 2.0;
    s += texture(uSrc, vUV + vec2(0.0, uHalf.y * 2.0));
    s += texture(uSrc, vUV + vec2(uHalf.x, uHalf.y)) * 2.0;
    s += texture(uSrc, vUV + vec2(uHalf.x * 2.0, 0.0));
    s += texture(uSrc, vUV + vec2(uHalf.x, -uHalf.y)) * 2.0;
    s += texture(uSrc, vUV + vec2(0.0, -uHalf.y * 2.0));
    s += texture(uSrc, vUV + vec2(-uHalf.x, -uHalf.y)) * 2.0;
    oColor = s * (1.0 / 12.0);
}
