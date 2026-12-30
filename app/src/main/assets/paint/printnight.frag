#version 100
#extension GL_OES_EGL_image_external : require
// The same print by night: the same paint and the same land, on paper that was dyed with indigo before it was printed. Nothing on it shines:
// what the brush laid by day as a coat that darkens lies here as body colour, and every pool, grain and dried edge of it is kept.
precision highp float;
uniform sampler2D u_paint, u_wet, u_mist, u_fine, u_broad;   // the paint, the mean of it a few dp and some twenty dp about every dot, and the paper
uniform samplerExternalOES u_land;
uniform vec3 u_paper, u_hatchInk;
uniform vec3 u_bar;                     // dots from the foot at which the land grows faint, those at which it is, and how faint
uniform float u_hasLand;
uniform vec4 u_sheet;                   // the painted picture -> units of the ground: 2 x 2
uniform vec2 u_sheetAt;                 // its middle in the paper's own units
uniform float u_mix, u_high;            // between two whole zooms; dots from the foot of the window to its head
uniform vec3 u_layers;                   // what is painted there, what it comes from, and how far it has come; the numbers of [PaintPress.night]
varying vec2 v_paint, v_ink;
//+ hatching.glsl
// Of the paint at a dot: what it lets through, and its mean near by and far about.
vec3 t, tw, tm;
float l, lw, lm;                        // how light each of them is
float fibre, grain, cloud, unrest;      // of the paper
vec3 N;                                 // the bare paper of the night there

vec2 mixed(vec2 a, vec2 b) { return (mix(a, b, u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix)); }

// The same run as by day, in body colour: violet and blue in the frost, sea green above it, straw, gold, orange and madder. [x]: one a number of the ladder.
vec3 warmth(float x) {
    vec3 c = mix(vec3(.34, .27, .50), vec3(.27, .31, .60), clamp(x, 0., 1.));
    c = mix(c, vec3(.24, .43, .68), clamp(x - 1., 0., 1.));
    c = mix(c, vec3(.38, .60, .74), clamp(x - 2., 0., 1.));
    c = mix(c, vec3(.42, .60, .56), clamp(x - 3., 0., 1.));
    c = mix(c, vec3(.55, .64, .45), clamp(x - 4., 0., 1.));
    c = mix(c, vec3(.72, .64, .36), clamp(x - 5., 0., 1.));
    c = mix(c, vec3(.77, .54, .26), clamp(x - 6., 0., 1.));
    c = mix(c, vec3(.76, .38, .20), clamp(x - 7., 0., 1.));
    c = mix(c, vec3(.66, .21, .17), clamp(x - 8., 0., 1.));
    return mix(c, vec3(.44, .09, .14), clamp(x - 9., 0., 1.));
}

