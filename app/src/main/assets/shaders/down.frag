#version 300 es
precision mediump float;
// Dual-filter downsample: one bilinear tap in the centre and four on the corners.
uniform sampler2D uSrc;
uniform vec2 uHalf;   // half a texel of the source
in vec2 vUV;
layout(location = 0) out vec4 oColor;

void main() {
    vec4 s = texture(uSrc, vUV) * 4.0;
    s += texture(uSrc, vUV - uHalf);
    s += texture(uSrc, vUV + uHalf);
    s += texture(uSrc, vUV + vec2(uHalf.x, -uHalf.y));
    s += texture(uSrc, vUV - vec2(uHalf.x, -uHalf.y));
    oColor = s * 0.125;
}
