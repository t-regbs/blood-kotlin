#version 300 es
layout(location=0) in vec3 xyz;
layout(location=1) in vec3 gradient;
layout(location=2) in vec4 bead;
uniform mat2 projection;
out vec3 position;
out vec3 normal;

void main() {
    position = xyz * bead.w + bead.xyz;
    normal = gradient;
    float w = 1.0 - position.z / 360.0;
    gl_Position = vec4(projection * position.xy, -position.z / 89.0, w);
}
