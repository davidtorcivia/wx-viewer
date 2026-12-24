#version 300 es
// The brush. Each dot reads the net four times and the paper twice, and twice more only while a sign of the map wants bare paper.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_rain, u_was, u_wave, u_wash, u_fine, u_broad;
uniform vec4 u_view;                    // dots -> dp from the middle of the map: dp of one dot, x and y of the first; dp of one unit of the ground
uniform vec4 u_turn;                    // dp of the picture -> units of the ground from the net's corner: cos, sin (both over the unit), and the middle
uniform vec4 u_net;                     // units from the net's corner -> place in the net: zw; units -> the paper's own units: xy
uniform float u_mix, u_near, u_least;
uniform vec3 u_law;                     // how calm: 0 from afar, 1 close by, where one clear shore and flat washes are all; how thick all paint lies; and how thick snow and ice
uniform vec4 u_stray;                   // dp an edge may stray, dp a wet edge may be wide, level that is no news, 1 for a forecast
uniform vec4 u_ages;                    // strength of the three older shores; how far into the forecast, 1 from half an hour on
uniform vec3 u_paper, u_rainInk, u_snowInk, u_iceInk, u_heavyInk, u_worstInk, u_noRadarInk;   // all but the paper: how much of red, green and blue a coat takes away
uniform vec3 u_coats, u_calmCoats;      // light, moderate, heavy, from afar and close by
uniform vec4 u_warm, u_thick;           // levels where the warm coat begins and is full, where the last begins and is full; coats: warm, last, snow and ice at the last step, clouds
uniform float u_snowAt[6], u_iceAt[6];   // where the levels of snow and of ice lie on the scale of rain
uniform int u_gaps;
uniform vec4 u_gap[12];                  // bare paper: middle and half size, dp from the middle of the map
out vec4 o;                             // the paint on its paper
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
    float l = rain.x, steep = rain.y, near = u_near, calm = u_law.x, soft = max(smoothstep(.36, .62, wave.y) * (1. - .92 * calm), .22 * calm * u_stray.w), cloud = wash.x * (1. - .66 * calm);
    vec2 q = u_net.xy + g + wave.zw / u_view.w;
    vec4 a = texture(u_fine, q / 256.), b = texture(u_fine, q / 128.), n = (mix(a, b, u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
    float finger = 1. - 4. * abs(n.r), grain = n.a * .64 * (1. - .62 * calm);
    // What falls, told by the data; its border is fingered like every other.
    float lean = (wave.x * .8 + n.r * .5) * min(1., u_stray.x / 6.);
    float ice = smoothstep(.38, .62, rain.w + lean * smoothstep(0., .2, rain.w) * .5), snow = (1. - ice) * smoothstep(.38, .62, rain.z + lean * smoothstep(0., .2, rain.z) * (1. - smoothstep(.8, 1., rain.z))), wet = 1. - ice - snow;
    float cold = 1. - wet;
    vec2 scale = wet * vec2(l, 1.) + (snow > 0. ? snow * own(l, u_snowAt) : vec2(0)) + (ice > 0. ? ice * own(l, u_iceAt) : vec2(0));
    l = scale.x; steep *= max(scale.y, .5);
    // The paper leads the water, but never further than the truth allows, and on level ground by no more than the radar's own step.
    float G = max(steep, u_least), bound = u_stray.x, truth = min(steep / G, 1.);
    float raw = (wave.x * mix(26., 95., near) + (finger - .55) * mix(7., 26., near)) * (1. - .62 * calm) + n.g * mix(3.5, 6., near) * (1. - .75 * calm), more = (finger - .5) * mix(4., 14., near) * (1. - .8 * calm);
    float even = clamp(wave.x * 2.8 + n.r * .8, -1., 1.) * u_stray.z / G * (1. - calm);
    // Close by a step is a shore only where the rain really changes. Where it is so even that the radar's own trembling makes the step, no paper
    // may draw islands along it, and it becomes a broad passage without a rim.
    float sure = mix(1., smoothstep(.018, .05, max(was.w - 1., 0.) * .1 * max(scale.y, .5)), calm);
    #define HELD(x) ((x) * bound / sqrt(bound * bound + (x) * (x)) * truth + even * (1. - min(1., truth * G * bound / u_stray.z)))
    float push = HELD(raw), push2 = HELD(raw + more);
    float wide = mix(mix(.7, 1.1, near), min(mix(13., 46., near), u_stray.y), soft) + (1. - truth) * mix(1., 9., near) * (1. - calm) + (1. - sure) * .35 / G, dens = 0., heavy, first = 0.;
    // A forecast has no firm shore: its rim breaks up, and close by it runs out softly.
    float firm = sure * mix(1., mix(smoothstep(-.04, .10, n.b + .35 * wave.x), 1., .4 * calm), u_stray.w);
    vec3 coats = mix(u_coats, u_calmCoats, calm);
    for (int k = 1; k <= 3; k++) {
        float fk = float(k), d = (l - fk) / G + (k == 1 ? push : push2), w = k == 1 ? wide * mix(1.7, 1., calm) + min(mix(3., 10., near), .4 * u_stray.y) * (1. - calm) : wide;
        float c = smoothstep(-w, w, d);
        float edge = firm * (1. - soft * .8) * (exp(-max(d, 0.) / mix(mix(1.1, 1.5, near), 2.1, calm)) * smoothstep(-.6, .6, d) * mix(.80, 1.05, calm) + exp(-max(d, 0.) / mix(6., 15., near)) * c * mix(.26, .40, calm));
        float back = exp(-abs(d + mix(7., 22., near)) / mix(3., 8., near)) * .16 * (1. - c) * (1. - calm);
        if (k == 1) first = c;
        dens += coats[k - 1] * (c * (1. + edge * mix(2.5, 3.1, near) + mix(.45, .16, calm) * clamp(l - fk, 0., 1.)) - (k > 1 ? back : 0.));
    }
    // Snow and ice show their own colour from the first fall on; a green so thin would be no other than a blue so thin.
    // Close by they have the one clear shore of the rain, and before it a thin even wash without a rim: the lightest snow is not dry.
    dens = max(dens, 0.) + (cold * (.075 * smoothstep(0., .9, l) + .03 * snow * smoothstep(.8, 2.4, l)) + ice * .045 * smoothstep(.1, 1., l)) * (1. - calm)
        + cold * .055 * smoothstep(.12, .40, l) * (1. - first) * calm;
    dens *= u_law.y * mix(1., u_law.z, cold);
    // Wet into wet: green warms and reddens by the real strength, fingered by the paper, without a shore.
    float led = (1. - .72 * calm) * (clamp(push * G * 1.05, -.42, .42) + ((finger - .55) * .18 + n.b * mix(.60, .08, calm) + wash.w * mix(.34, .08, calm)) * mix(1.15, .9, near));
    float hold = max(bound * steep, u_stray.z), lu = l + led * hold / sqrt(hold * hold + led * led);
    // Close by a part of the red has a shore of its own, as clear as the others.
    float red = (l - 4.) / G + push2, shore = smoothstep(-wide, wide, red);
    float w1 = smoothstep(u_warm.x, u_warm.y, lu), c4 = smoothstep(u_warm.z, u_warm.w, lu) * mix(.80, .62, calm) + mix(smoothstep(3.98, 4.06, lu), shore, calm) * mix(.20, .38, calm);
    float seam = smoothstep(.45, .62, wash.y);
    heavy = c4 + .30 * clamp(l - 4., 0., 1.)
        + (1. - calm) * (seam * .42 * exp(-pow((lu - 4.02) / .05, 2.)) + (1. - seam) * .10 * exp(-pow((lu - 3.72) / .06, 2.)))
        + calm * firm * (exp(-max(red, 0.) / 2.1) * smoothstep(-.6, .6, red) * .22 + exp(-max(red, 0.) / mix(6., 15., near)) * shore * .10);
    // Tide marks: where the heavy shore stood some minutes ago, now dry.
    vec3 line = exp(-abs(was.xyz + push2) / mix(1., 1.5, near));
    float tide = dot(line, u_ages.xyz) * (1. - soft) * .34 * wet * step(.4, l) * (1. - u_stray.w) * mix(1., truth, near) * (1. - .5 * calm);
    float fleck = smoothstep(.10, .34, grain + .10) * smoothstep(.2, .9, abs(cloud) * 2.2) * (1. - calm), gran = 1. + grain * 1.15;
    float warm = wet * (1. - smoothstep(.02, .22, max(rain.z, rain.w))), tex = (1. + cloud * u_thick.w) * (1. + grain * .8) * (1. - .4 * fleck);
    float D = dens * mix(1., .92, near) * (1. + cloud * mix(1.05, 1.7, near)) * gran * (1. - .86 * c4 * wet) * (1. - .55 * fleck) + tide * .42;
    float R = heavy * u_thick.y * mix(1., .943, near) * (1. - .4 * fleck) * (1. + cloud * .95) * (1. + grain) * warm;
    D += smoothstep(3.5, 4.4, l) * cold * u_thick.z * u_law.y * u_law.z * tex;
    D *= 1. - .70 * w1 * wet;
    float W = w1 * (1. - .70 * c4) * u_thick.x * mix(1., u_law.y, .5) * tex * warm;
    // A forecast is a drier brush: with every minute the paper shows more, and the warm coats lose strength and shore.
    float dry = u_ages.w * mix(smoothstep(-.10, .30, n.g * .9 + n.b * .25 + grain * .45), .42, .8 * calm);
    D *= 1. - .50 * dry; R *= (1. - .55 * dry) * (1. - .26 * u_ages.w); W *= (1. - .50 * dry) * (1. - .22 * u_ages.w);
    // Paper kept bare for the marks of the map. The rain runs on under every word.
    float bare = 0.;
    if (u_gaps > 0) {
        vec2 t = texture(u_broad, s / 110.).rg - .5, t2 = texture(u_broad, s / 37.).ba - .5;
        for (int i = 0; i < u_gaps; i++) {
            vec4 r = u_gap[i];
            vec2 e = abs(s - r.xy) / r.zw;
            float d = (pow(pow(e.x, 3.2) + pow(e.y, 3.2), 1. / 3.2) - 1.) * min(r.z, r.w) + t.x * 3.9 + t2.x * 1.5 + t2.y * .9;
            bare = max(bare, 1. - smoothstep(-4., 8.5, d));
        }
    }
    D *= 1. - bare; R *= 1. - bare; W *= 1. - bare;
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
    o = vec4(u_paper * (1. + (grain * .05 + n.g * .02)) * col, 1.);
}
