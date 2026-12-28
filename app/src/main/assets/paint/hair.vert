#version 300 es
// Long hairs along the wind. Each lies on its own way over the ground and goes a little on along it; before it begins again it has faded.
layout(location = 0) in vec4 a_way;     // where this corner is at first and halfway, in sixteenths of a dp from the middle of the piece of ground
layout(location = 1) in vec2 a_last;    // and in the end
layout(location = 2) in vec4 a_pen;     // half the width, below 0 on the left; how strong, below 0 where it lifts the wash; the hair's own dice; all in 127ths
uniform vec4 u_move;                    // the piece of ground -> dp from the middle of the map: k cos, k sin, shift
uniform vec4 u_view;                    // as in paint.frag
uniform vec2 u_half;                    // half the picture, dp
uniform vec2 u_sway;                    // how far all hairs have gone, in rounds; how much of them is there
out vec3 v_pen;                         // dp from the middle of the hair, half its width, how strong
void main() {
    float t = fract(u_sway.x + a_pen.z / 254. + .5);
    vec2 p = a_way.xy * (2. * t - 1.) * (t - 1.) + a_way.zw * 4. * t * (1. - t) + a_last * t * (2. * t - 1.);
    vec2 to = a_way.xy * (4. * t - 3.) + a_way.zw * (4. - 8. * t) + a_last * (4. * t - 1.);
    float half_ = abs(a_pen.x) * (4. / 127.), side = sign(a_pen.x) * (half_ + .5 * u_view.x);
    p /= 16.; to /= max(length(to), 1e-3); p += vec2(-to.y, to.x) * side / length(u_move.xy);
    vec2 s = u_move.zw + vec2(p.x * u_move.x + p.y * u_move.y, p.y * u_move.x - p.x * u_move.y);
    v_pen = vec3(side, half_, a_pen.y / 127. * smoothstep(0., .16, t) * (1. - smoothstep(.84, 1., t)) * u_sway.y);
    gl_Position = vec4(s.x / u_half.x, -s.y / u_half.y, 0., 1.);
}
