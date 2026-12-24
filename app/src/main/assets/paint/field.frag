#version 300 es
// What falls where at one moment, on a coarse net that is nailed to the ground (2 to 4 dp a cell). Between two scans the rain travels:
// the earlier one is carried forward, the later one back, each read where its rain comes from, and the two are mixed in levels. The speed is
// the one the server found at each scan, turning evenly from one to the next, so nothing jerks at a scan. Past the last scan: the nowcast.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_a, u_b, u_fa, u_fb, u_kinds;
uniform vec4 u_aAt, u_bAt, u_faAt, u_fbAt, u_kindsAt;   // degrees from the net's middle, east and south -> place in the picture: xy + p * zw
uniform vec2 u_middle;                  // of the net, in its cells
uniform vec4 u_sky;                     // units of the ground -> degrees: east per unit, y per unit, sinh and cosh of the middle's y
uniform vec3 u_time;                    // seconds since scan a, seconds from a to b (0: only a), seconds of the nowcast
uniform vec4 u_flow;                    // degrees a second for one step of the flow's bytes, of a and of b; units of the ground for a degree, east and south
uniform vec4 u_nation, u_aOpen, u_bOpen;   // the ground of the server's whole picture, as above; west, north, east, south rim of a scan: 1 where more ground was only not fetched
uniform float u_cell, u_coarse, u_far, u_ages, u_hasKinds;
layout(location = 0) out vec4 o_rain;   // level, snow, ice, covered
layout(location = 1) out vec4 o_way;    // units of the ground a minute, east and south; 1 where the radar was asked, 0 where it was not; levels a km
const float DEG = 57.29577951308232;

