package zone.disinfo.wx.print

/**
 * The living press as OpenGL ES 3 programs: the river's wood blocks printed with any inks, a whole picture in one draw.
 *
 * The blocks come ready cut (see [LiveWood]). When a cutting is laid on the press, [COVER], [GRAIN], [NUMBERS], [TONE],
 * [PAPER], [MAPS] and [FIGURES] turn its pictures into the textures that stay; none of them knows an ink. Every frame
 * [RAIN] draws the strokes of the rain if they moved, and [FRAME] prints: transparent inks over paper, the law of
 * [PressCpu] with the inks chosen last. What it is told comes from a [Forme].
 *
 * Places are in dp of a sheet of 412 x 892. Textures lie with their top row first; only [FRAME] turns the picture over.
 * [FRAME] uses 16 textures, as many as every OpenGL ES 3 chip has:
 * c0 sky, hills, water, spared light; c1 far bank, farm, meadow, sand; c2 slope, foot, reeds, all that stands in the way;
 * bW, iW loads and ink numbers of the place with its people, bR, iR of what is in front; gr grain and brush hairs;
 * pa the sheet; cd storm cloud, distance from the near bank, mist; sm smoke; rn rain; pal the inks; tS streaks;
 * fg where people stand; ca the cut clouds.
 */
internal object LiveShaders {
    const val VERTEX = """#version 300 es
void main() {
  vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1); gl_Position = vec4(c*2.-1., 0., 1.);
}
"""

    /**
     * Chance from whole numbers, the same on every chip, as in the press of the cities ([zone.disinfo.wx.city.press.PressPrograms.CHANCE]). Who asks
     * here often stands between two whole numbers (n * 1.7 + 9): 64ths are counted, so that what a chip rounds in its last bit changes nothing.
     * The web page of the river still asks a sine: its strokes and stars lie elsewhere, as many and as strong as these.
     */
    private const val CHANCE = """uint mz(uint x) {
  x ^= x >> 15; x *= 0x2C1B3C6Du; x ^= x >> 12; x *= 0x297A2D39u; return x^(x >> 15);
}
float h2(vec2 p) {
  ivec2 c = ivec2(floor(p*64.+.5)); return float(mz(uint(c.x)*0x9E3779B1u+uint(c.y)*0x85EBCA77u) >> 8)*5.9604644775390625e-8;
}
float h1(float n) {
  return h2(vec2(n, 0.));
}
"""

    private const val HEAD = """#version 300 es
precision highp float; precision highp int; precision highp sampler2D;
precision highp sampler2DArray;
// smooth step that may also fall
float ss(float a, float b, float x) {
  x = clamp((x-a)/(b-a), 0., 1.); return x*x*(3.-2.*x);
}
"""

    /** Tiles hold a noise of spread 1 as v / 8 + .5, or arcs, breaks and pricks as they are. plank() is one piece of wood. */
    private const val TILES = """uniform sampler2D tS, tK, tF, tQ, tB, tD, tG;
float un8(float v) {
  return (v-.50196)*8.;
}
float stk(float x, float v) {
  return un8(textureLod(tS, vec2((x+.5)/512., (floor(v)+.5)/4096.), 0.).r);
}
float til(sampler2D t, float u, float v) {
  return un8(textureLod(t, (vec2(floor(u), floor(v))+.5)/512., 0.).r);
}
uniform sampler2D tab;
uniform sampler2DArray lat;
// one plank: what it leaves of the load at p (dp). row: its line in tab, l: its slow unevenness
float plank(int row, vec2 p, float l, vec2 off, float mid) {
  vec4 n = texelFetch(tab, ivec2(0, row), 0), a = texelFetch(tab, ivec2(1, row), 0), b = texelFetch(tab, ivec2(2, row), 0),
    c = texelFetch(tab, ivec2(3, row), 0), d = texelFetch(tab, ivec2(4, row), 0);
  // n seeds ; a sd,cx,cy,flat ; b s,p,h,k ; c a(ngle),q,f,m ; d g,d,o,b ; e tan,qz,fleck,ws
  vec4 e = texelFetch(tab, ivec2(5, row), 0);
  vec4 L = textureLod(lat, vec3((p/8.+.5)/vec2(textureSize(lat, 0).xy)+off, l), 0.);
  float mo = l < .5 ? L.r*c.w+L.b : L.r, wv = L.g, u = p.x*3., v = p.y*3., ca = cos(c.x), sa = sin(c.x), x0 = n.y*3.+a.x;
  float kf = til(tK, u*ca+v*sa+n.w, v*ca-u*sa+n.z), ff = til(tF, u+n.z, v+n.w), t = mo+(b.w*kf+c.z*ff)*(1.+.9*mid);
  if (b.x > 0.) t += b.x*stk(u*.2222+n.x, (v+wv*1.5-(u-618.)*e.x)*b.y+x0)*(1.+.35*mid);
  if (b.z > 0.) t += b.z*stk(u*.31+n.z, (v+wv*.8-(u-618.)*e.x)*1.9+x0*3.)*(1.+.6*mid);
  if (c.y > 0.) t += c.y*til(tQ, u/e.y+n.x, v/e.y+n.y);
  if (d.w > 0.) t += d.w*til(tB, u*.5+n.y, v*.5+n.z);
  if (d.x > 0.) t += d.x*stk(u*.05+n.w, length(vec2((u-a.y*3.)*a.w*.9, v-a.z*3.))*.34+n.x*5.);
  float g = 1.-t;
  if (d.y > 0.) g *= 1.-e.z*d.y*textureLod(tD, (vec2(u+n.y*2., v+n.x*2.)+.5)/1024., 0.).r*(.8+.4*mid);
  if (d.z > 0.) g *= 1.-d.z*(.3+.7*e.z)*textureLod(tG, (vec2(u+n.x, v+n.z)+.5)/512., 0.).r;
  return max(g, 0.);
}
"""

