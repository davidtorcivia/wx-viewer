// node scripts/river/bake.js: the lights and the wood of the living river as numbers for the app.
// lights.js says with which inks every hour is printed, press.js is the press of the web page, scene.json lists the blocks.
// The golden file holds what press.js itself hands to the graphics chip at a number of hours; LiveRiverTest compares.
const fs = require('fs'), path = require('path'), crypto = require('crypto');
const app = path.join(__dirname, '../../app/src');
const out = path.join(app, 'debug/assets/river/river.bin'), golden = path.join(app, 'testDebug/resources/river-golden.bin');
const read = f => fs.readFileSync(path.join(__dirname, f), 'utf8');

/* ---- load the two scripts of the page. The ways of the people are private to lights.js, so they are handed out here */
const root = {};
let source = read('lights.js');
const mark = 'const API={';
if (source.split(mark).length !== 2) throw Error('lights.js has changed its last line');
new Function('window', 'module', source.replace(mark, 'const API={TRIPS,GEESE,whoIsThere,'))(root, undefined);
new Function('window', read('press.js').replace('//TILES//', ''))(root);
const { LIGHT, LIGHTS, SWAP, TRIPS, GEESE, whoIsThere, SUN, MOON, LIFE, WORDS, NUMS, TOPS, LivePress } = root;
const SC = JSON.parse(read('scene.json'));
const press = Object.assign(Object.create(LivePress.prototype), { SC, B: { scene: SC } });
press.def = { calm: press.defaults('calm'), storm: press.defaults('storm') };
const SETS = ['storm', 'calm'], CLOUDS = Object.keys(SC.clouds).filter(n => n !== 'size');
const must = (ok, what) => { if (!ok) throw Error(what); };

/* ---- the file: named rows of 32-bit numbers or of words */
const parts = [];
const put = (name, values) => parts.push([name, Array.from(values)]);
function save(file, all) {
  const b = [Buffer.from('RIVER1\n')];
  const word = s => { const t = Buffer.from(s, 'utf8'), n = Buffer.alloc(2); n.writeUInt16BE(t.length); b.push(n, t); };
  const int = v => { const n = Buffer.alloc(4); n.writeInt32BE(v); b.push(n); };
  int(all.length);
  for (const [name, v] of all) {
    word(name);
    const words = typeof v[0] === 'string';
    b.push(Buffer.from([words ? 1 : 0]));
    int(v.length);
    if (words) v.forEach(word);
    else {
      const f = Buffer.alloc(v.length * 4);
      v.forEach((x, i) => { must(Number.isFinite(x), `${name}[${i}] is ${x}`); f.writeFloatBE(x, i * 4); });
      b.push(f);
    }
  }
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, Buffer.concat(b));
}
const hash = crypto.createHash('sha256');
for (const f of ['lights.js', 'press.js', 'scene.json', 'bake.js']) hash.update(read(f));
const source256 = hash.digest('hex');
put('source', [source256]);
put('swap', [SWAP]);

