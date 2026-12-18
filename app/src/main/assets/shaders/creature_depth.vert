#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 2) in vec4 aSkin;

uniform mat4 uBones[23];
uniform mat4 uModel;
uniform mat4 uViewProj;

void main() {
    float w = aSkin.z * (1.0 / 255.0);
    mat4 sk = uBones[int(aSkin.x)] * w + uBones[int(aSkin.y)] * (1.0 - w);
    gl_Position = uViewProj * (uModel * (sk * vec4(aPos, 1.0)));
}