    /** The flat blocks get their grain once: it lies on the block and goes where the block goes. */
    const val GRAIN = HEAD + TILES + """uniform sampler2D iL, iI, iT, iU;
uniform int front;
uniform ivec2 off;
uniform vec2 px;
out vec4 o;
float one(float g, int id, vec2 p) {
  if (g < .004 || id == 0) return g;
  float m = 0.;
  for (int i = 0; i < 4; i++) {
    vec2 d = vec2(float(i & 1)-.5, float(i >> 1)-.5)*.25;
    m += plank(id, p+d, 0., vec2(fract(float(id)*.377), fract(float(id)*.619)), g < 1. ? 4.*g*(1.-g) : 0.);
  }
  return g*m*.25;
}
void main() {
  ivec2 c = ivec2(gl_FragCoord.xy); vec2 p = (gl_FragCoord.xy+vec2(off))*px;
  vec4 l = texelFetch(iL, c, 0)*1.275, t = texelFetch(iT, c, 0)*1.275;
  ivec4 i = ivec4(texelFetch(iI, c, 0)*255.+.5), j = ivec4(texelFetch(iU, c, 0)*255.+.5);
  float th = front == 1 ? t.g : t.r; int tj = front == 1 ? j.g : j.r;
  o = vec4(l.r, one(l.g, i.g, p), one(l.b, i.b, p), one(th, tj, p))/1.275;
}
"""

    /** Which ink prints here, by its number. */
    const val NUMBERS = HEAD + """uniform sampler2D iI, iU;
uniform int front;
out vec4 o;
void main() {
  ivec2 c = ivec2(gl_FragCoord.xy); vec4 i = texelFetch(iI, c, 0), j = texelFetch(iU, c, 0);
  o = vec4(i.rgb, front == 1 ? j.g : j.r);
}
"""

    /** Where every wide region lies. Three targets. */
    const val COVER = HEAD + """uniform sampler2D iA, iB, iC, iD;
layout(location = 0) out vec4 a;
layout(location = 1) out vec4 b;
layout(location = 2) out vec4 c;
void main() {
  ivec2 p = ivec2(gl_FragCoord.xy);
  vec4 A = texelFetch(iA, p, 0), B = texelFetch(iB, p, 0), C = texelFetch(iC, p, 0), D = texelFetch(iD, p, 0);
  float k = 1.275; a = vec4(A.rgb*k, D.r*k); b = vec4(B.rgb*k, C.r*k); c = vec4(C.gb*k, D.gb*k);
}
"""

    /** The grain of the wide wipes: r, g what two planks leave of the load, b the streaks where a wipe ends, a its waver. */
    const val TONE = HEAD + TILES + """uniform sampler2D iA, iB, iC;
uniform vec2 px;
uniform vec4 rg[10];
uniform vec4 rh[10];
uniform vec4 rs[10];
out vec4 o;
float lk(vec2 p, float l) {
  return textureLod(lat, vec3((vec2((p.x+40.)/10., p.y/12.)+.5)/vec2(textureSize(lat, 0).xy), l), 0.).a;
}
void main() {
  ivec2 q = ivec2(gl_FragCoord.xy); vec2 P = gl_FragCoord.xy*px;
  vec3 A = texelFetch(iA, q, 0).rgb, B = texelFetch(iB, q, 0).rgb, C = texelFetch(iC, q, 0).rgb; float c[10];
  c[0] = A.r; c[1] = A.g; c[2] = B.r; c[3] = B.g; c[4] = B.b; c[5] = C.r; c[6] = A.b; c[7] = C.g; c[8] = C.b; c[9] = 0.;
  int k = 0; float m = 0.;
  for (int i = 0; i < 9; i++) if (c[i] > .01 && c[i] >= m-.03 && (i < 8 || P.y > 742.+4.*sin(P.x*.05))) {
    m = max(m, c[i]); k = i;
  }
  vec4 r = rg[k], h = rh[k], e = rs[k];
  // rows of plank a and b, layers a and b ; h: top of the block, hair pitch, streakiness, turn
  vec4 z = vec4(0.);
  for (int i = 0; i < 4; i++) {
    vec2 p = P+vec2(float(i & 1)-.5, float(i >> 1)-.5)*.25; z.r += plank(int(r.x), p, r.z, vec2(0.), .5);
    z.g += plank(int(r.y), p, r.w, vec2(0.), .5); vec4 n = texelFetch(tab, ivec2(0, int(e.x)), 0);
    float v0 = p.y-(p.x-e.w)*e.z, w = lk(vec2(p.x, v0-h.x), e.y), ku = p.x*3.+n.x, kv = v0*3.+n.z;
    z.b += clamp((stk(p.x/1.5+n.x, (v0+w*.35)*h.y+n.y*7.)*.80+.66*til(tK, ku, kv))*h.z+(1.-h.z)*.9*(til(tQ, p.x*3.+n.w, kv)*.8+til(tF, ku, kv)*.6), -1.9, 1.9);
    z.a += w;
  }
  z *= .25; o = vec4(z.r/1.6, z.g/1.6, z.b/4.+.5, z.a/12.+.5);
}
"""

    /** The sheet itself, with its hairs. */
    const val PAPER = HEAD + TILES + """uniform sampler2D iH;
uniform vec2 px;
out vec4 o;
void main() {
  vec2 P = gl_FragCoord.xy*px; vec4 z = vec4(0.);
  for (int i = 0; i < 4; i++) {
    vec2 p = P+vec2(float(i & 1)-.5, float(i >> 1)-.5)*.25; float u = p.x*3., v = p.y*3.;
    vec4 t = textureLod(lat, vec3((p/8.+.5)/vec2(textureSize(lat, 0).xy), 1.), 0.);
    z.r += 1.+t.r+.0085*til(tF, u+31., v+7.)+.0052*til(tQ, u*.7+31., v*.7+7.)+.0078*til(tK, v*.7+5., u+211.)*clamp(1.+14.*t.g, 0., 2.);
    z.g += t.g; z.b += t.b;
  }
  z *= .25; float h = textureLod(iH, P/vec2(412., 892.), 0.).r;
  o = vec4((z.r-h*.075-.8)*2.5, z.g*4.+.5, h, z.b);
}
"""

