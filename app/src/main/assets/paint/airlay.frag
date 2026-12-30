#version 300 es
// A layer of the air, once for a cell of the net: its number between two hours, how steep it is, and the wash its pigments make there. The
// waves of the paper are those under the rain, so all of it belongs to the ground and none of it jumps between two zooms.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_here, u_next, u_broad, u_fine;   // of a piece of ground: the number, dp to where the numbers end, and the way the air goes
uniform vec4 u_net;                     // as in lay.frag
uniform vec4 u_ground;                  // units from the net's corner -> place in the piece of ground: xy + p * zw
uniform vec4 u_ladder;                  // numbers from tide mark to tide mark, one of them, whether 32 stands for 30; how far from the first hour to the next
uniform float u_mix, u_least, u_wander; // as in lay.frag; least steepness; how far the brush follows its own whim
uniform vec3 u_brush;                   // drawn along the air: dp each way, dp by which that moves a shore, how much it thins and thickens. 0: not at all
uniform float u_thin;                   // close by the streets come first
uniform float u_at[11];                 // numbers, and how much of red, green and blue the wash takes away at each
uniform vec3 u_coats[11];
uniform vec4 u_tone;                    // of a layer whose washes have shores: between which numbers its pale pigment goes into the deep one; 1 for such a layer, 2 for the storm, which is read from the net of the rain and stands on another ladder; 1 where not all ground was asked
layout(location = 0) out vec4 o_lie;    // number, how much it changes in a dp, how wet the paper was, dp from the ragged end of what is known
layout(location = 1) out vec4 o_wash;   // the wash, or with shores: how deep its pigment, how much of it, how wet the paper was for every other shore; where a drop of water ran into it
//+ paper.glsl
vec4 air(vec2 p) {
    vec2 uv = u_ground.xy + p * u_ground.zw;
    vec4 a = texture(u_here, uv);
    if (u_tone.z > 1.) {
        float l = clamp(a.r * 2., 0., 9.999); int i = int(l);
        return vec4(mix(u_at[i], u_at[i + 1], fract(l)), (a.a - .5) * 400., texture(u_next, uv).b, 0.);
    }
    return u_ladder.w > 0. ? mix(a, texture(u_next, uv), u_ladder.w) : a;
}
vec3 coats(float t) {
    vec3 c = u_coats[0];
    for (int i = 0; i < 10; i++) { float x = clamp((t - u_at[i]) / (u_at[i + 1] - u_at[i]), 0., 1.); c = mix(c, u_coats[i + 1], x * x * (3. - 2. * x)); }
    return c;
}
// Three sizes of streaks of which the largest goes as the smallest comes: so the hand is as fine at every zoom.
float hair(vec2 p) {
    return (texture(u_fine, p / 600.).r * (1. - u_mix) + texture(u_fine, p / 300.).r + texture(u_fine, p / 150.).r * u_mix - 1.) / sqrt(1. + u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
}
// Which way a brush goes there. Smoke lies in bands without a head or a tail: of these the net holds twice the angle, so that two hours can be mixed.
vec2 along(vec2 p) {
    vec2 way = air(p).ba;
    if (u_tone.z < 1.) return way;
    way /= max(length(way), 1e-3);
    return sqrt(max(vec2(1. + way.x, 1. - way.x) * .5, 0.)) * vec2(1., way.y < 0. ? -1. : 1.);
}
// A brush that went along the air: the unrest of the paper drawn out on its way.
float brushed(vec2 at) {
    float sum = 0., all = 0., step_ = u_brush.x / 10. / u_net.w;
    vec2 first = along(at);
    for (int side = -1; side <= 1; side += 2) {
        vec2 p = at, way = first * float(side), was = way;
        for (int i = 0; i < 10; i++) {
            if (i > 0 && (i & 1) == 0) { way = along(p); if (dot(way, was) < 0.) way = -way; was = way; }
            p += way / max(length(way), 1e-3) * step_;
            float k = 1. - float(i) / 11.;
            sum += k * hair(u_net.xy + p); all += k;
        }
    }
    return sum / all;
}
void main() {
    vec2 at = gl_FragCoord.xy * u_net.z, p = u_net.xy + at;
    k1 = part(p * .5); k2 = part(p);
    vec4 b1 = w(p, .41, 0.), b2 = w(p, 1.02, 91.), b3 = w(p, 2.33, 47.);
    vec2 lead = (b1.rg * 46. + b2.ba * 20. + b3.rg * 7.) / u_net.w, q = at + lead, e = vec2(5. / u_net.w, 0.);
    vec4 a = air(q);
    float steep = max(length(vec2(air(q + e).r - air(q - e).r, air(q + e.yx).r - air(q - e.yx).r)) / 10., u_least);
    float drawn = u_brush.x > 0. ? brushed(at + lead * .15) : 0., number = a.r + (u_tone.z > 0. ? clamp(drawn * u_brush.y, -.35, .35) * smoothstep(.3, 1.2, a.r) : drawn * u_brush.y * steep);
    float mark = floor((a.r - u_ladder.y) / u_ladder.x + .5), stray = u_ladder.x * .35 * u_wander, coats_ = u_tone.z, torn = b3.g * .25;
    float wet = smoothstep(-.10, .13, w(p, .6, coats_ > 0. ? 0. : mod(mark * 79., 256.)).b + torn);
    float cloud = b1.a * 1.5 + b2.r * 1.3 + b3.b * .6, much = 1. + (cloud < 0. ? cloud / (1. - cloud * 1.6) : cloud), drop = w(p + lead * 1.6, .78, 161.).g;
    much = mix(1., much, u_wander) * (1. + clamp(drawn * u_brush.z, -.5, .8));
    // Over the last of what is known the wash runs out, here and there wet and here and there dry.
    float end = min(a.g - 26. + b2.r * 46. + b3.g * 24., (a.g - 8.) * 4.);
    if (coats_ > 0.) {
        // Ground for which nothing was asked yet is plain paper, and no end of what is known.
        float asked = u_tone.w > 0. ? a.b : 1.;
        o_wash = vec4(smoothstep(u_tone.x, u_tone.y, number + b2.g * 3.), much * asked, smoothstep(-.10, .13, w(p, .6, 61.).b + torn), drop);
        end = mix(60., end, asked);
    } else o_wash = vec4(coats(number + clamp((b2.a * 30. + b3.r * 16.) * steep, -stray, stray)) * u_thin * much, drop);
    o_lie = vec4(number, steep, wet, end);
}
