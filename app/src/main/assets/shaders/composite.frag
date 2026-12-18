#version 300 es
precision highp float;

uniform sampler2D uScene;
uniform sampler2D uBloom1;
uniform sampler2D uVol;
uniform vec3 uVolColor;
uniform float uBloom;
uniform float uExposure;
uniform float uTime;
uniform float uFear;
uniform float uStatic;
uniform float uFade;
uniform vec3 uFlash;
uniform vec2 uRes;

in vec2 vUV;
layout(location = 0) out vec4 oColor;

vec3 dec(vec3 e) { return e * e * 4.0; }

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

float h12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    vec2 uv = vUV;
    vec2 cc = uv - 0.5;
    // tape-like tearing when it is close
    float t = floor(uTime * 20.0);
    float band = floor(uv.y * 40.0);
    float r = h12(vec2(band, t));
    uv.x += step(1.0 - uStatic * 0.35, r) * (r - 0.5) * 0.06 * uStatic;
    uv.x += sin(uv.y * 240.0 + uTime * 30.0) * 0.0015 * uStatic;
    // slight barrel distortion
    float r2 = dot(cc, cc);
    uv = 0.5 + (uv - 0.5) * (1.0 - 0.035 * r2);
    vec2 ca = cc * (0.0025 + 0.01 * uFear + 0.02 * uStatic);
    vec3 col;
    col.r = dec(texture(uScene, uv + ca).rgb).r;
    col.g = dec(texture(uScene, uv).rgb).g;
    col.b = dec(texture(uScene, uv - ca).rgb).b;
    col += texture(uBloom1, uv).rgb * uBloom;
    col += texture(uVol, uv).r * uVolColor;
    col *= uExposure;
    col = aces(col);
    float l = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = mix(vec3(l), col, 0.8 - 0.3 * uFear);
    col *= mix(vec3(0.95, 1.0, 1.07), vec3(1.2, 0.84, 0.78), uFear * 0.7);
    float vig = smoothstep(0.9, 0.25, length(cc * vec2(1.2, 1.0)));
    col *= mix(0.3, 1.0, vig);
    col = pow(max(col, 0.0), vec3(1.0 / 2.2));
    float g = h12(vUV * uRes + fract(uTime * 7.31) * 913.0) - 0.5;
    col += g * (0.04 + 0.18 * uStatic) * (1.0 - l * 0.5);
    col += step(0.986, h12(vec2(floor(uv.y * uRes.y * 0.5), t))) * uStatic * 0.22;
    col = mix(col, vec3(0.0), uFade);
    col += uFlash;
    oColor = vec4(col, 1.0);
}
