#version 100
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform sampler2D u_paint;
uniform highp sampler2D u_hatch, u_hatchOld;    // distances of more than a hundred dp
uniform samplerExternalOES u_land;
uniform vec3 u_paper, u_hatchInk;
uniform vec3 u_bar;                     // dots from the foot at which the land grows faint, those at which it is, and how faint
uniform float u_hasLand, u_glaze;       // how far the ink is a glaze (1: it only darkens, as in print) and not a cover
uniform vec2 u_hatched;                 // how strong the hatching is, 0 without any; how far the old one has gone over into the new
uniform vec2 u_hatchDp;                 // dp of what the two pictures of hatched ground hold
uniform vec2 u_past;                    // how far the middle of the map lies beyond the last line of each slant, units
uniform vec4 u_ruling;                  // units from line to line, how far the lines between these have come, dp of a unit, dots of a dp
uniform float u_band;                   // dp from the border to where the lines are mostly single
uniform float u_yields;                 // how far the paint gives way to paper on that ground, so that the lines stay clear on a dark one; not at all in the rain
varying vec2 v_paint, v_ink, v_ground, v_hatch, v_hatchOld;

// How much of a dot is ink for a line [wide] dp wide, [off] units away.
vec2 stroke(vec2 off, float wide) { return clamp((wide * .5 - off * u_ruling.z) * u_ruling.w + .5, 0., 1.); }

float under = 0.;                       // how far a dot lies on it

// Whether a picture of hatched ground reaches there: beyond its end it knows nothing.
float within(vec2 at) { return step(max(abs(at.x - .5), abs(at.y - .5)), .5); }

// Red lines on the ground of a warning, never a tint: crossed along its border, single ones inside. They lie on the ground and keep their
// distance at every zoom, for where they have parted, others come between them, which at the next whole zoom are the same lines.
float hatching() {
    vec2 deep = texture2D(u_hatch, v_hatch).rg * u_hatchDp.x;
    float known = within(v_hatch);
    if (u_hatched.y < 1.) {
        // Where only one of the two knows the ground, that one alone counts and comes or goes.
        float knew = within(v_hatchOld);
        deep = mix(texture2D(u_hatchOld, v_hatchOld).rg * u_hatchDp.y, deep, known * mix(1., u_hatched.y, knew));
        known = mix(knew, known, u_hatched.y);
    }
    vec2 in_ = clamp(deep / 3. + .5, 0., 1.), rim = in_ * exp(-pow(max(deep, 0.) / u_band, vec2(1.6)));
    // Within a watch a warning shows its own border, and its lines are a little stronger throughout.
    float near = max(rim.x, rim.y), grave = in_.y, wide = .55 + .5 * near + .12 * grave * (1. - near);
    vec2 at = (vec2(v_ground.x + v_ground.y, v_ground.x - v_ground.y) * .70710678 + u_past) / u_ruling.x;
    vec2 line = stroke(abs(fract(at + .5) - .5) * u_ruling.x, wide);
    if (u_ruling.y > 0.) line = max(line, u_ruling.y * stroke(abs(fract(at) - .5) * u_ruling.x, wide));
    line *= vec2(.5 + .42 * near + .14 * grave * (1. - near), .92 * min(1., near * 1.25));
    under = known * in_.x;
    return known * in_.x * (1. - (1. - line.x) * (1. - line.y));
}

void main() {
    vec4 p = texture2D(u_paint, v_paint), i = texture2D(u_land, v_ink) * u_hasLand;
    vec2 e = abs(v_paint - .5);
    if (max(e.x, e.y) > .5) p = vec4(u_paper, 1.);
    // Under the system's clock the land is only a breath, or nobody could read the time; the paint runs on.
    float bar = mix(1., u_bar.z, smoothstep(u_bar.x, u_bar.y, gl_FragCoord.y)), bare = 1. - i.a;
    i *= bar;
    // Yellow is no ink but the rim round a name: white, and the paint gives way to paper under it. Inks with that little blue have more red than green.
    float rim = max(0., min(i.r, i.g) - i.b - 4. * max(0., i.r - i.g));
    i.b = mix(i.b, max(i.b, max(i.r, i.g)), min(1., rim * 8.));
    p.rgb = mix(p.rgb, u_paper, rim * .62);
    // Over the rain, and only where the land has laid nothing: its waters, its roads and the rims of its names keep themselves free.
    if (u_hatched.x > 0.) { float red = hatching() * u_hatched.x * bar * bare; p.rgb = mix(mix(p.rgb, u_paper, under * u_hatched.x * u_yields), u_hatchInk, red); }
    // Ink with a lot of light in it covers, dark ink glazes: a white halo stays white, and black stays black.
    vec3 through = p.rgb * (i.rgb + 1. - i.a), over = i.rgb + p.rgb * (1. - i.a);
    gl_FragColor = vec4(mix(over, through, u_glaze), 1.);
}
