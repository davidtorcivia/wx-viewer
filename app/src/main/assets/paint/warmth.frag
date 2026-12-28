#version 300 es
// Warmth of the air as thin washes laid side by side, with a pen line where one ends: every line is a round number of degrees.
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D u_here, u_next, u_fine, u_broad; // cells of a piece of ground: degrees, how they rise to the east and south for a dp, dp to where they end
uniform vec4 u_view, u_turn;            // as in paint.frag
uniform vec2 u_sheet;                   // the net's corner in the paper's own units
uniform vec4 u_move;                    // the piece of ground -> dp from the middle of the map: k cos, k sin, shift
uniform vec4 u_cells;                   // columns, rows, dp of a cell, how far it is from the first hour to the next
uniform vec4 u_ladder;                  // degrees from line to line, one of them, whether 32 stands for 30, number of the first wash below
uniform vec3 u_tints[48];
uniform vec3 u_paper, u_pen;
uniform vec4 u_ring;                    // as in wind.frag
uniform float u_mix, u_near, u_share;   // between two whole zooms; 0 from afar to 1 over a city; how much of this layer is there
out vec4 o;

// Between four cells their slopes are led over into each other, so that no line has a corner where a cell ends.
vec4 cell(sampler2D s, ivec2 i, vec2 f) {
    vec4 a = texelFetch(s, i, 0), b = texelFetch(s, i + ivec2(1, 0), 0), c = texelFetch(s, i + ivec2(0, 1), 0), d = texelFetch(s, i + 1, 0);
    vec2 w = f * f * (3. - 2. * f), g = f * u_cells.z, h = g - u_cells.z;
    a.x += dot(a.yz, g);
    b.x += dot(b.yz, vec2(h.x, g.y));
    c.x += dot(c.yz, vec2(g.x, h.y));
    d.x += dot(d.yz, h);
    return mix(mix(a, b, w.x), mix(c, d, w.x), w.y);
}
float line(float k) {
    float v = u_ladder.y + k * u_ladder.x;
    return u_ladder.z > 0. && abs(v - 30.) < .01 ? 32. : v;
}
vec3 tint(float k) { return u_tints[int(clamp(k - u_ladder.w, 0., 47.))]; }

void main() {
    vec2 s = u_view.yz + vec2(gl_FragCoord.x, -gl_FragCoord.y) * u_view.x;
    vec2 q = u_sheet + u_turn.zw + vec2(s.x * u_turn.x - s.y * u_turn.y, s.x * u_turn.y + s.y * u_turn.x);
    vec4 n = (mix(texture(u_fine, q / 256.), texture(u_fine, q / 128.), u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
    vec4 w = mix(texture(u_broad, q / 1024.), texture(u_broad, q / 512.), u_mix) - .5;
    vec4 v = mix(texture(u_broad, q / 256. + .37), texture(u_broad, q / 128. + .37), u_mix) - .5;
    float grain = n.a * .64, k2 = dot(u_move.xy, u_move.xy);
    vec2 d = s - u_move.zw, p = vec2(u_move.x * d.x - u_move.y * d.y, u_move.y * d.x + u_move.x * d.y) / k2;
    vec2 at = clamp(p / u_cells.z + (u_cells.xy - 1.) * .5, vec2(0.), u_cells.xy - 1.001);
    ivec2 i = ivec2(at);
    vec4 a = cell(u_here, i, at - vec2(i));
    if (u_cells.w > 0.) a = mix(a, cell(u_next, i, at - vec2(i)), u_cells.w);

    // How steep it is on the glass; where it is all but flat a line has no place to be sure of.
    float steep = max(length(a.yz) / sqrt(k2), .004), sure = smoothstep(.006, .03, steep);
    float push = (n.r * 2.2 + v.x * 1.1) * min(1., steep / .03), t = a.x + push * steep;
    float k = floor((t - u_ladder.y) / u_ladder.x);
    if (t < line(k)) k -= 1.;
    float low = t - line(k), high = line(k + 1.) - t, up = step(low, high), value = up > .5 ? line(k) : line(k + 1.);
    float away = (up > .5 ? low : -high) / steep;
    vec3 wash = mix(tint(k - up), tint(k - up + 1.), smoothstep(-.8, .8, away));
    // Each wash was laid from the freezing line outwards, so its pigment gathers where it begins.
    float side = value < 33. ? -away : away, begun = max(side, 0.);
    float pool = (exp(-begun / 1.6) * .55 + exp(-begun / 7.) * .45) * smoothstep(-.7, .5, side) * sure;
    float body = 1. + w.y * .34 + v.z * .20 + grain * .42 + n.g * .10;
    vec3 color = u_paper * pow(max(wash / u_paper, .02), vec3(body + pool * mix(.42, .75, u_near)));
    bool ice = abs(value - 32.) < .01;
    float wide = ice ? 1.5 : mix(.62, 1., u_near);
    float ink = clamp((wide * .5 - abs(away)) / u_view.x + .5, 0., 1.);
    if (ice && away < 0.) ink = max(ink, .75 * clamp((.21 - abs(-away - 2.4)) / u_view.x + .5, 0., 1.));
    color = mix(color, u_pen, clamp(ink * sure * (.80 + n.b * .5), 0., 1.) * .86);
    // Where the numbers end the brush ran dry: in long uneven tongues, not along a line.
    float left = smoothstep(4., 52., a.w + w.x * 70. + v.y * 34. + n.r * 9.) * smoothstep(-14., 6., a.w);
    left *= smoothstep(0., 7., length(s - u_ring.xy) - u_ring.z - 1.);
    o = vec4(mix(u_paper, color, left) * (1. + grain * .045 + n.g * .018), u_share);
}
