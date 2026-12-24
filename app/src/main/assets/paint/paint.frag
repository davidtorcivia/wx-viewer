#version 300 es
// The brush. Each dot reads the net four times and the paper twice, and a seventh time only where words want bare paper.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_rain, u_was, u_wave, u_wash, u_fine, u_broad;
uniform vec4 u_view;                    // dots -> dp from the middle of the map: dp of one dot, x and y of the first; dp of one unit of the ground
uniform vec4 u_turn;                    // dp of the picture -> units of the ground from the net's corner: cos, sin (both over the unit), and the middle
uniform vec4 u_net;                     // units from the net's corner -> place in the net: zw; units -> the paper's own units: xy
uniform float u_mix, u_near, u_least;
uniform vec4 u_stray;                   // dp an edge may stray, dp a wet edge may be wide, level that is no news, 1 for a forecast
uniform vec4 u_ages;                    // strength of the three older shores; how far into the forecast, 1 from half an hour on
uniform vec3 u_paper, u_rainInk, u_snowInk, u_iceInk, u_heavyInk, u_worstInk, u_noRadarInk;   // all but the paper: how much of red, green and blue a coat takes away
uniform vec3 u_coats;                   // light, moderate, heavy
uniform vec4 u_warm, u_thick;           // levels where the warm coat begins and is full, where the last begins and is full; coats: warm, last, snow and ice at the last step, clouds
uniform float u_snowAt[6], u_iceAt[6];   // where the levels of snow and of ice lie on the scale of rain
uniform int u_gaps;
uniform vec4 u_gap[12];                  // bare paper: middle and half size, dp from the middle of the map
uniform float u_soft[12];                // dp over which the paint runs out before it; 0: a loose painted edge
uniform float u_hush[12];                // how much of the land's ink goes under it
out vec4 o;                             // the paint on its paper, and how much of the land's ink is to be seen over it
// the level on the scale of what falls: one step of rain is not one step of snow. x level, y how much steeper
vec2 own(float l, float at[6]) {
    vec2 r = vec2(0);
    for (int i = 0; i < 5; i++) { float w = at[i + 1] - at[i], t = (l - at[i]) / w; r += vec2(clamp(t, 0., 1.), t >= 0. && t < 1. ? 1. / w : 0.); }
    return r;
}
void main() {
    vec2 s = u_view.yz + vec2(gl_FragCoord.x, -gl_FragCoord.y) * u_view.x;
    vec2 g = u_turn.zw + vec2(s.x * u_turn.x - s.y * u_turn.y, s.x * u_turn.y + s.y * u_turn.x), uv = g * u_net.zw;
    vec4 rain = texture(u_rain, uv), was = texture(u_was, uv), wave = texture(u_wave, uv), wash = texture(u_wash, uv);
    float l = rain.x, steep = rain.y, near = u_near, soft = smoothstep(.36, .62, wave.y), cloud = wash.x;
    vec2 q = u_net.xy + g + wave.zw / u_view.w;
    vec4 a = texture(u_fine, q / 256.), b = texture(u_fine, q / 128.), n = (mix(a, b, u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
    float finger = 1. - 4. * abs(n.r), grain = n.a;
    // What falls, told by the data; its border is fingered like every other.
    float lean = (wave.x * .8 + n.r * .5) * min(1., u_stray.x / 6.);
    float ice = smoothstep(.38, .62, rain.w + lean * smoothstep(0., .2, rain.w) * .5), snow = (1. - ice) * smoothstep(.38, .62, rain.z + lean * smoothstep(0., .2, rain.z) * (1. - smoothstep(.8, 1., rain.z))), wet = 1. - ice - snow;
    float cold = 1. - wet;
    vec2 scale = wet * vec2(l, 1.) + (snow > 0. ? snow * own(l, u_snowAt) : vec2(0)) + (ice > 0. ? ice * own(l, u_iceAt) : vec2(0));
    l = scale.x; steep *= max(scale.y, .5);
    // The paper leads the water, but never further than the truth allows, and on level ground by no more than the radar's own step.
    float G = max(steep, u_least), bound = u_stray.x, truth = min(steep / G, 1.);
    float raw = wave.x * mix(26., 60., near) + (finger - .55) * mix(7., 16., near) + n.g * mix(3.5, 5., near), more = (finger - .5) * mix(4., 9., near);
    float even = clamp(wave.x * 2.8 + n.r * .8, -1., 1.) * u_stray.z / G;
    #define HELD(x) ((x) * bound / sqrt(bound * bound + (x) * (x)) * truth + even * (1. - min(1., truth * G * bound / u_stray.z)))
    float push = HELD(raw), push2 = HELD(raw + more);
    float wide = mix(mix(.7, 1.1, near), min(mix(13., 46., near), u_stray.y), soft) + (1. - truth) * mix(1., 9., near), dens = 0., heavy;
    // A forecast has no firm shore: its rim breaks up. Nor has level ground close by.
    float firm = mix(1., smoothstep(-.04, .10, n.b + .35 * wave.x), u_stray.w) * mix(1., truth, near);
    for (int k = 1; k <= 3; k++) {
        float fk = float(k), d = (l - fk) / G + (k == 1 ? push : push2), w = k == 1 ? wide * 1.7 + min(mix(3., 10., near), .4 * u_stray.y) : wide;
        float c = smoothstep(-w, w, d);
        float edge = firm * (1. - soft * .8) * (exp(-max(d, 0.) / mix(1.1, 1.5, near)) * smoothstep(-.6, .6, d) * .80 + exp(-max(d, 0.) / mix(6., 15., near)) * c * .26);
        float back = exp(-abs(d + mix(7., 22., near)) / mix(3., 8., near)) * .16 * (1. - c);
        dens += u_coats[k - 1] * (c * (1. + edge * mix(2.5, 3.1, near) + .45 * clamp(l - fk, 0., 1.)) - (k > 1 ? back : 0.));
    }
    // Snow and ice show their own colour from the first fall on; a green so thin would be no other than a blue so thin.
    dens = max(dens, 0.) + cold * (.075 * smoothstep(0., .9, l) + .03 * snow * smoothstep(.8, 2.4, l)) + ice * .045 * smoothstep(.1, 1., l);
    // Wet into wet: green warms and reddens by the real strength, fingered by the paper, without a shore.
    float led = clamp(push * G * 1.05, -.42, .42) + ((finger - .55) * .18 + n.b * .60 + wash.w * .34) * mix(1.15, .9, near);
    float hold = max(bound * steep, u_stray.z), lu = l + led * hold / sqrt(hold * hold + led * led);
    float w1 = smoothstep(u_warm.x, u_warm.y, lu), c4 = smoothstep(u_warm.z, u_warm.w, lu) * .80 + smoothstep(3.98, 4.06, lu) * .20;
    float seam = smoothstep(.45, .62, wash.y);
    heavy = c4 + .30 * clamp(l - 4., 0., 1.) + seam * .30 * exp(-pow((lu - 4.02) / .05, 2.)) + (1. - seam) * .10 * exp(-pow((lu - 3.72) / .06, 2.));
    // Tide marks: where the heavy shore stood some minutes ago, now dry.
    vec3 line = exp(-abs(was.xyz + push2) / mix(1., 1.5, near));
    float tide = dot(line, u_ages.xyz) * (1. - soft) * .34 * wet * step(.4, l) * (1. - u_stray.w) * mix(1., truth, near);
    float fleck = smoothstep(.10, .34, grain + .10) * smoothstep(.2, .9, abs(cloud) * 2.2), gran = 1. + grain * 1.15;
    float warm = wet * (1. - smoothstep(.02, .22, max(rain.z, rain.w))), tex = (1. + cloud * u_thick.w) * (1. + grain * .8) * (1. - .4 * fleck);
    float D = dens * mix(1., .92, near) * (1. + cloud * mix(.95, .34, near)) * gran * (1. - .86 * c4) * (1. - .55 * fleck) + tide * .42;
    float R = heavy * u_thick.y * mix(1., .71, near) * (1. - .4 * fleck) * (1. + cloud * .5) * (1. + grain * .8) * warm;
    D += c4 * cold * u_thick.z * tex;
    D *= 1. - .70 * w1 * wet;
    float W = w1 * (1. - .70 * c4) * u_thick.x * tex * warm;
    // Close by the sheet is one even wash: what lives in it are the thin rims of water that dried, not clouds.
    float vein = exp(-abs(wash.w - .02) / .010) * smoothstep(-.02, .10, wave.x + n.b * .3) + .6 * exp(-abs(wave.x + .11) / .006) * smoothstep(-.05, .10, n.b);
    D *= 1. + near * vein * .30 * (1. - .6 * c4);
    // A forecast is a drier brush: with every minute the paper shows more, and the warm coats lose strength and shore.
    float dry = u_ages.w * smoothstep(-.10, .30, n.g * .9 + n.b * .25 + grain * .45);
    D *= 1. - .50 * dry; R *= (1. - .55 * dry) * (1. - .26 * u_ages.w); W *= (1. - .50 * dry) * (1. - .22 * u_ages.w);
    // Paper kept bare for words, with a loose painted edge.
    float bare = 0., rim = 0., hush = 0., gone = 0.;
    if (u_gaps > 0) {
        vec2 t = texture(u_broad, s / 110.).rg - .5, t2 = texture(u_broad, s / 37.).ba - .5;
        for (int i = 0; i < u_gaps; i++) {
            vec4 r = u_gap[i];
            vec2 e = abs(s - r.xy) / r.zw;
            float d = (pow(pow(e.x, 3.2) + pow(e.y, 3.2), 1. / 3.2) - 1.) * min(r.z, r.w), far = u_soft[i];
            d += (t.x * 13. + t2.x * 5. + t2.y * 3.) * (far > 0. ? .3 : 1.);
            float m = (1. - smoothstep(-4., 4.5 + far, d));
            if (far > 0.) gone = max(gone, m); else bare = max(bare, m); hush = max(hush, m * u_hush[i]); if (far <= 0.) rim = max(rim, exp(-pow((d - 4.5) / 1.6, 2.)) * .5);
        }
        bare = min(1., bare * 1.12);
    }
    D = D * (1. - .85 * bare) + rim * (1. - bare) * min(D, .16) * .55;
    R = R * (1. - .88 * bare) + rim * (1. - bare) * min(R, .3) * .3;
    W *= 1. - .85 * bare;
    D *= 1. - gone; R *= 1. - gone; W *= 1. - gone; bare = max(bare, gone);
    // Ground for which no scan was asked yet is plain paper: neither dry nor without radar.
    D *= wash.z; R *= wash.z; W *= wash.z;
    vec3 col = exp(-max(D, 0.) * (u_rainInk * wet + u_snowInk * snow + u_iceInk * ice) - max(R, 0.) * u_worstInk - max(W, 0.) * u_heavyInk);
    // Where no radar looks, the sheet says so by a thin ruling. That is not the same as dry.
    float blind = (1. - smoothstep(.38, .62, was.w + n.b * .3)) * wash.z;
    if (blind > 0.) {
        float r = (u_net.x + g.x + u_net.y + g.y) / 8., far = abs(fract(r) - .5), between = abs(fract(r + .5) - .5), dp = 8. * .7071 * u_view.w;
        float ruled = max((1. - smoothstep(.25, .75, (.5 - far) * dp)), (1. - smoothstep(.25, .75, (.5 - between) * dp)) * u_mix);
        col *= exp(-blind * (.05 + .22 * ruled * (1. - bare)) * u_noRadarInk);
    }
    o = vec4(u_paper * (1. + (grain * .05 + n.g * .02)) * col, 1. - hush);
}