vec3 pigments(float kind, float clear) {
    float hi = max(t.r, max(t.g, t.b)), lo = min(t.r, min(t.g, t.b)), amt = 1. - lo;
    float edge = clamp(pow(l / max(lw, .05), 1.5), .55, 1.07) * clamp(pow(lw / max(lm, .05), .6), .74, 1.);
    vec3 thin = N * mix(vec3(l), t, 1.1), P = thin;
    if (kind < .5) {
        // Rain: green, over ochre into red, by how the hue of the day's coats turns.
        vec3 th = mix(t, tw, .25);
        float x = th.r - th.g, top = max(th.r, max(th.g, th.b)), wa = 1. - min(th.r, min(th.g, th.b)), ch = top - 1. + wa;
        vec3 R = mix(vec3(.30, .50, .47), vec3(.37, .60, .47), smoothstep(.16, .42, wa));
        R = mix(R, vec3(.56, .62, .36), smoothstep(-.12, .01, x));
        R = mix(R, vec3(.70, .60, .31), smoothstep(-.02, .07, x));
        R = mix(R, vec3(.60, .30, .20), smoothstep(.12, .24, x));
        R = mix(R, vec3(.69, .185, .165), smoothstep(.22, .42, x));
        R = mix(R, vec3(.49, .085, .115), smoothstep(.50, .72, 1. - lm) * smoothstep(.3, .5, x));
        // Snow that falls: from grey blue into white.
        R = mix(R, mix(vec3(.50, .68, .80), vec3(.80, .85, .86), smoothstep(.18, .62, wa)), smoothstep(0., .16, th.b - th.r) * smoothstep(.01, .10, th.b - th.g));
        float on = smoothstep(.02, .40, amt) * smoothstep(.01, .07, ch) * (1. - smoothstep(-.02, .06, x) * (1. - smoothstep(.12, .26, ch)));
        // Ice: violet, the one paint that lets green through least and blue as well as red.
        float ice = smoothstep(.04, .12, min(th.r, th.b) - th.g) * (1. - smoothstep(.05, .15, th.r - th.b));
        R = mix(R, mix(vec3(.56, .47, .68), vec3(.76, .66, .82), smoothstep(.18, .62, wa)), ice);
        on = max(on, ice * smoothstep(.02, .40, amt));
        P = mix(thin, R * grain * edge, pow(on, .8) * mix(.80, .95, smoothstep(-.05, .1, x)));
        P = mix(P, vec3(.07, .10, .13), (1. - smoothstep(.62, .86, l / max(lm, .05))) * (1. - smoothstep(.5, .72, hi)) * .7);
        return P * (1. - .24 * clear * smoothstep(.04, .42, hi - lo));
    }
    if (kind < 1.5) {
        float w = smoothstep(.05, .62, amt);
        P = mix(N * (1. - .26 * smoothstep(.06, .45, amt)), mix(vec3(.50, .67, .78), vec3(.84, .89, .87), smoothstep(.35, .85, amt)), pow(w, 1.35) * .82);
        return mix(P, min(P, N * .96), clear * .62);
    }
    if (kind < 2.5) {
        float c = smoothstep(.03, .62, amt);
        P = mix(N, mix(vec3(.33, .47, .59), vec3(.55, .635, .69), smoothstep(.25, .9, c)) * grain, pow(c, 1.1) * .86);
        return mix(P, min(P, N * .96), clear * .62);
    }
    if (kind < 3.5) {
        // Snow that lies: a grey blue veil that goes in steps into a warm white.
        float far = 1. - min(tm.r, min(tm.g, tm.b)), deep = mix(far, 1. - min(tw.r, min(tw.g, tw.b)), .34) + unrest * .075;
        P = mix(N, vec3(.335, .45, .555), smoothstep(.015, .09, amt) * smoothstep(0., .07, deep));
        P = mix(P, vec3(.47, .56, .62), smoothstep(.125, .190, deep));
        P = mix(P, vec3(.62, .675, .69), smoothstep(.235, .290, deep));
        P = mix(P, vec3(.775, .785, .76), smoothstep(.325, .380, deep));
        P = mix(P, vec3(.92, .90, .835), smoothstep(.405, .47, deep));
        P *= (.93 + .14 * fibre) * clamp(1. + (l - lw) * 1.5 + (lw - lm) * .55, .80, 1.12);
        return mix(P, min(P, vec3(.30, .415, .53)), smoothstep(0., .8, clear) * .9);
    }
    if (kind < 4.5) {
        // Warmth: a cipher that says how much lies there and how far up the ladder it is ([AirInks.Warmth]). So one colour is one warmth, whatever the brush did.
        float much = -log(max(t.g, .004)) / 1.2, about = -log(max(tm.g, .004)) / 1.2, x = clamp(-log(max(t.r, .004)) / 1.2 / max(much, .05), 0., 1.);
        P = warmth(x * 10.) * grain * clamp(1. - (much - about) * .62, .70, 1.14) * mix(1., .86, clear);
        return mix(N, P, smoothstep(.05, .65, much) * .94);
    }
    float hue = smoothstep(.04, .42, hi - lo), warm = smoothstep(-.05, .25, t.r - t.b), cool = smoothstep(0., .16, t.b - t.r);
    float green = smoothstep(0., .10, t.g - t.r) * (1. - smoothstep(.02, .12, t.b - t.g)), red = warm * smoothstep(.22, .5, t.r - t.g), yel = warm * (1. - red) * (1. - green);
    float on = smoothstep(.02, .34, amt) * hue;
    vec3 sage = mix(vec3(.34, .55, .45), vec3(.44, .64, .46), smoothstep(.15, .55, amt)), ochre = mix(vec3(.86, .72, .42), vec3(.74, .53, .22), smoothstep(.25, .75, amt));
    vec3 lac = mix(vec3(.76, .24, .20), vec3(.50, .07, .10), smoothstep(.50, .80, 1. - l)), shell = mix(vec3(.50, .68, .80), vec3(.80, .85, .86), smoothstep(.18, .62, amt));
    if (kind > 5.5) {
        // Under lightning the storm is a dark cloud, and the young strokes are the warm thing on it.
        ochre = vec3(.95, .79, .47); lac = vec3(.84, .44, .27); shell = mix(vec3(.34, .48, .60), vec3(.52, .63, .70), smoothstep(.1, .5, amt));
        cool = max(cool, 1. - warm); on = max(on, smoothstep(.05, .3, amt) * .8);
    }
    float sky = cool * (1. - green);
    P = mix(thin, (sage * green + ochre * yel + lac * red + shell * sky + .02 * t * u_paper) / (green + yel + red + sky + .02) * grain * mix(1., edge, yel + red), on * mix(.70, .92, max(red, yel)));
    P = mix(P, vec3(.07, .10, .13), (1. - smoothstep(.12, .30, l)) * (1. - hue));
    return P * (1. - .24 * clear * hue);
}

