#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec3 aTangent;
layout(location = 3) in vec2 aUV;
layout(location = 4) in vec2 aMat;   // x = texture layer, y = emissive channel (-1 = none)

uniform mat4 uViewProj;
uniform mat4 uModel;

out vec3 vPos;
out vec3 vNormal;
out vec3 vTangent;
out vec2 vUV;
flat out float vLayer;
flat out float vEmit;

void main() {
    vec4 wp = uModel * vec4(aPos, 1.0);
    mat3 m = mat3(uModel);
    vPos = wp.xyz;
    vNormal = m * aNormal;
    vTangent = m * aTangent;
    vUV = aUV;
    vLayer = aMat.x;
    vEmit = aMat.y;
    gl_Position = uViewProj * wp;
}
