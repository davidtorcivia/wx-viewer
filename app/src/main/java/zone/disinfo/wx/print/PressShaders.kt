package zone.disinfo.wx.print

/**
 * The press as OpenGL ES 3 programs. Every program works in page pixels: `u_win` says which part of the page the
 * target shows, so a page printed in several windows has no seams. The arithmetic is that of [PressCpu], line by line.
 *
 * Four blocks share one half-float target, one in each channel. A block's page of ink load is built up first
 * ([COLOUR], [KEY], [RESERVE]); then the key blocks are pressed ([SQUEEZE]), the blocks are laid over one another as
 * densities, which is what multiplying inks means ([TRAP], [LAY]), and [PAPER] turns density into the finished sheet.
 */
internal object PressShaders {
    const val VERTEX = """#version 300 es
uniform vec4 u_win;  // left, top, width, height of the target, page px
uniform vec4 u_rect; // left, top, right, bottom of what is drawn, page px
void main() {
  vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1);
  vec2 p = mix(u_rect.xy, u_rect.zw, c);
  gl_Position = vec4((p - u_win.xy) / u_win.zw * 2.0 - 1.0, 0.0, 1.0);
}
"""

    private const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform vec4 u_win;
uniform ivec2 u_page;  // page px
uniform float u_scale; // px per dp
float ss(float a, float b, float x) { x = clamp((x - a) / (b - a), 0.0, 1.0); return x * x * (3.0 - 2.0 * x); }
ivec2 page() { return ivec2(gl_FragCoord.xy) + ivec2(u_win.xy); }
bool off(ivec2 p) { return p.x < 0 || p.y < 0 || p.x >= u_page.x || p.y >= u_page.y; }
ivec2 local(ivec2 p) { return p - ivec2(u_win.xy); }
"""

    private const val STREAK = """
uniform sampler2D u_streak; // 512 x 4096
float streak(float x, float v) {
  return textureLod(u_streak, vec2((x + 0.5) / 512.0, (floor(v) + 0.5) / 4096.0), 0.0).r;
}
float tile(sampler2D t, float u, float v) { return texelFetch(t, ivec2(int(u) & 511, int(v) & 511), 0).r; }
"""

    /** How a wipe ends: the grade is read back at a place pushed about by the streaks of the brush. */
    private const val WASH = """
uniform sampler2D u_fleck, u_teeth, u_felt;
uniform sampler2D u_grid;  // r: the grade after the brush dragged it, g: as it was put on
uniform sampler2D u_lines; // the path of the brush, then its sideways pull, its steps and its unrest, by row
uniform sampler2D u_waver; // 48 x n, a slow wave
uniform ivec4 u_at;     // x0, y0, columns, rows of the grid, dp
uniform ivec4 u_line;   // where pull, steps and unrest begin in u_lines, and how many pulls there are
uniform vec4 u_seed;
uniform vec4 u_wet;     // streakiness, softness, rows of hair per dp, highest load
uniform vec3 u_push;    // push, load under which it runs dry, number of steps
uniform bool u_vary;
float line(int i) { return texelFetch(u_lines, ivec2(i & 1023, i >> 10), 0).r; }
float put(int i, int j) { return texelFetch(u_grid, ivec2(i, j), 0).r; }
float raw(int i, int j) { return texelFetch(u_grid, ivec2(i, j), 0).g; }
float wash(ivec2 P) {
  float x = float(P.x) / u_scale, y = float(P.y) / u_scale, q3 = 3.0 / u_scale;
  int gw = u_at.z, gh = u_at.w, ci = clamp(int(x) - u_at.x, 0, gw - 2);
  float fc = clamp(x - float(u_at.x + ci), 0.0, 1.0);
  float v0 = y - mix(line(ci), line(ci + 1), fc), r0 = v0 - float(u_at.y);
  float w = textureLod(u_waver, vec2((x + 40.0) / 10.0 + 0.5, max(0.0, r0 / 12.0) + 0.5) / vec2(textureSize(u_waver, 0)), 0.0).r;
  int cj = clamp(int(r0), 4, gh - 6);
  float here = put(ci, cj), G = abs(put(ci, cj + 4) - put(ci, cj - 4)) / 8.0, X = x, vt = 1.0, top = u_wet.w, s = 0.0;
  if (G >= 0.0004) { // flat ink shows no streaks, so none are looked up
    float kv = v0 * 3.0 + u_seed.z, ku = float(P.x) * q3 + u_seed.x;
    s = (streak(x / 1.5 + u_seed.x, (v0 + w * 0.35) * u_wet.z + u_seed.y * 7.0) * 0.80 + 0.66 * tile(u_fleck, ku, kv)) * u_wet.x;
    s += u_wet.y * (tile(u_felt, float(P.x) * q3 + u_seed.w, kv) * 0.8 + tile(u_teeth, ku, kv) * 0.6);
    s = clamp(s, -1.9, 1.9);
  }
  if (u_vary) X += line(u_line.x + clamp(int(r0 * 3.0), 0, u_line.w - 1));
  int st = int(u_push.z);
  if (st > 0) {
    int c2 = clamp(ci, 5, gw - 6);
    float H = abs(put(c2 + 5, cj) - put(c2 - 5, cj)) / 10.0;
    vt = ss(0.42, 0.86, G / (G + H * 1.35 + 1e-5));
    X += line(u_line.y + clamp(int(r0 * 2.0), 0, gh * 2 - 1)) * (1.0 - vt);
  }
  float V = r0;
  if (G >= 0.0004) V += vt * vt * ss(0.004, 0.09, here / (top == 0.0 ? 1.0 : top)) * min(6.0, u_push.x / G) * line(u_line.z + cj) * s
      + min(1.0, 0.0125 / G) * w * 0.6;
  vec2 f = clamp(vec2(X - float(u_at.x), V), vec2(0.0), vec2(gw, gh) - 1.01);
  float r = textureLod(u_grid, (f + 0.5) / vec2(gw, gh), 0.0).r;
  int j = int(f.y);
  if (u_vary) {
    float o = abs(X - x) * 0.3, z = x - float(u_at.x);
    r *= ss(0.0, 0.16, min(raw(clamp(int(z - o), 0, gw - 1), j), raw(clamp(int(z + o), 0, gw - 1), j)));
  }
  if (st > 0 && r > 0.0) {
    float n = u_push.z, wd = mix(0.035, 0.55, vt) / n * top, z = 0.0;
    for (int i = 0; i < st; i++) { float th = (float(i) + 0.5) / n * top; z += ss(th - wd, th + wd, r); }
    return z / n * top;
  }
  if (r <= 0.004) return 0.0;
  float thin = 1.0 - r / u_push.y;
  if (thin > 0.0 && G > 0.0006) {
    r *= 1.0 + thin * (0.42 * s - 0.06) * u_wet.x;
    if (r < 0.03) r *= max(0.0, r) / 0.03;
  }
  return max(r, 0.0);
}
"""

    private const val MASK = """
uniform sampler2D u_mask; // coverage of the block inside its box, with an empty rim
uniform ivec2 u_org;      // page px of its first texel
uniform float u_load;
uniform bool u_washed;
uniform vec4 u_channel;
out vec4 o_ink;
float at(ivec2 p) {
  if (off(p)) return -1.0;
  ivec2 q = p - u_org, n = textureSize(u_mask, 0);
  return q.x < 0 || q.y < 0 || q.x >= n.x || q.y >= n.y ? 0.0 : texelFetch(u_mask, q, 0).r * 255.0;
}
"""

    /** One colour block: its edge as a knife leaves it, its half tones broken into two flats, its wipe. */
    val COLOUR = HEAD + STREAK + WASH + MASK + """
uniform sampler2D u_knife; // slow unsteadiness of the hand, one texel per dp
uniform float u_rough;     // px
void main() {
  ivec2 p = page();
  float a = at(p), l = at(p - ivec2(5, 0)), m = at(p + ivec2(5, 0)), t = at(p - ivec2(0, 5)), b = at(p + ivec2(0, 5));
  if (a == 0.0 && l <= 0.0 && m <= 0.0 && t <= 0.0 && b <= 0.0) discard;
  if (u_rough > 0.0 && min(a, min(min(l, m), min(t, b))) < 255.0) {
    vec2 w = textureLod(u_knife, (vec2(p) / u_scale + 0.5) / vec2(textureSize(u_knife, 0)), 0.0).rg;
    vec2 q = clamp(vec2(p) + w * u_rough, vec2(0.0), vec2(u_page) - 1.01);
    a = textureLod(u_mask, (q - vec2(u_org) + 0.5) / vec2(textureSize(u_mask, 0)), 0.0).r * 255.0;
  }
  if (a <= 0.0) discard;
  float c = min(1.0, a / 255.0);
  if (a < 250.0 && a > 5.0 && ((l > 5.0 && m > 5.0) || (t > 5.0 && b > 5.0)) && (l < 250.0 || m < 250.0) && (t < 250.0 || b < 250.0)) {
    float u = c + 0.05 * tile(u_teeth, float(p.x) * 3.0 / u_scale, float(p.y) * 3.0 / u_scale);
    c = 0.52 * ss(0.17, 0.27, u) + 0.48 * ss(0.64, 0.74, u);
  }
  o_ink = u_channel * c * (u_washed ? wash(p) : u_load);
}
"""

    /** Lines. Where a grade falls low a line starves and stops; it never fades. */
    val KEY = HEAD + STREAK + WASH + MASK + """
void main() {
  ivec2 p = page();
  float v = max(at(p), 0.0) / 255.0;
  if (v <= 0.0) discard;
  if (u_washed) {
    float g = wash(p);
    if (g < 0.42) v *= ss(0.12, 0.22, g + 0.03 * tile(u_fleck, float(p.x) * 3.0 / u_scale, float(p.y) * 3.0 / u_scale));
  } else if (u_load < 0.2) v *= u_load * 4.0;
  o_ink = u_channel * v;
}
"""

    /** Wood cut away again, on every block of the target. */
    val RESERVE = HEAD + """
uniform sampler2D u_mask;
uniform ivec2 u_org;
out vec4 o_ink;
void main() { o_ink = vec4(texelFetch(u_mask, page() - u_org, 0).r); }
"""

    /** Up to eight key blocks, pressed: thin places starve, blacks darken at the rim. */
    val SQUEEZE = HEAD + """
uniform sampler2D u_keys0, u_keys1, u_dry0, u_dry1, u_fleck, u_teeth, u_felt;
uniform int u_count, u_reach;
uniform float u_thirst;
uniform vec4 u_ink[8];  // density of the ink, and its strength
uniform ivec4 u_seeds[8];
layout(location = 0) out vec4 o_ink;   // density in r, g, b and as a whole
layout(location = 1) out vec4 o_under; // what the key hides, how much is covered
float tile(sampler2D t, int u, int v) { return texelFetch(t, ivec2(u & 511, v & 511), 0).r; }
void main() {
  ivec2 p = page(), c = local(p);
  o_ink = vec4(0.0);
  o_under = vec4(0.0);
  if (p.x < 1 || p.y < 1 || p.x > u_page.x - 2 || p.y > u_page.y - 2) return;
  float q = 3.0 / u_scale;
  int U = int(float(p.x) * q), V = int(float(p.y) * q);
  for (int part = 0; part * 4 < u_count; part++) {
    vec4 near[9];
    int n = 0;
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) near[n++] = part == 0 ? texelFetch(u_keys0, c + ivec2(i, j), 0) : texelFetch(u_keys1, c + ivec2(i, j), 0);
    vec4 mid = near[4], side = near[1] + near[3] + near[5] + near[7], diag = near[0] + near[2] + near[6] + near[8], sum = mid + side + diag;
    if (sum == vec4(0.0)) continue;
    vec4 wide = vec4(0.0);
    for (int j = -u_reach; j <= u_reach; j++) for (int i = -u_reach; i <= u_reach; i++) {
      ivec2 o = p + ivec2(i, j);
      if (!off(o)) wide += part == 0 ? texelFetch(u_keys0, local(o), 0) : texelFetch(u_keys1, local(o), 0);
    }
    wide /= float((2 * u_reach + 1) * (2 * u_reach + 1));
    vec2 g = (vec2(p) / (5.0 * u_scale) + 0.5) / vec2(textureSize(u_dry0, 0));
    vec4 pad = part == 0 ? textureLod(u_dry0, g, 0.0) : textureLod(u_dry1, g, 0.0);
    for (int k = 0; k < 4 && part * 4 + k < u_count; k++) {
      if (sum[k] == 0.0) continue;
      int at = part * 4 + k;
      ivec4 s = u_seeds[at];
      float b = mid[k] * 0.25 + side[k] * 0.125 + diag[k] * 0.0625;
      float f = tile(u_teeth, U + s.x, V + s.y), kk = tile(u_fleck, U + s.w, V + s.z), mq = tile(u_felt, U + s.z, V + s.x);
      float D = u_thirst * ss(0.37, 0.60, pad[k]), D2 = u_thirst * ss(0.60, 0.72, pad[k]), thin = 1.0 - ss(0.30, 0.62, wide[k]);
      float t = 0.36 - 0.07 * thin + (0.034 * f + 0.05 * D + 0.034 * D * f) * (1.0 - 0.65 * thin), wt = 0.17 + 0.05 * D;
      float a = ss(t - wt, t + wt, b);
      if (thin > 0.0) a += (min(1.0, 1.32 * (mid[k] * 0.45 + side[k] * 0.10 + diag[k] * 0.0375)) * (1.0 - 0.12 * D) - a) * thin;
      if (a < 0.01) continue;
      float h = f * 0.7 + kk * 0.7, core = ss(0.62, 1.0, wide[k]);
      float z = 1.0 + 0.05 * (1.0 - core) * (1.0 - D) - core * (0.035 + 0.030 * mq + D * (0.12 + 0.10 * mq)) - D * (0.36 + 0.09 * h)
          - 0.03 * max(-1.0, h) - 0.40 * (1.0 - 0.5 * D) * ss(1.9, 3.0, h);
      if (D2 > 0.0) z *= 1.0 - D2 * (0.52 - 0.30 * thin) * ss(0.4, 1.7, f * 0.55 + mq * 0.75);
      float ink = a * max(z, 0.0);
      if (ink <= 0.0) continue;
      vec4 I = u_ink[at];
      float bare = 1.0 - min(1.0, o_under.r), e = ink * I.w * bare, w = ink < 1.0 ? 1.0 + 0.20 * (1.0 - ink) : 1.0;
      o_under.r = max(o_under.r, ink);
      o_under.g += ink;
      o_ink += e * vec4(I.xyz * vec3(2.0 - w, 1.0, w), dot(I.xyz, vec3(0.30, 0.55, 0.15)));
    }
  }
}
"""

    /** Everything printed anywhere, so that a block knows where a neighbour begins. */
    val COVER = HEAD + """
