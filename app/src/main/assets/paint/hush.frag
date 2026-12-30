#version 300 es
// The picture as an eye sees it that is half shut: the mean about every dot, on a much smaller sheet. The night asks how a dot differs from it.
precision highp float;
uniform sampler2D u_loud;
uniform vec4 u_tap;                     // dots of this sheet -> place in the picture: xy; from one reading to the next: zw
out vec4 o;
void main() {
    vec3 sum = vec3(0.);
    for (int j = 0; j < 6; j++) for (int i = 0; i < 6; i++) sum += texture(u_loud, gl_FragCoord.xy * u_tap.xy + (vec2(i, j) - 2.5) * u_tap.zw).rgb;
    o = vec4(sum / 36., 1.);
}