    /**
     * People and animals: their shape takes away what is behind it, then come their own lines and colours. Whole dots only.
     * q: place on the page and on their sheet; z: width (0: nobody, the place alone), mirrored, height, goes behind the farm.
     */
    const val FIGURES = HEAD + """uniform sampler2D a, b, fl, fi, fs;
uniform ivec4 q;
uniform ivec4 z;
layout(location = 0) out vec4 l;
layout(location = 1) out vec4 d;
layout(location = 2) out vec4 e;
void main() {
  ivec2 c = ivec2(gl_FragCoord.xy); l = texelFetch(a, c, 0); d = texelFetch(b, c, 0); e = vec4(0.);
  if (z.x == 0) return;
  ivec2 p = c-q.xy;
  if (z.y == 1) p.x = z.x-1-p.x;
  if (p.x < 0 || p.y < 0 || p.x >= z.x || p.y >= z.z) discard;
  if (z.w == 1) {
    float x = float(c.x), y = float(c.y);
    if (y < 1003. && x > (y < 973. ? 533.+(973.-y)*.872 : min(545., 533.+(y-973.)*1.7))) discard;
  }
  // somebody goes behind the farm
  p += q.zw; vec4 L = texelFetch(fl, p, 0), I = texelFetch(fi, p, 0);
  float s = min(1., texelFetch(fs, p, 0).r*1.275);
  if (s <= 0. && L.r <= 0.) discard;
  l *= 1.-s;
  if (L.r > l.r) {
    l.r = L.r; d.r = I.r;
  }
  if (L.g > l.g) {
    l.g = L.g; d.g = I.g;
  }
  if (L.b > l.b) {
    l.b = L.b; d.b = I.b;
  }
  e = vec4(s);
}
"""

    /** One small map: r, g the storm cloud, b the distance from the near bank, a the mist. */
    const val MAPS = HEAD + """uniform sampler2D a, b;
out vec4 o;
void main() {
  ivec2 c = ivec2(gl_FragCoord.xy); o = vec4(texelFetch(a, c, 0).rg, texelFetch(b, c, 0).rg);
}
"""

