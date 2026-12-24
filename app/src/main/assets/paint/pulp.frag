#version 300 es
// The paper itself, made once: two tiles that repeat without a seam. The same numbers on every chip, because the dice are whole numbers.
precision highp float;
precision highp int;
uniform int u_broad;
out vec4 o;
float dice(ivec2 c, int m, uint seed) {
    uvec3 v = uvec3(uvec2(c % m), seed) * 1664525u + 1013904223u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y; v ^= v >> 16u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y;
    return float(v.x >> 8u) / 16777216.;
}
// smooth hills, m of them across the tile
float n(vec2 p, int m, uint seed) {
    vec2 g = p * float(m); ivec2 i = ivec2(floor(g)); vec2 f = g - floor(g); f = f * f * f * (f * (f * 6. - 15.) + 10.);
    return mix(mix(dice(i, m, seed), dice(i + ivec2(1, 0), m, seed), f.x), mix(dice(i + ivec2(0, 1), m, seed), dice(i + ivec2(1, 1), m, seed), f.x), f.y);
}
float hills(vec2 p, uint s) { return n(p, 8, s) * .68 + n(p, 16, s + 1u) * .23 + n(p, 32, s + 2u) * .09; }
void main() {
    if (u_broad == 1) {
        vec2 p = gl_FragCoord.xy / 256.;
        o = vec4(hills(p, 11u), hills(p, 18u), hills(p, 25u), hills(p, 32u));
        return;
    }
    vec2 p = gl_FragCoord.xy / 512.;
    // fingers of water, fibres, how far the paper leads the wet colour, the grain of the sheet
    float finger = .70 * (n(p, 21, 41u) * .68 + n(p, 42, 42u) * .23 + n(p, 83, 43u) * .09) + .23 * (n(p, 44, 44u) * .68 + n(p, 88, 45u) * .23 + n(p, 177, 46u) * .09) + .07 * n(p, 91, 47u);
    float fibre = .70 * (n(p, 72, 51u) * .68 + n(p, 144, 52u) * .23 + n(p, 256, 53u) * .09) + .23 * (n(p, 153, 54u) * .7 + n(p, 256, 55u) * .3) + .07 * n(p, 256, 56u);
    float lead = .34 * (n(p, 23, 61u) * .68 + n(p, 46, 62u) * .23 + n(p, 91, 63u) * .09) + .20 * (n(p, 89, 64u) * .68 + n(p, 178, 65u) * .32);
    float grain = .5 + .32 * (n(p, 264, 71u) - .5) + .34 * (dice(ivec2(gl_FragCoord.xy), 512, 72u) - .5) + .28 * (dice(ivec2(gl_FragCoord.xy), 512, 73u) - .5);
    o = vec4(finger, fibre, lead / .54, grain);
}
