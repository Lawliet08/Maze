#version 300 es
precision highp float;
precision highp int;

// The creature's skin: dead, drawn tight and clammy. Detail (pores, wrinkles, veins, mottling)
// is procedural in bind-pose space so it sticks to the body as it moves.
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

const float MAT_SKIN = 0.0, MAT_MOUTH = 1.0, MAT_TOOTH = 2.0, MAT_CLAW = 3.0, MAT_EYE = 4.0, MAT_SPIT = 5.0, MAT_SINEW = 6.0;

float ridge(float n) {
    return 1.0 - abs(n * 2.0 - 1.0);
}

// The eyeballs (CreatureGen.EYE): the left one sits lower.
vec3 eyeCentre(vec3 p) {
    return p.x > 0.0 ? vec3(0.034, 2.157, 0.077) : vec3(-0.034, 2.162, 0.077);
}

// The gums, bared where the lips have shrunk back: a ragged band along each row of teeth
// (CreatureGen's tooth arches).
float gumMask(vec3 p) {
    float s = clamp(p.x / 0.041, -1.0, 1.0);
    float side = smoothstep(1.3, 1.05, abs(p.x) / 0.041);
    float za = 0.098 - 0.034 * s * s;
    float upY = 2.069 - 0.004 * s * s, loY = 2.047 + 0.004 * s * s;
    float du = length(vec2(p.y - upY - 0.004, (p.z - za) * 0.7));
    float zl = 0.087 - 0.03 * s * s;
    float dl = length(vec2(p.y - loY + 0.004, (p.z - zl) * 0.7));
    float d = min(du, dl) + (noise3(p * 320.0) - 0.5) * 0.005;
    return smoothstep(0.012, 0.007, d) * side;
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
    float rough, wet, sss;
    float h = 0.0;
    float ao = vAO.x;
    float thin = 1.0 - vAO.y;

    if (vMat < 0.5) {
        // ---- skin
        float blot = fbm3(p * 9.0);
        float blot2 = fbm3(p * 3.7 + 17.0);
        float pores = noise3(p * 850.0);
        // fine, crepey wrinkling everywhere
        float crepe = noise3(p * 230.0) * 0.55 + noise3(p * 97.0 + 7.0) * 0.45;
        float vn = ridge(noise3(p * 26.0 + 3.0)) * 0.6 + ridge(noise3(p * 61.0 + 9.0)) * 0.4;
        float vein = smoothstep(0.88, 0.97, vn) * smoothstep(0.35, 0.65, fbm3(p * 4.0 + 2.0));
        // dark veins crawl out from the eyes, the temples and the corners of the mouth
        vec3 ec = eyeCentre(p);
        bool face = p.y > 2.0 && p.z > 0.0;
        float faceVein = 0.0;
        if (face) {
            float nearEye = smoothstep(0.055, 0.015, length((p - ec) * vec3(1.0, 1.1, 0.7)));
            float nearMouth = smoothstep(0.04, 0.01, length((vec3(abs(p.x), p.y, p.z) - vec3(0.05, 2.06, 0.075)) * vec3(1.0, 1.2, 1.0)));
            float fv = ridge(noise3(p * vec3(140.0, 110.0, 140.0) + 4.0)) * 0.65 + ridge(noise3(p * 300.0 + 1.0)) * 0.35;
            faceVein = smoothstep(0.74, 0.92, fv) * max(nearEye, nearMouth) * mid;
        }
        // it has wept blood: dried runs from the lower lids down over the cheekbones, two under
        // one eye and one under the other, ragged and fading as they go
        float tears = 0.0;
        if (face && p.z > 0.05) {
            float sx = sign(p.x);
            int runs = sx > 0.0 ? 2 : 1;
            for (int k = 0; k < 2; k++) {
                if (k >= runs) break;
                float fk = float(k);
                float x0 = ec.x + sx * (fk * 0.008 - 0.002) + 0.0016 * sin(p.y * 230.0 + fk * 2.0 + sx);
                float len = 0.045 + 0.03 * fract(fk * 0.37 + sx * 0.21 + 0.4);
                float top = ec.y - 0.008, bot = top - len;
                float prog = clamp((top - p.y) / len, 0.0, 1.0);
                float w = 0.0008 + 0.0016 * noise3(vec3(p.y * 140.0, fk * 7.0 + sx, 3.0)) * (1.0 - 0.5 * prog);
                float along = smoothstep(top + 0.002, top - 0.003, p.y) * smoothstep(bot - 0.006, bot + 0.004, p.y);
                tears = max(tears, smoothstep(w * 1.5, w * 0.5, abs(p.x - x0)) * along * (1.0 - 0.45 * prog));
            }
            // and pooled along the lower lid
            tears = max(tears, smoothstep(0.009, 0.004, length((p - ec - vec3(0.0, -0.011, 0.004)) * vec3(0.7, 1.6, 1.0))) * 0.8);
        }
        // where it has started to rot: a brownish bloom
        float rot = face ? 0.0 : smoothstep(0.6, 0.76, fbm3(p * 11.0 + 40.0));
        // marbling: a coarser web of dark vessels showing through, readable from a distance
        float marble = smoothstep(0.84, 0.97, ridge(noise3(p * 15.0 + 5.0))) * smoothstep(0.4, 0.68, fbm3(p * 2.6 + 8.0));
        h = pores * 0.1 * fine + crepe * 0.3 * mid + vein * 0.35 + faceVein * 0.12 + marble * 0.2;
        // dead skin: grey-white going green-grey, livid purple where the blood has settled,
        // yellowed in patches
        vec3 pale = vec3(0.118, 0.115, 0.1);
        vec3 grey = vec3(0.068, 0.074, 0.06);
        vec3 livid = vec3(0.064, 0.04, 0.054);
        vec3 yellow = vec3(0.135, 0.118, 0.062);
        albedo = mix(pale, grey, smoothstep(0.25, 0.7, blot2));
        albedo = mix(albedo, livid, smoothstep(0.56, 0.8, blot) * 0.7);
        albedo = mix(albedo, yellow, smoothstep(0.62, 0.82, fbm3(p * 6.0 + 31.0)) * 0.4);
        albedo = mix(albedo, vec3(0.024, 0.028, 0.034), max(vein * 0.55, marble * 0.6));
        albedo = mix(albedo, vec3(0.03, 0.022, 0.04), faceVein * 0.7);
        albedo *= 0.8 + 0.24 * pores * fine + 0.2 * (1.0 - fine);
        // the blood has pooled in the hands and the legs
        float low = smoothstep(0.8, 0.2, p.y) + smoothstep(1.02, 0.86, p.y) * smoothstep(0.29, 0.36, abs(p.x));
        albedo = mix(albedo, livid * 0.85, clamp(low, 0.0, 1.0) * (0.3 + 0.35 * blot));
        // grime settles in the wrinkles; the skin goes dark round the eyes and the rotted nose
        albedo *= mix(1.0, 0.78, smoothstep(0.35, 0.75, crepe) * mid);
        float sockets = smoothstep(0.034, 0.012, length((p - ec - vec3(0.0, 0.0, 0.01)) * vec3(1.0, 1.2, 0.8)));
        albedo = mix(albedo, vec3(0.028, 0.018, 0.022), sockets * 0.85);
        float nose = smoothstep(0.026, 0.008, length((p - vec3(0.0, 2.12, 0.094)) * vec3(1.0, 0.75, 1.0)));
        albedo = mix(albedo, vec3(0.02, 0.012, 0.012), nose * 0.9);
        // filth on the hands, feet and knees
        float filth = smoothstep(1.0, 0.82, p.y) * smoothstep(0.3, 0.37, abs(p.x)) + smoothstep(0.2, 0.0, p.y);
        albedo = mix(albedo, vec3(0.035, 0.028, 0.02), clamp(filth, 0.0, 1.0) * 0.75);
        albedo = mix(albedo, vec3(0.05, 0.046, 0.027), rot * 0.55);
        albedo = mix(albedo, vec3(0.022, 0.004, 0.003), tears * 0.9);
        // blood: smeared round the mouth, run down the chin, neck and chest, caked on the hands
        float smear = smoothstep(0.38, 0.68, fbm3(p * 38.0 + 5.0));
        float mouthArea = smoothstep(0.025, 0.0, length((p - vec3(0.0, 2.058, 0.096)) * vec3(0.6, 1.0, 1.0)) - 0.02);
        float below = smoothstep(2.07, 2.02, p.y) * smoothstep(1.5, 1.95, p.y);
        float drips = smoothstep(0.6, 0.85, fbm3(vec3(p.x * 70.0, p.y * 2.5, p.z * 70.0)));
        float front = smoothstep(0.02, 0.09, p.z) * smoothstep(0.1, 0.02, abs(p.x));
        float blood = clamp(mouthArea * (0.35 + 0.65 * smear) + below * front * drips, 0.0, 1.0);
        float handBlood = smoothstep(0.88, 0.75, p.y) * smoothstep(0.35, 0.4, abs(p.x)) * smoothstep(0.4, 0.7, blot);
        blood = max(blood, handBlood);
        float fresh = smoothstep(0.4, 0.75, fbm3(p * 23.0 + 11.0));
        vec3 bloodCol = mix(vec3(0.04, 0.009, 0.006), vec3(0.085, 0.007, 0.005), fresh);
        albedo = mix(albedo, bloodCol, blood * 0.9);
        rough = mix(0.5 + 0.12 * blot2, mix(0.6, 0.24, fresh), blood) - 0.1 * vein;
        // clammy in patches rather than glossy all over
        wet = (0.12 + 0.4 * smoothstep(0.5, 0.8, blot)) * (1.0 - blood) + blood * fresh * 0.9;
        rough = mix(rough, 0.55, tears);
        rough = mix(rough, 0.62, rot * 0.5);
        // the long fingers are dying from the tips: mottled purple going black, dry and dull
        float hand = smoothstep(0.24, 0.29, abs(p.x)) * smoothstep(0.9, 0.84, p.y);
        float necro = hand * smoothstep(0.86, 0.7, p.y) + smoothstep(0.06, 0.03, p.y) * smoothstep(0.08, 0.13, p.z) * 0.8;
        necro = clamp(necro * (0.75 + 0.5 * blot), 0.0, 1.0);
        albedo = mix(albedo, mix(vec3(0.035, 0.018, 0.03), vec3(0.011, 0.008, 0.009), necro), necro);
        rough = mix(rough, 0.7, necro);
        wet *= 1.0 - 0.7 * necro;
        sss = 0.45;
        // the gums, wet and dark, where the lips should be
        if (face && p.y < 2.1) {
            float gum = gumMask(p);
            albedo = mix(albedo, mix(vec3(0.034, 0.016, 0.016), vec3(0.012, 0.006, 0.006), smoothstep(0.3, 0.7, fbm3(p * 90.0))), gum);
            rough = mix(rough, 0.22, gum);
            wet = mix(wet, 1.0, gum);
        }
    } else if (vMat < 1.5) {
        // ---- the mouth: wet flesh, going black down the throat
        float n = fbm3(p * 120.0);
        albedo = mix(vec3(0.04, 0.011, 0.011), vec3(0.014, 0.004, 0.004), n);
        albedo *= 1.0 - 0.9 * smoothstep(0.05, 0.0, p.z);
        h = n * 0.6;
        rough = 0.22;
        wet = 1.0;
        sss = 0.5;
        ao *= 0.6;
    } else if (vMat < 2.5) {
        // ---- teeth: yellowed and stained, brown at the roots, some rotten through
        float n = noise3(p * 400.0);
        float which = noise3(p * 70.0 + 3.0);
        float gumY = p.y > 2.058 ? 2.071 : 2.045;
        float root = smoothstep(0.009, 0.0, abs(p.y - gumY));
        albedo = vec3(0.2, 0.17, 0.105) * (0.75 + 0.25 * n);
        albedo = mix(albedo, vec3(0.09, 0.055, 0.03), smoothstep(0.58, 0.8, which) * 0.8);
        albedo = mix(albedo, vec3(0.07, 0.04, 0.025), root * 0.75);
        albedo = mix(albedo, vec3(0.07, 0.012, 0.008), smoothstep(0.55, 0.8, fbm3(p * 60.0 + 2.0)) * 0.6);
        albedo *= mix(0.35, 1.0, ao);
        rough = 0.32;
        wet = 0.75;
        sss = 0.3;
    } else if (vMat < 3.5) {
        // ---- claws: dark horn, ridged
        float n = ridge(noise3(p * vec3(600.0, 80.0, 600.0)));
        albedo = vec3(0.035, 0.03, 0.026) * (0.8 + 0.4 * n);
        h = n * 0.4;
        rough = 0.28;
        wet = 0.3;
        sss = 0.0;
    } else if (vMat < 4.5) {
        // ---- eyes: black and wet all over; a bloodshot white shows only in the corners
        vec3 e = normalize(p - eyeCentre(p));
        float corner = smoothstep(0.5, 0.2, e.z);
        float veins = smoothstep(0.6, 0.85, ridge(noise3(p * 900.0)));
        vec3 white = mix(vec3(0.15, 0.11, 0.08), vec3(0.13, 0.014, 0.01), veins * 0.8);
        albedo = mix(vec3(0.005, 0.0045, 0.005), white, corner);
        rough = 0.03;
        wet = 1.0;
        sss = 0.0;
        ao = mix(ao, 1.0, 0.5);
    } else if (vMat < 5.5) {
        // ---- spit: thin threads between the jaws, catching the light
        albedo = vec3(0.035, 0.032, 0.026);
        rough = 0.12;
        wet = 1.0;
        sss = 0.0;
    } else {
        // ---- strings of raw flesh in the corners of the mouth, stretched thin when it gapes
        float n = noise3(p * 600.0);
        albedo = mix(vec3(0.09, 0.02, 0.017), vec3(0.045, 0.008, 0.007), n);
        h = n * 0.3;
        rough = 0.28;
        wet = 0.9;
        sss = 0.35;
    }

    vec3 N = h != 0.0 ? bump(Ng, h, vMat < 0.5 ? 0.0016 : 0.0008) : Ng;
    float NoV = max(dot(N, V), 1e-3);

    // ---- lighting: a little wrap for the skin, plus a sharp wet sheen over a broad one
    vec3 col = vec3(0.0);
    vec3 f0 = vec3(vMat > 1.5 && vMat < 2.5 ? 0.05 : vMat > 4.5 ? 0.02 : 0.035);
    for (int i = -1; i < 4; i++) {
        if (i >= uLightCount) break;
        vec3 L, rad;
        if (i < 0) rad = flashRadiance(vPos, Ng, L);
        else rad = pointRadiance(i, vPos, Ng, L);
        if (dot(rad, rad) <= 0.0) continue;
        float NoLr = dot(N, L);
        float NoL = max(NoLr, 0.0);
        // light bleeds a little through the skin: a wrap, faintly red in the terminator, and
        // thin parts glow dully from behind
        float wrap = max((NoLr + 0.35) / 1.35, 0.0);
        vec3 diff = albedo / PI * mix(vec3(NoL), vec3(wrap) * vec3(0.95, 0.62, 0.55) + vec3(NoL) * vec3(0.05, 0.38, 0.45), sss * 0.5);
        float back = pow(max(dot(V, -L), 0.0), 3.0) * thin * sss;
        diff += albedo * vec3(0.8, 0.25, 0.15) * back * 0.3;
        vec3 H = normalize(V + L);
        float NoH = max(dot(N, H), 0.0);
        float VoH = max(dot(V, H), 0.0);
        vec3 F = f0 + (1.0 - f0) * pow(1.0 - VoH, 5.0);
        float a1 = max(rough * rough, 0.002);
        float s = mix(spec(NoH, NoV, NoL, a1), spec(NoH, NoV, NoL, 0.012), wet * 0.3);
        col += rad * (diff + F * s * NoL);
        // eyeshine: a retroreflector at the back of each black eye sends the torch straight back
        if (vMat > 3.5 && vMat < 4.5 && i < 0) {
            vec3 e = normalize(vObj - eyeCentre(vObj));
            float retro = pow(max(dot(V, L), 0.0), 400.0) * smoothstep(0.935, 0.975, e.z);
            col += rad * vec3(0.8, 0.9, 0.6) * retro * 1.8;
        }
    }
    col += uAmbient * albedo * ao * 1.5;
    col *= mix(0.25, 1.0, ao);
    if (vMat > 3.5 && vMat < 4.5) {
        // a pinprick of light deep in each eye while it hunts
        vec3 e = normalize(vObj - eyeCentre(vObj));
        col += vec3(1.0, 0.8, 0.45) * uEyeGlow * 0.6 * smoothstep(0.95, 0.985, e.z);
    }
    col = applyFog(col, vPos);
    oColor = encodeColor(col, gl_FragCoord.xy);
}