    /** The picture. */
    const val FRAME = HEAD + """uniform vec4 fit;
uniform float fith;
uniform sampler2D c0, c1, c2, bW, iW, bR, iR, gr, pa, cd, sm, rn, pal, tS, fg, ca;
uniform vec2 size, px;
uniform vec3 paper, tint;
uniform vec4 sunp, moonp, sky2, wnd, smk, misc, misc2, curt, mst[3], glt, bars[8], bars2[8];
uniform int nb, nc;
uniform vec4 cw[3], cv[3], hill, nearw, foot;
uniform vec4 nk[10];
uniform int slope;
out vec4 o;
const int WIPES = 4;
vec4 T(int x, int y) {
  return texelFetch(pal, ivec2(x, y), 0);
}
float un8b(float v) {
  return (v-.50196)*8.;
}
""" + CHANCE + """float vn(float x) {
  float i = floor(x), f = fract(x); f = f*f*(3.-2.*f); return mix(h1(i), h1(i+1.), f);
}
vec3 D = vec3(0.), N = vec3(0.); float dT = 0.; const vec3 LP = vec3(.30, .55, .15);
// a pull: its load at height v
float gd(vec4 b, float s, float v) {
  float u = clamp((v-b.y)/(b.z-b.y), 0., 1.); return b.x+(s-b.x)*pow(1.-u*u*(3.-2.*u), b.w);
}
void lay(vec3 K, float g) {
  if (g > 0.) {
    D += K*g; dT += dot(K, LP)*g;
  }
}
// the sheet fills up by what was put on, not by what the grain left: so the grain is still seen in the darkest tone
void layg(vec3 K, float g, float m) {
  if (g > 0.) {
    D += K*g*m; dT += dot(K, LP)*g;
  }
}
float pull(int r, int k, vec2 p, vec4 g, float ws, out vec3 K) {
  int x = k*3; vec4 a = T(x, WIPES+r); K = a.rgb;
  if (a.a == 0.) return 0.;
  vec4 b = T(x+1, WIPES+r), c = T(x+2, WIPES+r);
  float v = p.y-(p.x-c.w)*c.x, sg = sign(a.a), s = abs(a.a), top = max(s, abs(b.x)); b.x *= sg;
  float s0 = gd(b, s, v), G = abs(gd(b, s, v+4.)-gd(b, s, v-4.))/8., V = v+min(1., .0125/max(G, 1e-5))*g.a*.6;
  if (G > .0004) V += ss(.004, .09, s0/top)*min(6., .036*clamp(top/.6, .4, 1.)*(.25+.75*ws)/G)*g.b;
  float f = gd(b, s, V), tk = .34*clamp(top/.7, .3, 1.), th = 1.-f/tk;
  if (th > 0. && G > .0006) {
    f *= 1.+th*(.42*g.b-.06)*ws;
    if (f < .03) f *= max(0., f)/.03;
  }
  if (c.y != c.z) f *= ss(c.y, c.z, v);
  return max(f, 0.)*sg;
}
float press(float v) {
  return v < .85 ? v : .85+.3*(1.-exp((.85-v)/.3));
}
// one region of the ground with all its pulls. ca: share of the second pull, fb: of all but the last, fn: of the last
void region(vec2 p, vec4 G, int rr, float a, float ca, float fb, float fn, int tk) {
  if (a <= .003) return;
  vec3 K;
  for (int k = 0; k <= tk; k++) {
    float v = pull(rr, k, p, G, nk[rr].x, K);
    if (v == 0.) continue;
    v = (v > 0. ? press(v) : v)*a*(k == tk ? fn : k == 1 ? ca*fb : fb);
    float g = (k & 1) == 0 && !(rr == 8 && slope == 1) || rr == 6 && k != 1 ? G.r : G.g;
    dT += dot(K, LP)*v; D += K*v*g;
    if (k == tk) N += K*v*g;
  }
}
// a disc cut with a knife
float disc(vec2 p, vec3 c) {
  vec2 d = p-c.xy; float a = atan(d.y, d.x), r = c.z*(1.+.018*(vn(a*1.9+7.)-.5)+.012*(vn(a*4.7+3.)-.5));
  return clamp((r-length(d))/px.x+.5, 0., 1.);
}
// light on the water: level cuts under the light, crowded far off, open and wide near us
float path(vec2 p, float x, float w, float st) {
  float y = p.y-436.;
  if (y < 0.) return 0.;
  const float g = .021;
  float n = floor(log(1.+y*g/1.9)/log(1.+g)), y0 = 1.9*(pow(1.+g, n)-1.)/g, H = 1.9+y0*g, f = (y-y0)/H;
  float h = h1(n+.5), h3 = h1(n*1.7+9.), k = floor(h1(n*3.1+st)*3.)-1.;
  float W = w*(.45+1.15*h*h)*(1.+y*.009), c = x+(h3-.5)*w*1.15*(1.+y*.007)+k*1.3, z = (p.x-c)/W, sk = (h1(n*2.3+4.)-.5)*.9,
    u = abs(z-sk*(1.-min(1., z*z)));
  // a cut is a wedge with two points and a flat under side, never a lens ; some are broken once
  float th = (.24+.30*h)*pow(max(0., 1.-u), .62)*(.86+.28*vn(p.x*.35+n*7.))*step(.12, h1(n*5.3+2.)), gp = abs(z-(h1(n*4.1+1.)-.5)*1.3);
  th *= ss(.0, .10, gp-.07*step(.45, h1(n*6.7)));
  return ss(0., px.y*1.2/H, min(th*.62-(f-.5), th*1.25-(.5-f)));
}
// cloud that comes in from the sides: level sheets, cut hard below with long facets, one flat tone, wiped off above,
// broken where they run out. bars: side, y, reach, height ; bars2: share, drift, number. x: the cloud, y: the light
// along its cut edge
float ln1(float x) {
  float i = floor(x), f = fract(x); return mix(h1(i), h1(i+1.), f);
}
vec2 cloudbars(vec2 p, float str) {
  vec2 o = vec2(0.);
  for (int i = 0; i < nb; i++) {
    vec4 b = bars[i], c = bars2[i];
    if (p.y > b.y+16. || p.y < b.y-b.w*1.3-16.) continue;
    float n = c.z, q = (b.x < 0. ? p.x : 412.-p.x)+c.y*b.x, e = 1.-q/b.z;
    if (e <= 0.) continue;
    e = min(e, 1.);
    float edge = b.y+(vn(p.x*.0075+n*3.7+20.)-.5)*11.+(ln1(p.x*.031+n*1.9+9.)-.5)*3.4+(ln1(p.x*.11+n*2.7)-.5)*1.1+(1.-e)*(mod(n, 2.) > .5 ? -7. : 4.);
    float h = b.w*(.22+.78*pow(e, .55))*(.72+.56*ln1(p.x*.019+n*5.1+3.)), d = (edge-p.y)/max(h, .1), k = d*(1.+.13*str);
    float body = clamp((edge-p.y)/px.y*.5+.5, 0., 1.)*(1.-ss(.24, 1., k))*(.80+.20*ss(.5, 0., k)), end = ss(0., .10, e+.035*str*(1.-e)-.02);
    float a = body*end*c.x*(1.+.06*str); o = max(o, vec2(a, ss(2.3, 1.2, edge-p.y+.35*str)*min(1., a*1.2)));
  }
  return min(o, 1.);
}
// the cut clouds: x the cut edge, sharp on any screen ; y the black block ; z the grey one. cw: x,y
// off the drawn place, first row on the sheet, first height ; cv: strength, height, hangs from the top, light along
// the cut foot
// the masses are not cut but wiped: their hem is a field in the wood, the comb of the plank tears it
vec4 cutcloud(int i, vec2 p, float st) {
  vec4 w = cw[i], c = cv[i]; vec2 q = p-w.xy; float v = q.y-w.w;
  if (c.z > .5) {
    v = max(v, .6);
    if (v > c.y-.6) return vec4(0.);
    vec3 t = textureLod(ca, vec2(clamp(q.x+206., 1., 823.)/824., (w.z*2.+v)/float(textureSize(ca, 0).y)), 0.).rgb;
    float a = ss(.02, .98, t.r+st*.14*4.*t.r*(1.-t.r)); return vec4(a, a*t.g*(1.+st*.035), a*t.b, 0.);
  }
  if (v < .25 || v > c.y-.25) return vec4(0.);
  vec3 t = textureLod(ca, vec2(clamp(q.x, .5, 411.5)/412., (w.z+v)/float(textureSize(ca, 0).y/2)), 0.).rgb;
  float d = (t.r-.5)*12., a = clamp(d/px.x+.5, 0., 1.);
  if (a <= 0.) return vec4(0.);
  float e = 0.;
  if (c.w > 0.) {
    float u = textureLod(ca, vec2(clamp(q.x, .5, 411.5)/412., (w.z+min(v+2.6, c.y-.3))/float(textureSize(ca, 0).y/2)), 0.).r;
    float W = 1.75*ss(.16, .62, vn(p.x*.038+float(i)*9.+3.))*(.75+.5*vn(p.x*.17+float(i)*5.));
    e = a*(1.-ss(.2, 1.5, (u-.5)*12.))*clamp((W-d)/px.x+.5, 0., 1.)*step(.08, W);
  }
  return vec4(a, a*t.g, a*t.b, e);
}
// fit: the page may ask for more sky over the hills (fit.x dp) and for another foot (from fit.y on the sheet is read
// from fit.z, fit.w dp for one). fith = height of the canvas in dp
void main() {
  vec2 uv = vec2(gl_FragCoord.x, size.y-gl_FragCoord.y)/size;
  {
    float y = uv.y*fith, c = fit.x < 0. ? y-fit.x : y < 60. ? y : y < 150.+fit.x ? 60.+(y-60.)*90./(90.+fit.x) : y-fit.x;
    if (y > fit.y+(fit.z > 740. ? (vn(uv.x*31.)-.5)*5.+(vn(uv.x*137.)-.5)*3. : 0.)) c = fit.z+(y-fit.y)*fit.w;
    uv.y = clamp(c/892., 0., .9999);
  }
  vec2 p = uv*vec2(412., 892.);
  // when the picture itself changes, the new one comes in behind the rain front: a slanted ragged edge, never a fade
  if (curt.x != 0.) {
    float e = p.x+(p.y-446.)*curt.z*-1.+(vn(p.y*.035)-.5)*46.+(vn(p.y*.21)-.5)*14., z = mix(-330., 760., curt.y);
    if ((curt.x > 0.) == (e > z)) discard;
  }
  float hv = 0., ft = foot.x > 0. ? ss(foot.x-6., foot.x+6., p.y+(vn(p.x*.09)-.5)*16.) : 0.;
  vec4 G = texture(gr, uv), C0 = texture(c0, uv), C1 = texture(c1, uv), C2 = texture(c2, uv), PA = texture(pa, uv);
  G = vec4(G.rg*1.6, (G.b-.5)*4., (G.a-.5)*12.);
  if (hill.x != 0. && C0.g+C0.r > .001 && p.y < 436.) {
    float e = p.x+(436.-p.y)*hill.z+(vn(p.y*.05)-.5)*40.+(vn(p.y*.31)-.5)*12.,
      b = hill.x > 0. ? ss(hill.y+26., hill.y, e) : ss(hill.y, hill.y+26., e);
    hv = b*(1.-C2.a); C0.r += C0.g*b*(1.-C1.r)*ss(434., 408., p.y+(vn(p.y*.6)-.5)*5.+(vn(p.x*.02)-.5)*9.);
    C0.g *= 1.-b;
  }
  // ---- the front leans: by the height over its root, in steps
  float st = wnd.y, gu = vn(p.x*.018-st*.55+3.)+.4*vn(p.x*.021-st*.9+p.y*.004), q = gu*wnd.w, lean;
  if (slope == 1) {
    float w = 1.-ss(690., 800., p.y+(p.x-206.)*.12); lean = wnd.x*q*w*(1.+.5*sin(p.y*.09+p.x*.05));
  } else {
    float h = max(0., 772.-p.y)/400.; lean = (wnd.z+wnd.x*q)*h*(.25+.75*h);
  }
  vec2 ur = uv-vec2(lean/412., 0.); vec4 R = texture(bR, ur)*1.275, IR = texture(iR, ur)*255.;
  float sil = lean == 0. ? C2.b : texture(c2, ur).b;
  if (slope == 1) C2.xy = mix(C2.xy, texture(c2, ur).xy, 1.-ss(690., 800., p.y));
  if (slope == 0) {
    float w = C2.x*ss(796., 803., p.y+G.b*2.); C2.y += w; C2.x -= w;
  }
  vec4 W = texture(bW, uv)*1.275, IW = texture(iW, uv)*255.;
  if (hv > 0. && p.y < 440.) {
    if (int(IW.r+.5) == int(hill.w)) W.r *= 1.-hv;
    if (int(IW.g+.5) == int(nearw.w)) W.g *= 1.-hv;
  }
  // ---- the water: the cuts of the current and the pale combs step sideways
  float row = floor(p.y*.45), mv = misc.x*(floor(h1(row+floor(st*.5))*3.)-1.)*1.1; int kid = int(IW.r+.5);
  float ck = misc2.x;
  if (mv != 0. && C0.b > .2) {
    vec2 um = uv-vec2(mv/412., 0.);
    if (kid == int(ck) && ck > 0.) {
      W.r = 0.;
    }
    vec4 a = texture(bW, um)*1.275, b = texture(iW, um)*255.;
    if (int(b.r+.5) == int(ck) && a.r > W.r) {
      W.r = a.r; kid = int(ck);
    }
    if (C2.x+C2.y < .02 && slope == 0) C0.a = texture(c0, um).a;
  }
  vec4 FG = texture(fg, uv); float solid = max(C2.a, FG.r);
  // ---- smoke, one of four cuts
  vec4 S = vec4(0.);
  if (smk.w >= 0.) {
    vec2 b = (p*2.-vec2(596., 770.))/vec2(228., 150.);
    if (b.x > 0. && b.y > 0. && b.x < 1. && b.y < 1.) S = texture(sm, (b+vec2(smk.z, smk.w))/4.)*1.275;
    float q = smk.y > .5 ? b.x : 1.-b.y, e = smk.x*1.12+.05*sin(b.x*31.+b.y*23.);
    if (q > e) S = vec4(0.);
  }
  if (slope == 1 && int(IR.r+.5) == int(foot.y)) R.r *= ft*(1.-.5*ss(806., 872., p.y));
  float back = (1.-sil)*(1.-S.r)*(1.-FG.r);
  // what is left of the world behind reeds and smoke
  float str = un8b(textureLod(tS, vec2((p.x*.6667+.5)/512., (floor(p.y*2.4)+.5)/4096.), 0.).r);
  // ---- sky and everything that hangs in it
  float sky = C0.r*back, sd = 0., md = 0., wa = C0.b*back; vec4 kp = T(kid, 0);
  float key = W.r*(1.-sil)*(1.-S.r)*min(kp.a, 1.2); int kr = int(IR.r+.5);
  float kf = R.r*min(T(kr, 0).a, 1.2); bool fr = kf >= key; vec4 kI = fr ? T(kr, 0) : kp; float un = max(key, kf);
  if (S.g > un) {
    un = S.g; kI = T(63, 2);
  }
  float kl = un; float bare = 0.;
  if (sky > .003) {
    vec2 cb = nb > 0 ? cloudbars(p, str) : vec2(0.); vec4 cq[3];
    float ko = 0., mc = 0., ov = min(1., cb.x*sky2.w*1.3);
    for (int i = 0; i < nc; i++) {
      cq[i] = cutcloud(i, p, G.b);
      if (cv[i].z > .5) {
        cq[i].x *= cv[i].x; cq[i].yz *= 1.-mc; mc = max(mc, cq[i].x);
      }
      float cs = cq[i].x*(cv[i].z > .5 ? 1. : min(1., cv[i].x*1.6)); ov = max(ov, cs); ko = max(ko, cs);
    }
    if (sunp.z > 0.) sd = disc(p, sunp.xyz)*sky*sunp.w*(1.-ov);
    if (moonp.z > 0.) {
      float d = disc(p, moonp.xyz);
      if (d > 0.) {
        vec2 e = (p-moonp.xy)/moonp.z; float ph = moonp.w, x = sqrt(max(0., 1.-e.y*e.y));
        float lit = ph < .5 ? e.x-x*(1.-4.*ph) : -(e.x-x*(4.*ph-3.));
        d *= ph > .98 && ph < 1.02 ? 1. : clamp(.5+lit*moonp.z/px.x, 0., 1.);
      }
      md = d*sky*glt.w*(1.-ov);
    }
    if (sky2.x > 0.) {
      vec2 c = p/vec2(31., 27.), i = floor(c); float a = h2(i), b = h2(i+7.3), e = h2(i+3.7), z = h2(i+11.1);
      if (z < sky2.x*1.05*ss(.38, .74, vn(i.x*.33+i.y*.57+2.7)*.6+vn(i.x*.21-i.y*.44+31.)*.4)*ss(372., 230., p.y)
        *(moonp.z > 0. ? ss(46., 150., length(p-moonp.xy)) : 1.)*(p.y < 206. && p.x < 330. ? .45 : 1.)) {
        vec2 d = (fract(c)-.12-vec2(a, b)*.76)*vec2(31., 27.); float r = .48+.80*e*e*e;
        bare = (1.-ov)*clamp((r-max(abs(d.x)*.86+abs(d.y)*.5, abs(d.y)*.9))/px.x+.5, 0., 1.)*sky;
      }
    }
    bare = max(bare, md); float hs = 1.-max(bare, sd); vec3 K; float m; m = pull(0, 0, p, G, nk[0].x, K);
    layg(K, press(m)*sky*hs, G.r); m = pull(0, 1, p, G, nk[0].x, K); layg(K, press(m)*sky*hs*(1.-ko), G.g);
    m = pull(0, 2, p, G, nk[0].x, K); layg(K, press(m)*sky*hs*(1.-ko), G.r); m = pull(0, 3, p, G, nk[0].x, K);
    layg(K, press(m)*sky*hs*(1.-ko), G.g); lay(T(60, 2).rgb, PA.a*T(60, 2).a*sky);
    if (sunp.z > 0.) lay(T(58, 2).rgb, sd*(.94+.06*G.r));
    if (moonp.z > 0.) lay(T(59, 2).rgb, md);
    if (sky2.y > 0.) {
      vec2 cu = vec2(uv.x, uv.y-sky2.z/892.); cu.y = abs(cu.y);
      vec4 c = texture(cd, cu)*1.275*step(cu.y, .462); float cw = sky*hs*sky2.y*(1.-mc);
      layg(T(56, 2).rgb, press(c.r)*cw, G.r); layg(T(57, 2).rgb, press(c.g)*cw, G.g);
    }
    if (nb > 0) {
      vec2 b = cb*sky*hs; layg(T(50, 2).rgb, b.x*sky2.w, G.r); float l = b.y*T(49, 2).a;
      if (l > 0.) {
        D *= 1.-.75*l; dT *= 1.-.75*l; lay(T(49, 2).rgb, l);
      }
    }
    for (int i = 0; i < nc; i++) {
      vec4 c = cq[i];
      if (c.x <= 0.) continue;
      float b = sky*hs*cv[i].x; vec4 a = T(i*3, 3), k = T(i*3+1, 3), l = T(i*3+2, 3);
      layg(a.rgb, press(c.z*a.a)*b, G.r); layg(k.rgb, press(c.y*k.a)*b, G.g); float e = c.w*l.a*sky*hs;
      if (e > 0.) {
        D *= 1.-.8*e; dT *= 1.-.8*e; lay(l.rgb, e);
      }
    }
  }
  // ---- the ground, region by region
  float gl = 0., gm = 0., lw = 0.;
  if (wa > .003) {
    if (glt.x > 0.) gl = glt.x*path(p, sunp.x, sunp.z*1.0, floor(st*.5));
    if (glt.y > 0.) gm = glt.y*path(p, moonp.x, moonp.z*.85, floor(st*.5)+4.);
    float y = p.y-508.;
    if (misc.w > 0. && y > 0. && y < 54.) {
      float n = floor(y/2.6), f = fract(y/2.6), h = h1(n+20.),
        u = abs(p.x-315.-(h-.5)*5.-(floor(h1(n*3.+floor(st*.5))*3.)-1.)*misc.x)/(2.+4.5*h1(n+41.));
      lw = misc2.z*ss(0., .2, (.30-.10*y/54.)*sqrt(max(0., 1.-u*u))-abs(f-.5))*step(.15, h1(n*2.3))*(1.-y/70.);
    }
    gl *= 1.-solid; gm *= 1.-solid; lw *= 1.-solid;
  }
  float gb = 1.-max(max(gl, gm), lw);
  if (!fr && kid == int(ck) && S.g <= .0) {
    un *= gb; kl *= gb;
  }
  float spare = C0.a*step(.5, 1.-C0.b)*back, cg = C0.a*float(1-slope), sb = slope == 1 ? 1. : back, un2 = (1.-C2.r)*(1.-C2.g),
    lb = slope == 1 ? min(1., C0.a*1.05)*step(720., p.y)*ft : 0.;
  float gap0 = 1.-min(1., (C0.r+C0.g+C0.b+C1.r+C1.g+C1.b+C1.a+C2.r+C2.g)*1.06), far0 = gap0*step(p.y, 434.)*(1.-solid);
  float hf = ss(406., 428., p.y+str*1.8);
  region(p, G, 1, C0.g*back, 1., 1., (1.-C1.r)*(1.-hf), 1);
  {
    float a = max(min(1., C0.g*1.22)*back*(1.-C1.r), far0)*hf;
    if (a > .003) {
      vec3 K; float v = pull(2, 2, p, G, .6, K)*a;
      if (v != 0.) {
        layg(K, v, G.r); N += K*v;
      }
    }
  }
  // the foot of the hills goes over into the tone of the plain, no edge between them
  region(p, G, 2, C1.r*back, 1., 1., 1., 2);
  region(p, G, 3, C1.g*back, 1., 1., 1., 2);
  region(p, G, 4, C1.b*back, 1., 1., 1., 2);
  region(p, G, 5, C1.a*back, 1., 1., un2, 2);
  region(p, G, 6, wa*gb, 1., 1.-cg, 1.-.4*cg, 3);
  region(p, G, 7, C2.r*sb, 1.-spare, 1., 1., 2);
  region(p, G, 9, (slope == 1 ? max(C2.r, sil) : 0.), 1., 1., 1., 1);
  region(p, G, 8, C2.g*(slope == 1 ? 1.-lb*foot.z : 1.-sil), 1.-(slope == 1 ? 0. : spare), 1., (slope == 1 ? 0. : 1.-C2.r), 4);
  if (nearw.x > 0. && wa > .003 && p.y > 520.) {
    float d = texture(cd, uv).b*64., t = clamp((d+G.b*1.3)/nearw.z, 0., 1.),
      v = (nearw.y+(nearw.x-nearw.y)*pow(1.-t*t*(3.-2.*t), 1.3))*wa*gb*ss(520., 560., p.y);
    layg(T(48, 3).rgb, press(v), G.r);
  }
  if (wa > .003) {
    lay(T(47, 2).rgb, gl*wa); lay(T(46, 2).rgb, gm*wa); lay(T(55, 2).rgb, lw*wa);
  }
  // ---- flat blocks
  float bw = (1.-sil)*(1.-S.r), lm = 0., dkx = 0., ln = 0.;
  for (int i = 1; i < 4; i++) {
    float g = W[i];
    if (g > .004) {
      int id = int(IW[i]+.5); vec4 k = T(id, 0);
      if (id == int(T(0, 1).x) || id == int(T(0, 1).y) || id == int(T(0, 1).z)) lm = max(lm, min(g*1.1, 1.)*bw);
      if (id == int(T(0, 1).w) && id > 0) ln = max(ln, min(g*1.1, 1.)*bw);
      lay(k.rgb, g*k.a*bw);
    }
    g = R[i];
    if (g > .004) {
      vec4 k = T(int(IR[i]+.5), 0); lay(k.rgb, g*k.a);
    }
  }
  if (S.b > .004) lay(T(61, 2).rgb, S.b*T(61, 2).a*(1.-sil));
  // the dark of the hour lies over the things too: walls, boat and reeds are no paper at night
  {
    float gap = gap0*step(434., p.y)*back; vec3 K; float v = pull(10, 0, p, G, .6, K);
    if (v != 0.) {
      float wy = step(133., p.x)*step(p.x, mix(150., 198., step(547., p.y)))*ss(535.5, 537., p.y)*(1.-ss(594., 598., p.y));
      dkx = misc2.y*(1.-wy)*min(1., v)*max(solid*bw, slope == 0 ? sil : 0.);
      v *= (1.-ln)*(1.-.42*wy)*clamp(max(gap, max(max(solid*bw, slope == 0 ? sil : 0.), S.r*.42*(1.-sil))), 0., 1.)*(1.-lm*misc.w);
      layg(K, v, G.r); N += K*v;
    }
  }
  // the moon on ridge, rail, gunwale and blade: a sliver the knife left, just inside the line
  if (misc2.w > .02) {
    vec2 a = vec2(sign(moonp.x-p.x)*.45/412., -1./892.);
    float up = solid*(1.-texture(c2, uv+a*2.1).a)*texture(c2, uv+a*.95).a*bw;
    up *= .55*misc2.w*step(.33, vn(p.x*.16+p.y*.11));
    if (up > 0.) {
      D *= 1.-.8*up; N *= 1.-.8*up; dT *= 1.-.8*up; un *= 1.-.6*up; kl *= 1.-.6*up;
    }
  }
  // ---- mist: paper left uninked. its body is a field of level tongues: a says how much of it lies
  // there, so it rises, tears and goes by its own shape. cut below, wiped above
  float F = 0.;
  if (p.y > 330. && p.y < 668. && mst[0].z+mst[1].z+mst[2].x > 0.) {
    float A = mix(max(0., mst[2].x-.4)/.6*ss(424., 440., p.y), mst[2].x, ss(447., 455., p.y));
    for (int i = 0; i < 2; i++) {
      vec4 m = mst[i];
      if (m.z > 0.) A = max(A, m.z*ss(1.5, .55, abs(p.y-m.x)/m.y));
    }
    float t0 = texture(cd, uv).a, z = t0-(1.-A)*.98-.005-(1.-ss(0., .15, A))*.19*vn(p.y*.30+vn(p.x*.021)*1.7);
    F = A < .004 ? 0. : ss(0., .36, z+G.b*.030*ss(0., .08, t0));
  }
  F *= (1.-S.r)*(1.-solid*(1.-.62*ss(505., 536., p.y+str*.6)*step(p.x, 276.)));
  F *= 1.-FG.r*ss(598., 604., p.y);
  if (F > .004) {
    F *= (1.-sil)*(1.-min(1., 1.1*max(max(C2.r, C2.g), p.y > 590. ? C1.a : 0.))); vec4 m = T(48, 2); D *= 1.-F;
    N *= 1.-F; dT *= 1.-F; lay(m.rgb, F*m.a); float kk = 1.-.80*ss(.15, .95, F); un *= kk; kl *= kk;
  }
  // ---- the lamp: bare paper with one warm ink, and its light on the ground before the door. by day the same block
  // is black
  {
    float a = max(lm*misc.w, ln); vec4 l = T(55, 2); D *= 1.-a; dT *= 1.-a; lay(l.rgb, a); un *= 1.-.9*a;
    kl *= 1.-.9*a;
    if (slope == 0 && misc.w < .98) lay(T(57, 2).rgb, lm*(1.-misc.w)*.9);
    if (misc.w > .05 && wa < .5) {
      vec2 e = p-vec2(315., 500.);
      float w = 6.5+1.15*e.y, x = (e.x+.35*e.y)/w,
        g = .72*misc.w*step(0., e.y)*ss(1., .93, abs(x)+.05*str)*ss(9.5, 5., e.y+str)*(1.-sil)*(1.-lm)*(1.-min(1., wa*1.5));
      D *= 1.-g; dT *= 1.-g; lay(l.rgb, g);
    }
  }
  // ---- rain far off lies behind the things, the near strokes in front of all. some strokes are ink, some are paper
  float pr = 0.;
  if (misc.z > 0.) {
    vec4 r = texture(rn, uv); float a = max(r.r*(1.-max(solid, sil))*.84, r.g);
    pr = max(r.b*(1.-max(solid, sil))*.84, r.a);
    if (a > un) {
      un = a; kI = T(62, 2); kl = a;
    }
  }
  // ---- the key lies over all: black hides the colour under it
  un = min(1., un); float U = dT; vec3 Dk = D*(un > .97 ? 0. : 1.-.74*un); float t = dT*(1.-un);
  if (pr > 0.) {
    Dk *= 1.-.78*pr; t *= 1.-.78*pr; kl *= 1.-.78*pr; U *= 1.-pr;
  }
  float w = un < 1. ? 1.+.20*(1.-un) : 1.; Dk += kI.rgb*kl*vec3(2.-w, 1., w)+N*un*.55; t += dot(kI.rgb, LP)*kl;
  if (U > 0. && un > 0.) {
    float f = 1.+.30*min(.6, U)*un/max(.3, t)*1.6; Dk *= f; t *= f;
  }
  float k0 = misc.y+.62*dkx+(U > 0. ? .11*min(.7, U)*un : 0.);
  if (t > k0) Dk *= (k0+.215*(1.-exp((k0-t)/.215))+.03*(t-k0))/t;
  // a sheet takes only so much ink
  float mm = PA.r/2.5+.8, wm = (PA.g-.5)/4., hr = PA.b;
  o = vec4(paper*tint*exp(-Dk)*vec3(mm, mm-hr*.02-wm*.12, mm-hr*.05+wm*.75), 1.);
}
"""

