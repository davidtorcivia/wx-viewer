#version 300 es
// Everything broad that the brush needs, once for a cell of the net and not once for a dot: how steep the rain is, where its heavy shore
// stood before, and the slow waves of the paper. The waves belong to the ground: two sizes of them are mixed by the zoom, so none ever jumps.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_rain, u_way, u_was0, u_was1, u_was2, u_broad;
uniform vec4 u_net;                     // net cell -> the paper's own units: xy + cell * z; w = dp of one unit
uniform float u_mix, u_near, u_reach, u_least;   // between the two sizes; 0 city to 1 street; dp over which steepness is measured; least steepness
uniform vec4 u_drift;                   // how far along the pigment is (0 to 1) for the two sizes, and the minutes of a round of each
layout(location = 0) out vec4 o_rain;   // level, steepness (levels a dp), snow, ice
layout(location = 1) out vec4 o_was;    // dp inside the heavy shore of three earlier moments; 0 to 1 covered, and above 1, where it is, ten times the levels a km
layout(location = 2) out vec4 o_wave;   // lobes, how wet the paper was, how the paper leads the water (dp)
layout(location = 3) out vec4 o_wash;   // clouds of pigment, where it gathers, whether the radar was asked here, islands of colour
// One reading of the paper repeats every 256 steps. Which part of the sheet is read changes from place to place, so that no pattern ever
// comes back to the eye: k says which, its whole part one part and the next one, its fraction how much of each.
float part(vec2 p) { return textureLod(u_broad, p / 1024., 0.).g * 9. + textureLod(u_broad, p / 4096., 0.).b * 9.; }
vec4 hills(vec2 p, float k, float detail) {
    float i = floor(k), t = smoothstep(.2, .8, k - i);
    vec4 a = textureLod(u_broad, p / 256. + fract(i * vec2(.7548777, .5698403)), detail), b = textureLod(u_broad, p / 256. + fract((i + 1.) * vec2(.7548777, .5698403)), detail);
    return (mix(a, b, t) - .5) / sqrt(t * t + (1. - t) * (1. - t));
}
float k1, k2;
vec4 w(vec2 p, float q, float o) {
    // The coarser of the two is read as softly at the end of its zoom as the finer one is at its beginning, for the net changes its cells there.
    float l = log2(q * u_net.z) + 1.;
    return mix(hills(p * q + o, k1, max(0., l - u_mix)), hills(p * 2. * q + o, k2, max(0., l)), u_mix) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
}
float slope(sampler2D s, vec2 uv, vec2 e, float dp) {
    return length(vec2(texture(s, uv + vec2(e.x, 0)).r - texture(s, uv - vec2(e.x, 0)).r, texture(s, uv + vec2(0, e.y)).r - texture(s, uv - vec2(0, e.y)).r)) / (2. * dp);
}
float shore(sampler2D s, vec2 uv, vec2 e) { return clamp((texture(s, uv).r - 3.) / max(slope(s, uv, e, u_reach), u_least), -90., 90.); }
void main() {
    vec2 size = vec2(textureSize(u_rain, 0)), uv = gl_FragCoord.xy / size, e = u_reach / (u_net.z * u_net.w) / size;
    vec2 p = u_net.xy + gl_FragCoord.xy * u_net.z;
    vec4 r = texture(u_rain, uv);
    k1 = part(p * .5); k2 = part(p);
    o_rain = vec4(r.r, slope(u_rain, uv, e, u_reach), r.gb);
    o_was = vec4(shore(u_was0, uv, e), shore(u_was1, uv, e), shore(u_was2, uv, e), r.a + smoothstep(.8, .95, r.a) * min(texture(u_way, uv).a * 10., 4.));
    vec4 a = w(p, .625, 9.), b = w(p, 1.125, 77.);
    vec2 lead = 18. * (a.rg * .70 + b.ba * .30);
    vec2 q = p + lead / u_net.w;
    vec4 far = w(q, .875, 0.), close = w(q, .5, 0.), fine = w(q, 2., 17.);
    o_wave = vec4(mix(far.r, close.r, u_near) * .72 + fine.g * .26, w(p, .375, 120.).r + .5, lead);
    // The pigment goes with the rain: two pictures of it, each fading before it starts again.
    vec4 way = texture(u_way, uv);
    vec2 v = way.xy * u_drift.z, v2 = way.xy * u_drift.w * 2.;
    v *= min(1., 60. / max(length(v) * u_net.w, 1e-3)); v2 *= min(1., 120. / max(length(v2) * u_net.w, 1e-3));
    vec2 t = fract(vec2(u_drift.x, u_drift.x + .5)), k = 1. - abs(2. * t - 1.);
    vec2 t2 = fract(vec2(u_drift.y, u_drift.y + .5)), k2_ = 1. - abs(2. * t2 - 1.);
    float e2 = 1.585, e1 = e2 - u_mix;
    vec4 c = vec4(hills((p - v * (t.x - .5)) * .75 + 200., k1, e1).r, hills((p - v * (t.y - .5)) * .75 + 77., k1, e1).g,
        hills((p * 2. - v2 * (t2.x - .5)) * .75 + 200., k2, e2).r, hills((p * 2. - v2 * (t2.y - .5)) * .75 + 77., k2, e2).g);
    float one = dot(c.xy, k) / length(k), two = dot(c.zw, k2_) / length(k2_);
    o_wash = vec4(mix(one, two, u_mix) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix)) * .82, w(p, 2.125, 60.).b + .5, way.z, w(q, 1.5, 33.).a);
}
