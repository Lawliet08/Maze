#version 300 es
precision highp float;
uniform sampler2D uSrc;
uniform vec2 uDir;   // texel size * direction
in vec2 vUV;
layout(location = 0) out vec4 oColor;

void main() {
    vec4 c = texture(uSrc, vUV) * 0.2270270270;
    c += texture(uSrc, vUV + uDir * 1.3846153846) * 0.3162162162;
    c += texture(uSrc, vUV - uDir * 1.3846153846) * 0.3162162162;
    c += texture(uSrc, vUV + uDir * 3.2307692308) * 0.0702702703;
    c += texture(uSrc, vUV - uDir * 3.2307692308) * 0.0702702703;
    oColor = c;
}