    /** Rain: every stroke is a ruled cut with long facets, a point where it starts, blunt where it stops. */
    const val RAIN = """#version 300 es
precision highp float;
precision highp int;
layout(location = 0) in vec4 a;
layout(location = 1) in vec4 b;
uniform vec4 u;
uniform float u2, u3;
uniform vec2 v;
out vec4 k;
out vec2 dw;
""" + CHANCE + """void main() {
  int s = gl_VertexID >> 1;
  float e = float(gl_VertexID & 1)*2.-1., f0 = float(s)/9., f = f0 < .35 ? f0*f0*.9 : mix(.110, 1., (f0-.35)/.65), id = b.w, P = 560.,
    two = float(gl_InstanceID & 1)*P;
  float sl = u.y*(46.+30.*h1(id+3.)), y0 = a.z, y1 = a.w, d = mod(sl+(u.y > 0. ? h1(id*1.71+2.)*P : 0.), P)-two, lo = max(y0+d, a.z-30.),
    hi = min(y1+d, max(a.w, 760.));
  float vis = step(b.z, u.z)*step(u3, a.x+u.x*a.y*(352.-470.)+(h1(id*2.3+1.)-.5)*22.);
  if (two > 0. && u.y == 0.) vis = 0.;
  if (hi-lo < 8.) vis = 0.;
  float jx = u.y > 0. ? (h1(id+floor(u.y)*7.)-.5)*9. : 0., y = mix(lo, hi, f), t = u.x*a.y, x = a.x+jx+t*(y-470.), len = (hi-lo)*sqrt(1.+t*t),
    q = f*len;
  float w = b.x*.5*min(1., min(.16+q/34., max(.10, (len-q)/min(abs(b.y), len))))*(.86+.26*h1(id*3.+float(s)))*u.w;
  vec2 n = normalize(vec2(1., -t)); w = max(w, .05); float hw = w+1.2/v.x; dw = vec2(e*hw, w)*v.x;
  vec2 z = vec2(x, y)+n*e*hw;
  gl_Position = vis > 0. ? vec4(z.x/412.*2.-1., z.y/892.*2.-1., 0., 1.) : vec4(2., 2., 0., 1.);
  float wh = step(fract(id*.7548+.31), u2); k = vec4(b.y > 0. ? 0. : 1., b.y > 0. ? 1. : 0., 0., 0.);
  if (wh > .5) k = vec4(0., 0., k.x, k.y);
}
"""

    const val RAIN_INK = """#version 300 es
precision highp float;
in vec4 k;
in vec2 dw;
out vec4 o;
void main() {
  o = k*clamp(min(dw.x+.5, dw.y)-max(dw.x-.5, -dw.y), 0., 1.);
}
"""
}
