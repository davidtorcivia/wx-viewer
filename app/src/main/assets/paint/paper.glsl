// One reading of the paper repeats every 256 steps. Which part of the sheet is read changes from place to place, so that no pattern ever
// comes back to the eye: k says which, its whole part one part and the next one, its fraction how much of each.
float part(vec2 p) { return textureLod(u_broad, p / 1024., 0.).g * 9. + textureLod(u_broad, p / 4096., 0.).b * 9.; }
vec4 hills(vec2 p, float k, float detail) {
    float i = floor(k), t = smoothstep(.2, .8, k - i);
    vec4 a = textureLod(u_broad, p / 256. + fract(i * vec2(.7548777, .5698403)), detail), b = textureLod(u_broad, p / 256. + fract((i + 1.) * vec2(.7548777, .5698403)), detail);
    return (mix(a, b, t) - .5) / sqrt(t * t + (1. - t) * (1. - t));
}
float k1, k2;
vec4 w(vec2 p, float q, float o) {
    // The coarser of the two is read as softly at the end of its zoom as the finer one is at its beginning, for the net changes its cells there.
    float l = log2(q * u_net.z) + 1.;
    return mix(hills(p * q + o, k1, max(0., l - u_mix)), hills(p * 2. * q + o, k2, max(0., l)), u_mix) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
}
