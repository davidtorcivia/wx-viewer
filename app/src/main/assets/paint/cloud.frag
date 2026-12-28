#version 300 es
// The brush of the clouds: more ink is more cloud, and clear is the bare sheet. One wash with one shore, as sharp as the satellite sees it. Each dot reads
// the fine net once, the broad one twice and the paper twice.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_cloud, u_lie, u_wash, u_fine;
uniform vec4 u_view, u_turn, u_net;     // as in paint.frag
uniform float u_mix, u_calm, u_share;   // as in air.frag
uniform vec2 u_thick;                   // dp by which the paper moves a shore, how much the grain shows
uniform vec3 u_pale, u_deep, u_paper, u_noRadarInk;     // of low and thin cloud, and of high and deep
uniform vec4 u_ring;                    // as in air.frag
out vec4 o;
//+ tooth.glsl
//+ ends.glsl
//+ ruling.glsl
void main() {
    vec2 s = u_view.yz + vec2(gl_FragCoord.x, -gl_FragCoord.y) * u_view.x;
    vec2 g = u_turn.zw + vec2(s.x * u_turn.x - s.y * u_turn.y, s.x * u_turn.y + s.y * u_turn.x), uv = g * u_net.zw;
    vec4 lie = texture(u_lie, uv), wash = texture(u_wash, uv), n = tooth(u_net.xy + g);
    vec4 sky = texture(u_cloud, uv + n.gb * u_thick.x / u_view.w * u_net.zw);
    float grain = n.a * (1. - .62 * u_calm), end = lie.w + (.5 - 4. * abs(n.r)) * 7.;
    float x = (sky.r - .5) / max(sky.g, .02), soft = mix(.8, 4., lie.z * wash.b * 2.), d = max(x, 0.);
    float c = smoothstep(-soft, soft, x) * min(ends(end, lie.z, s), 1.) * smoothstep(0., .1, wash.g);
    // Broad clouds of pigment, but far fewer than in the rain: here the cloud itself is the picture. Where the brush set down it left a fine rim.
    float ink = c * (sky.b + .22 * exp(-d / 1.3) + .08 * exp(-d / 7.)) * (.7 + .3 * wash.g) * max(.2, 1. + (grain + n.b * .35) * u_thick.y);
    vec3 col = exp(-max(ink, 0.) * mix(u_pale, u_deep, sky.a));
    float blind = 1. - smoothstep(-8., 8., end);
    if (blind > 0.) col *= ruling((u_net.x + g.x + u_net.y + g.y) / 8., blind, 0.);
    o = vec4(u_paper * (1. + grain * .64 * .05 + n.g * .02) * col, u_share);
}
