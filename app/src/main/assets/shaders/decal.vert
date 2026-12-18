#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUV;
layout(location = 3) in vec2 aMat;   // x = roughness, y = texture layer of the surface underneath

uniform mat4 uViewProj;

out vec3 vPos;
out vec3 vNormal;
out vec2 vUV;
flat out vec2 vMat;

void main() {
    vPos = aPos;
    vNormal = aNormal;
    vUV = aUV;
    vMat = aMat;
    gl_Position = uViewProj * vec4(aPos, 1.0);
}