vec2 degrees_(vec2 u) {
    float d = u.y * u_sky.y, h = d * .5, h2 = h * h, sh = h * (1. + h2 / 6. * (1. + h2 / 20. * (1. + h2 / 42.))), ch = 1. + h2 * .5 * (1. + h2 / 12. * (1. + h2 / 30.));
    float up = 2. * (u_sky.w * ch + u_sky.z * sh) * sh, x = up / (1. + u_sky.z * (u_sky.z + up)), x2 = x * x;
    float a = abs(x) < .4 ? x * (1. - x2 * (1. / 3. - x2 * (.2 - x2 / 7.))) : atan(x);
    return vec2(u.x * u_sky.x, -a * DEG);
}
vec4 b3(float f) { float g = 1. - f; return vec4(g * g * g, 3. * f * f * f - 6. * f * f + 4., 3. * g * g * g - 6. * g * g + 4., f * f * f) / 6.; }
// level, snow, covered of a scan, through a round brush, and whether it was fetched here: that fades towards the rim, so that no edge of a picture is ever seen
vec4 scan(sampler2D s, vec4 at, vec4 open, vec2 p) {
    vec2 uv = at.xy + p * at.zw, n = u_nation.xy + p * u_nation.zw;
    if (uv.x < 0. || uv.y < 0. || uv.x > 1. || uv.y > 1.) return vec4(0, 0, 0, n.x < 0. || n.y < 0. || n.x > 1. || n.y > 1. ? 1. : 0.);
    vec4 in_ = vec4(uv, 1. - uv) * (u_flow.zw / at.zw).xyxy + (1. - open) * 1e4;
    float known = smoothstep(0., 24., min(min(in_.x, in_.y), min(in_.z, in_.w)));
    vec4 r = vec4(0);
    if (u_coarse <= 0.) {
        ivec2 size = textureSize(s, 0);
        vec2 g = uv * vec2(size) - .5; ivec2 i = ivec2(floor(g)); vec2 f = g - vec2(i);
        vec4 wx = b3(f.x), wy = b3(f.y);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) r += wx[x] * wy[y] * texelFetch(s, clamp(i + ivec2(x - 1, y - 1), ivec2(0), size - 1), 0);
    } else {
        vec2 size = vec2(textureSize(s, 0)) * exp2(-u_coarse), g = uv * size - .5, i = floor(g), f = g - i;
        vec4 wx = b3(f.x), wy = b3(f.y);
        vec2 sx = wx.xz + wx.yw, sy = wy.xz + wy.yw;
        vec4 e = (vec4(i.x - .5, i.x + 1.5, i.y - .5, i.y + 1.5) + vec4(wx.yw / sx, wy.yw / sy)) / size.xxyy;
        r = (textureLod(s, e.xz, u_coarse) * sx.x + textureLod(s, e.yz, u_coarse) * sx.y) * sy.x + (textureLod(s, e.xw, u_coarse) * sx.x + textureLod(s, e.yw, u_coarse) * sx.y) * sy.y;
    }
    float l = r.r * 5. / max(r.g, 1e-3), top = r.a * 5.;
    l = max(l, mix(l, top, .8 * u_far * smoothstep(3.9, 4.4, top)));
    return vec4(l, r.b / max(r.g, 1e-3), r.g, known);
}
// How much the rain changes about here, levels a km, over more than two cells of the national radar: the half dBZ in which it speaks, or one
// trembling cell, are no slope. A ridge between two slopes counts half, so that it is not called level ground. Only close by, where the brush
// asks for it.
float level(sampler2D s, vec2 uv, float lod) { vec2 t = textureLod(s, uv, lod).rg; return t.r / max(t.g, 1e-3) * 5.; }
float hill(sampler2D s, vec4 at, vec2 p) {
    if (u_coarse > 0.) return 1.;
    vec2 e = vec2(.0108 * u_flow.w / u_flow.z, .0108) * at.zw, uv = at.xy + p * at.zw;
    float lod = max(0., log2(.018 * at.w * float(textureSize(s, 0).y)));
    vec2 a = vec2(level(s, uv + vec2(e.x, 0), lod), level(s, uv + vec2(0, e.y), lod)), b = vec2(level(s, uv - vec2(e.x, 0), lod), level(s, uv - vec2(0, e.y), lod));
    return length(vec4(a - b, .7 * (a + b - 2. * level(s, uv, lod)))) * .5 / 1.2;
}
// degrees a second, east and south; what cannot be true counts as unknown
vec3 way(sampler2D f, vec4 at, float unit, vec2 p) {
    vec3 t = texture(f, at.xy + p * at.zw).rgb * vec3(255., 255., 2550.) - vec3(128., 128., 0.);
    return vec3(t.xy * unit * (1. - smoothstep(52., 80., length(t.xy))), t.z * u_ages);
}
void main() {
    vec2 u = (gl_FragCoord.xy - u_middle) * u_cell, p = degrees_(u), v;
    float slant;
    vec4 r;
    if (u_time.z > 0.) {
        // The way back to the last scan in four steps, first with the speed of the moment, then more and more with the steady one.
        vec2 q = p; float n = u_time.z / 4.;
        for (int i = 3; i >= 0; i--) { float t = (float(i) + .5) * n; q -= n * mix(way(u_fa, u_faAt, u_flow.x, q).xy, way(u_fb, u_fbAt, u_flow.y, q).xy, smoothstep(0., 1200., t)); }
        v = mix(way(u_fa, u_faAt, u_flow.x, p).xy, way(u_fb, u_fbAt, u_flow.y, p).xy, smoothstep(0., 1200., u_time.z));
        r = scan(u_a, u_aAt, u_aOpen, q);
        slant = hill(u_a, u_aAt, q);
    } else if (u_time.y <= 0.) {
        v = way(u_fa, u_faAt, u_flow.x, p).xy;
        r = scan(u_a, u_aAt, u_aOpen, p);
        slant = hill(u_a, u_aAt, p);
    } else {
        float f = clamp(u_time.x / u_time.y, 0., 1.), w = f * f * (3. - 2. * f);
        vec3 a = way(u_fa, u_faAt, u_flow.x, p), b = way(u_fb, u_fbAt, u_flow.y, p);
        // Where the radars of both scans are the same old picture there is no way to go; and where the two speeds quarrel, better none.
        float gap = clamp(u_time.y + a.z - b.z, 0., 2. * u_time.y), quarrel = length(a.xy - b.xy) / (length(a.xy) + length(b.xy) + u_flow.x * 4.);
        gap *= 1. - smoothstep(.55, .9, quarrel);
        vec2 qa = p, qb = p;
        for (int i = 0; i < 3; i++) {
            vec2 a0 = way(u_fa, u_faAt, u_flow.x, qa).xy, a1 = way(u_fb, u_fbAt, u_flow.y, qa).xy, b0 = way(u_fa, u_faAt, u_flow.x, qb).xy, b1 = way(u_fb, u_fbAt, u_flow.y, qb).xy;
            qa = p - gap * (f * a0 + .5 * f * f * (a1 - a0));
            qb = p + gap * ((1. - f) * b0 + .5 * (1. - f * f) * (b1 - b0));
        }
        v = mix(a.xy, b.xy, f) * gap / u_time.y;
        vec4 ra = scan(u_a, u_aAt, u_aOpen, qa), rb = scan(u_b, u_bAt, u_bOpen, qb);
        float wa = (1. - w) * ra.z + 1e-5, wb = w * rb.z + 1e-5 * w;
        r = vec4((ra.x * wa + rb.x * wb) / (wa + wb), (ra.y * wa + rb.y * wb) / (wa + wb), mix(ra.z, rb.z, w), mix(ra.w, rb.w, w));
        slant = mix(hill(u_a, u_aAt, qa), hill(u_b, u_bAt, qb), w);
    }
    vec2 kinds = u_hasKinds > 0. ? texture(u_kinds, u_kindsAt.xy + p * u_kindsAt.zw).rg : vec2(0);
    float ice = kinds.g, snow = max(r.y, kinds.r) * (1. - ice);
    o_rain = vec4(r.x, snow, ice, r.z);
    o_way = vec4(v * u_flow.zw * 60., r.w, slant);
}