/* ---- one row of numbers for every key hour. Inks are kept as densities, which mix in a straight line as inks do */
const K = c => c.slice(0, 3).map((v, i) => {
  const q = v / SC.calm.paper[i];
  must(v >= 1 && q > .004 && q < 1.35, 'an ink outside what the press can hold: ' + c);
  return -Math.log(q);
});
const ink = c => [...K(c), c[3] ?? 1];
const SLOTS = [];
for (const r in LivePress.SLOT) LivePress.SLOT[r].forEach((q, i) => SLOTS.push([r, q, i]));
const BARE = { sky: 1, water: 1, things: 1 };
function row(full, set, list) {
  const L = press.fill({ ...full, set, inks: full['inks_' + set], wipes: full['wipes_' + set], figures: [], clouds: [] });
  const w = L.wipes, m = w.mist, S = SC[set], g = [];
  const col = (name, v) => g.push([name, v]);
  col('paper', L.paper.map((v, i) => v * S.paper[i] / [227, 217, 188][i] / 255));
  for (const n of ['deep', 'stars', 'hills', 'foot']) col(n, [L[n]]);
  col('wind', [L.wind.mph]);
  for (const n of ['sun', 'moon']) { col(n + '.a', [L[n].a]); col(n + '.ink', ink(L[n].ink)); col(n + '.path.a', [L[n].path.a]); col(n + '.path.ink', ink(L[n].path.ink)); }
  col('moon.phase', [L.moon.phase]);
  col('lamp.a', [L.lamp.a]); col('lamp.water', [L.lamp.water]); col('lamp.ink', ink(L.lamp.ink));
  for (const n of ['amount', 'white', 'from']) col('rain.' + n, [L.rain[n]]);
  col('rain.ink', ink(L.rain.ink));
  for (const n of ['s', 'shift', 'bars', 'x', 'amount']) col('cloud.' + n, [L.cloud[n]]);
  for (const n of ['bar', 'lit', 'ink', 'grey']) col('cloud.' + n, ink(L.cloud[n]));
  for (const n of ['far', 'low']) col('mist.' + n, [m[n].y, m[n].h, m[n].a]);
  col('mist.river', [m.river.a, m.river.rise]); col('mist.ink', ink(m.ink));
  must(!w.water.near, 'the near water is not in the app yet');
  must(Object.keys(L.inks).filter(n => n.startsWith('smoke.')).length === 2, 'smoke');
  col('smoke.key', K(L.inks['smoke.key'])); col('smoke.veil', K(L.inks['smoke.veil']));
  const inks = new Array(IDS * 4).fill(0);
  for (const n in S.blocks) if (!/lamp/.test(n) || n === 'window.lamp') {
    const c = ink(L.inks[n]); c[3] *= S.blocks[n].load ?? 1; c.forEach((v, i) => { inks[S.blocks[n].id * 4 + i] = v; });
  }
  col('inks', inks);
  const pulls = [];
  for (const [r, q] of SLOTS) {
    const v = (w[LivePress.GROUP[r]] || {})[BARE[r] ? q : r + '.' + q];
    if (!v) { pulls.push(...new Array(11).fill(0)); continue; }
    must(v.xc == null, 'a wipe with its own middle');
    pulls.push(...K(v.ink), v.s, v.b || 0, v.y0, v.y1, v.p || 1.25, v.ang || 0, v.r0 || 0, v.r1 || 0);
  }
  col('pulls', pulls);
  const c = full.cl;
  col('clouds', CLOUDS.flatMap(n => { must(c[n], 'no cloud ' + n); const k = c[n]; return [k.s, k.x, k.y, ...ink(k.ink), ...ink(k.ink2 || k.ink), ...ink(k.lit)]; }));
  col('cloud.order', CLOUDS.map(n => Object.keys(c).indexOf(n)));
  list.push(g);
}
const IDS = 1 + Math.max(...SETS.flatMap(s => Object.values(SC[s].blocks).map(b => b.id)));
let columns = null;
for (const set of SETS) {
  const keys = LIGHTS.filter((k, i) => set === 'storm' ? k.h < SWAP || LIGHTS[i - 1].h < SWAP : k.h >= SWAP || LIGHTS[i + 1].h > SWAP), rows = [];
  for (const k of keys) row(k, set, rows);
  const names = rows[0].map(c => c[0]), sizes = rows[0].map(c => c[1].length);
  if (columns) must(columns === names + '/' + sizes, 'the two cuttings have other columns');
  else { put('columns', names); put('columns.size', sizes); }
  columns = names + '/' + sizes;
  put(`light.${set}.h`, keys.map(k => k.h));
  put(`light.${set}.name`, keys.map(k => k.name));
  // Column by column: most of them hardly change, so the package packs them small.
  const flat = rows.map(r => r.flatMap(c => c[1]));
  put(`light.${set}`, flat[0].flatMap((_, i) => flat.map(r => r[i])));
}
put('clouds', CLOUDS);
put('clouds.box', CLOUDS.flatMap(n => [SC.clouds[n].at, SC.clouds[n].y0, SC.clouds[n].h, SC.clouds[n].top]));
put('sun', SUN.flatMap(r => r.slice(0, 4)));
put('moon', MOON.flat());
put('smoke', LIFE.smoke.flat());
for (const [n, t] of [['words', WORDS], ['numeral', NUMS], ['top', TOPS]]) put('text.' + n, t.flatMap(([h, c]) => [h, ...c]));