void main() {
    vec4 p = texture2D(u_paint, v_paint), i = texture2D(u_land, v_ink) * u_hasLand;
    vec2 e = abs(v_paint - .5);
    if (max(e.x, e.y) > .5) p = vec4(u_paper, 1.);
    float bar = mix(1., u_bar.z, smoothstep(u_bar.x, u_bar.y, gl_FragCoord.y)), bare = 1. - i.a;
    i *= bar;
    // Three colours in the land's picture are no inks but words to the printer: blue is water, green the rim of a name, and purple the rim of a
    // number on snow, which clears the lines there and leaves the paint. An ink of the night has nearly as much blue and green as red.
    float sea = clamp(i.b - .870 * i.r, 0., 1.), clear = clamp(i.g - .963 * i.r, 0., 1.), rub = clamp(min(i.r, i.b) - i.g, 0., 1.);
    sea = max(0., sea - .13 * rub);
    i = max(i - vec4(rub, clear, rub + sea, rub + clear + sea), vec4(0.));
    // The paper, nailed to the ground as that of the day: its long fibres, its grain, and the clouds of the dye.
    vec2 q = u_sheetAt + vec2(dot(u_sheet.xy, v_paint - .5), dot(u_sheet.zw, v_paint - .5)), far = q * vec2(.16, .9);
    vec4 a = texture2D(u_fine, q / 256.), b = texture2D(u_fine, q / 128.);
    vec2 near = mixed(a.rg, b.rg), thread = mixed(texture2D(u_fine, far / 256.).rg, texture2D(u_fine, far / 128.).rg), dye = mixed(texture2D(u_broad, q / 1024.).rg, texture2D(u_broad, q / 512.).rg);
    fibre = clamp(.5 + thread.g * 1.1 + near.g * .8, 0., 1.);
    grain = .92 + .16 * fibre;
    cloud = clamp(.5 + dye.r * 1.3, 0., 1.);
    unrest = near.r * .8 + thread.r * .5;
    float up = gl_FragCoord.y / u_high;
    N = mix(vec3(.150, .270, .395), vec3(.205, .335, .462), .6 * cloud + .4 * (1. - up)) * (.93 + .14 * fibre) * mix(vec3(1.), vec3(.70, .755, .81), sea);
    const vec3 light = vec3(.30, .59, .11);
    t = clamp(p.rgb / u_paper, 0., 1.); tw = clamp(texture2D(u_wet, v_paint).rgb / u_paper, 0., 1.); tm = clamp(texture2D(u_mist, v_paint).rgb / u_paper, 0., 1.);
    l = dot(t, light); lw = dot(tw, light); lm = dot(tm, light);
    vec3 P = pigments(u_layers.x, clear);
    if (u_layers.z < 1.) P = mix(pigments(u_layers.y, clear), P, u_layers.z);
    if (u_hatched.x > 0.) { float red = hatching() * u_hatched.x * bar * bare; P = mix(P, u_hatchInk, red * .92); }
    // The land in body colour. Pale letters come off a block: here and there it took no ink.
    float worn = 1. - .30 * smoothstep(.52, .80, .5 + near.g * 1.6) * smoothstep(.4, .8, i.r);
    P = mix(P, i.rgb / max(i.a, .001), min(i.a, 1.) * worn);
    // The dye is wiped darker at the head and at the foot of the sheet, where the signs of the page stand.
    P = mix(P, vec3(.055, .105, .185) * grain, smoothstep(.84, 1., up) * .62 + (1. - smoothstep(.02, .20, up)) * .66);
    gl_FragColor = vec4(P, 1.);
}