uniform sampler2D u_under, u_g0, u_g1, u_g2, u_g3, u_g4, u_g5, u_g6, u_g7, u_g8, u_g9;
uniform int u_count;
out vec4 o_sum;
void main() {
  ivec2 c = local(page());
  vec4 s = texelFetch(u_g0, c, 0);
  if (u_count > 1) s += texelFetch(u_g1, c, 0);
  if (u_count > 2) s += texelFetch(u_g2, c, 0);
  if (u_count > 3) s += texelFetch(u_g3, c, 0);
  if (u_count > 4) s += texelFetch(u_g4, c, 0);
  if (u_count > 5) s += texelFetch(u_g5, c, 0);
  if (u_count > 6) s += texelFetch(u_g6, c, 0);
  if (u_count > 7) s += texelFetch(u_g7, c, 0);
  if (u_count > 8) s += texelFetch(u_g8, c, 0);
  if (u_count > 9) s += texelFetch(u_g9, c, 0);
  o_sum = vec4(dot(s, vec4(1.0)) + texelFetch(u_under, c, 0).g);
}
"""

    /** Where two colours meet each is cut a hair full, so a slip shows on one side only. Four blocks at once. */
    val TRAP = HEAD + """
uniform sampler2D u_blocks, u_cover;
out vec4 o_load;
void take(inout vec4 m, inout vec4 o, ivec2 c) {
  vec4 d = texelFetch(u_blocks, c, 0), more = vec4(greaterThan(d, m));
  o = mix(o, vec4(texelFetch(u_cover, c, 0).r), more);
  m = mix(m, d, more);
}
void main() {
  ivec2 p = page(), c = local(p);
  vec4 d = texelFetch(u_blocks, c, 0);
  o_load = d;
  if (p.x < 1 || p.y < 1 || p.x > u_page.x - 2 || p.y > u_page.y - 2) return;
  vec4 other = vec4(texelFetch(u_cover, c, 0).r) - d;
  if (all(lessThan(other, vec4(0.12)))) return;
  vec4 m = texelFetch(u_blocks, c - ivec2(1, 0), 0), o = vec4(texelFetch(u_cover, c - ivec2(1, 0), 0).r);
  take(m, o, c + ivec2(1, 0));
  take(m, o, c - ivec2(0, 1));
  take(m, o, c + ivec2(0, 1));
  vec4 yes = vec4(greaterThanEqual(other, vec4(0.12))) * vec4(greaterThan(m, vec4(0.06))) * vec4(lessThan(d, m * 0.55)) * vec4(lessThan(o - m, other * 0.5));
  o_load = mix(d, m * 0.92, yes);
}
"""

    /** One block laid on the sheet, out of register by its slip, with the character of its plank. */
    val LAY = HEAD + STREAK + """