/* ---- people and animals go in whole steps, so all they do is a list: from this hour on, this pose stands here */
const names = {}, gestures = [], beat = b => b || [];
for (const s of SETS) names[s] = Object.keys(SC[s].figures);
const gesture = (set, c) => {
  if (!c.alt) return -1;
  const g = [names[set].indexOf(c.alt), c.every, beat(c.beat).length, ...beat(c.beat), c.alt2 ? names[set].indexOf(c.alt2) : -1, beat(c.beat2).length, ...beat(c.beat2)];
  const key = g.join();
  let i = gestures.findIndex(x => x.join() === key);
  return i < 0 ? gestures.push(g) - 1 : i;
};
const every = [...TRIPS], birds = [...GEESE];
for (const set of SETS) {
  const walks = [...every.filter(t => t[0] === set).map(t => ({ trip: t, from: Math.max(0, t[5][0][0] - .02), to: Math.min(48, t[5][t[5].length - 1][0] + .02) }))];
  if (set === 'calm') for (const g of birds) walks.push({ bird: g, from: Math.max(0, g - 8), to: Math.min(48, g + 4) });
  const events = [], starts = [];
  for (const w of walks) {
    TRIPS.length = GEESE.length = 0;
    if (w.trip) TRIPS.push(w.trip); else GEESE.push(w.bird);
    const at = h => {
      const c = whoIsThere(set, h)[0];
      if (!c) return [-1, 0, 0, 0, -1];
      const f = names[set].indexOf(c.name);
      must(f >= 0, 'no figure ' + c.name);
      return [f, c.at[0], c.at[1], (c.flip ? 1 : 0) + (c.house ? 2 : 0), gesture(set, c)];
    };
    starts.push(events.length / 6);
    let last = at(w.from), h0 = w.from;
    events.push(w.from <= 0 ? -1 : 0, ...last);
    const STEP = .0005;
    for (let i = 1; h0 < w.to; i++) {
      const h = Math.min(w.to, w.from + i * STEP), v = at(h);
      if (v.join() !== last.join()) {
        let a = h0, b = h;
        for (let k = 0; k < 40; k++) { const c = (a + b) / 2; if (at(c).join() === last.join()) a = c; else b = c; }
        must(at(b).join() === v.join(), `two steps within ${STEP} h at ${b}`);
        events.push(b, ...v); last = v;
      }
      h0 = h;
    }
    if (w.to < 48) must(last[0] === -1, 'somebody stays behind at ' + w.to);
  }
  put(`walks.${set}`, starts);
  put(`steps.${set}`, events);
}
TRIPS.length = GEESE.length = 0; TRIPS.push(...every); GEESE.push(...birds);
put('gestures.at', gestures.map((g, i) => gestures.slice(0, i).reduce((n, x) => n + x.length, 0)));
put('gestures', gestures.flat());

