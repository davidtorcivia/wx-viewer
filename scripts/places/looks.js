/* The finished first pictures of a city, sharp, printed by the web press out of its pack: <city>.looks beside <city>.pack.
   node scripts/places/looks.js <the kit> <pack> <out.looks> [folder for the single pictures]
   They stand on the page until the living print does. The hours and weathers are those of the small pictures in the pack, and so is who is in them: nobody.
   What falls, lightning, the sun's disc and the moon's are left out: rain and snow never stand, and where sun and moon are is only known on the day.
   The file has the same form as <city>.quick: city/QuickPack.kt. */
'use strict';
const fs = require('fs'), path = require('path'), crypto = require('crypto'), zlib = require('zlib');
const [, , kit, file, out, folder] = process.argv;
if (!out) { console.error('looks.js <the kit> <pack> <out.looks> [folder]'); process.exit(1); }
/* Dots to a unit of the drawing, and how fine. */
const DOTS = 1.3, FINE = .42;
/* As in cmd_build.js of the kit. */
const HOURS = { clear: [0, 4.7, 5.5, 6.2, 6.8, 8, 12.5, 16, 17.3, 18, 18.6, 19.3, 21], overcast: [0, 6.5, 12, 18.3], rain: [0, 12, 18.3], thunder: [15, 22], snow: [0, 12, 18], snowy: [0, 12, 18], fog: [0, 6.6, 12], ice: [12], smoke: [0, 12], heat: [14] };
const names = Object.entries(HOURS).flatMap(([w, all]) => all.map(h => w + '@' + h));
const X = require(path.resolve(kit, 'run.js'));
const crc = b => zlib.crc32 ? zlib.crc32(b) : table(b);
const T = Array.from({ length: 256 }, (_, n) => { for (let k = 0; k < 8; k++) n = n & 1 ? 0xEDB88320 ^ n >>> 1 : n >>> 1; return n >>> 0; });
const table = b => { let c = ~0; for (const v of b) c = T[(c ^ v) & 255] ^ c >>> 8; return ~c >>> 0; };
(async () => {
  const { b, p, errs } = await X.open(), bytes = fs.readFileSync(file);
  await X.load(p, [['light.js', X.R('light.js')], ...['codec', 'sheets', 'unpack', 'write'].map(f => [f + '.js', X.R('pack/' + f + '.js')])]);
  await p.evaluate(([b64, cums, deck]) => { window.PB = PACKER.read(Uint8Array.from(atob(b64), c => c.charCodeAt(0)), { cums, deck }); }, [bytes.toString('base64'), X.b64('page/cums.webp'), X.b64('page/deck.webp')]);
  await p.evaluate(s => (0, eval)(s), X.press());
  const [size, slides] = await p.evaluate(async DOTS => {
    const c = document.createElement('canvas'), M = PB.city.master, w = M[2] - M[0], h = M[3] - M[1];
    c.width = c.height = 8;
    window.P = await LivePress.open(c, { blocks: PB });
    P.quiet = true; P.playing = false; P.step = 0;
    P.cam = { x0: M[0], y0: M[1], wu: w, s: 1, w, slide: 1, quiet: null, band: null };
    const g = P.gl, names = new Map();
    for (const n of ['frame', 'more']) if (P.P[n]) for (const k in P.P[n].u) names.set(P.P[n].u[k], k);
    window.LEFT = new Set();
    const four = g.uniform4f.bind(g), fourv = g.uniform4fv.bind(g);
    const less = (l, v) => { const n = names.get(l); if (n === 'wx1_') { LEFT.add(n); return [v[0], v[1], 0, 0]; } if (n === 'sunp' || n === 'moonp') { LEFT.add(n); return [v[0], v[1], n === 'sunp' ? -99 : 0, v[3]]; } return v; };
    g.uniform4f = (l, ...v) => four(l, ...less(l, v));
    g.uniform4fv = (l, v, ...m) => fourv(l, v.length === 4 ? less(l, Array.from(v)) : v, ...m);
    const one = g.uniform1i.bind(g);
    g.uniform1i = (l, v) => one(l, names.get(l) === 'nz' ? (LEFT.add('nz'), 0) : v);
    /* As the kit prints the small ones: only what belongs to the house stays. */
    const S = PB.story, house = n => PB.flats.find(f => f.name === n)?.indoor;
    S.people = (S.people || []).filter(w => w.wx && w.soft && house(w.on) || w.wx && house(w.on));
    P.size(Math.round(w * 2), Math.round(h * 2));
    P.last = LIGHTS.at(PB, 0, { clock: 12, weather: 'clear', amount: .7 });
    await P.ready();
    /* Where the land goes with the page a tall page stands at slide 0, and there the sky is another part of the sheet: `clear@12~0`. */
    const slides = PB.city.slides || [1];
    return [[Math.round(w * DOTS), Math.round(h * DOTS)], slides.includes(0) ? [1, 0] : [1]];
  }, DOTS);
  const pieces = [];
  for (const slide of slides) for (const what of names) {
    const name = slide ? what : what + '~0';
    const [weather, clock] = what.split('@');
    const r = await p.evaluate(async ([weather, clock, [w, h], FINE, slide]) => {
      P.cam.slide = slide;
      const A = LIGHTS.at(PB, 0, { clock, weather, amount: .7 });
      P.last = A; await P.folk(A); if (P.fk) await P.fp; P.frame(A);
      const c = document.createElement('canvas'), x = c.getContext('2d');
      c.width = w; c.height = h; x.imageSmoothingQuality = 'high'; x.drawImage(P.canvas, 0, 0, w, h);
      return [c.toDataURL('image/webp', FINE).split(',')[1], P.cast.map(w => w.name), [...LEFT]];
    }, [weather, +clock, size, FINE, slide]);
    if (r[2].length < 4) throw Error('the press no longer says sun, moon, rain and lightning by these names: ' + r[2]);
    pieces.push([name, Buffer.from(r[0], 'base64')]);
    if (folder) { fs.mkdirSync(folder, { recursive: true }); fs.writeFileSync(path.join(folder, name + '.webp'), pieces.at(-1)[1]); }
  }
  await b.close();
  for (const e of errs.slice(0, 6)) console.log('ERROR', e);
  if (errs.length) process.exit(1);
  const int = v => { const o = Buffer.alloc(4); o.writeInt32BE(v | 0); return o; };
  const index = [int(pieces.length)]; let at = 0;
  for (const [name, v] of pieces) { const n = Buffer.from('look ' + name), l = Buffer.alloc(2); l.writeUInt16BE(n.length); index.push(l, n, int(at), int(v.length), int(0), int(crc(v))); at += v.length; }
  const list = Buffer.concat(index);
  fs.writeFileSync(out, Buffer.concat([Buffer.from('CITYQUIK'), int(1), crypto.createHash('sha256').update(bytes).digest(), int(list.length), int(crc(list)), list, ...pieces.map(v => v[1])]));
  console.log(`${out}  ${pieces.length} pictures of ${size.join(' x ')}, ${(fs.statSync(out).size / 1e6).toFixed(2)} MB`);
})().catch(e => { console.error(e); process.exit(1); });
