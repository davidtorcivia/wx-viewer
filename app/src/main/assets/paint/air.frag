#version 300 es
// The brush of the layers of the air. Each dot reads the net twice and the paper twice, and once more only where hairs are drawn into the wash.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_lie, u_wash, u_hairs, u_fine;
uniform vec4 u_view, u_turn, u_net;     // as in paint.frag
uniform float u_mix, u_calm, u_share;   // between two whole zooms; how calm; how much of this layer is there
uniform vec4 u_ladder;                  // as in airlay.frag
uniform vec4 u_rim;                     // tide marks: the narrow one, the broad one, how much stronger that of freezing is; from which number on they lie on the higher side
uniform vec2 u_dots;                    // one by the dots of the picture
uniform vec2 u_tex;                     // how much the grain and the drops of water show
uniform vec3 u_thread;                  // of the hairs: how thick their ink is, and between which numbers it goes from the pale into the deep. 0: none
uniform vec3 u_pale, u_deep, u_paper, u_noRadarInk;
uniform int u_shores;                   // how many coats with a shore lie on each other; 0: the washes run into each other
uniform vec4 u_shore[6];                // of each: at which number it begins, how thick it is, how wet the paper is at least and at most
uniform vec2 u_widest;                  // dp over which the shore of the first coat, and of the others, runs out on wet paper
uniform vec4 u_ring;                    // paper kept bare for the ring of the place: middle and half size, dp; far away when there is none
out vec4 o;
//+ tooth.glsl
//+ ends.glsl
//+ ruling.glsl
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
    vec4 hair = vec4(0.);
    if (u_thread.x > 0.) {
        // Hairs of ink drawn into it, and light ones that lifted it. Or the strokes of lightning.
        hair = texture(u_hairs, gl_FragCoord.xy * u_dots);
    }
    if (u_shores > 0) {
        // Coat upon coat, as the rain: on dry paper each has a crisp shore, a dark foot and a thinner field behind it, on wet paper none of these.
        float all = 0.;
        for (int k = 0; k < u_shores; k++) {
            vec4 c = u_shore[k];
            float damp = mix(c.z, c.w, (k & 1) == 0 ? wet : wash.b), soft = mix(.7, k == 0 ? u_widest.x : u_widest.y, damp);
            float x = (lie.x - c.x) / max(lie.y, 1e-4) + (finger - .5) * mix(2.5, 7., damp) + n.g * 3., d = max(x, 0.);
            all += c.y * smoothstep(-soft, soft, x) * (1. + (1. - damp * .9) * (1.15 * exp(-d / 1.3) + .38 * exp(-d / 7.)));
        }
        a = all * wash.g * mix(u_pale, u_deep, wash.r);
    } else if (u_thread.x > 0.) {
        float ink = hair.r * mix(1., smoothstep(-.30, .06, n.b + grain * .3), .35);
        a = (a + ink * u_thread.x * mix(u_pale, u_deep, smoothstep(u_thread.y, u_thread.z, lie.x))) * (1. - .62 * hair.g * smoothstep(.12, .45, a.r));
    }
    a *= max(.2, 1. + (grain + n.b * .35) * u_tex.x) * (1. + bloom * u_tex.y);
    float end = lie.w + (finger - .5) * 7., blind = u_shores > 0 ? 1. - smoothstep(-8., 8., end) : 0.;
    a = max(a * ends(end, wet, s), 0.);
    if (u_shores > 0 && u_thread.x > 0.) {
        // Lightning. The paint gives way to its light, a rim of ink keeps that off the ground, and what is older is rust.
        float old = smoothstep(.04, .9, hair.b), dark = smoothstep(.065, .33, a.r);
        a *= (1. - hair.g) * (1. - .8 * old);
        a += hair.r * (1. - hair.g) * vec3(.55, .72, .80) * mix(.9, .55, dark) + hair.g * vec3(.02, .24, 1.55) + old * (1. - hair.g) * vec3(.16, .72, 1.30) * (.45 + .75 * hair.b);
    }
    vec3 col = exp(-a);
    if (blind > 0.) col *= ruling((u_net.x + g.x + u_net.y + g.y) / 8., blind, 0.);
    o = vec4(u_paper * (1. + grain * .64 * .05 + n.g * .02) * col, u_share);
}
