#version 300 es
// Marks of the pen, one small sheet each: strokes along the storm's travel for rain, flecks of bare paper for snow, crossed ticks for ice.
// Each belongs to a square of the ground, goes a little way with the rain, runs out, and starts again. Two sizes of squares follow the zoom.
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D u_rain, u_way;
uniform int u_kind;                     // 0 strokes, 1 flecks, 2 ticks
uniform ivec4 u_squares;                // number of the first square, how many in a row, and what the dice call the first one (x; y is u_row)
uniform int u_row;
uniform vec4 u_ground;                  // place of the first square from the net's corner, size of a square (units), dp of a unit
uniform vec4 u_turn;                    // as for the brush
uniform vec4 u_net;                     // zw as for the brush; x: how far into the forecast, 0 to 1; y: how much of all marks is there
uniform vec4 u_share;                   // share of this size, of the round that has gone, minutes of a round, -1 country to 0 city to 1 street
uniform float u_calm;                   // as for the brush: close by few marks
uniform vec4 u_view;                    // half width and height of the picture, dp; its middle from the map's middle, dp
uniform float u_at[6];                  // where the levels of this kind lie on the scale of rain
uniform int u_gaps;
uniform vec4 u_gap[12];
out vec4 v_at;                          // along and across, dp; length, half width
out vec4 v_ink;                         // how red, how strong, how broken
flat out int v_kind;
uvec3 dice(ivec2 c, uint seed) {
    uvec3 v = uvec3(uvec2(c), seed) * 1664525u + 1013904223u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y; v ^= v >> 16u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y;
    return v;
}
// the level on the scale of what falls: one step of rain is not one step of snow. x level, y how much steeper
vec2 own(float l, float at[6]) {
    vec2 r = vec2(0);
    for (int i = 0; i < 5; i++) { float w = at[i + 1] - at[i], t = (l - at[i]) / w; r += vec2(clamp(t, 0., 1.), t >= 0. && t < 1. ? 1. / w : 0.); }
    return r;
}
void main() {
    ivec2 c = ivec2(gl_InstanceID % u_squares.x, gl_InstanceID / u_squares.x);
    ivec2 id = (c + ivec2(u_squares.z, u_row)) & 0xffff;
    vec3 h = vec3(dice(id, uint(u_kind) * 3u + 1u) >> 8u) / 16777216., h2 = vec3(dice(id, uint(u_kind) * 3u + 2u) >> 8u) / 16777216.;
    vec2 g = u_ground.xy + (vec2(c) + .5 + (h.xy - .5) * .96) * u_ground.z;
    vec3 way_ = textureLod(u_way, g * u_net.zw, 0.).xyz; vec2 way = way_.xy;
    float t = fract(u_share.y + h.z), dp = u_ground.w, near = max(u_share.w, 0.), small = 1. + .42 * min(u_share.w, 0.);
    vec2 go = way * u_share.z * (t - .5);
    float far = length(go) * dp;
    go *= min(1., 34. / max(far, 1e-3)) * (u_kind == 0 ? 1. : .7);
    g += go;
    vec4 r = textureLod(u_rain, g * u_net.zw, 0.);
    float l = r.x, alive = smoothstep(0., .22, t) * (1. - smoothstep(.78, 1., t)), area = pow(u_ground.z * dp, 2.) * u_share.x, want, on, half_, len;
    float ice = smoothstep(.4, .6, r.w), snow = (1. - ice) * smoothstep(.4, .6, r.z), wet = 1. - ice - snow, speed = length(way);
    l = u_kind == 0 ? l : own(l, u_at).x;
    vec2 d = speed > 1e-4 ? way / speed : vec2(.6, -.8);
    d = vec2(d.x * u_turn.x + d.y * u_turn.y, d.y * u_turn.x - d.x * u_turn.y); d /= length(d);
    if (u_kind == 0) {
        want = smoothstep(.15, 4.1, l);
        // Loose groups and rows, as a hand sets them, and not a pattern.
        float crowd = mix(.35 + 1.3 * float(dice(id >> 2, 77u).x >> 8u) / 16777216., 1., want);
        on = smoothstep(0., .10, area * mix((.006 + .275 * want * want) * crowd / 125., (.06 + .07 * want) / 690., near) * small * small * mix(1., .5, smoothstep(0., .45, near)) - h2.x) * smoothstep(mix(.39, .72, u_calm), mix(.41, 1.05, u_calm), l) * wet;
        len = mix(24., 46., near) * (.38 + .34 * h2.y) * (.8 + .35 * want) * small;
        half_ = mix(.32, .98, want) * mix(.95, .8, near) * alive * small;
    } else if (u_kind == 1) {
        want = smoothstep(.2, 4.2, l);
        bool big = h2.y < .27;
        on = smoothstep(0., .08, area * (.22 + .62 * want) / 59. * (1. - .5 * u_calm) - h2.x) * step(.25, l) * snow;
        half_ = (big ? 1.15 : .62) * (.7 + .9 * h2.z) * alive * mix(1., small, .6); len = half_ * 2.;
    } else {
        want = smoothstep(.2, 4.2, l);
        on = smoothstep(0., .08, area * (.35 + .65 * want) / 300. * (1. - .5 * u_calm) - h2.x) * step(.25, l) * ice;
        half_ = .55 * alive; len = 5.2 + 2.2 * h2.y; float a = .6 + h2.z * .5; d = vec2(cos(a), sin(a));
    }
    on *= way_.z * u_net.y;
    // What is only told is told with fewer and thinner strokes.
    if (u_kind == 0) { on *= 1. - u_net.x * step(h2.z, .3); half_ *= 1. - .15 * u_net.x; }
    half_ *= mix(.35, 1., on);
    // dp of the picture, y down
    vec2 e = (g - u_turn.zw), s = vec2(e.x * u_turn.x + e.y * u_turn.y, e.y * u_turn.x - e.x * u_turn.y) * dp * dp;
    float bare = 0.;
    for (int i = 0; i < u_gaps; i++) { vec2 b = abs(s - u_gap[i].xy) - u_gap[i].zw; bare = max(bare, (1. - smoothstep(-2., 10., max(b.x, b.y)))); }
    on *= 1. - bare;
    vec2 k = vec2((gl_VertexID & 1) * 2 - 1, (gl_VertexID & 2) - 1), size = vec2(len * .5 + (u_kind == 1 ? 2. : 1.), u_kind == 2 ? len * .5 + 1. : half_ + (u_kind == 1 ? 2. : 1.));
    v_at = vec4(k * size, len, half_);
    v_ink = vec4(smoothstep(3.85, 4.15, l), on, u_kind == 0 ? u_net.x : 0., 0.);
    v_kind = u_kind;
    s += d * k.x * size.x + vec2(-d.y, d.x) * k.y * size.y;
    gl_Position = on * half_ > .01 ? vec4((s.x - u_view.z) / u_view.x, -(s.y - u_view.w) / u_view.y, 0., 1.) : vec4(2., 2., 2., 1.);
}
