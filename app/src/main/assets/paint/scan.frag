#version 300 es
// One scan as the server sends it, turned once into something a chip can read smoothly: r level, g covered, b snow (each times covered),
// a the level again, of which the coarser copies keep the strongest. Local radars lie over the national picture by their own coverage.
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D u_wide, u_local;      // q (dBZ = q/2 - 32, 0 no echo, 255 no coverage), snow | q, coverage, kind (1 snow, 2 wet snow)
uniform vec4 u_wideAt, u_localAt;       // place in this sheet (0 to 1) -> place in the picture: xy + p * zw
uniform vec2 u_size;                    // of this sheet, in texels
uniform vec3 u_hasLocal;                // 1 with a near picture; how much of it, across and down, it takes to fade into the national one at its rim
uniform float u_steps[6];               // dBZ of the levels 0 to 5 of rain; snow and ice are read off the same scale later, by what falls there
out vec4 o;
float level(float dbz) {
    float l = 0.;
    for (int i = 0; i < 5; i++) l += clamp((dbz - u_steps[i]) / (u_steps[i + 1] - u_steps[i]), 0., 1.);
    return l;
}
vec4 b3(float f) { float g = 1. - f; return vec4(g * g * g, 3. * f * f * f - 6. * f * f + 4., 3. * g * g * g - 6. * g * g + 4., f * f * f) / 6.; }
vec3 wide(vec2 p) {
    ivec2 size = textureSize(u_wide, 0);
    vec2 g = p * vec2(size) - .5;
    if (g.x < -.5 || g.y < -.5 || g.x > float(size.x) - .5 || g.y > float(size.y) - .5) return vec3(0);
    ivec2 i = ivec2(floor(g)); vec2 f = g - vec2(i);
    vec3 s = vec3(0);
    // Its own cells stay as they are; between them a sheet of finer cells gets a curve without corners.
    bool same = abs(u_wideAt.z * vec2(size).x - u_size.x) < .01;
    vec4 wx = same ? vec4(0, 1, 0, 0) : b3(f.x), wy = same ? vec4(0, 1, 0, 0) : b3(f.y);
    if (same) i = ivec2(floor(g + .5));
    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
        float w = wx[x] * wy[y];
        if (w <= 0.) continue;
        vec4 t = texelFetch(u_wide, clamp(i + ivec2(x - 1, y - 1), ivec2(0), size - 1), 0);
        float q = t.r * 255.;
        if (q > 254.5) continue;
        float snow = step(.5, t.g);
        s += w * vec3(q < .5 ? 0. : level(q * .5 - 32.), 1., snow);
    }
    return s;
}
void main() {
    vec2 p = gl_FragCoord.xy / u_size;
    vec3 s = wide(u_wideAt.xy + p * u_wideAt.zw);
    if (u_hasLocal.x > 0.) {
        vec2 at = u_localAt.xy + p * u_localAt.zw, in_ = min(at, 1. - at) / u_hasLocal.yz;
        ivec2 size = textureSize(u_local, 0);
        vec2 g = at * vec2(size) - .5;
        if (g.x > -.5 && g.y > -.5 && g.x < float(size.x) - .5 && g.y < float(size.y) - .5) {
            ivec2 i = ivec2(floor(g)); vec2 f = g - vec2(i);
            vec3 n = vec3(0); float reach = 0.;
            for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) {
                vec3 t = texelFetch(u_local, clamp(i + ivec2(x, y), ivec2(0), size - 1), 0).rgb * 255.;
                float w = (x == 0 ? 1. - f.x : f.x) * (y == 0 ? 1. - f.y : f.y);
                reach += w * t.g / 255.;
                if (t.r > 254.5) continue;
                float snow = t.b > 1.5 ? .5 : t.b > .5 ? 1. : 0.;
                n += w * vec3(t.r < .5 ? 0. : level(t.r * .5 - 32.), 1., snow);
            }
            if (n.y > .5) s = mix(s, n / n.y, s.y < .5 ? 1. : reach * smoothstep(0., 1., min(in_.x, in_.y)));
        }
    }
    o = vec4(s.x / 5., s.y, s.z, s.x / 5.);
}
