#version 300 es
// The brush of the layers of the air. Each dot reads the net twice and the paper twice, and once more only where hairs are drawn into the wash.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_lie, u_wash, u_hairs, u_fine;
uniform vec4 u_view, u_turn, u_net;     // as in paint.frag
uniform float u_mix, u_calm, u_share;   // between two whole zooms; how calm; how much of this layer is there
uniform vec4 u_ladder;                  // as in airlay.frag
uniform vec4 u_rim;                     // tide marks: the narrow one, the broad one, how much stronger that of freezing is; from which number on they lie on the higher side
uniform vec2 u_tex;                     // how much the grain and the drops of water show
uniform vec3 u_thread;                  // of the hairs: how thick their ink is, and between which numbers it goes from the pale into the deep. 0: none
uniform vec3 u_pale, u_deep, u_paper;
uniform vec4 u_ring;                    // paper kept bare for the ring of the place: middle and half size, dp; far away when there is none
out vec4 o;
//+ tooth.glsl
void main() {
    vec2 s = u_view.yz + vec2(gl_FragCoord.x, -gl_FragCoord.y) * u_view.x;
    vec2 g = u_turn.zw + vec2(s.x * u_turn.x - s.y * u_turn.y, s.x * u_turn.y + s.y * u_turn.x), uv = g * u_net.zw;
    vec4 lie = texture(u_lie, uv), wash = texture(u_wash, uv), n = tooth(u_net.xy + g);
    float finger = 1. - 4. * abs(n.r), grain = n.a * (1. - .62 * u_calm), wet = lie.z;
    // Where one wash met the last it left a mark, now and then lost in wet paper.
    float mark = u_ladder.y + floor((lie.x - u_ladder.y) / u_ladder.x + .5) * u_ladder.x;
    if (u_ladder.z > 0. && abs(mark - 30.) < .01) mark = 32.;
    bool ice = abs(mark - 32.) < .01 && u_rim.z > 0.;
    float in_ = (lie.x - mark) / max(lie.y, 1e-4) * (mark > u_rim.w ? 1. : -1.), dry = 1. - wet * (ice ? .35 : 1.);
    float tide = dry * smoothstep(-.7, .7, in_ + (finger - .5) * 4.) * (u_rim.x * exp(-max(in_, 0.) / 1.6) + u_rim.y * exp(-max(in_, 0.) / 9.)) * (ice ? u_rim.z : 1.);
    float drop = wash.a + n.r * .10 - .13, bloom = smoothstep(-.004, .03, drop) * -.24 + .42 * exp(-abs(drop) / .006) * step(0., drop + .01);
    vec3 a = wash.rgb * (1. + tide);
    if (u_thread.x > 0.) {
        // Hairs of ink drawn into it, and light ones that lifted it.
        vec2 hair = texture(u_hairs, gl_FragCoord.xy / vec2(textureSize(u_hairs, 0))).rg;
        float ink = hair.r * mix(1., smoothstep(-.30, .06, n.b + grain * .3), .35);
        a = (a + ink * u_thread.x * mix(u_pale, u_deep, smoothstep(u_thread.y, u_thread.z, lie.x))) * (1. - .62 * hair.g * smoothstep(.12, .45, a.r));
    }
    a *= max(.2, 1. + (grain + n.b * .35) * u_tex.x) * (1. + bloom * u_tex.y);
    float end = lie.w + (finger - .5) * 7.;
    a *= smoothstep(-mix(1., 16., wet), mix(1., 24., wet), end) * (1. + (1. - wet) * .5 * exp(-max(end, 0.) / 2.)) * smoothstep(0., 7., length(s - u_ring.xy) - u_ring.z - 1.);
    o = vec4(u_paper * (1. + grain * .64 * .05 + n.g * .02) * exp(-max(a, 0.)), u_share);
}
