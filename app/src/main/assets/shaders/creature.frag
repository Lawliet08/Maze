#version 300 es
precision highp float;
precision highp int;

// The creature's skin: pale, wasted and wet. Detail (pores, wrinkles, veins, blotches) is
// procedural in bind-pose space so it sticks to the body as it moves.
#include "common.glsl"

uniform float uEyeGlow;     // self-lit eyes while it hunts
uniform float uDissolve;    // 0 = solid; >0 eats it away (apparitions)
uniform float uDetail;      // 0..1 by quality

in vec3 vPos;
in vec3 vNormal;
in vec3 vObj;
in vec2 vAO;
flat in float vMat;

layout(location = 0) out vec4 oColor;

const float MAT_SKIN = 0.0, MAT_MOUTH = 1.0, MAT_TOOTH = 2.0, MAT_CLAW = 3.0, MAT_EYE = 4.0;

float ridge(float n) {
    return 1.0 - abs(n * 2.0 - 1.0);
}

// Bump mapping without tangents (Mikkelsen 2010).
vec3 bump(vec3 N, float h, float scale) {
    vec3 dpdx = dFdx(vPos), dpdy = dFdy(vPos);
    float dhdx = dFdx(h), dhdy = dFdy(h);
    vec3 r1 = cross(dpdy, N), r2 = cross(N, dpdx);
    float det = dot(dpdx, r1);
    vec3 g = sign(det) * (dhdx * r1 + dhdy * r2);
    return normalize(abs(det) * N - g * scale);
}

float spec(float NoH, float NoV, float NoL, float a) {
    return D_GGX(NoH, a) * V_Smith(NoV, NoL, a);
}

