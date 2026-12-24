#version 300 es
precision highp float;
precision highp int;
uniform vec3 u_pen, u_penWorst, u_penIce, u_paper, u_rimInk;
uniform float u_strength;
in vec4 v_at;
in vec4 v_ink;
flat in int v_kind;
out vec4 o;
void main() {
    float s;
    if (v_kind == 0) {
        float a = v_at.x + v_at.z * .5, t = clamp(a / v_at.z, 0., 1.), w = v_at.w * (.35 + .65 * sin(3.1416 * pow(t, .6)));
        s = (1. - smoothstep(w - .25, w + .45, abs(v_at.y))) * smoothstep(-.3, .4, a) * smoothstep(-.3, .4, v_at.z - a) * min(1., v_at.w * 3.) * v_ink.y * (1. - v_ink.z * smoothstep(.45, .8, abs(fract(a / 6.) * 2. - 1.)) * .8);
        o = vec4(mix(vec3(1), mix(mix(u_pen, u_penWorst, v_ink.x), vec3(1), .12), s * u_strength), 1.);      // laid over the paint like ink
    } else if (v_kind == 1) {
        // A fleck of bare paper with a rim of blue, so that it is seen on a thin wash too.
        float d = length(v_at.xy), rim = smoothstep(v_at.w - .1, v_at.w + .35, d) * (1. - smoothstep(v_at.w + .6, v_at.w + 1.4, d)) * .55;
        s = (1. - smoothstep(v_at.w - .35, v_at.w + .45, d)) * .92;
        o = vec4(mix(u_paper * u_rimInk, u_paper, s / max(s + rim, 1e-3)), max(s, rim) * v_ink.y * min(1., v_at.w * 2.));
    } else {
        vec2 p = abs(v_at.xy);
        float arm = min(max(p.x - v_at.z * .5, p.y - v_at.w), max(p.y - v_at.z * .5, p.x - v_at.w));
        s = (1. - smoothstep(-.25, .45, arm)) * v_ink.y;
        o = vec4(mix(vec3(1), mix(u_penIce, vec3(1), .12), s * u_strength), 1.);
    }
}