/* ---- the wood: planks, wipes, figures of both cuttings, as cutting() of press.js lays them on the bench */
const { ROWS } = LivePress, clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x));
const rnd = s => { let z = (s * 7919) % 2147483647 || 1; return () => (z = (z * 16807) % 2147483647) / 2147483647; };
const TOP = { sky: -16, hills: 360, far: 414, farm: 428, meadow: 465, sand: 590, water: 420, slope: 600, foot: 715, straw: 575 };
for (const set of SETS) {
  const S = SC[set], planks = [], rows = new Float64Array(24 * 4 * 200), st = set === 'storm';
  must(S.size[0] === 824 && S.size[1] === 1784, 'another size');
  const plank = (r, m) => {
    const c = m.ch;
    rows.set([...m.n, m.sd, m.cx, m.cy, m.flat, c.s, c.p, c.h, c.k, c.a * Math.PI / 180, c.q, c.f, c.m, c.g, c.d, c.o, c.b, Math.tan(clamp(m.ang, -.05, .05)), c.qz || 1, m.fleck, c.w], r * 96);
  };
  for (const n in S.blocks) if (S.blocks[n].meta) plank(S.blocks[n].id, S.blocks[n].meta);
  const rg = new Array(40).fill(0), rh = [...rg], rs = [...rg], nk = [...rg], set4 = (a, i, v) => v.forEach((x, j) => { a[i + j] = x; });
  for (const r in ROWS) {
    const pl = S.planks[r]; if (!pl) continue;
    const v = Object.values(pl);
    const a = r === 'water' ? pl.deep : st && r === 'sky' ? S.cloud.grey.meta : v[0];
    const b = r === 'water' ? pl.light || pl.deep : st && r === 'sky' ? S.cloud.black.meta : st && r === 'slope' ? S.planks.foot.ink : v[1] || v[0];
    const e = r === 'water' && pl.band || st && (r === 'slope' || r === 'straw') && S.planks.foot.ink || (r === 'slope' || r === 'foot') && pl.blue || r === 'sky' && v[0] || a;
    const ix = [a, b, e].map(m => { let j = planks.indexOf(m); if (j < 0) { j = planks.push(m) - 1; plank(130 + j, m); } return j; }), i = ROWS[r] * 4, c = e.ch;
    set4(rs, i, [130 + ix[2], 2 + ix[2], r === 'water' && pl.band ? -.0875 : 0, r === 'water' && pl.band ? 120 : 206]);
    set4(rg, i, [130 + ix[0], 130 + ix[1], 2 + ix[0], 2 + ix[1]]);
    set4(rh, i, [TOP[r], 3 * clamp(.45 + .55 * Math.max(c.p, .35) / .85, .5, 1.5), c.w, 0]);
    nk[i] = c.w;
  }
  put(`${set}.seed`, [S.seed]);
  put(`${set}.planks`, rows);
  put(`${set}.lattice`, planks.flatMap(m => [m.ch.m, m.sd]));
  for (const [n, v] of [['rg', rg], ['rh', rh], ['rs', rs], ['nk', nk]]) put(`${set}.${n}`, v);
  const hq = rnd(S.seed * 29 + 11); for (let i = 0; i < 4; i++) hq();
  const tb = 1 + (hq() - .6) * .055, tg = 1 + (hq() - .5) * .010;
  put(`${set}.tint`, [1, tg, tb]);
  put(`${set}.strip`, S.hills || S.trees);
  put(`${set}.figures`, names[set]);
  put(`${set}.figure`, names[set].flatMap(n => { const f = S.figures[n]; return [...f.size, ...f.sheet, ...f.foot]; }));
  const id = n => S.blocks[n]?.id || 0;
  put(`${set}.ids`, [id('window.lampx') || id('window.lamp'), id('door.lampx'), id('window.lamp'), id('lantern.light'), id('current.key'), id('hills.key'), id('fold.key'), id('hills.crest')]);
}
{
  const R = SC.storm.rain, b = [];
  R.lines.forEach((l, i) => { const rk = (i * .618034) % 1; for (let j = 0; j < 2; j++) b.push(l[0], l[1], l[2], l[3], l[4], (l[5] ? 1 : -1) * (l[6] || 40), rk * .53 + .01, i); });
  for (const [i, l] of R.lines.entries()) { const rk = (i * .618034 + .3) % 1; for (let j = 0; j < 2; j++) b.push(l[0] + 4.6 + 3 * ((i * .382) % 1), 2 - l[1], Math.max(190, l[2] - 40), Math.min(790, l[3] + 26), l[4] * .9, (l[5] ? 1 : -1) * (l[6] || 40), .56 + .43 * rk, i + 101); }
  put('rain', b);
}
/* the finished pictures for phones whose chip cannot print, and for the moment before it does */
put('stills', [0, 2, 4, 5.4, 6.4, 8, 10.9, 13, 15.2, 16, 17, 18.1, 20, 22.4, 24, 26.2, 27.2, 29, 29.75, 30.4, 31.5, 33, 34.5, 36, 38.5, 39.3, 39.8, 40.25, 41, 43, 45.8, 48]);
save(out, parts);

