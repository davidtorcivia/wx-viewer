#version 300 es
precision highp float;
precision highp int;
uniform vec3 u_pen, u_penWorst, u_penIce, u_paper;
uniform float u_strength;
in vec4 v_at;
in vec4 v_ink;
flat in int v_kind;
out vec4 o;
void main() {
    float s;
    if (v_kind == 0) {
        float a = v_at.x + v_at.z * .5, t = clamp(a / v_at.z, 0., 1.), w = v_at.w * (.35 + .65 * sin(3.1416 * pow(t, .6)));
        s = smoothstep(w + .45, w - .25, abs(v_at.y)) * smoothstep(-.3, .4, a) * smoothstep(-.3, .4, v_at.z - a) * min(1., v_at.w * 3.) * v_ink.y;
        o = vec4(mix(vec3(1), mix(mix(u_pen, u_penWorst, v_ink.x), vec3(1), .12), s * u_strength), 1.);      // laid over the paint like ink
    } else if (v_kind == 1) {
        s = smoothstep(v_at.w + .45, v_at.w - .35, length(v_at.xy)) * v_ink.y * min(1., v_at.w * 2.);
        o = vec4(u_paper, s * .88);
    } else {
        vec2 p = abs(v_at.xy);
        float arm = min(max(p.x - v_at.z * .5, p.y - v_at.w), max(p.y - v_at.z * .5, p.x - v_at.w));
        s = smoothstep(.45, -.25, arm) * v_ink.y;
        o = vec4(mix(vec3(1), mix(u_penIce, vec3(1), .12), s * u_strength), 1.);
    }
}