void main() {
    vec3 p = vObj;
    if (uDissolve > 0.0) {
        float n = fbm3(p * 9.0 + vec3(0.0, uTime * 0.3, 0.0));
        if (n < uDissolve * 1.1 - 0.05) discard;
    }
    vec3 Ng = normalize(vNormal);
    vec3 V = normalize(uCamPos - vPos);
    if (dot(Ng, V) < -0.2) Ng = -Ng; // the inside of the mouth seen through the slit

    float lod = length(fwidth(p));
    float fine = (1.0 - smoothstep(0.0006, 0.002, lod)) * uDetail;
    float mid = 1.0 - smoothstep(0.002, 0.008, lod);

    vec3 albedo;
    float rough, wet, sss, metal = 0.0;
    float h = 0.0;
    vec3 emissive = vec3(0.0);
    float ao = vAO.x;
    float thin = 1.0 - vAO.y;

    if (vMat < 0.5) {
        // ---- skin
        float blot = fbm3(p * 7.0);
        float blot2 = fbm3(p * 3.1 + 17.0);
        float pores = noise3(p * 850.0);
        // fine, crepey wrinkling everywhere; deeper lines across the forehead and round the mouth
        float crepe = noise3(p * 230.0) * 0.55 + noise3(p * 97.0 + 7.0) * 0.45;
        float fore = smoothstep(2.17, 2.2, p.y) * smoothstep(2.27, 2.23, p.y) * smoothstep(0.05, 0.085, p.z);
        float foreLines = pow(ridge(fract(p.y * 70.0 + noise3(p * 25.0) * 1.2)), 6.0) * fore;
        float vn = ridge(noise3(p * 26.0 + 3.0)) * 0.6 + ridge(noise3(p * 61.0 + 9.0)) * 0.4;
        float vein = smoothstep(0.9, 0.975, vn) * smoothstep(0.45, 0.7, fbm3(p * 4.0 + 2.0));
        h = pores * 0.1 * fine + crepe * 0.3 * mid + foreLines * 0.5 * mid + vein * 0.35;
        // dead, bloodless skin: grey-white going green-grey, with livid bruising and yellowed patches
        vec3 pale = vec3(0.172, 0.163, 0.148);
        vec3 grey = vec3(0.1, 0.107, 0.1);
        vec3 bruise = vec3(0.085, 0.05, 0.064);
        vec3 jaundice = vec3(0.19, 0.165, 0.085);
        albedo = mix(pale, grey, smoothstep(0.3, 0.75, blot2));
        albedo = mix(albedo, bruise, smoothstep(0.56, 0.78, blot) * 0.8);
        albedo = mix(albedo, jaundice, smoothstep(0.6, 0.8, fbm3(p * 5.0 + 31.0)) * 0.45);
        albedo = mix(albedo, vec3(0.05, 0.055, 0.085), vein * 0.4);
        albedo *= 0.78 + 0.24 * pores * fine + 0.2 * (1.0 - fine);
        // grime settles in the wrinkles; the skin darkens round the eyes and in the hollows
        albedo *= mix(1.0, 0.8, smoothstep(0.35, 0.75, crepe) * mid);
        float sockets = smoothstep(0.03, 0.012, length((vec3(abs(p.x), p.y, p.z) - vec3(0.033, 2.162, 0.095)) * vec3(1.0, 1.25, 1.0)));
        albedo = mix(albedo, vec3(0.05, 0.035, 0.04), sockets * 0.75);
        // filth on the hands, feet and knees
        float filth = smoothstep(1.0, 0.82, p.y) * smoothstep(0.3, 0.37, abs(p.x)) + smoothstep(0.2, 0.0, p.y);
        albedo = mix(albedo, vec3(0.04, 0.032, 0.024), clamp(filth, 0.0, 1.0) * 0.75);
        // blood: smeared round the mouth, run down the chin, neck and chest, caked on the hands
        float smear = smoothstep(0.38, 0.68, fbm3(p * 38.0 + 5.0));
        float mouthArea = smoothstep(0.03, 0.0, length((p - vec3(0.0, 2.058, 0.1)) * vec3(0.6, 1.0, 1.0)) - 0.026);
        float below = smoothstep(2.08, 2.03, p.y) * smoothstep(1.5, 1.95, p.y);
        float drips = smoothstep(0.6, 0.85, fbm3(vec3(p.x * 70.0, p.y * 2.5, p.z * 70.0)));
        float front = smoothstep(0.02, 0.09, p.z) * smoothstep(0.1, 0.02, abs(p.x));
        float blood = clamp(mouthArea * (0.35 + 0.65 * smear) + below * front * drips, 0.0, 1.0);
        float handBlood = smoothstep(0.88, 0.75, p.y) * smoothstep(0.35, 0.4, abs(p.x)) * smoothstep(0.4, 0.7, blot);
        blood = max(blood, handBlood);
        float fresh = smoothstep(0.4, 0.75, fbm3(p * 23.0 + 11.0));
        vec3 bloodCol = mix(vec3(0.045, 0.01, 0.007), vec3(0.09, 0.008, 0.006), fresh);
        albedo = mix(albedo, bloodCol, blood * 0.9);
        rough = mix(0.52 + 0.12 * blot2, mix(0.6, 0.24, fresh), blood) - 0.1 * vein;
        wet = (0.25 + 0.15 * smoothstep(0.4, 0.7, blot)) * (1.0 - blood) + blood * fresh * 0.9;
        sss = 1.0;
    } else if (vMat < 1.5) {
        // ---- the mouth: wet flesh
        float n = fbm3(p * 120.0);
        albedo = mix(vec3(0.16, 0.02, 0.025), vec3(0.06, 0.008, 0.01), n);
        h = n * 0.6;
        rough = 0.22;
        wet = 1.0;
        sss = 0.8;
        ao *= 0.6;
    } else if (vMat < 2.5) {
        // ---- teeth: yellowed, darker at the roots
        float n = noise3(p * 400.0);
        // yellowed and stained brown towards the gums
        float root = smoothstep(0.012, 0.0, abs(p.y - (p.y > 2.058 ? 2.0745 : 2.0415)));
        albedo = vec3(0.3, 0.26, 0.17) * (0.75 + 0.25 * n);
        albedo = mix(albedo, vec3(0.12, 0.07, 0.04), root * 0.7);
        albedo *= mix(0.35, 1.0, ao);
        rough = 0.3;
        wet = 0.7;
        sss = 0.4;
    } else if (vMat < 3.5) {
        // ---- claws: dark horn, ridged
        float n = ridge(noise3(p * vec3(600.0, 80.0, 600.0)));
        albedo = vec3(0.035, 0.03, 0.026) * (0.8 + 0.4 * n);
        h = n * 0.4;
        rough = 0.28;
        wet = 0.3;
        sss = 0.0;
    } else {
        // ---- eyes: dead and clouded, a pinprick pupil, bloodshot; they still shine back at a light
        vec3 e = normalize(p - vec3(sign(p.x) * 0.033, 2.162, 0.088));
        float iris = smoothstep(0.9, 0.925, e.z);
        float pupil = smoothstep(0.975, 0.982, e.z);
        float veins = smoothstep(0.6, 0.85, ridge(noise3(p * 900.0))) * (1.0 - iris);
        vec3 sclera = mix(vec3(0.4, 0.36, 0.26), vec3(0.24, 0.03, 0.02), veins * 0.75);
        sclera = mix(sclera, vec3(0.16, 0.06, 0.05), smoothstep(0.6, 0.2, e.z) * 0.6); // reddened at the rims
        // a dark iris under a milky film
        vec3 irisCol = mix(vec3(0.018, 0.016, 0.014), vec3(0.08, 0.085, 0.085), 0.3 + 0.35 * noise3(p * 1400.0));
        albedo = mix(sclera, irisCol, iris);
        albedo = mix(albedo, vec3(0.006), pupil);
        rough = 0.05;
        wet = 1.0;
        sss = 0.0;
        ao = mix(ao, 1.0, 0.5);
    }

    vec3 N = h != 0.0 ? bump(Ng, h, vMat < 0.5 ? 0.0016 : 0.0008) : Ng;
    float NoV = max(dot(N, V), 1e-3);

    // ---- lighting: wrapped diffuse for skin, plus a sharp wet sheen over a broad one
    vec3 col = vec3(0.0);
    vec3 f0 = vec3(vMat > 1.5 && vMat < 2.5 ? 0.05 : 0.035);
    for (int i = -1; i < 4; i++) {
        if (i >= uLightCount) break;
        vec3 L, rad;
        if (i < 0) rad = flashRadiance(vPos, Ng, L);
        else rad = pointRadiance(i, vPos, Ng, L);
        if (dot(rad, rad) <= 0.0) continue;
        float NoLr = dot(N, L);
        float NoL = max(NoLr, 0.0);
        // light bleeding through skin: wrap, reddened in the terminator; thin parts glow from behind
        float wrap = max((NoLr + 0.45) / 1.45, 0.0);
        vec3 diff = albedo / PI * mix(vec3(NoL), vec3(wrap) * vec3(1.0, 0.5, 0.42) + vec3(NoL) * vec3(0.0, 0.5, 0.58), sss * 0.55);
        float back = pow(max(dot(V, -L), 0.0), 3.0) * thin * sss;
        diff += albedo * vec3(0.9, 0.25, 0.15) * back * 0.6;
        vec3 H = normalize(V + L);
        float NoH = max(dot(N, H), 0.0);
        float VoH = max(dot(V, H), 0.0);
        vec3 F = f0 + (1.0 - f0) * pow(1.0 - VoH, 5.0);
        float a1 = max(rough * rough, 0.002);
        float s = mix(spec(NoH, NoV, NoL, a1), spec(NoH, NoV, NoL, 0.012), wet * 0.4);
        col += rad * (diff + F * s * NoL);
        // eyeshine: a retroreflector behind the retina sends the torch straight back
        if (vMat > 3.5 && i < 0) {
            vec3 e = normalize(vObj - vec3(sign(vObj.x) * 0.033, 2.162, 0.088));
            float retro = pow(max(dot(V, L), 0.0), 400.0) * smoothstep(0.9, 0.97, e.z);
            col += rad * vec3(0.85, 0.9, 0.55) * retro * 1.6;
        }
    }
    col += uAmbient * albedo * ao * 1.5;
    col *= mix(0.25, 1.0, ao);
    if (vMat > 3.5) {
        vec3 e = normalize(vObj - vec3(sign(vObj.x) * 0.033, 2.162, 0.088));
        col += vec3(1.0, 0.72, 0.32) * uEyeGlow * 0.5 * smoothstep(0.88, 0.97, e.z);
    }
    col = applyFog(col, vPos);
    oColor = encodeColor(col, gl_FragCoord.xy);
}
