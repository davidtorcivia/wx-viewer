#version 300 es
// Everything broad that the brush needs, once for a cell of the net and not once for a dot: how steep the rain is, where its heavy shore
// stood before, and the slow waves of the paper. The waves belong to the ground: two sizes of them are mixed by the zoom, so none ever jumps.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_rain, u_way, u_was0, u_was1, u_was2, u_broad;
uniform vec4 u_net;                     // net cell -> the paper's own units: xy + cell * z; w = dp of one unit
uniform float u_mix, u_near, u_reach, u_least;   // between the two sizes; 0 city to 1 street; dp over which steepness is measured; least steepness
uniform vec4 u_drift;                   // how far along the pigment is (0 to 1) for the two sizes, and the minutes of one round
layout(location = 0) out vec4 o_rain;   // level, steepness (levels a dp), snow, ice
layout(location = 1) out vec4 o_was;    // dp inside the heavy shore of three earlier moments, covered
layout(location = 2) out vec4 o_wave;   // lobes, how wet the paper was, how the paper leads the water (dp)
layout(location = 3) out vec4 o_wash;   // clouds of pigment, where it gathers
vec2 cell;
vec4 w(vec2 p, float q, float o) {
    vec4 a = texture(u_broad, (p * q + o) / 256.), b = texture(u_broad, (p * 2. * q + o) / 256.);
    return (mix(a, b, u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
}
float slope(sampler2D s, vec2 uv, vec2 e, float dp) {
    return length(vec2(texture(s, uv + vec2(e.x, 0)).r - texture(s, uv - vec2(e.x, 0)).r, texture(s, uv + vec2(0, e.y)).r - texture(s, uv - vec2(0, e.y)).r)) / (2. * dp);
}
float shore(sampler2D s, vec2 uv, vec2 e) { return clamp((texture(s, uv).r - 3.) / max(slope(s, uv, e, u_reach), u_least), -90., 90.); }
void main() {
    vec2 size = vec2(textureSize(u_rain, 0)), uv = gl_FragCoord.xy / size, e = u_reach / (u_net.z * u_net.w) / size;
    vec2 p = u_net.xy + gl_FragCoord.xy * u_net.z;
    vec4 r = texture(u_rain, uv);
    o_rain = vec4(r.r, slope(u_rain, uv, e, u_reach), r.gb);
    o_was = vec4(shore(u_was0, uv, e), shore(u_was1, uv, e), shore(u_was2, uv, e), r.a);
    vec4 a = w(p, .5625, 9.), b = w(p, 1.1875, 77.);
    vec2 lead = 18. * (a.rg * .70 + b.ba * .30);
    vec2 q = p + lead / u_net.w;
    vec4 far = w(q, .9375, 0.), close = w(q, .4375, 0.), fine = w(q, 2., 17.);
    o_wave = vec4(mix(far.r, close.r, u_near) * .72 + fine.g * .26, w(p, .375, 120.).r + .5, lead);
    // The pigment goes with the rain: two pictures of it, each fading before it starts again.
    vec2 v = texture(u_way, uv).xy * u_drift.z;
    vec2 t = fract(vec2(u_drift.x, u_drift.x + .5)), k = 1. - abs(2. * t - 1.);
    vec2 t2 = fract(vec2(u_drift.y, u_drift.y + .5)), k2 = 1. - abs(2. * t2 - 1.);
    vec4 c = vec4(texture(u_broad, ((p - v * (t.x - .5)) * .8125 + 200.) / 256.).r, texture(u_broad, ((p - v * (t.y - .5)) * .8125 + 77.) / 256.).g,
        texture(u_broad, ((p * 2. - v * (t2.x - .5)) * .8125 + 200.) / 256.).r, texture(u_broad, ((p * 2. - v * (t2.y - .5)) * .8125 + 77.) / 256.).g) - .5;
    float one = dot(c.xy, k) / length(k), two = dot(c.zw, k2) / length(k2);
    o_wash = vec4(mix(one, two, u_mix) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix)) * .82, w(p, 2.125, 60.).b + .5, 0., 1.);
}
