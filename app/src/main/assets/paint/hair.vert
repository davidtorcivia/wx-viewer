#version 300 es
// Long hairs along the wind. The mesh is the whole way of a hair and never moves; the hair runs along it, head first, and has faded before it begins again.
layout(location = 0) in vec4 a_way;     // where this corner is, from the middle of the piece of ground; how far along the way; how long the hair is: sixteenths of a dp
layout(location = 1) in vec2 a_go;      // how far the hair runs in a round, sixteenths of a dp; which way it goes here, 32767 for half a turn
layout(location = 2) in vec4 a_pen;     // half the width where it is broadest, below 0 on the left; how strong, below 0 where it lifts the wash; the hair's own dice; all in 127ths
uniform vec4 u_move;                    // the piece of ground -> dp from the middle of the map: k cos, k sin, shift
uniform vec4 u_view;                    // as in paint.frag
uniform vec2 u_half;                    // half the picture, dp
uniform vec3 u_sway;                    // how far all hairs have gone, in rounds; how much of them is there; dp from corner to corner at most
out vec4 v_pen;                         // dp from the middle of the hair, half its width where it is broadest, how strong, and where in it: 0 its tail, 1 its head
void main() {
    float t = fract(u_sway.x + a_pen.z / 254. + .5), u = (a_way.z - t * a_go.x) / a_way.w;
    // As broad as the hair may be before the next corner; where it is not, there is nothing to colour.
    float near = u_sway.z * 16. / a_way.w, there = u < -near || u > 1. + near ? 0. : pow(clamp(u + near, 0., 1.), 1.15);
    float half_ = abs(a_pen.x) * (4. / 127.), side = there == 0. ? 0. : sign(a_pen.x) * (half_ * there + .1 + .5 * u_view.x);
    float turn = a_go.y * (3.14159265 / 32767.);
    vec2 p = a_way.xy / 16. + vec2(-sin(turn), cos(turn)) * side / length(u_move.xy);
    vec2 s = u_move.zw + vec2(p.x * u_move.x + p.y * u_move.y, p.y * u_move.x - p.x * u_move.y);
    v_pen = vec4(side, half_, a_pen.y / 127. * smoothstep(0., .16, t) * (1. - smoothstep(.84, 1., t)) * u_sway.y, u);
    gl_Position = vec4(s.x / u_half.x, -s.y / u_half.y, 0., 1.);
}
