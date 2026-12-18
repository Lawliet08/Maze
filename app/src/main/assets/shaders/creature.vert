#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aSkin;    // bone a, bone b, weight of a (0..255), material
layout(location = 3) in vec4 aExtra;   // ambient occlusion, thickness (normalised)

uniform mat4 uBones[23];
uniform mat4 uModel;
uniform mat4 uViewProj;

out vec3 vPos;
out vec3 vNormal;
out vec3 vObj;
out vec2 vAO;
flat out float vMat;

void main() {
    float w = aSkin.z * (1.0 / 255.0);
    mat4 sk = uBones[int(aSkin.x)] * w + uBones[int(aSkin.y)] * (1.0 - w);
    vec4 wp = uModel * (sk * vec4(aPos, 1.0));
    vNormal = mat3(uModel) * (mat3(sk) * aNormal);
    vPos = wp.xyz;
    vObj = aPos;
    vAO = aExtra.xy;
    vMat = aSkin.w;
    gl_Position = uViewProj * wp;
}
