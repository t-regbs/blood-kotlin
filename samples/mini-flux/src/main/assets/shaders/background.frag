#version 300 es
precision highp float;
in vec2 uv;
out vec4 frag;
void main() {
    vec2 p = uv + vec2(0.14,-0.25);
    float halo = exp(-1.7 * dot(p,p));
    float grain = fract(52.982 * fract(dot(gl_FragCoord.xy,vec2(0.06711,0.00584))));
    vec3 color = vec3(0.016,0.013,0.021) + halo * vec3(0.052,0.013,0.015);
    frag = vec4(color + (grain - 0.5) * 0.009, 1.0);
}