uniform sampler2D u_blocks, u_under, u_lean, u_fleck, u_teeth, u_felt, u_arcs, u_breaks, u_pricks;
uniform vec4 u_channel;
uniform vec3 u_ink;
uniform vec4 u_place;  // slip x, slip y in px, turn, tangent of the grain
uniform vec4 u_seed;
uniform vec4 u_plank;  // offset of the grain, middle of the rings x, y, flatness
uniform vec4 u_way;    // cos and sin of the flecks, 1 / size of the felt, strength of flaws
uniform vec4 u_c0;     // grain, pitch, hairs, flecks
uniform vec4 u_c1;     // felt, teeth, figure, arcs
uniform vec2 u_c2;     // breaks, pricks
uniform ivec2 u_rim;   // the side that prints a little starved
layout(location = 0) out vec4 o_ink;
layout(location = 1) out vec4 o_over;
float load(ivec2 p) { return dot(texelFetch(u_blocks, local(p), 0), u_channel); }
float near(float v) { return floor(v + 0.5); }
void main() {
  ivec2 p = page();
  float x = float(p.x), y = float(p.y), q = 3.0 / u_scale;
  ivec2 P = ivec2(near(x - u_place.x - u_place.z * (y - float(u_page.y) / 2.0)), near(y - u_place.y + u_place.z * (x - float(u_page.x) / 2.0)));
  P = clamp(P, ivec2(0), u_page - 1);
  float g1 = load(P);
  if (g1 < 0.004) discard;
  float un = min(1.0, texelFetch(u_under, local(p), 0).r), de = dot(u_ink, vec3(0.30, 0.55, 0.15));
  o_over = vec4(un > 0.0 ? g1 * de : 0.0);
  o_ink = vec4(0.0);
  if (un > 0.97) return;
  float g = g1 < 0.85 ? g1 : 0.85 + 0.3 * (1.0 - exp((0.85 - g1) / 0.3)), mid = g < 1.0 ? 4.0 * g * (1.0 - g) : 0.0;
  vec2 lean = textureLod(u_lean, (vec2(p) / u_scale / 8.0 + 0.5) / vec2(textureSize(u_lean, 0)), 0.0).rg;
  float u = x * q, v = y * q, wv = lean.g;
  float kf = tile(u_fleck, u * u_way.x + v * u_way.y + u_seed.w, v * u_way.x - u * u_way.y + u_seed.z), ff = tile(u_teeth, u + u_seed.z, v + u_seed.w);
  float t = lean.r + (u_c0.w * kf + u_c1.y * ff) * (1.0 + 0.9 * mid);
  if (u_c0.x > 0.0) t += u_c0.x * streak(u * 0.2222 + u_seed.x, (v + wv * 1.5 - (u - 618.0) * u_place.w) * u_c0.y + u_plank.x) * (1.0 + 0.35 * mid);
  if (u_c0.z > 0.0) t += u_c0.z * streak(u * 0.31 + u_seed.z, (v + wv * 0.8 - (u - 618.0) * u_place.w) * 1.9 + u_plank.x * 3.0) * (1.0 + 0.6 * mid);
  if (u_c1.x > 0.0) t += u_c1.x * tile(u_felt, u * u_way.z + u_seed.x, v * u_way.z + u_seed.y);
  if (u_c1.w > 0.0) t += u_c1.w * tile(u_arcs, u * 0.5 + u_seed.y, v * 0.5 + u_seed.z);
  if (u_c1.z > 0.0) t += u_c1.z * streak(u * 0.05 + u_seed.w, length(vec2((u - u_plank.y) * u_plank.w, v - u_plank.z)) * 0.34 + u_seed.x * 5.0);
  float whole = g * de * (1.0 - un);
  g *= 1.0 - t;
  if (u_c2.x > 0.0) g *= 1.0 - u_way.w * u_c2.x * texelFetch(u_breaks, ivec2(int(u + u_seed.y * 2.0) & 1023, int(v + u_seed.x * 2.0) & 1023), 0).r * (0.8 + 0.4 * mid);
  if (u_c2.y > 0.0) g *= 1.0 - u_c2.y * (0.3 + 0.7 * u_way.w) * tile(u_pricks, u + u_seed.x, v + u_seed.z);
  if (u_rim.x != 0) {
    ivec2 J = P + ivec2(near(float(u_rim.x) * (1.0 + 0.45 * ff)), near(float(u_rim.y) * (1.0 + 0.45 * ff)));
    if ((off(J) ? g1 : load(J)) < g1 * 0.3) g *= 1.0 - 0.30 * clamp(0.35 + wv * 0.5, 0.0, 1.0) * (1.0 + 0.5 * kf);
    else {
      J = P - ivec2(u_rim.x >> 1, u_rim.y >> 1);
      if (!off(J) && load(J) < g1 * 0.3) g *= 1.07;
    }
  }
  o_ink = vec4(max(g, 0.0) * (1.0 - un * 0.74) * u_ink, whole);
}
"""

    /** The sheet itself, and the end of what it can take of ink. */
    val PAPER = HEAD + """