/* ---- what press.js itself sends to the chip at these hours */
const tests = [], sent = {};
const gl = new Proxy({}, { get: (_, k) => k === 'uniform4fv' || k === 'uniform3fv' ? (n, v) => { sent[n] = [...v]; } : /^uniform/.test(String(k)) ? (n, ...v) => { sent[n] = v; } : typeof k === 'string' && /^[A-Z]/.test(k) ? 0 : () => {} });
const anyName = new Proxy({}, { get: (_, k) => k });
const seen = [];
Object.assign(press, { gl, canvas: { width: 824, height: 1784 }, palData: new Float32Array(128 * 52 * 4), set: {}, turn(o, v) { o.v = v; } });
press.draw = (p, T, o, w, h, set) => { if (p === press.pf) set(anyName); };
press.pf = {};
const UNIFORMS = ['paper', 'sunp', 'moonp', 'sky2', 'glt', 'wnd', 'smk', 'misc', 'misc2', 'mst', 'nb', 'bars', 'bars2', 'nc', 'cw', 'cv', 'hill', 'foot', 'nearw'];
parts.length = 0;
put('source', [source256]);
const hours = [];
for (let i = 0; i <= 96; i++) hours.push(i / 2);
for (const k of LIGHTS) if (k.h % .5) hours.push(k.h);
hours.push(.003, .4, 1.09, 5.33, 6.61, 10.599, 10.62, 10.88, 12.59, 14.31, 17.123, 18.97, 23.07, 27.8, 28.87, 30.93, 32.61, 38.4, 41.37, 47.71);
hours.sort((a, b) => a - b);
hours.forEach((h, i) => {
  const L = LIGHT(h), o = press.set[L.set] = { c: [], nk: [], tint: [] };
  press.playing = i % 3 > 0; press.step = press.playing ? i * 7 : 0;
  for (const n in sent) delete sent[n];
  const full = press.fill(L);
  press.one(full, [0, 0, 0, 0]);
  const cells = [];
  for (let c = 0; c < 128 * 52; c++) { const v = press.palData.subarray(c * 4, c * 4 + 4); if (v.some(x => x)) cells.push(c, ...v); }
  tests.push([h, press.playing ? press.step : -1, L.set === 'storm' ? 1 : 0, o.v]);
  put(i + '.palette', cells);
  for (const n of UNIFORMS) put(`${i}.${n}`, sent[n] || []);
  const people = o.were.map(([n, x, y, , , flip, house]) => [names[L.set].indexOf(n), x, y, flip, house || 0]);
  put(i + '.people', people.flat());
  put(i + '.rain', [L.rain.angle, L.rain.amount, L.rain.white, L.rain.from]);
  put(i + '.text', [...L.text.ink, ...L.text.numeral, ...L.text.top]);
});
put('cases', tests.flat());
save(golden, parts);
console.log(`${hours.length} hours compared, ${fs.statSync(out).size} and ${fs.statSync(golden).size} bytes, inks ${IDS}`);
