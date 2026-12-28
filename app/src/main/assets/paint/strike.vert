#version 300 es
// Strokes of lightning, each a small round point at its own spot of the ground. None is left out and none is moved. The corners of a square, once a stroke.
layout(location = 0) in vec3 a_spot;    // web mercator from the spot from which all are counted; when, in minutes from there
uniform vec4 u_from;                    // the middle of the map as a_spot tells it, dp of the whole world, minute that is shown
uniform vec4 u_turn;                    // as in paint.frag
uniform vec2 u_half;                    // half the picture, dp
uniform vec2 u_dot;                     // dp of half a young stroke, dp of a dot
out vec2 v_at;                          // dp from its middle
flat out vec2 v_pen;                    // its half width; how strong an old one is, 0 for a young one
void main() {
    float age = u_from.w - a_spot.z, late = age - 10.;
    bool young = late < 0.;
    float half_ = young ? u_dot.x * 1.55 : u_dot.x * (1.25 - .45 * min(1., age / 120.));
    vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2. - 1., d = (a_spot.xy - u_from.xy) * u_from.z;
    v_at = corner * (half_ + 1.1 + u_dot.y);
    v_pen = vec2(half_, young ? 0. : 1. - .72 * min(1., late / 110.));
    // Ground -> glass: the other way round than in paint.frag.
    vec2 s = vec2(d.x * u_turn.x + d.y * u_turn.y, d.y * u_turn.x - d.x * u_turn.y) / length(u_turn.xy) + v_at;
    gl_Position = age < -.01 || age > 120. ? vec4(2., 2., 2., 1.) : vec4(s.x / u_half.x, -s.y / u_half.y, 0., 1.);
}
