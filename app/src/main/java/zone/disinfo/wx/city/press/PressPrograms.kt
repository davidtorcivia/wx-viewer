package zone.disinfo.wx.city.press

/**
 * The city press as OpenGL ES 3 programs: any city of the kit, its flats laid once for a page and then a whole picture in one draw. The
 * formulas are those of the kit's web press (`press.src.js`), number for number, and so are the names; scripts/cities/proof.js holds
 * the prints of both against each other. What differs is only how the wood lies on the chip: one byte a dot, and every plane cut to
 * what holds anything. So [CUT] reads a plane by the place of its cut.
 *
 * In every laid sheet row 0 is the top of the picture; only [FRAME] turns it over. No program reads more than 16 textures, as many as
 * every OpenGL ES 3 chip has. Numbers of inks are read from the nearest dot and never blended. All is `highp`.
 */
internal object PressPrograms {
    /** The whole sheet, or as much of it as the scissors leave. */
    const val WHOLE = """#version 300 es
void main() {
  vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1); gl_Position = vec4(c*2.-1., 0., 1.);
}
"""

    /** A flat is put on the sheet: box in units -> the glass. */
    const val FLAT = """#version 300 es
precision highp float;
uniform vec4 box, cam;
uniform vec2 dv, size;
out vec2 uv;
void main() {
  vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1); uv = c;
  vec2 p = (mix(box.xy, box.zw, c)+dv-cam.xy)*cam.z; gl_Position = vec4(p/size*2.-1., 0., 1.);
}
"""

