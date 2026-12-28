#version 300 es
// Clouds at one moment, seen from space, on a net three times as fine as the others, for a cloud has a clear edge. Between two pictures of the satellites
// they travel: the earlier one is carried forward and the later one back, by the way the server found for the later one.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_here, u_next, u_way;    // share of cloud, how warm its top is, the same smoothed, seen at all; which way it went
uniform vec4 u_hereAt, u_nextAt, u_wayAt;   // degrees from the net's middle, east and south -> place in the picture: xy + p * zw
uniform vec2 u_middle;                  // of the net, in its cells
uniform vec4 u_sky;                     // units of the ground -> degrees, as in field.frag
uniform vec4 u_time;                    // how far from the one to the other; seconds between them; degrees a second for one step of the way's bytes, 0 without a way; dp of a cell
uniform float u_cell;                   // units of a cell
out vec4 o;                             // share of cloud, how fast it changes in a dp, how much ink lies there, how high it is
//+ degrees.glsl
// What lies there, through a round brush, and how fast the share of cloud changes in a dp to the east and to the south.
vec4 cloud(sampler2D s, vec4 at, vec2 p, out vec2 way) {
    vec2 size = vec2(textureSize(s, 0)), g = (at.xy + p * at.zw) * size - .5, i = floor(g), f = g - i;
    vec4 x = b3(f.x), y = b3(f.y);
    vec2 sx = x.xz + x.yw, sy = y.xz + y.yw;
    vec4 e = (vec4(i.x - .5, i.x + 1.5, i.y - .5, i.y + 1.5) + vec4(x.yw / sx, y.yw / sy)) / size.xxyy;
    vec4 nw = texture(s, e.xz), ne = texture(s, e.yz), sw = texture(s, e.xw), se = texture(s, e.yw);
    vec2 wide = vec2(e.y - e.x, e.w - e.z) / abs(at.zw) * u_time.w / u_cell / u_sky.x * vec2(1., u_sky.w);
    way = vec2((ne.r - nw.r) * sy.x + (se.r - sw.r) * sy.y, (sw.r - nw.r) * sx.x + (se.r - ne.r) * sx.y) / wide;
    return (nw * sx.x + ne * sx.y) * sy.x + (sw * sx.x + se * sx.y) * sy.y;
}
void main() {
    vec2 p = degrees_((gl_FragCoord.xy - u_middle) * u_cell), v = vec2(0);
    if (u_time.z > 0.) { v = texture(u_way, u_wayAt.xy + p * u_wayAt.zw).rg * 255. - 128.; v *= (1. - smoothstep(52., 80., length(v))) * u_time.z * u_time.y; }
    vec2 d, d2;
    vec4 c = cloud(u_here, u_hereAt, p - v * u_time.x, d);
    if (u_time.x > 0.) { c = mix(c, cloud(u_next, u_nextAt, p + v * (1. - u_time.x), d2), u_time.x); d = mix(d, d2, u_time.x); }
    // High cloud is cold. What is colder than all about it stands in the light, a furrow between two lies in the shade.
    float warm = 180. + 153. * c.g, high = 1. - smoothstep(226., 287., warm), fold = (c.b - c.g) * 153. / 13.;
    o = vec4(c.r, length(d), clamp(.33 + .56 * pow(high, .9) + clamp(fold, -.45, .6) * .36, .20, 1.05), high);
}