uniform sampler2D u_inks, u_over, u_under, u_tone, u_hairs, u_fleck, u_teeth, u_felt;
uniform vec3 u_sheet;
out vec4 o_page;
float tile(sampler2D t, float u, float v) { return texelFetch(t, ivec2(int(u) & 511, int(v) & 511), 0).r; }
void main() {
  ivec2 p = page(), c = local(p);
  float q = 3.0 / u_scale, u = float(p.x) * q, v = float(p.y) * q;
  vec2 tone = textureLod(u_tone, (vec2(p) / u_scale / 8.0 + 0.5) / vec2(textureSize(u_tone, 0)), 0.0).rg;
  float m = 1.0 + tone.r + 0.0085 * tile(u_teeth, u + 31.0, v + 7.0) + 0.0052 * tile(u_felt, u * 0.7 + 31.0, v * 0.7 + 7.0)
      + 0.0078 * tile(u_fleck, v * 0.7 + 5.0, u + 211.0) * clamp(1.0 + 14.0 * tone.g, 0.0, 2.0);
  float h = texelFetch(u_hairs, c, 0).r;
  m -= h * 0.075;
  vec4 d = texelFetch(u_inks, c, 0);
  vec3 D = d.rgb;
  float t = d.a, over = texelFetch(u_over, c, 0).r, un = texelFetch(u_under, c, 0).r, full = 1.07;
  if (over > 0.0 && un > 0.0) {
    float f = 1.0 + 0.30 * min(0.6, over) * min(1.0, un) / max(0.3, t) * 1.6;
    D *= f;
    t *= f;
    full += 0.11 * min(0.7, over) * un;
  }
  if (t > full) D *= (full + 0.215 * (1.0 - exp((full - t) / 0.215)) + 0.03 * (t - full)) / t;
  o_page = vec4(u_sheet * exp(-D) * vec3(m, m - h * 0.02 - tone.g * 0.12, m - h * 0.05 + tone.g * 0.75), 1.0);
}
"""
}