    const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
float ss(float a, float b, float x) {
  x = clamp((x-a)/(b-a), 0., 1.);
  return x*x*(3.-2.*x);
}
"""

    /** One plane at the place uv of its whole sheet; at: x, y, width, height of its cut in dots. Its outermost dots are nought where the sheet goes on. */
    private const val CUT = """uniform vec2 sheet;
float R(sampler2D t, vec4 at) {
  return texture(t, (uv*sheet-at.xy)/at.zw).r;
}
int N(sampler2D t, vec4 at) {
  return min(63, int(texture(t, (uv*sheet-at.xy)/at.zw).r*255.+.5));
}
"""

    /** The loads of a flat, already weighed by its mask, over those that lie there: blending ONE, ONE_MINUS_SRC_ALPHA. */
    const val LOADS = HEAD + "in vec2 uv;\n" + CUT + """uniform sampler2D a0, a1, a2, b0, b1, b2, c0, c1;
uniform vec4 at[8];
layout(location = 0) out vec4 A;
layout(location = 1) out vec4 B;
layout(location = 2) out vec4 C;
void main() {
  float m = R(c1, at[7]);
  A = vec4(R(a0, at[0]), R(a1, at[1]), R(a2, at[2]), m); B = vec4(R(b0, at[3]), R(b1, at[4]), R(b2, at[5]), m);
  C = vec4(R(c0, at[6]), 0., 0., m);
}
"""

    /** Mode 0 the numbers of the inks, 1 which flat, 2 the ink that lies over. A line may stand outside its body. */
    const val NUMBERS = HEAD + "in vec2 uv;\n" + CUT + """uniform sampler2D a0, c0, c1, i0, i1, i2, j0, j1, j2;
uniform vec4 at[9];
uniform int mode, flat_;
uniform int lut[64];
layout(location = 0) out vec4 X;
layout(location = 1) out vec4 Y;
float L(int n) {
  return float(lut[n])/255.;
}
void main() {
  float m = R(c1, at[2]);
  if (mode == 1) {
    if (m < .5 && R(a0, at[0]) < .45) discard;
    X = vec4(float(flat_)/255.);
    return;
  }
  if (mode == 2) {
    int n = N(j2, at[8]);
    if (n == 0 || R(c0, at[1]) < .004) discard;
    X = vec4(L(n));
    return;
  }
  if (m < .5) discard;
  X = vec4(L(N(i0, at[3])), L(N(i1, at[4])), L(N(i2, at[5])), 1.); Y = vec4(L(N(j0, at[6])), L(N(j1, at[7])), 0., 1.);
}
"""

    /**
     * Chance from whole numbers of 32 bits, so that every chip gets the same: `fract(sin(x)*43758.5453)` is another number on every chip. [hc] is
     * the chance of a place, 0 to below 1 in 24 bits, and [n2] and [vn] are soft between the places; whoever asks for something of its own brings
     * a number of its own. [vn] takes 91, the stars 1 to 4, the strokes of the water 11 to 13, rain 20 to 31, snow 32 to 47. ChanceTest has the same
     * in Kotlin, with the numbers of the web press.
     */
    const val CHANCE = """uint mz(uint x) {
  x ^= x >> 15; x *= 0x2C1B3C6Du; x ^= x >> 12; x *= 0x297A2D39u; return x^(x >> 15);
}
uvec4 mz(uvec4 x) {
  x ^= x >> 15; x *= 0x2C1B3C6Du; x ^= x >> 12; x *= 0x297A2D39u; return x^(x >> 15);
}
float hc(ivec2 c, int s) {
  return float(mz(uint(c.x)*0x9E3779B1u+uint(c.y)*0x85EBCA77u+uint(s)*0xC2B2AE3Du) >> 8)*5.9604644775390625e-8;
}
float n2(vec2 p) {
  vec2 i = floor(p), f = p-i; f = f*f*(3.-2.*f); ivec2 c = ivec2(i); uint q = uint(c.x)*0x9E3779B1u+uint(c.y)*0x85EBCA77u;
  vec4 h = vec4(mz(q+uvec4(0u, 0x9E3779B1u, 0x85EBCA77u, 0x24234428u)) >> 8)*5.9604644775390625e-8;
  h.xy = mix(h.xz, h.yw, f.x); return mix(h.x, h.y, f.y);
}
float vn(float x) {
  float i = floor(x), f = x-i; int c = int(i); f = f*f*(3.-2.*f); return mix(hc(ivec2(c, 0), 91), hc(ivec2(c+1, 0), 91), f);
}
"""

    /** Tiles hold a noise of spread 1 as v / 8 + .5, or breaks and pricks as they are. tab: how the wood of each ink behaves. */
    private const val PLANK = """uniform sampler2D tS, tK, tF, tQ, tB, tD, tG, tab;
float un8(float v) {
  return (v-.50196)*8.;
}
float stk(float x, float v) {
  return un8(textureLod(tS, vec2((x+.5)/512., (floor(v)+.5)/4096.), 0.).r);
}
float til(sampler2D t, float u, float v) {
  return un8(texelFetch(t, ivec2(floor(vec2(u, v))) & 511, 0).r);
}
// one plank: what it leaves of the load at p (units)
float plank(int row, vec2 p, float mid) {
  vec4 n = texelFetch(tab, ivec2(0, row), 0), b = texelFetch(tab, ivec2(1, row), 0), c = texelFetch(tab, ivec2(2, row), 0),
      d = texelFetch(tab, ivec2(3, row), 0);
  float mo = ((n2(p*vec2(.016, .021)+n.xy)-.5)*1.5+(n2(p*vec2(.042, .05)+n.yx)-.5)*.9)*c.w+(n2(p*vec2(.011, .0095)+n.z)-.5)*.09,
      wv = (n2(p*vec2(.018, .025)+n.w)-.5)*3.2, u = p.x*3., v = p.y*3., ca = cos(c.x), sa = sin(c.x);
  float t = mo+(b.w*til(tK, u*ca+v*sa+n.w, v*ca-u*sa+n.z)+c.z*til(tF, u+n.z, v+n.w))*(1.+.9*mid);
  if (b.x > 0.) t += b.x*stk(u*.2222+n.x, (v+wv*1.5)*b.y+n.y*3.)*(1.+.35*mid);
  if (b.z > 0.) t += b.z*stk(u*.31+n.z, (v+wv*.8)*1.9+n.y*9.)*(1.+.6*mid);
  if (c.y > 0.) t += c.y*til(tQ, u/d.w+n.x, v/d.w+n.y);
  if (d.z > 0.) t += d.z*til(tB, u*.5+n.y, v*.5+n.z);
  float g = 1.-t;
  if (d.y > 0.) g *= 1.-d.y*textureLod(tD, (vec2(u+n.y*2., v+n.x*2.)+.5)/1024., 0.).r*(.8+.4*mid);
  if (d.x > 0.) g *= 1.-d.x*textureLod(tG, (vec2(u+n.x, v+n.z)+.5)/512., 0.).r;
  return max(g, 0.);
}
"""

    /**
     * The grain is printed once into the laid flats: every load times what its wood leaves of it. Part 0 the loads, part 1 the numbers and the
     * grain of the sky, so that the raw loads are gone before the numbers need room.
     */
    const val GRAIN = HEAD + CHANCE + PLANK + """uniform sampler2D a, b, c, i, j, k, f;
uniform vec4 cam;
uniform int part;
layout(location = 0) out vec4 A;
layout(location = 1) out vec4 B;
float one(float g, float id, vec2 p) {
  int r = int(id*255.+.5);
  if (g < .004 || r == 0) return 0.;
  return g*plank(r, p, g < 1. ? 4.*g*(1.-g) : 0.)/1.3;
}
void main() {
  ivec2 q = ivec2(gl_FragCoord.xy); vec2 p = cam.xy+gl_FragCoord.xy/cam.z;
  vec4 s = texelFetch(i, q, 0), t = texelFetch(j, q, 0); float o = texelFetch(k, q, 0).r;
  if (part == 1) {
    A = vec4(s.rgb, t.r); B = vec4(t.g, o, texelFetch(f, q, 0).r, clamp(plank(0, p, .4)/1.3, 0., 1.));
    return;
  }
  vec4 x = texelFetch(a, q, 0), y = texelFetch(b, q, 0), z = texelFetch(c, q, 0);
  A = vec4(x.r, one(x.g, s.r, p), one(x.b, s.g, p), one(y.r, s.b, p)); B = vec4(one(y.g, t.r, p), one(y.b, t.g, p), one(z.r, o, p), x.a);
}
"""

    /** The sheet itself with its fibres and hairs. */
    const val PAPER = HEAD + CHANCE + PLANK + """uniform sampler2D hr;
uniform vec4 cam;
uniform vec3 tint;
out vec4 o;
void main() {
  vec2 p = cam.xy+gl_FragCoord.xy/cam.z; float u = p.x*3., v = p.y*3., w = (n2(p*.0055+5.)-.5)*.06;
  float m = 1.+(n2(p*vec2(.007, .006)+3.)-.5)*.095+(n2(p*.018+9.)-.5)*.04
    +.0085*til(tF, u+31., v+7.)+.0052*til(tQ, u*.7+31., v*.7+7.)+.0078*til(tK, v*.7+5., u+211.);
  float h = texture(hr, p/vec2(412., 892.)).r; m -= h*.075;
  o = vec4(vec3(m, m-h*.02-w*.12, m-h*.05+w*.75)*tint/1.2, 1.);
}
"""

    /** Somebody, bent by the wind: a strip of 34 corners. at: the foot in units ; cel: column, row, 1 / columns, 1 / rows. */
    const val FOLK = """#version 300 es
precision highp float;
uniform vec4 at, box, cel, cam;
uniform vec2 size;
uniform float bend, flip;
out vec2 uv;
void main() {
  float k = float(gl_VertexID >> 1)/16., c = float(gl_VertexID & 1); vec2 q = vec2(mix(box.x, box.z, c), mix(box.y, box.w, k));
  uv = vec2((cel.x+c)*cel.z, (cel.y+k)*cel.w); float h = max(0., -q.y)/max(1., -box.y);
  q.x = q.x*(flip > .5 ? -1. : 1.)+bend*h*h*(1.3-.3*h);
  vec2 p = (q*at.z+at.xy-cam.xy)*cam.z; gl_Position = vec4(p/size*2.-1., 0., 1.);
}
"""

    /**
     * Mode 0 line, loads and shape, blended; then the numbers without blending: mode 1 the soft rims of all, mode 2 all bodies, so that a rim never
     * renames the tree behind it. Whoever a nearer flat covers is not there.
     */
    const val FIGURE = HEAD + "in vec2 uv;\n" + CUT + """uniform sampler2D a0, a1, a2, i0, i1, i2, J2;
uniform vec4 cut[6];
uniform int mode, flat_;
uniform int lut[64];
out vec4 X;
void main() {
  if (int(texelFetch(J2, ivec2(gl_FragCoord.xy), 0).b*255.+.5) > flat_) discard;
  float sh = R(i2, cut[5]);
  if (mode == 0) {
    vec3 A = vec3(R(a0, cut[0]), R(a1, cut[1]), R(a2, cut[2]));
    // a shadow has no body, only ink
    if (sh+A.r+A.g+A.b < .004) discard;
    X = vec4(A, sh);
    return;
  }
  if (mode == 1 ? max(sh, max(R(a1, cut[1]), R(a2, cut[2]))) < .02 : sh < .45) discard;
  X = vec4(float(lut[N(i0, cut[3])])/255., float(lut[N(i1, cut[4])])/255., float(flat_)/255., 1.);
}
"""

    /**
     * The same two for a city with a room lit from inside. Somebody may be laid down as his own shadow (`thr`: x + thr.x * height, y + thr.y * height; mode 3), and his body says how much of the
     * lamp falls on it (`ins`).
     */
    val FOLK_CASTS = FOLK.with("uniform float bend, flip;", "uniform vec2 thr;\nuniform float bend, flip;")
        .with("  vec2 p = (q*at.z", "  if (thr.x != 0. || thr.y != 0.) { float up = max(0., -q.y); q = vec2(q.x+thr.x*up, thr.y*up); }\n  vec2 p = (q*at.z")
    val FIGURE_CASTS = FIGURE.with("uniform int mode, flat_;", "uniform float ins;\nuniform int mode, flat_;")
        .with("  if (mode == 0) {", "  if (mode == 3) { if (sh < .1) discard; X = vec4(0., 0., 0., sh); return; }\n  if (mode == 0) {").with("float(flat_)/255., 1.)", "float(flat_)/255., ins)")

    private fun String.with(old: String, new: String): String = replace(old, new).also { check(it != this) { old } }

    /**
     * The whole picture. A2 line, loads 1 to 3 ; B2 loads 4, 5, over, how much is covered ; I2, J2 their numbers, J2.b which flat, J2.a the grain of the
     * sky ; FA, FB the people ; pap the paper ; pal the inks of this moment ; cu clouds, dk the closed cover, each four fields of 420 rows.
     */
    private const val LAST = """uniform sampler2D A2, B2, I2, J2, FA, FB, pap, pal, cu, dk, tK;
uniform vec3 foot;
uniform vec4 cam, sky_, sunp, moonp, wx1_, wx2_, wx3_, qb1, qb2, qb3, cw[7], ci[7], fd[17], lp[16], lq[16];
uniform vec2 size;
uniform vec3 bz[30];
uniform vec4 band;
uniform vec3 lc[16], Kband, paper, Kcl_, Kcs_, Ksun, Kmoon, Kfog_, Kline_, Ksnow_, Kwarm, Kflake_;
uniform int nc, nl, nz;
uniform float moonk_;
out vec4 o;
#ifdef MORE
// nk: clouds of the city that are there now (.x in all, .y above nought if one lies before the land) ; nf: fronts that pass now (.x how many, .y 1
// if the first divides two weathers) ; skz: one dot of their sheet
uniform sampler2D sk;
uniform ivec2 nk, nf;
uniform vec2 skz;
#endif
// wx1 lid,fog,rain,fall ; wx2 lie,wet,wind,slant ; wx3 step,stars,heat,day ; sky_ y0,y1 of the row, horizon, turn of the thunder
vec4 T(int x, int y) {
  return texelFetch(pal, ivec2(x, y), 0);
}
#ifdef PANES
// pm: which window is the nearest one, two dots a unit of the sheet ; its light of this hour stands in row 24
uniform sampler2D pm;
uniform vec2 corner;
vec2 pq;
#endif
float bolt = 0.;
#ifdef MORE
#define LIDK (nf.y>0?lidk:wx1.x)
// WHAT HOLDS AT A DOT. Without a front it is the same everywhere. While a front passes, every dot asks on which side of it it lies: fe how far the
// new has come there, 0..1. The first may divide two weathers, then all of this is mixed from both
vec4 wx1, wx2, wx3; vec3 Kcl, Kcs, Kfog, Kline, Ksnow, Kflake; float moonk, sunk, lidk, boltk; float fe[4];
#ifdef CASTS
// A ROOM LIT FROM INSIDE is a front whose edge is drawn: how far the light of the lamp has come to this dot is the load of the ink that is drawn as
// cast, less the shadow of whoever stands in it (alpha of FB) ; a body itself is lit as much as its person says (alpha of FB too)
ivec2 gc;
float castat(int id, vec2 p) {
  vec4 F = texelFetch(FA, gc, 0), G = texelFetch(FB, gc, 0);
  if (F.a > .5) return G.a;
  vec4 A = texelFetch(A2, gc, 0), B = texelFetch(B2, gc, 0), J = texelFetch(J2, gc, 0), m = T(id, 1); ivec4 I = ivec4(texelFetch(I2, gc, 0)*255.+.5);
  float v = I.r == id ? A.g : I.g == id ? A.b : I.b == id ? A.a : I.a == id ? B.r : int(J.r*255.+.5) == id ? B.g : int(J.g*255.+.5) == id ? B.b : 0.;
  if (v <= 0.) return 0.;
  v *= 1.3*T(id, 0).a;
  if (m.w > .5) {
    float y = clamp((p.y-sky_.x)/(sky_.y-sky_.x), 0., 1.)*254.; int i = int(y), r = 7+int(m.w+.5); v *= mix(T(i, r).r, T(i+1, r).r, fract(y));
  }
  return min(1., v)*(1.-G.a);
}
#endif
// the edge of a front is cut: straight strokes from knot to knot, long ones, and small ones upon them. fr_: how many units behind the edge of the
// first front this dot lies
float kn(float x, int sd) {
  float i = floor(x), f = x-i; int c = int(i); f = clamp((f-.5)*1.25+.5, 0., 1.); return mix(hc(ivec2(c, 0), sd), hc(ivec2(c+1, 0), sd), f)-.5;
}
float fr_ = 0., land = 0.;
float front(int i, vec2 p) {
  int x = 108+i*3; vec4 a = T(x, 4), b = T(x+1, 4), c = T(x+2, 4);
#ifdef CASTS
  if (c.w > .5) return a.w*castat(int(c.z+.5), p);
#endif
  float d = dot(p, a.xy)-a.z, so = max(b.w, c.y*land);
  if (abs(d) > b.x+b.z+so+12.) {
    if (i == 0) fr_ = d;
    return d > 0. ? a.w : 0.;
  }
  float s = p.x*a.y-p.y*a.x; int sd = int(c.x); d += b.x*(kn(s*b.y, sd)*1.3+kn(s*b.y*3.1+.4, sd+1)*.5+kn(s*b.y*9.+.7, sd+2)*.2);
  if (b.z > 0. && land < .5) d += b.z*2.*(.66*n2(vec2(s*.021, d*.23)+c.x)+.34*n2(vec2(s*.07, d*.6)+c.x)-.5);
  if (i == 0) fr_ = d;
  return a.w*(so < .6 ? clamp(d*cam.z+.5, 0., 1.) : ss(-.5*so, .5*so, d));
}
void side(vec2 p) {
  wx1 = wx1_; wx2 = wx2_; wx3 = wx3_; Kcl = Kcl_; Kcs = Kcs_; Kfog = Kfog_; Kline = Kline_; Ksnow = Ksnow_; Kflake = Kflake_; moonk = moonk_;
  sunk = sunp.w; lidk = wx1_.x; boltk = band.z;
  if (nf.x == 0) return;
  for (int i = 0; i < nf.x; i++) fe[i] = front(i, p);
  if (nf.y == 0) return;
  float m = fe[0]; vec4 e = T(105, 4); lidk = max(wx1_.x, T(96, 4).x); wx1 = mix(wx1, T(96, 4), m); wx2 = mix(wx2, T(97, 4), m);
  wx3 = mix(wx3, T(98, 4), m); Kcl = mix(Kcl, T(99, 4).rgb, m); Kcs = mix(Kcs, T(100, 4).rgb, m); Kfog = mix(Kfog, T(101, 4).rgb, m);
  Kline = mix(Kline, T(102, 4).rgb, m); Ksnow = mix(Ksnow, T(103, 4).rgb, m); Kflake = mix(Kflake, T(104, 4).rgb, m); sunk = mix(sunk, e.x, m);
  moonk = mix(moonk, e.y, m); boltk = mix(boltk, e.z, m);
}
// the line block of a flat and its bare paper
vec3 lineof(int f) {
  vec3 k = T(200+f, 4).rgb; return nf.y > 0 ? mix(k, T(120+f, 4).rgb, fe[0]) : k;
}
vec3 bareof(int f) {
  vec3 k = T(230+f, 4).rgb; return nf.y > 0 ? mix(k, T(140+f, 4).rgb, fe[0]) : k;
}
#else
#define wx1 wx1_
#define wx2 wx2_
#define wx3 wx3_
#define Kcl Kcl_
#define Kcs Kcs_
#define Kfog Kfog_
#define Kline Kline_
#define Ksnow Ksnow_
#define Kflake Kflake_
#define moonk moonk_
#define sunk sunp.w
#define LIDK wx1_.x
#define boltk band.z
#define lineof(f) T(200+(f),4).rgb
#define bareof(f) T(230+(f),4).rgb
#endif
float un8b(vec2 p) {
  return (textureLod(tK, p*3./512., 0.).r-.50196)*8.;
}
float cut(float d) { return clamp(d*cam.z+.5, 0., 1.); }
float disc(vec2 p, vec3 c) {
  vec2 d = p-c.xy; float a = atan(d.y, d.x), r = c.z*(1.+.018*(vn(a*1.9+7.)-.5)+.012*(vn(a*4.7+3.)-.5)); return cut(r-length(d));
}
float F(sampler2D t, float f, vec2 q) {
  return texture(t, vec2(q.x/1236., (f*420.+clamp(q.y, 1., 419.))/1680.)).r;
}
vec3 skyrow(float y) {
  float v = clamp((y-sky_.x)/(sky_.y-sky_.x), 0., 1.)*254.; int i = int(v); vec3 k = mix(T(i, 3).rgb, T(i+1, 3).rgb, fract(v));
#ifdef MORE
  if (nf.y > 0) k = mix(k, mix(T(i, 7).rgb, T(i+1, 7).rgb, fract(v)), fe[0]);
#endif
  return k;
}
#ifdef MORE
// A CLOUD OF THE CITY'S OWN, one block: r how far it is to the edge, so the edge is sharp at every size ; g load of the body ; b load of the second
// ink over it. Eight texels each in row 4 of pal: place, 1/size, strength | where in the sheet, size | dots a unit, the flat it lies on (0: the
// sky), reach of r in units, manner | front: how far, from which side, how deep it still lies, how soft | ink of the body, tear | ink of the second,
// its load | ink at the edge, strength | its width (below 0: outside), seed, 1 if it fades instead of being cut. manner: 1 2 4 8 goes on above,
// below, left, right ; 16 a transparent ink, takes nothing away ; 32 the second ink has an edge too. 64 the ground under words and number leaves it
// alone: held says how much of it stands here. 128 with it: only below the words, for a bright cloud. un: what is left of the line block under it
float held = 0.;
void lay(int i, vec2 p, float g, float am, inout vec3 D, inout float un) {
  int x = i*8; vec4 a = T(x, 4), b = T(x+1, 4), c = T(x+2, 4); int fl = int(c.w+.5); vec2 q = (p-a.xy)*a.z; float so = 0.; am *= a.w;
  if ((fl&1) == 0 && q.y < 0. || (fl&4) == 0 && q.x < 0. || (fl&8) == 0 && q.x > b.z) return;
  vec4 f = T(x+3, 4), h = T(x+7, 4);
  if (f.y != 0.) {
    float u = (p.x-206.)/412.*f.y+.5, t = ss(0., 1., 2.2*f.x-1.2*u+.10*(vn(p.x*.03+h.y)-.5));
    if (t <= 0.) return;
    q.y -= ((1.-t)*f.z+(1.-t)*t*16.*(vn(p.x*.06+h.y+9.)-.5))*a.z; so = (1.-t)*f.w; am *= min(1., t*6.);
  }
  if ((fl&1) == 0 && q.y < 0. || (fl&2) == 0 && q.y > b.w) return;
  vec3 S = textureLod(sk, (b.xy+clamp(q*c.x, vec2(.5), b.zw*c.x-.5))*skz, 0.).rgb; float d = (S.r-.50196)*c.z; vec4 B = T(x+4, 4);
  if (B.a > -1.) d = min(d, (.60*n2(p*vec2(.013, .045)+h.y)+.28*n2(p*vec2(.05, .13)+h.y)+.12*n2(p*vec2(.16, .40)+h.y)-B.a)*36.);
  vec4 e = T(x+6, 4);
  if (e.a > 0. && h.x < 0. && d < 0.) {
    float w = ss(h.x, 0., d);
    w = (h.z > .5 ? w*w : clamp((d-h.x*(.35+1.3*vn(p.x*.045+p.y*.03+h.y)))*cam.z+.5, 0., 1.))*e.a*am*(so > .5 ? 1.-min(1., so*.05) : 1.);
    D = (fl&16) != 0 ? D+e.rgb*w*g : mix(D, e.rgb*g, w); un *= 1.-w;
  }
  float A = so < .5 ? clamp(d*cam.z+.5, 0., 1.) : ss(-.5*so, .5*so, d);
  if (A <= 0.) return;
  A *= am; vec4 C = T(x+5, 4); float v = ((fl&32) != 0 ? clamp((S.b-.50196)*c.z*cam.z+.5, 0., 1.) : S.b)*C.a, w = S.g;
  if ((fl&16) != 0) { D += (B.rgb*w+C.rgb*v)*A*g; return; }
  D = mix(D, B.rgb*g, A*w); D = mix(D, C.rgb*g, A*v);
  held = (fl&64) != 0 ? max(held, A*max(w, v)*((fl&128) != 0 ? ss(qb1.w-2., qb1.w+10., p.y) : 1.)) : held*(1.-A*max(w, v));
  if (e.a > 0. && h.x > 0.) D = mix(D, e.rgb*g, A*e.a*(h.x < 1.5 ? clamp((h.x-d)*cam.z+.5, 0., 1.)*ss(.30, .46, n2(p*vec2(.045, .12)+h.y))
      : ss(h.x, 0., d)));
  un *= 1.-A*max(w, v);
}
#endif
// the sky and everything that hangs in it ; g its grain
vec3 sky(vec2 p, float g) {
  float y = p.y, G = .0; vec3 a = skyrow(y-5.), b = skyrow(y+5.); vec3 D = skyrow(y+(g-1.)*22.*step(.0004, abs(a.r-b.r)))*g;
  // Subtle civil/nautical twilight Belt-of-Venus horizon rose and zenith deepening on clear twilight skies
  float twi = ss(.02, .22, wx3.w) * (1. - ss(.45, .82, wx3.w)) * (1. - max(wx1.x, wx1.y) * .85);
  if (twi > .01) {
    float hy = clamp((y - sky_.x) / max(1., sky_.z - sky_.x), 0., 1.);
    vec3 belt = mix(vec3(.24, .18, .08), vec3(.06, .16, .14), ss(.55, 1., hy));
    D = mix(D, D + belt * (.14 * g), twi * ss(.35, .95, hy));
  }
  float veil = max(wx1.x, wx1.y); float hid = 0.; vec2 lq_ = vec2(p.x*.9+560.+wx3.x*.02*wx2.z, (p.y+(1.-LIDK)*330.+36.)*.72);
  float mlit = .5 - .5 * cos(6.2831853 * moonp.w);
  float starK = min(1., wx3.y * (1. + .35 * moonk * (1. - mlit)));
  // 170 to 181: stars the city has cut itself (story.js stars), uneven, three-lobed ; else they are strewn by the grain
  if (starK > 0. && T(170, 4).z > 0.) {
    for (int i = 170; i < 182; i++) {
      vec4 z = T(i, 4);
      if (z.z <= 0.) break;
      vec2 d = p-z.xy; float r = length(d);
      if (r < z.z*1.6) {
        float a = atan(d.y, d.x)+z.x, q = z.z*(.80+.26*cos(3.*a)+.12*cos(5.*a+z.y));
        float tw = .88 + .12 * sin(wx3.x * .35 + z.x * 1.7 + float(i) * 2.3);
        D = mix(D, Kmoon, cut(q-r)*starK*tw*(1.-step(length(p-moonp.xy), moonp.z*2.))*z.w);
      }
    }
  } else if (starK > 0.) {
    vec2 c = p/vec2(27., 24.), i = floor(c); ivec2 I = ivec2(i); float A = hc(I, 1), B = hc(I, 2), e = hc(I, 3), z = hc(I, 4);
    if (z < .64*starK*ss(.30, .70, vn(i.x*.33+i.y*.57+2.7)*.6+vn(i.x*.21-i.y*.44+31.)*.4)*ss(sky_.z-40., sky_.z-200., y)) {
      vec2 d = (fract(c)-.12-vec2(A, B)*.76)*vec2(27., 24.); float r = .46+.8*e*e*e;
      float tw = .84 + .16 * sin(wx3.x * (.22 + .35 * e) + A * 41. + B * 23.);
      vec3 skCol = e > .68 ? mix(Kmoon, Kmoon * (A > .5 ? vec3(.94, .98, 1.08) : vec3(1.06, .99, .90)), .45) : Kmoon;
      float s = cut(r-max(abs(d.x)*.86+abs(d.y)*.5, abs(d.y)*.9))*starK*tw*(1.-step(length(p-moonp.xy), moonp.z*2.)); D = mix(D, skCol, s*(.55+.45*e));
    }
  }
  if (sunk > 0.) {
    float s = disc(p, sunp.xyz), q = max(0., length((p-sunp.xy)*vec2(.62, 1.))-sunp.z*.8);
    D *= 1.-sunk*(.62*exp(-q*.075)+.16*exp(-q*.016))*(.86+.14*g); D = mix(D, Ksun*min(1., .6+.4*g), s*sunk);
  }
  if (moonp.z > 0.) {
    float mq = max(0., length(p-moonp.xy)-moonp.z*.85);
    // Soft phase-weighted lunar atmospheric halo in clear night air
    D *= 1.-moonk*mlit*(.28*exp(-mq*.085)+.09*exp(-mq*.022))*(.88+.12*g);
    float d = disc(p, moonp.xyz);
    if (d > 0.) {
      vec2 e = (p-moonp.xy)/moonp.z; float ph = moonp.w, x = sqrt(max(0., 1.-e.y*e.y)), lit = ph < .5 ? e.x-x*(1.-4.*ph) : -(e.x-x*(4.*ph-3.));
      float limb = ph > .47 && ph < .53 ? 1. : cut(lit*moonp.z);
      // Faint dark-limb earthshine on crescents
      float shine = max(limb, .065 * (1. - mlit));
      D = mix(D, Kmoon*g, d*moonk*shine);
    }
  }
  for (int i = 0; i < nc; i++) {
    vec4 w = cw[i], c = ci[i]; vec2 q = (p-w.xy)/w.z;
    if (q.x < 1. || q.x > c.y-1. || q.y > 13. || q.y < -c.z) continue;
    q = vec2(c.x+q.x, 404.+q.y); float v = (F(cu, 0., q)-.5)*32.*w.z; float a_ = cut(v)*w.w;
    {
      // the side away from the light is wiped along the board, so is the foot
      float e = (q.x-c.x)/c.y, k = (n2(p*vec2(.018, .33)+float(i)*7.+120.)-.5)*.55; a_ *= ss(.0, .42, e+k*.8)*ss(2., 34., 404.-q.y+k*40.);
    }
    // a pale body needs a deeper sky behind it: what is missing is wiped in round its upper edge, and shade and line go back as far as the body
    // itself does
    float far = dot(D-Kcl, vec3(.3, .55, .15)), q_ = ss(.02, .20, abs(far));
    if (a_ <= 0.) continue;
    float s = cut((F(cu, 1., q)-.5)*32.*w.z), l = F(cu, 2., q); vec3 K = mix(Kcl, mix(D*.6+Kcs*.4, Kcs, q_), s*mix(.5, .8, q_))*g;
    K += Kline*l*mix(.10, .35, q_); float soft = c.w > 0. ? ss(0., c.w, -q.y+404.) : 1.; D = mix(D, K, a_*soft);
  }
  if (wx1.x > .02) {
    float e = (F(dk, 0., lq_)-.5)*32./.72, a_ = cut(e)*min(1., wx1.x*1.5), f = F(dk, 2., lq_), s = cut((F(dk, 1., lq_)-.5)*32.);
    D = mix(D, mix(Kcs*g, D, .52), a_); D = mix(D, Kcl*g, f*a_*.42); D = mix(D, Kcs*g, s*.5*wx1.x);
  }
#ifdef MORE
  // the rim of light along a front in the sky: width above nought behind the edge, below it before
  if (nf.y > 0) {
    vec4 e = T(106, 4); float d = e.a < 0. ? -fr_ : fr_;
    if (e.a != 0. && d > -1. && d < abs(e.a)+1.) D = mix(D, e.rgb*g,
        .85*clamp(d*cam.z+.5, 0., 1.)*clamp((abs(e.a)*(.45+1.1*vn(p.y*.05+p.x*.04))-d)*cam.z*.7+.5, 0., 1.));
  }
  held = 0.;
  if (nk.x > 0) {
    float z = 1.;
    for (int i = 0; i < nk.x; i++) if (T(i*8+2, 4).y < .5) lay(i, p, g, 1., D, z);
  }
#endif
  // the thunderhead: a wedge with one hard, torn lower edge over a slit of light
  if (boltk > .02) {
    float u = (p.x-265.)/250., y1 = sky_.z-24.-58.*min(1.4, u*u*(u < 0. ? 1.15 : 2.4))-15.*vn(p.x*.031+145.)-8.*vn(p.x*.09+857.)-3.*vn(p.x*.31),
        y2 = y1-34.-26.*vn(p.x*.021+2863.)-7.*vn(p.x*.13+2.), b1 = cut(y1-p.y), b2 = cut(y2-p.y), up = ss(0., 300., y1-p.y+(g-1.)*60.);
    D = mix(D, Kcs*1.02*g, boltk*b1*mix(.92, .30, up)); D = mix(D, Kcs*1.32*g, boltk*b2*mix(.62, .0, ss(0., 150., y2-p.y+(g-1.)*50.)));
  }
  if (nz > 1) {
    float m = 1e3;
    for (int i = 0; i < nz-1; i++) {
      if (bz[i+1].z <= 0.) continue;
      vec2 a = bz[i].xy, b = bz[i+1].xy, e = b-a; float t = clamp(dot(p-a, e)/dot(e, e), 0., 1.);
      m = min(m, length(p-a-e*t)-mix(abs(bz[i].z), bz[i+1].z, t));
    }
    bolt = max(cut(-m), exp(-max(m, 0.)*.16));
    // the cloud round it is lit from within
    D *= 1.-.42*exp(-max(m, 0.)*.030); D = mix(D, vec3(0.), cut(-m));
  }
  if (band.w > 0.) {
    float w = clamp((p.y+(g-1.)*16.-band.x)/(band.y-band.x), 0., 1.); w = pow(1.-w, 1.6)*band.w; D = mix(D, Kband*g, w*(1.-bolt));
  }
  return D;
}
struct S {
  vec3 D; float cov; int fl; float key; vec3 kk; float lit, snow; int wid; float wl, hv, cap, shn, fig; int ff, bf; vec3 sk; float gd, mt;
};
// gd: how much open ground lies here, mt: what takes no light of a lamp
// fig: how much of a figure stands here, on the flat ff ; bf: the flat behind it
// hv: how much ink there is; what is left is bare paper, and that has a colour too when it is dark
// under a roof nothing falls: 1 for what stands in the house we look out of
float roof = 0.;
float lies(vec2 p, float take, float lie) {
  float s = lie*take;
  if (s <= 0.) return 0.;
  float n = .62*n2(p*vec2(.05, .17)+3.)+.26*n2(p*vec2(.21, .55))+.12*n2(p*1.3);
  // 167.x 2: snow lies here as whole flats, cut by the drawing, and only the first of it is torn
  if (T(167, 4).x > 1.5 && take > .45) return ss(.12, .40, lie+(n-.5)*.4);
  float t = 1.02-s*1.02; return ss(t-.06, t+.07, n+(s > .8 ? (s-.8)*2.5 : 0.));
}
void ink(int id, float g, vec2 p, inout S s) {
  if (id == 0 || g < .004) return;
  g *= 1.3; vec4 k = T(id, 0), m = T(id, 1), w = T(id, 2);
#ifdef MORE
  // the other side of a front has inks of its own
  if (nf.x > 0) {
    vec4 y = T(id, 6); int n = int(y.w+.5);
    if (n > 0) {
      float e = fe[n-1]; k = mix(k, T(id, 5), e);
      if (e > .5) m.xyz = y.xyz;
    }
  }
#endif
  int kd = int(m.x+.5);
  {
    float z = fract(m.w);
    if (z > .25) s.gd = max(s.gd, min(1., g));
    else if (z > .1) s.mt = max(s.mt, min(1., g));
  }
#ifdef CASTS
  // where the light of a room falls is no ink
  if (kd == 12) return;
#endif
#ifdef PANES
  if (kd == 10) {
    vec4 q = T(int(texelFetch(pm, clamp(ivec2((pq-vec2(corner))*2.), ivec2(0), textureSize(pm, 0)-1), 0).r*255.+.5), 24); k.rgb = mix(k.rgb, q.rgb, q.w);
    m.y *= step(q.w, .3); kd = q.w > .3 ? 4 : 0; m.z = kd == 4 ? ss(.3, .7, q.w) : 0.;
  }
#endif
  // light lying on wet ground takes the ink away under it
  if (kd == 7) {
    s.shn = max(s.shn, min(1., g)*k.a*ss(.15, .6, wx2.y)); return;
  }
  // a lit window laid over the wall: by day it is not there at all
  if (kd == 9 || kd == 11) {
    float v = min(1., g)*k.a;
    if (kd == 11) s.sk = mix(s.sk, k.rgb, min(1., v*2.));
    s.shn = max(s.shn, v); s.lit = max(s.lit, v); return;
  }
  // bare twigs: only when the leaves are gone
  if (kd == 8) g *= ss(.2, .55, max(wx2.x, sky_.w));
  if (kd == 0 || kd == 4) s.hv += g;
  if (m.w > .5) {
    float v = clamp((p.y-sky_.x)/(sky_.y-sky_.x), 0., 1.)*254.; int i = int(v), r = 7+int(m.w+.5); g *= mix(T(i, r).r, T(i+1, r).r, fract(v));
  }
  if (kd == 2) {
    g *= ss(1.-wx2.y, 1.-wx2.y+.25, .3+.7*n2(p*vec2(.07, .3)))*step(.01, wx2.y);
    // a puddle brighter than its road takes the ink away under it
    if (m.y > .01) {
      float v = min(1., g)*k.a*m.y; s.sk = mix(s.sk, k.rgb, min(1., v*2.)); s.shn = max(s.shn, v); return;
    }
  } else if (kd == 3) {
    float a = wx2.x; a = min(1., g)*ss(1.-a*1.3, 1.-a*1.3+.2, .25+.75*n2(p*vec2(.3, .9))); s.snow = max(s.snow, a);
    // a cap of snow takes the colour under it away
    s.cap = max(s.cap, a); return;
  } else if (kd == 5) g *= 1.-ss(.25, .7, max(wx2.x, sky_.w)); else if (kd == 6) g *= ss(.2, .6, sky_.w);
  else if (kd == 1) g *= 1.-.8*ss(.3, .9, wx2.x)*m.y;
  else if (kd == 0) {
    m.y *= 1.-roof; float a = lies(p, m.y, wx2.x);
    if (a > 0.) { s.snow = max(s.snow, a*min(1., g)); g *= 1.-a; }
    // glaze: level streaks of bare paper on all that lies open to the sky
    if (sky_.w > .05 && m.y > .25) g *= 1.-.62*m.y*sky_.w*ss(.50, .62, .62*n2(p*vec2(.018, .16)+9.)+.38*n2(p*vec2(.07, .9)));
    g *= 1.+m.z*wx2.y;
  }
  if (w.w > .5) { s.wid = id; s.wl = min(1., g); }
  s.D += k.rgb*k.a*g;
  if (kd == 4) s.lit = max(s.lit, min(1., g)*k.a*m.z);
}
// what the laid flats show at a dot ; only flats up to mx
S blk(ivec2 c, vec2 p, int mx) {
  S s; s.D = vec3(0.); s.cov = 0.; s.fl = 0; s.key = 0.; s.kk = vec3(0.); s.lit = 0.; s.snow = 0.; s.wid = 0; s.wl = 0.; s.hv = 0.; s.cap = 0.;
  s.shn = 0.; s.sk = Kwarm*.42; s.fig = 0.; s.ff = 0; s.bf = 0; s.gd = 0.; s.mt = 0.; vec4 J = texelFetch(J2, c, 0); int f = int(J.b*255.+.5);
  if (f > mx) return s;
  vec4 A = texelFetch(A2, c, 0), B = texelFetch(B2, c, 0); ivec4 I = ivec4(texelFetch(I2, c, 0)*255.+.5);
#ifdef PANES
  pq = cam.xy+(vec2(c)+.5)/cam.z;
#endif
  s.fl = f; s.bf = f; roof = fd[f].y; s.cov = B.a; s.key = A.r; s.kk = lineof(f); ink(I.r, A.g, p, s); ink(I.g, A.b, p, s); ink(I.b, A.a, p, s);
  ink(I.a, B.r, p, s); ink(int(J.r*255.+.5), B.g, p, s); ink(int(J.g*255.+.5), B.b, p, s); s.D *= 1.-s.cap;
  s.D = mix(s.D, s.D*.12+s.sk, min(1., s.shn)); return s;
}
void folk(ivec2 c, vec2 p, int mx, inout S s) {
  vec4 A = texelFetch(FA, c, 0);
  if (A.r+A.a+A.g+A.b < .004) return;
  ivec4 I = ivec4(texelFetch(FB, c, 0)*255.+.5);
  if (I.b > mx && mx < 200) return;
  roof = fd[I.b].y;
  // at the rim of a body the load may lie where only the other place has a name
  if (I.r == 0) I.r = I.g;
  if (I.g == 0) I.g = I.r;
  float a = max(A.a, 0.); S q = s; q.D = vec3(0.); q.lit = 0.; q.snow = 0.; q.wid = 0; q.key = 0.; q.hv = 0.; q.cap = 0.; float g = 1.-.05*un8b(p);
  ink(I.r, A.g*g/1.3, p, q); ink(I.g, A.b*g/1.3, p, q); q.D *= 1.-q.cap;
  // 182.y (city.json rimless:1): at the edge of a body its half dots are made whole, so no paper shines round it under a lamp
  if (T(182, 4).y > .5 && a < .97 && q.hv > .02 && q.hv < a) {
    q.D *= min(3., a/q.hv); q.hv = a;
  }
  // the loads of a body are already weighed by its shape: weighed twice they leave a pale hair round it at night
  s.D = s.D*(1.-a)+q.D; s.lit = max(s.lit*(1.-a), q.lit); s.snow = s.snow*(1.-a)+q.snow; s.hv = min(1., s.hv)*(1.-a)+q.hv; s.cov = max(s.cov, a);
  s.fig = min(1., a); s.ff = I.b;
  if (a > .5) { s.fl = I.b; s.wid = 0; }
  s.key = max(s.key*(1.-a), A.r);
  if (A.r > .1 || a > .5) s.kk = lineof(max(s.fl, I.b));
}
vec3 bare(S s) {
  return bareof(s.fl)*max(0., s.cov-min(1., s.hv))*(1.-s.snow);
}
float fogat(int f, vec2 p) {
  vec4 d = fd[f]; float fo = wx1.y;
  if (fo <= 0.) return 0.;
  // the river has no edge in fog: it is bare paper far out and comes up near the float, in level broken strokes
  if (d.w > .5) d.x = mix(.0, .74, ss(sky_.z+14., sky_.z+66., p.y+(n2(vec2(p.x*.013+2., p.y*.34))-.5)*50.+(n2(vec2(p.x*.05, p.y*.9))-.5)*14.));
  float a = 1.-exp(-fo*(4.2+2.6*fo*step(d.x, .5))*pow(1.-d.x, 1.5)), y = (p.y-sky_.z)/120.;
  float bank = F(cu, 3., vec2(p.x*.8+wx3.x*.25+d.x*300., mod((p.y-sky_.z)*1.0+210., 420.)));
  a = clamp(a*mix(.86+.14*n2(p*vec2(.012, .05)), 1., 1.-ss(.2, .5, d.x))+bank*fo*.7*(1.-d.x)*(1.-.0*d.w), 0., mix(.9995, .99, ss(.2, .5, d.x)));
  // near things are touched too ; when it thins the tops of the towers are free first
  a = max(a, fo*.20*(1.-d.y));
  if (d.x < .2) a *= 1.-(1.-ss(.52, .93, fo))*ss(sky_.z-20., sky_.z-62., p.y);
  return a;
}
// the fog of what is laid at a dot, soft across the edge between two flats ; own: the nearest flat that touches it, whose line it is
float fogsoft(ivec2 c, vec2 p, int f, out int own) {
  float a = fogat(f, p), n = a*2.; own = f;
  for (int i = 0; i < 4; i++) {
    ivec2 e = clamp(c+ivec2(i == 0 ? 1 : i == 1 ? -1 : 0, i == 2 ? 1 : i == 3 ? -1 : 0), ivec2(0), ivec2(size)-1);
    int g = max(int(texelFetch(J2, e, 0).b*255.+.5), 1); n += g == f ? a : fogat(g, p); own = max(own, g);
  }
  return n/6.;
}
// the clock of what falls (166): it goes on when all other motion sleeps, and in finer steps
float fall_ = 0.;
float rnl(vec2 p, float cwd, float ch, float w, float dn, int sd) {
  float u = (p.x+p.y*wx2.w)/cwd, i = floor(u); int c = int(i); float h = hc(ivec2(c, 0), sd), v = p.y/ch-fall_*.37+h*37., j = floor(v), f = v-j;
  ivec2 q = ivec2(c, int(j));
  if (hc(q, sd+1) > dn) return 0.;
  float L = .35+.55*hc(q, sd+2);
  if (f > L) return 0.;
  float x = (u-i-.18-.64*hc(q, sd+3))*cwd, t = f/L; return cut(w*(t < .25 ? t*4. : 1.)*(1.-.35*t)-abs(x));
}
// RAIN IN SHAFTS (story.js, shafts). 164: where they stand (x at the height 300) and how wide ; 165: 1 on, how much falls between them, how far the
// other shore goes under. A stroke begins under the lower edge of the cloud, never on it, and keeps off the number
#ifdef MORE
bool under(vec2 q) {
  for (int i = 0; i < nk.x; i++) {
    int x = i*8; vec4 a = T(x, 4), b = T(x+1, 4), c = T(x+2, 4); int fl = int(c.w+.5);
    if (a.w < .4 || c.y > .5 || (fl&16) != 0) continue;
    vec2 z = (q-a.xy)*a.z;
    if ((fl&1) == 0 && z.y < 0. || (fl&2) == 0 && z.y > b.w || (fl&4) == 0 && z.x < 0. || (fl&8) == 0 && z.x > b.z) continue;
    if (textureLod(sk, (b.xy+clamp(z*c.x, vec2(.5), b.zw*c.x-.5))*skz, 0.).r > .50196) return true;
  }
  return false;
}
#else
bool under(vec2 q) { return false; }
#endif
float shf(vec2 p, float cwd, float ch, float w, float dn, int sd) {
  float sl = wx2.w, u = (p.x+p.y*sl)/cwd, i = floor(u); int c = int(i); vec4 rs = T(164, 4);
  float U = (i+.5)*cwd-300.*sl, e1 = (U-rs.x)/rs.y, e2 = (U-rs.z)/rs.w, den = max(max(exp(-e1*e1), .75*exp(-e2*e2)), T(165, 4).y);
  float h = hc(ivec2(c, 0), sd), v = p.y/ch-fall_*.37+h*37., j = floor(v), f = v-j; ivec2 q = ivec2(c, int(j));
  if (hc(q, sd+1) > dn*den) return 0.;
  float L = .45+.5*hc(q, sd+2);
  if (f > L) return 0.;
  float x = (u-i-.18-.64*hc(q, sd+3))*cwd, t = f/L, k = cut(w*(.55+.9*hc(q, sd+4))*(t < .2 ? t*5. : 1.)*(1.-.45*t)-abs(x));
  if (k <= 0.) return 0.;
  vec2 o_ = vec2(p.x+f*ch*sl, p.y-f*ch);
  if (o_.y < qb1.w+4. || under(o_) || under(o_+vec2(0., 5.))) return 0.;
  // the number stays free
  if (o_.x > qb2.x-6. && o_.x < qb2.z+4. && o_.y > qb2.y-40. && o_.y < qb2.w && p.y < qb2.w+8.) return 0.;
  return k;
}
float flk(vec2 p, float c, float r, float dn, int sd, float v) {
  float st = fall_; p.y -= st*v;
  // the sway: a turn of 0..1, so that no chip is asked for the sine of a large number
  p.x -= st*v*wx2.w*.9+sin(fract(st*.0175+floor(p.y/c)*.2706+float(sd)*.159)*6.2831853)*c*.16; vec2 q = p/c, i = floor(q); ivec2 I = ivec2(i);
  float a = hc(I, sd);
  if (a > dn) return 0.;
  vec2 o_ = (q-i-.5-(vec2(hc(I, sd+1), hc(I, sd+2))-.5)*.5)*c; float R = r*(.55+.75*hc(I, sd+3)), t = atan(o_.y, o_.x);
  return cut(R*(.86+.2*vn(t*2.+a*40.))-length(o_*vec2(1., 1.08)));
}
void main() {
  vec2 P = vec2(gl_FragCoord.x, size.y-gl_FragCoord.y), p = cam.xy+P/cam.z; ivec2 c = ivec2(P);
#ifdef CASTS
#ifdef MORE
  gc = c;
#endif
#endif
#ifdef MORE
  land = texelFetch(J2, c, 0).b > 0. || dot(texelFetch(FA, c, 0), vec4(1.)) > .1 ? 1. : 0.; side(p);
#endif
  fall_ = T(166, 4).x; float sg = texelFetch(J2, c, 0).a*1.3; S s = blk(c, p, 255);
  // 182.x (city.json seam:1): where two flats meet, a dot holds half the load of both but the inks of only one, and paper or a strange ink would
  // show. So it is printed as the next dot inside its own flat ; the line stays its own
  if (T(182, 4).x > .5 && s.fl > 0) {
    ivec2 z = ivec2(0), t = ivec2(size)-1;
    for (int i = 0; i < 4; i++) {
      ivec2 e = ivec2(i == 0 ? 1 : i == 1 ? -1 : 0, i == 2 ? 1 : i == 3 ? -1 : 0); int g = int(texelFetch(J2, clamp(c+e, ivec2(0), t), 0).b*255.+.5);
      if (g != s.fl && g > 0) z -= e;
    }
    if (z != ivec2(0)) {
      ivec2 e = clamp(c+z, ivec2(0), t);
      if (int(texelFetch(J2, e, 0).b*255.+.5) == s.fl) {
        S r = blk(e, p, 255); r.key = s.key; r.kk = s.kk; r.cov = max(r.cov, s.cov); s = r;
      }
    }
  }
  // and the outermost dots of a crest lie on no flat: their line is that of the flat they touch, not the city's
  else if (T(182, 4).x > .5 && s.key > 0.) {
    int n = 0;
    for (int i = 0; i < 4; i++) n = max(n, int(texelFetch(J2, clamp(c+ivec2(i == 0 ? 1 : i == 1 ? -1 : 0, i == 2 ? 1 : i == 3 ? -1 : 0), ivec2(0),
        ivec2(size)-1), 0).b*255.+.5));
    if (n > 0) s.kk = lineof(n);
  }
  folk(c, p, 255, s); vec3 K0 = vec3(0.);
  // water shows only what stands behind it: people are never wet
  if (s.wid > 0) {
    vec4 m = T(s.wid, 2); float my = m.x+m.y*p.x, d = p.y-my;
    if (d > 0.) {
      float st = floor(wx3.x*.5), rp = clamp(m.z*(.35+wx2.z*.045), 0., 1.2);
      // the mirror is cut in level strokes, thin at both ends, short and close at the far shore, longer and wider apart towards us. sk: a stroke
      // lies here ; every stroke shows the mirror from a little aside, so an edge goes in and out softly, never in steps
      float H = 2.6+d*.050, vy = p.y/H, row = floor(vy), fy = fract(vy)-.5, L = 16.+d*.55, ux = p.x/L+hc(ivec2(int(row), 0), 11)*9.+st*.05*rp,
          ci_ = floor(ux), fx = fract(ux)-.5, r1 = hc(ivec2(int(row), int(ci_)), 12), r2 = hc(ivec2(int(row), int(ci_)), 13), ln = (.20+.30*r1),
          sk = step(abs(fx), ln)*cut((.40*(1.-pow(abs(fx)/ln, 2.))*(.55+.45*r2)-abs(fy))*H);
      float wv = (vn(p.y*.34/(1.+d*.012)+st*.11)-.5)*(1.6+d*.055)*rp+(sk*(r2-.5))*(3.+d*.20)*rp;
      vec2 q = vec2(p.x+wv, my-d*(1.+.1*rp)-sk*(1.+d*.03)*rp); ivec2 e = ivec2((q-cam.xy)*cam.z);
#ifdef MORE
      if (nf.x > 0) side(q);
#endif
      vec3 R = sky(q, sg); float body = 0., lt = 0.;
      if (e.x < 0) e.x = -e.x;
      if (e.x >= int(size.x)) e.x = 2*int(size.x)-e.x-1;
      if (e.y >= 0 && e.x >= 0) {
        S r = blk(e, q, s.fl-1); folk(e, q, s.fl, r); r.D += Ksnow*r.snow+bare(r); float fo = fogat(max(r.fl, 1), q); vec3 Rs = R;
        R = mix(R*(1.-r.cov)+r.D, Kfog, r.cov*fo); R = mix(R, R*.35+r.kk*.6, r.key*.55);
        // between the strokes the sky comes through, more of it with every step from the shore
        R = mix(R, Rs, sk*step(.45, r1)*ss(4., 90., d)*.75*min(1., rp*2.)); body = r.cov*(1.-fo);
        lt = r.lit*(1.-fo)*ss(70., 8., d)*ss(.9, .45, wx3.w);
      }
      // a light in a window or on a post lies long and warm on the water
      if (wx3.w < .85) {
        vec2 q3 = vec2(p.x+(r2-.5)*(1.+d*.05)*rp+wv*.3, my-d*.42); ivec2 e3 = ivec2((q3-cam.xy)*cam.z);
        if (e3.x >= 0 && e3.x < int(size.x) && e3.y >= 0) {
          S r = blk(e3, q3, s.fl-1);
          if (r.lit > .3) {
            float a = r.lit*(1.-fogat(max(r.fl, 1), q3))*(1.-sk*.7)*ss(62., 4., d)*ss(.75, .3, wx3.w)*.6;
            if (a > lt) { lt = a; R = mix(R, r.D*1.15, a); }
          }
        }
      }
#ifdef MORE
      if (nf.x > 0) side(p);
#endif
      s.lit = max(s.lit, lt*.8);
      float g = s.wl, sh = (.80-.16*min(1., rp))*(2.-m.w), me = min(1., (2.-m.w)*10.), own = (1.-sh)*(1.-.55*me*body*ss(110., 10., d))*(1.-lt),
          gl = sk*step(.86, r2)*min(1., rp*1.6)*ss(6., 40., d);
      // own over .9: a river that is an ink of its own, the mirror goes out altogether
      s.D = mix(s.D, s.D*own+R*(sh+.06*me+.9*lt*(1.-me)), g); s.D *= 1.-.40*gl*g*max(me, .45);
      // white crests are bare paper: short, more of them near ; they are never the loudest thing on the page
      if (wx2.z > 20. && m.z > .01) {
        // fewer towards the far shore, and on water that is told as still (ripple)
        float th = .79+.07*ss(95., 12., d)+.11*(1.-min(1., m.z*2.86)), w = ss(20., 34., wx2.z)*min(1., .45+m.z*1.8),
            q = ss(th, th+.045, n2(vec2(p.x*(.070-.0004*d)+3., p.y*(.62-.004*d)))+.05*n2(p*vec2(.4, 1.7)));
        s.D *= 1.-.86*q*w*g*(1.-.6*body);
      }
      if (sunk > .3 && sunp.y < sky_.z+8.) {
        float c = abs(p.x+(vn(p.y*.27)-.5)*d*.16-sunp.x)/(5.+d*.24),
            z = ss(1., .25, c)*ss(.47, .55, n2(vec2(p.x*.050+st*.05, p.y*.80)))*sunk*(1.-.8*body*ss(60., 20., d));
        s.D = mix(s.D, Ksun*.6, z*.88*g);
      }
    }
  }
  s.D = s.D+Ksnow*s.snow+(s.wid > 0 ? vec3(0.) : bare(s)); vec3 D = s.D; float un = s.key*(1.-.35*s.snow); vec3 kk = s.kk; float fo = 0., fk = 0.;
  if (wx1.y > 0. && s.cov+s.key > .02) {
    // a body goes into the fog by as much as there is of it, and what stands before the water keeps its line
    int own; fo = fogsoft(c, p, max(s.bf, 1), own);
    if (s.fig > .004) {
      fo = mix(fo, fogat(max(s.ff, 1), p), min(1., s.fig));
      if (s.fig > .3) own = s.ff;
    }
    fk = fd[own].w < .5 && fd[own].x > .5 ? min(fo, fogat(own, p))*.55 : fo;
    // 167.y: fog takes the drawn line before the colour, so that no outline is left standing alone
    if (T(167, 4).y > .5) fk = ss(0., .34, fk);
  }
  D = mix(D, Kfog*mix(.93+.07*sg, sg, ss(.5, .2, fd[max(s.fl, 1)].x))*s.cov, fo); un *= 1.-fk;
  // heat: the feet of all that is far stand in a pale band ; nothing ripples
  if (wx3.z > .01 && s.cov > .02 && fd[max(s.fl, 1)].x < .4) {
    float h = wx3.z*ss(34., 3., sky_.z+4.-p.y)*.72; D = mix(D, Kfog*.8*s.cov, h); un *= 1.-h;
  }
  // hard rain takes the far shore, then lets it come again
  if (wx1.z > .55 && T(165, 4).z > 0. && s.cov > .02 && fd[max(s.fl, 1)].x < .45) {
    float z = fd[max(s.fl, 1)].x, m = T(165, 4).z*ss(.45, .2, z)*ss(26., -14., p.y-sky_.z-90.*z); D = mix(D, sky(vec2(p.x, sky_.z-3.), sg)*s.cov, m);
    un *= 1.-m;
  }
  bolt = 0.;
  if (s.cov < .995) {
    float f = wx1.y*ss(sky_.z-330.*wx1.y-60., sky_.z-20., p.y+18.*vn(p.x*.02))*.92; D += mix(sky(p, sg), Kfog*sg, f)*(1.-s.cov);
  }
#ifdef MORE
  // clouds that lie before the land: over their flat and all behind it. At the edge of a nearer flat they go as softly as the edge does
  if (nk.y > 0) {
    int n[4];
    for (int i = 0; i < 4; i++) n[i] = int(texelFetch(J2, clamp(c+ivec2(i == 0 ? 1 : i == 1 ? -1 : 0, i == 2 ? 1 : i == 3 ? -1 : 0), ivec2(0),
        ivec2(size)-1), 0).b*255.+.5);
    for (int i = 0; i < nk.x; i++) {
      float on = T(i*8+2, 4).y;
      if (on < .5) continue;
      int f = int(on+.5); float v = s.bf <= f ? 2. : 0.;
      for (int j = 0; j < 4; j++) if (n[j] <= f) v += 1.;
      v /= 6.;
      if (s.fig > .004) v = mix(v, s.ff <= f ? 1. : 0., s.fig);
      if (v > 0.) lay(i, p, sg, v, D, un);
    }
  }
#endif
  // open ground (ink with ground:1) when it is wet: long level strokes of the knife that carry the sky, strong up the street and fewer towards us ;
  // and under a low sun one soft wipe of its gold
  if (s.gd > .2 && wx2.y > .05 && s.fig < .5) {
    float w = s.gd*(1.-s.fig)*ss(.05, .6, wx2.y)*(1.-wx2.x), v = .62*n2(vec2(p.x*.021+2., p.y*.34))+.38*n2(vec2(p.x*.055, p.y*.95+7.)),
        e = ss(320., 30., p.y-sky_.z);
    D = mix(D, D*.55+sky(vec2(p.x, sky_.z-26.), sg)*.45, w*ss(.50-.08*e, .62-.06*e, v)*(.30+.50*e)); vec4 lo = T(162, 4);
    // 162: the low sun in the wet street: x at the horizon, how much, its lean ; 163 its colour
    if (lo.y > .01) {
      float b = p.y-sky_.z-52., c = abs(p.x-lo.x-lo.z*b+4.*(vn(p.y*.31)-.5))/(17.+b*.16);
      D = mix(D, D*.15+T(163, 4).rgb*.9, w*lo.y*ss(1.2, .1, c+(v-.5)*2.2)*ss(-6., 26., b)*ss(170., 80., b)*.9);
    }
  }
  for (int i = 0; i < nl; i++) {
    vec4 l = lp[i], q = lq[i];
    if (l.w <= 0.) continue;
    // a soft lamp (soft:1): its light is one wipe with the grain, on the walls behind it and in one pool on the ground ; what stands in the pool
    // stays dark and has a thin warm edge towards it
    if (q.x < 0.) {
      float on = l.w*(1.-s.cov*step(fd[max(s.fl, 1)].w, -1.5))*step(.25, fd[max(s.fl, 0)].x)*(1.-fd[max(s.fl, 0)].y),
          gr = .4*n2(p*vec2(.030, .62))+.6*n2(p*vec2(.05, 1.7));
      vec2 v = p-l.xy;
      if (s.fig > .3) {
        vec2 u = l.xy-p+vec2(0., -26.);
        float z = length(v), o_ = texelFetch(FA, clamp(c+ivec2(normalize(u)*max(1., 1.15*cam.z)), ivec2(0), ivec2(size)-1), 0).a;
        D = mix(D, D*.25+Kwarm*.40, (1.-o_)*s.fig*on*ss(115., 22., z)*.58);
      } else {
        float g = length(v*vec2(1., 1.12))/(l.z*3.9)+(gr-.5)*.30, a = pow(clamp(1.-g, 0., 1.), 1.15)*.98*(1.-s.gd)*(1.-s.mt)*(1.-min(1., s.lit));
        vec2 e = (v-vec2(0., q.z))/abs(q.xy); float r = length(e)+(gr-.5)*.36;
        a = max(a, (ss(1.12, .55, r)*.46+ss(.72, .2, r)*.22)*s.gd*(q.y < 0. ? 1.42 : 1.)); a *= on*s.cov;
        D = mix(D, q.y < 0. && s.gd > .2 ? D*.06+Kwarm*.86 : D*.32+Kwarm*.44, a); un *= 1.-.4*a;
        if (q.w > .1 && s.gd > .2) {
          vec2 k = v-vec2(0., q.z);
          float z = ss(1., .2, abs(k.x+(gr-.5)*16.)/(abs(q.x)*.42+max(k.y, 0.)*.10))*exp(-max(k.y, 0.)/46.)*ss(-6., 4., k.y)*ss(.47, .60,
              n2(vec2(k.x*.035+3., k.y*.62+l.x)));
          D = mix(D, D*.2+Kwarm*.46, z*q.w*on*s.gd*.9);
        }
      }
      float n = length(v)/l.z;
      // a pool that lies above its lamp (third number under 0): light thrown out of a room, no lamp is seen
      if (q.z > -.01) D = mix(D, lc[i]*.5, ss(.62, .10, n)*.42*l.w*(1.-s.mt)*(1.-.75*s.fig));
      continue;
    }
    // no light of a lamp on a flat that is called unlit
    float lit = 1.-s.cov*step(fd[max(s.fl, 1)].w, -1.5); vec2 e = (p-l.xy-vec2(0., q.z))/q.xy;
    float r = length(e)+(n2(p*vec2(.12, .5))-.5)*.16, a = lit*(ss(1., .82, r)*.34+ss(.62, .45, r)*.30)*step(.25, fd[max(s.fl, 0)].x)*(1.-fd[max(s.fl,
        0)].y)*s.cov*l.w;
    D = mix(D, D*.34+Kwarm*.42, a); un *= 1.-.3*a;
    // on wet ground the light runs long towards us, in broken strokes
    if (q.w > .1 && q.x > 1. && fd[max(s.fl, 0)].y < .5) {
      vec2 k = p-l.xy-vec2(0., q.z);
      if (k.y > -3. && k.y < 150.) {
        float br = ss(.34, .60, n2(vec2(k.x*.06+3., k.y*.42+l.x))), z = ss(1., .35, abs(k.x+(vn(k.y*.5)-.5)*5.)/(q.x*.13+k.y*.07))*exp(-max(k.y,
            0.)/60.)*br*q.w*l.w*lit*step(.25, fd[max(s.fl, 0)].x)*s.cov;
        D = mix(D, D*.25+Kwarm*.45, z*.85);
      }
    }
    float g = length(p-l.xy)/l.z, b = (ss(1., .9, g)*.22+ss(.6, .5, g)*.22)*l.w*(1.+wx1.y); D = mix(D, lc[i]*.55, b);
  }
  float dn = wx3.w, hd = s.cov > .4 ? fd[s.fl].x : 0., ho = s.cov > .4 && fd[s.fl].y > .5 ? 0. : 1.;
  // the rain: 160 its own ink, .a how much of it (0: the rule, darker by day and pale by night) ; 161 how close the strokes stand, far, middle,
  // near, and how broad the near ones are
  if (wx1.z > 0. && T(165, 4).x > .5) {
    vec4 Kr = T(160, 4);
    float r = .35+.65*wx1.z, dz = T(165, 4).w, a = dz > .5 ? shf(p, 4.5, 19., .17, .62, 20)*.75 : hd < .9 ? shf(p, 6., 50., .19, r*.80, 20)*.62 : 0.,
        b = dz > .5 ? shf(p, 9., 30., .21, .55, 24)*.8 : shf(p, 9., 92., .28, r*.62, 24)*.85, e = dz > .5 ? 0. : shf(p, 21., 150., .46, r*.62, 28),
        x = max(max(a, b), e)*ho;
    D = mix(D, mix(mix(vec3(.02), D*.55+Kline*.30, dn), Kr.rgb, Kr.a), x*.82); un *= 1.-.5*x;
  } else if (wx1.z > 0.) {
    vec4 Kr = T(160, 4), n = T(161, 4);
    float r = wx1.z, a = hd < .45+T(182, 4).z && n.x > 0. ? rnl(p, 5., 34., .16, r*.55*n.x, 20)*.6 : 0., b = hd < .8+T(182, 4).z && n.y > 0.
        ? rnl(p, 11., 62., .24, r*.6*n.y, 24)*.8 : 0., e = rnl(p, 31., 120., .36*n.w, r*.62*n.z, 28);
    float x = max(max(a, b), e)*ho; D = mix(D, mix(mix(vec3(.02), D*.55+Kline*.30, dn), Kr.rgb, Kr.a), x*.75); un *= 1.-.5*x;
  }
  if (wx1.w > 0.) {
    float f = wx1.w, a = max(hd < .3 ? flk(p, 8., .55, f*.9, 32, 1.1) : 0., hd < .55 ? flk(p, 13., .85, f*.8, 36, 1.9) : 0.);
    a = max(a, hd < .85 ? flk(p, 24., 1.45, f*.72, 40, 3.1) : 0.); a = max(a, flk(p, 58., 2.7, f*.5, 44, 5.3))*ho; D = mix(D, Kflake, a); un *= 1.-a;
  }
  // 167.z steam from a chimney or a cover (story.js steam): three wisps without a line, wiped thinner as they rise, leaning with the wind ; 168 x,
  // y, lean, number of its flat (from 1, the farthest) ; 169 its ink, length
  {
    vec4 z7 = T(167, 4);
    if (z7.z > .01) {
      vec4 a8 = T(168, 4), a9 = T(169, 4); float H = a8.y-p.y, u = H/a9.w;
      if (H > 0. && u < 1. && abs(p.x-a8.x) < 70. && (s.cov < .5 || float(s.fl) <= a8.w+.1)) {
        float w = 0.;
        for (int i = 0; i < 3; i++) {
          float q = float(i), k = a8.x+a8.z*H*(.75+.25*u)+((vn(H*.060+q*5.3+z7.w*.7)-.5)*.62+(q-1.)*.13)*H*.62+(vn(H*.23+q*9.1+z7.w)-.5)*1.6*min(1.,
              H*.1), r = (.75+.052*H)*(1.-.24*q)*sqrt(1.+a8.z*a8.z*.6), d = abs(p.x-k)/r;
          w = max(w, ss(1., .35, d)*mix(1., ss(.36, .62, vn(H*.125+q*7.7+z7.w*1.3)), ss(.10, .38, u))*(1.-.35*q));
        }
        w *= .80*pow(1.-u, 1.15)*z7.z; D = mix(D, a9.rgb, w); un *= 1.-w;
      }
    }
  }
  un *= 1.-.8*bolt*step(s.cov, .5); un = min(1., un); float dT = dot(D, vec3(.30, .55, .15)); vec3 Dk = D*(1.-.74*un)+kk*un;
  float t = dot(Dk, vec3(.30, .55, .15));
  if (t > 1.5) { float z = 1.5+.9*(1.-exp((1.5-t)/.9)); Dk *= z/t; }
  vec3 c3 = paper*exp(-Dk);
  // behind the words and the number the sky keeps away from the middle tones: contrast by rule. One soft slope from the top of the words to well
  // under the number
  bool q1 = qb1.w > qb1.y && qb3.y > qb3.x, q2 = qb2.w > qb2.y && qb3.w > qb3.z;
  if ((q1 || q2) && ho > .5) {
    // a flat that is plain keeps its own light and dark under the words
    float whole = fd[max(s.fl, 1)].w < -.5 && fd[max(s.fl, 1)].w > -1.5 || fd[max(s.fl, 1)].w < -2.5 ? s.cov : 0.;
    // plain:2 only below the words, plain:3 only below the number too: on a small page they run over it
    float pl = fract(-fd[max(s.fl, 1)].w);
    if (pl > .1) {
      float yb = pl > .3 ? max(qb1.w, qb2.w) : qb1.w; whole *= ss(yb-2., yb+10., p.y);
    }
    float y0 = q1 ? qb1.y : qb2.y, y1 = q2 ? qb2.w : qb1.w, w = ss(y0-50., y0-4., p.y)*ss(y1+qb1.z, y1-2., p.y), near = qb1.x;
    vec2 a = q1 ? qb3.xy : qb3.zw;
    // a pale number under them keeps the same ground as they do
    bool wipe = band.w > .5 && q1, dkn = q2 && qb3.z > .1645, pale = q1 && qb3.y < .2 && (dkn || !q2);
    // Only a dark number asks for so much light. A pale one whose ink has just turned, or soon will, is lifted a little and never opened.
    bool turn = q1 && qb3.y < .2 && q2 && !dkn && qb3.z > 0., over = (pale && dkn || turn) && qb2.y > qb1.w-4.;
    // beside a dark number its light ground fades out: whole at its box, gone ninety units from it ; and the further from it, the softer it begins.
    // Where the place beside it is hardly too dark (a clear sky) the whole row is lifted: a light spot round the number would show more than that.
    // Measured without the grain, else the grain grows
    float dx = max(max(qb2.x-p.x, p.x-qb2.z), 0.), aside = mix(1.-ss(2., 90., dx), 1., dkn ? ss(.28, .66, dot(pow(paper*pow(clamp(c3/paper, .001, 1.),
        vec3(1./clamp(sg, .5, 1.6))), vec3(2.2)), vec3(.2126, .7152, .0722))/qb3.z) : 1.);
    // Where a pale headline hangs over such a number, the bare sky is lifted over the whole row: a corner would show beside the number.
    if (over) aside = mix(1., aside, s.cov);
    float beside = dkn
        ? aside*mix(ss(qb2.y-8.-.2*dx, qb2.y+9.+1.1*dx, p.y), 1., step(.999, aside)) : 1.;
    if (wipe) {
      bool dk = a.x > .1699;
      // the place names stand pale on the band; between them and the date the band is wiped out, and the ground comes up softly to what dark letters
      // need
      float t = ss(band.x+12., band.x+23., p.y);
      // under dark words, and near the turn of the ink under pale ones too, the ground is lifted: it begins to rise behind the names already and goes on
      // without a step, or a straight seam lies across the sky at dusk
      float rise = dk ? 1. : ss(0., .35, near);
      if (p.y < band.x+13.) a = vec2(rise > 0. ? min(.13, a.x)*rise*pow(clamp((p.y-band.x+34.)/47., 0., 1.), 2.4) : -1., .138);
      else if (a.x > .1699) a = mix(vec2(mix(.13, mix(.242, max(.242, a.x), ss(band.x+26., band.x+80., p.y)), t), 9.), vec2(mix(.13, a.x, t), a.y), near);
      else if (a.x > 0.) a.x = mix(min(.13, a.x), a.x, ss(band.x+13., band.x+60., p.y));
      w = max(w, step(p.y, band.x+13.));
      // 167.x: the sky of this city tells its own band ; between the names and the date it only bends, without a step. Only where the words are
      // dark: under pale ones a bright hairline came out of it
      if (mod(T(167, 4).x, 2.) > .5 && dk) {
        float v = pow(clamp((p.y-band.x+18.)/36., 0., 1.), 2.2); a = vec2(mix(-.02, max(.215, min(a.x, .242)), v), mix(.150, 9., v*v*v));
        if (p.y > band.x+20.) a.x = .235;
      }
    }
    // a dark number hung under a pale headline: its light ground begins at its head, else it would stand dark on dark there
    vec2 z = mix(a, q2 ? vec2(qb3.z*beside, qb3.w) : a, ss(qb1.w-2., max(qb1.w+24., mix(qb2.y, qb2.w, .7)), p.y));
    if (over) {
      float t = ss(max(qb2.y-16., qb1.w-4.), max(qb2.y+14., qb1.w+34.)+min(1.1*dx, 99.*(1.-aside)), p.y);
      // it begins softly behind the headline already
      z.x = max(mix(min(.05, .3*qb3.z), qb3.z, t)*ss(0., .12, t), qb3.z*pow(clamp((p.y-qb1.w+130.)/(max(qb2.y-qb1.w, 20.)+144.), 0., 1.), 2.2))*aside;
    }
    // above it nothing is lifted
    // UNDER PALE WORDS THE SKY OPENS EVENLY TO THE EYE, no band and no step. The sky itself comes back in equal ratios over a long way (ks), a cloud
    // that rises
    // from below over a short one (kc): it keeps its head
    float kc = 1., ks = 0.;
    if (pale) {
      kc = 1.-ss(qb1.w-6., qb1.w+20., p.y); ks = 1.-ss(qb1.w-6., max(qb2.y+85., qb1.w+100.), p.y); z.y = a.y;
    }
    // the print keeps its grain there, and under dark letters a rest of its clouds
    z *= clamp(1.+.5*(1.-sg), .85, 1.15); z.x *= pow(clamp(dot(pow(c3, vec3(2.2)), vec3(.2126, .7152, .0722))/max(z.x, .01), .05, 1.), .08*(1.-near));
    float wt = ss(y0-50., y0-4., p.y)*(1.-bolt)*(1.-whole); w *= (1.-bolt)*(1.-whole);
#ifdef MORE
    w *= 1.-held*(1.-s.cov); wt *= 1.-held*(1.-s.cov);
#endif
    if (moonp.z > 0. && moonp.w < .99) {
      float md = 1.-disc(p, vec3(moonp.xy, moonp.z+.5))*moonk; w *= md; wt *= md;
    }
    if (max(w, wt*ks) > 0.) {
      const vec3 E = vec3(.2126, .7152, .0722); vec3 l3 = pow(c3, vec3(2.2)); float l = dot(l3, E);
      // what must be much deeper than it is goes to violet near the turn of the ink, as a sky does at that hour ; under pale words it goes to the
      // colour that the
      // sky has at its top. Never to brown: that is what a cream cloud becomes when it is only darkened
      float f = mix(1., min(1., z.y/l), w*kc);
      if (ks > 0. && s.cov < .99) {
        // the bare sky, without its clouds ; under the words it opens from what it was at the last of them: a sky that is pale by itself further
        // down stays so ; and a dark number gets the light it needs
        float ls = dot(pow(paper*exp(-skyrow(min(p.y, qb1.w))), vec3(2.2)), E), lh = max(dot(pow(paper*exp(-skyrow(p.y)), vec3(2.2)), E), .01),
            up = dkn ? min(1., 1.3*qb3.z/lh)*ss(max(qb2.y-16., qb1.w-4.), max(qb2.y+14., qb1.w+34.), p.y) : 0.;
        // a cloud, much lighter than the sky it stands in, is left alone by this
        f = min(f, mix(max(max(pow(min(1., z.y/ls), wt*ks), up), min(1., z.y/l)), 1., max(s.cov, ss(1.35, 2.2, l/lh))));
      }
      if (f < 1.) {
        c3 *= pow(f, 1./2.2)*mix(vec3(1.), vec3(.89, .97, 1.13), near*(1.-f));
        if (pale && s.cov < .99) {
          vec3 u = pow(paper*exp(-skyrow(sky_.x+2.)), vec3(2.2)); float lu = dot(u, E), lt = max(dot(pow(c3, vec3(2.2)), E), .002);
          // a dark sky gives its hue, not its whole depth of colour, and the less the lighter the place: no blue glow where a cloud comes back
          vec3 v = mix(pow(max(u, vec3(1e-4))/max(lu, 1e-4), vec3(min(1., 1.25*lu/lt))), pow(vec3(.76, 1., 1.40), vec3(min(1., .22/lt))),
              ss(.9, 1.2, u.r/max(u.b, 1e-4)));
          // and a sky that is not blue at its top gives slate
          c3 = mix(c3, pow(min(v*lt/dot(v, E), vec3(.95)), vec3(1./2.2)), .85*ss(.05, .6, 1.-f)*(1.-s.cov));
        }
        l3 = pow(c3, vec3(2.2)); l = dot(l3, E);
      }
      if (l < z.x) {
        // first a lighter print of the same colour, not chalk
        float up = wipe ? 1. : near; l3 = min(l3*mix(1., min(z.x/max(l, .01), 2.2), w*up), vec3(.95)); c3 = pow(l3, vec3(1./2.2));
        l = dot(l3, vec3(.2126, .7152, .0722));
        if (l < z.x-.002) {
          float k = (z.x-l)/(max(.2, dot(pow(paper, vec3(2.2)), vec3(.2126, .7152, .0722)))-l);
          c3 = pow(mix(l3, mix(pow(paper, vec3(2.2)), min(l3/max(l, .004)*.8, vec3(.95)), wipe ? .65*max(ss(0., .35, near), step(.17, qb3.x)*(1.-ss(band.x+13., band.x+45., p.y))) : 0.), clamp(k*w, 0., 1.)), vec3(1./2.2));
        }
      }
    }
  }
  // the ground under the strip of hours carries pale letters at every hour
  if (foot.z > 0.) {
    float w = ss(foot.x, foot.y, p.y);
    if (w > 0.) {
      vec3 l3 = pow(c3, vec3(2.2)); float l = dot(l3, vec3(.2126, .7152, .0722));
      {
        // and is quiet: what lies there keeps half of its contrast
        float t = min(l, foot.z); t = mix(t, foot.z*.55, .55*w); float k = t/max(l, .004); k = min(k, 3.);
        c3 = mix(c3, pow(l3*k, vec3(1./2.2))*mix(vec3(1.), vec3(.93, .99, 1.08), ss(.2, .7, l)), w);
      }
    }
  }
  o = vec4(c3*texelFetch(pap, c, 0).rgb*1.2, 1.);
}
"""

    /**
     * [LAST] with what the words [on] stand for and nothing else: `MORE` the city's own clouds, and fronts; `PANES` windows one by one; `CASTS` a room lit from inside. What a city does not
     * have is not in its text, so it costs neither the compiler nor the chip anything.
     */
    private fun last(on: Set<String>): String {
        val open = ArrayList<Boolean>()
        return HEAD + CHANCE + LAST.lineSequence().filter { line ->
            when {
                line.startsWith("#ifdef ") -> { open += line.substring(7) in on; false }
                line == "#else" -> { open += !open.removeAt(open.lastIndex); false }
                line == "#endif" -> { open.removeAt(open.lastIndex); false }
                else -> open.all { it }
            }
        }.joinToString("\n")
    }

    /** The last pass for a print without a front and without a cloud of the city's own: all that a pack for engine 1 ever asks for. */
    val FRAME = last(emptySet())

    /** The editions of the last pass. [more]: this print has a front or a cloud of the city's own; [panes]: the city has windows one by one; [casts]: and a lamp that lights a room. */
    fun frame(more: Boolean, panes: Boolean, casts: Boolean = false): String =
        if (!more && !panes && !casts) FRAME else last(setOfNotNull("MORE".takeIf { more }, "PANES".takeIf { panes }, "CASTS".takeIf { casts }))

    /** A finished picture over another, so strong as `part` says. */
    const val OVER = HEAD + """uniform sampler2D pic; uniform float part; out vec4 o;
void main() { o = vec4(texelFetch(pic, ivec2(gl_FragCoord.xy), 0).rgb*part, part); }
"""

    /** The textures of a program, in the order in which they are declared: that is the unit each one reads. */
    fun samplers(text: String): List<String> =
        Regex("""uniform sampler2D ([^;]+);""").findAll(text).flatMap { it.groupValues[1].split(',') }.map { it.trim() }.toList()
}
