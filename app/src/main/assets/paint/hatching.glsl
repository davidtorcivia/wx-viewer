// The red lines on the ground of a warning, the same by day and by night.
uniform highp sampler2D u_hatch, u_hatchOld;    // distances of more than a hundred dp
uniform vec2 u_hatched;                 // how strong the hatching is, 0 without any; how far the old one has gone over into the new
uniform vec2 u_hatchDp;                 // dp of what the two pictures of hatched ground hold
uniform vec2 u_past;                    // how far the middle of the map lies beyond the last line of each slant, units
uniform vec4 u_ruling;                  // units from line to line, how far the lines between these have come, dp of a unit, dots of a dp
uniform float u_band;                   // dp from the border to where the lines are mostly single
varying vec2 v_ground, v_hatch, v_hatchOld;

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
