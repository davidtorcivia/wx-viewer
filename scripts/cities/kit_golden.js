/* WHAT THE WEB PRESS MAKES OF A PACK, FOR THE APP'S OWN PRESS TO BE HELD AGAINST. Prints for proof.js, and numbers for the test CityValuesTest.
   node scripts/cities/kit_golden.js <the kit> <pack> <page.json> <folder for the prints, or -> <name of moment,...> [values.json.gz [dress]]
   <page.json>  the page as KitCitiesTest wrote it (PLACE_PROOF): where the picture lies, the boxes of words and number, the strip
   a moment     h16_5 an hour of the two days the city was drawn with ; rain-13 a weather at a clock ; +46 behind it: step 46 of all that moves
   a dress     is laid over the pack, and every weather at a clock is an hour of its day ; the two days of the city itself are never dressed
   Only the pack is asked: its numbers, its blocks. The prints are without loss, and go with the hairs of the city, stock/hairs.webp. */
'use strict';
const fs = require('fs'), path = require('path'), zlib = require('zlib');
const [, , kit, file, about, out, list, values, dress] = process.argv;
if (!list) { console.error('kit_golden.js <the kit> <pack> <page.json> <folder or -> <moments> [values.json.gz]'); process.exit(1); }
const X = require(path.resolve(kit, 'run.js'));
(async () => {
  const { b, p, errs } = await X.open();
  await X.load(p, [['light.js', X.R('light.js')], ...['codec', 'sheets', 'unpack', 'write', ...(dress ? ['dress'] : [])].map(f => [f + '.js', X.R('pack/' + f + '.js')])]);
  const page = JSON.parse(fs.readFileSync(about, 'utf8'));
  const B = await p.evaluate(([b64, cums, deck]) => { window.PB = PACKER.read(Uint8Array.from(atob(b64), c => c.charCodeAt(0)), { cums, deck }); }, [fs.readFileSync(file).toString('base64'), X.b64('page/cums.webp'), X.b64('page/deck.webp')]);
  const sha = f => require('crypto').createHash('sha256').update(fs.readFileSync(f)).digest('hex');
  if (dress) await p.evaluate(([b64, sha256]) => { window.DAY = 1; window.PB = DRESS.lay(PB, PACKER.undress(Uint8Array.from(atob(b64), c => c.charCodeAt(0)), { id: PB.city.id, sha256 })); }, [fs.readFileSync(dress).toString('base64'), sha(file)]);
  await p.evaluate(s => (0, eval)(s), X.press());
  const seed = await p.evaluate(async page => {
    const c = document.createElement('canvas');
    c.width = c.height = 8;
    window.P = await LivePress.open(c, { blocks: PB });
    P.quiet = true; P.playing = false; P.step = 0;
    P.cam = page.cam;
    const g = P.gl, names = new Map();
    window.SENT = {};
    for (const n of ['frame', 'more']) if (P.P[n]) for (const k in P.P[n].u) names.set(P.P[n].u[k], k);
    for (const f of ['uniform1i', 'uniform1f', 'uniform2i', 'uniform2f', 'uniform3f', 'uniform4f', 'uniform1iv', 'uniform3fv', 'uniform4fv']) {
      const o = g[f].bind(g);
      g[f] = (l, ...v) => { o(l, ...v); if (names.has(l)) SENT[names.get(l)] = f.endsWith('v') ? [...v[0]] : v; };
    }
    window.AT = name => {
      const [what, step] = name.split('+');
      P.step = step ? +step : 0; P.playing = !!step;
      if (/^h[0-9_]+$/.test(what)) return LIGHTS.at(PB, +what.slice(1).replace('_', '.'));
      const [weather, clock] = what.split('-');
      return LIGHTS.at(PB, 0, { clock: +clock, weather, amount: .7, ...(window.DAY ? { dress: 1 } : {}) });
    };
    P.size(page.width, page.height);
    P.last = AT('h00');
    await P.ready();
    return PB.city.seed ?? 17;
  }, page);
  const said = [];
  if (out !== '-') {
    fs.mkdirSync(path.join(out, 'stock'), { recursive: true });
    const hairs = await p.evaluate(() => {
      const g = P.gl, f = g.createFramebuffer();
      g.bindFramebuffer(g.FRAMEBUFFER, f);
      g.framebufferTexture2D(g.FRAMEBUFFER, g.COLOR_ATTACHMENT0, g.TEXTURE_2D, P.hr, 0);
      const a = new Uint8Array(824 * 1784 * 4);
      g.readPixels(0, 0, 824, 1784, g.RGBA, g.UNSIGNED_BYTE, a);
      g.bindFramebuffer(g.FRAMEBUFFER, null);
      const c = document.createElement('canvas');
      c.width = 824; c.height = 1784;
      const x = c.getContext('2d'), d = x.createImageData(824, 1784);
      for (let i = 0; i < 824 * 1784; i++) d.data.set([a[i * 4 + 3], a[i * 4 + 3], a[i * 4 + 3], 255], i * 4);
      x.putImageData(d, 0, 0);
      return c.toDataURL('image/webp', 1).split(',')[1];
    });
    fs.writeFileSync(path.join(out, 'stock/hairs.webp'), Buffer.from(hairs, 'base64'));
  }
  for (const name of list.split(',')) {
    const r = await p.evaluate(async ([name, print]) => {
      const A = AT(name), n = v => Number.isInteger(v) ? v : +v.toPrecision(6), R = v => Array.from(v, n);
      P.last = A;
      await P.folk(A);
      if (P.fk) await P.fp;
      window.SENT = {};
      P.frame(A);
      if (P.absent) throw Error('somebody is not there');
      const row = (y, x, k) => R(P.pd.slice((y * 256 + x) * 4, (y * 256 + x + k) * 4)), inks = PB.inks.length, L = A.L;
      const o = { m: name, name: A.name, W: R(['few', 'lid', 'fog', 'rain', 'driz', 'bolt', 'fall', 'lie', 'ice', 'smoke', 'heat', 'wind', 'wet'].map(k => A.W[k])), pen: LIGHTS.pen(PB, A), frame: {},
        people: P.cast.map(w => [w.name, n(w.x), n(w.y), w.pose, w.z ?? 1, w.flip ? 1 : 0]),
        rows: { 0: row(0, 1, inks), 1: row(1, 1, inks), 2: row(2, 1, inks), 3: row(3, 0, 256).filter((_, i) => i % 64 < 4), 4: row(4, 0, 256), ...(A.sides || SENT.nf?.[0] ? { 5: row(5, 1, inks), 6: row(6, 1, inks) } : {}) } };
      for (const k in SENT) if (Array.isArray(SENT[k]) && typeof SENT[k][0] === 'number') o.frame[k] = R(SENT[k]);
      if (!print) return { o };
      const c = document.createElement('canvas');
      c.width = P.W; c.height = P.H;
      c.getContext('2d').drawImage(P.canvas, 0, 0);
      return { o, u: c.toDataURL('image/webp', 1).split(',')[1] };
    }, [name, out !== '-']);
    said.push(r.o);
    if (r.u) fs.writeFileSync(path.join(out, name + '.webp'), Buffer.from(r.u, 'base64'));
    console.log(name, r.o.name, r.o.people.map(w => w[0]).join(' '));
  }
  if (values) {
    // What is the same at every moment is told once.
    const same = {}, first = said[0].frame;
    for (const k in first) if (said.every(o => JSON.stringify(o.frame[k]) === JSON.stringify(first[k]))) same[k] = first[k];
    for (const o of said) for (const k in same) delete o.frame[k];
    const packed = zlib.gzipSync(JSON.stringify({ page, seed, sha256: sha(file), ...(dress ? { dress: sha(dress) } : {}), same, moments: said }), { level: 9 });
    packed[9] = 255; // no operating system: the same bytes everywhere
    fs.writeFileSync(values, packed);
    console.log(path.basename(values), packed.length, 'bytes');
  }
  for (const e of errs.slice(0, 5)) console.log('ERROR', e);
  await b.close();
})().catch(e => { console.error(e); process.exit(1); });
