#version 300 es
// Strokes of the graver along the wind. They lie on the ground and keep their width; the swell that runs down each one is as fast as its wind.
layout(location = 0) in vec4 a_line;    // place and the way across, dp from the middle of the piece of ground
layout(location = 1) in vec4 a_pen;     // half the width, below 0 on the left; dp from the tail; miles an hour; the stroke's own dice
uniform vec4 u_move;                    // the piece of ground -> dp from the middle of the map: k cos, k sin, shift
uniform vec4 u_view, u_turn;            // as in paint.frag
uniform vec2 u_sheet, u_half;           // the net's corner in the paper's units; half the picture, dp
uniform vec3 u_sway;                    // seconds, how strong the swell is, how much of these strokes is there
out vec3 v_pen;                         // dp from the middle of the stroke, half its width, how much of it is there
out vec2 v_glass, v_sheet;
void main() {
    // Some come first and go last, so that one hour turns into the next stroke by stroke.
    float here = smoothstep(a_pen.w * .6, a_pen.w * .6 + .4, u_sway.z);
    float wave = .5 + .5 * cos(6.2831853 * ((a_pen.y - (3. + .72 * a_pen.z) * u_sway.x) / (40. + 1.3 * a_pen.z) + a_pen.w));
    float half_ = abs(a_pen.x) * here * mix(1., .5 + .72 * pow(wave, 1.6), u_sway.y), side = sign(a_pen.x) * (half_ + u_view.x);
    vec2 s = u_move.zw + vec2(a_line.x * u_move.x + a_line.y * u_move.y, a_line.y * u_move.x - a_line.x * u_move.y);
    vec2 n = normalize(vec2(a_line.z * u_move.x + a_line.w * u_move.y, a_line.w * u_move.x - a_line.z * u_move.y));
    s += n * side;
    v_pen = vec3(side, half_, here);
    v_glass = s;
    v_sheet = u_sheet + u_turn.zw + vec2(s.x * u_turn.x - s.y * u_turn.y, s.x * u_turn.y + s.y * u_turn.x);
    gl_Position = vec4(s.x / u_half.x, -s.y / u_half.y, 0., 1.);
}
