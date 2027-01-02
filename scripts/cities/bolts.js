/* THE LIGHTNING IN THE CHECK VALUES, ANEW. The web press strikes in another way than when the values of the tests were made; the other numbers of them are the same.
   node scripts/cities/bolts.js <the kit> <Boston's pack> <the sample city's pack> [ground]
   Every moment of a thunderstorm in press-door.bin.gz, press-sample.bin.gz and proving-more.json.gz is asked of the web press again. The points of its bolt are put in place of the old ones; if any other number of
   the last pass is another than it was, nothing is written, for then golden.js and press_golden.js have to make all of it anew.
   With the word "ground" as the last one: every moment is asked, and in place of the bolt the limits of the quiet ground behind the words and the number (qb3) are put in anew.
   And where a city says that its flats go with the page, the places of its clouds are asked again: a cloud on a page that shows half the way now goes half the way with its flat, it went the whole. */
'use strict';
const fs = require('fs'), path = require('path'), zlib = require('zlib');
const [, , kit, door, sample, only] = process.argv, GROUND = only === 'ground', X = require(path.resolve(kit, 'run.js')), TESTS = path.join(__dirname, '../../app/src');
const pack = z => { const b = zlib.gzipSync(z, { level: 9 }); b[9] = 255; return b; };
(async () => {
  const { b, p } = await X.open();
  await X.load(p, [['light.js', X.R('light.js')], ...['codec', 'sheets', 'unpack', 'write'].map(f => [f + '.js', X.R('pack/' + f + '.js')])]);
  await p.evaluate(s => (0, eval)(s), X.press());
  const open = (file, changes = []) => p.evaluate(async ([b64, cums, deck, changes]) => {
    const B = PACKER.read(Uint8Array.from(atob(b64), c => c.charCodeAt(0)), { cums, deck });
    for (const [at, v] of changes) {
      let o = B;
      for (const k of at.slice(0, -1)) o = o[k];
      if (v == null) delete o[at.at(-1)]; else o[at.at(-1)] = v;
    }
    window.P?.gl.getExtension('WEBGL_lose_context')?.loseContext();
    const c = document.createElement('canvas');
    c.width = c.height = 8;
    window.P = await LivePress.open(c, { blocks: B });
    P.quiet = true;
    window.PB = B;
    window.SENT = {};
    const g = P.gl, names = new Map();
    for (const n of ['frame', 'more']) if (P.P[n]) for (const k in P.P[n].u) names.set(P.P[n].u[k], k);
    for (const f of ['uniform1i', 'uniform1f', 'uniform2i', 'uniform2f', 'uniform3f', 'uniform4f', 'uniform1iv', 'uniform3fv', 'uniform4fv']) {
      const o = g[f].bind(g);
      g[f] = (l, ...v) => { o(l, ...v); if (names.has(l)) SENT[names.get(l)] = f.endsWith('v') ? [...v[0]] : v; };
    }
  }, [fs.readFileSync(file).toString('base64'), X.b64('page/cums.webp'), X.b64('page/deck.webp'), changes]);
  const lay = (cam, w, h) => p.evaluate(async ([cam, w, h]) => { P.cam = cam; P.size(w, h); P.last = LIGHTS.at(PB, 0); await P.ready(); }, [cam, w, h]);
  const ask = (m, step) => p.evaluate(async ([m, step]) => {
    const A = typeof m === 'number' ? LIGHTS.at(PB, m) : LIGHTS.at(PB, 0, m);
    P.step = step ?? 0; P.playing = step != null; P.last = A;
    await P.folk(A);
    window.SENT = {};
    P.frame(A);
    const n = SENT.nz?.[0] ?? 0;
    return { ...SENT, bz: (SENT.bz ?? []).slice(0, n * 3), nz: [n] };
  }, [m, step]);
  const round = a => a.map(v => +v.toFixed(5));
  /* what stands in the file, in the names it has there */
  const hold = (what, told, now) => {
    for (const k in told) {
      const v = now[k] ?? now[k + '_'];
      if (['bz', 'nz', 'cam', 'size', 'fr', 'qb1', 'qb2', 'qb3', 'lp', 'lq', 'lc', 'cw', 'ci', 'fd', 'hidden', 'm', 'foot'].includes(k) || !v || !Array.isArray(told[k]) || typeof told[k][0] !== 'number') continue;
      if (told[k].some((x, i) => Math.abs(x - v[i]) > .002 + Math.abs(x) * 1e-4)) throw Error(`${what}: ${k} was ${told[k]}, is ${v}`);
    }
  };
  /* The ground anew, where it is another; true if something was written. */
  const ground = (told, now) => {
    if (!told.qb3 || told.qb3.every((x, i) => Math.abs(x - now.qb3[i]) < 1e-4)) return false;
    told.qb3 = round(now.qb3);
    return true;
  };
  let grounds = 0;
  const out = [];
  for (const [name, file] of [['door', door], ['sample', sample]]) {
    const at = path.join(TESTS, `test/resources/press-${name}.bin.gz`), z = zlib.gunzipSync(fs.readFileSync(at)), n = [0, 4, 8].map(i => z.readInt32BE(i)), V = JSON.parse(z.subarray(12 + n[0], 12 + n[0] + n[1]));
    await open(file);
    for (const [k, s] of V.sizes.entries()) {
      await lay(s.cam, Math.round(s.cam.w / 4), Math.round(s.size[1] / 4));
      if (GROUND) {
        for (const m of V.moments) {
          const now = await ask(m.ask), d = s.differs.find(d => d.m === m.m);
          hold(`${name} ${m.m} ${s.size}`, k ? {} : m.frame, now);
          if (k ? d && ground(d, now) : ground(m.frame, now)) grounds++;
        }
        if (!k) for (const m of V.moving) if (m.frame.qb3) {
          const now = await ask(m.ask, m.step);
          hold(`${name} ${m.m} step ${m.step}`, m.frame, now);
          if (ground(m.frame, now)) grounds++;
        }
        continue;
      }
      for (const m of V.moments) if (m.frame.nz?.[0] || m.ask.weather === 'thunder') {
        const now = await ask(m.ask), bz = round(now.bz);
        hold(`${name} ${m.m} ${s.size}`, k ? {} : m.frame, now);
        if (!k) { m.frame.nz = now.nz; m.frame.bz = bz; continue; }
        const same = JSON.stringify(bz) === JSON.stringify(m.frame.bz);
        let d = s.differs.find(d => d.m === m.m);
        if (d) { delete d.bz; delete d.nz; }
        if (same) continue;
        if (!d) s.differs.push(d = { m: m.m });
        d.bz = bz;
        if (now.nz[0] !== m.frame.nz[0]) d.nz = now.nz;
      }
      if (!k) for (const m of V.moving) if (m.frame.bz || m.ask.weather === 'thunder') {
        const now = await ask(m.ask, m.step), told = V.moments.find(o => o.m === m.m), bz = round(now.bz);
        hold(`${name} ${m.m} step ${m.step}`, m.frame, now);
        if (told) for (const [q, v] of [['bz', bz], ['nz', now.nz]]) if (JSON.stringify(v) === JSON.stringify(told.frame[q])) delete m.frame[q]; else m.frame[q] = v;
        else Object.assign(m.frame, { bz, nz: now.nz });
      }
    }
    const values = Buffer.from(JSON.stringify(V)), heads = Buffer.from(z.subarray(0, 12));
    heads.writeInt32BE(values.length, 4);
    out.push([at, pack(Buffer.concat([heads, z.subarray(12, 12 + n[0]), values, z.subarray(12 + n[0] + n[1])]))]);
    console.log(name, V.moments.filter(m => m.frame.nz?.[0]).map(m => m.m + ':' + m.frame.nz).join(' '));
  }
  const at = path.join(TESTS, 'test/resources/proving-more.json.gz'), M = JSON.parse(zlib.gunzipSync(fs.readFileSync(at))), g = M.page, [w, h, x0, y0, dots, slide] = g.lay;
  for (const v of M.variants) {
    const goes = v.changes.some(([at]) => at[0] === 'flats' && at[2] === 'slide');
    if (!GROUND && !goes && !v.moments.some(m => m.frame.nz?.[0] || m.m.weather === 'thunder')) continue;
    await open(path.join(TESTS, 'androidTest/assets/press/proving.pack'), v.changes);
    await lay({ x0, y0, s: 1, w: w / dots, slide, quiet: [g.words, g.number], band: g.band }, Math.round(w / 2), Math.round(h / 2));
    if (GROUND) {
      for (const m of v.moments) {
        const now = await ask(m.m, m.step);
        hold(`${v.name} ${JSON.stringify(m.m)}`, m.frame, now);
        if (ground(m.frame, now)) grounds++;
      }
      continue;
    }
    for (const m of v.moments) if (m.frame.nz?.[0] || m.m.weather === 'thunder') {
      const now = await ask(m.m, m.step);
      hold(`${v.name} ${JSON.stringify(m.m)}`, m.frame, now);
      m.frame.nz = now.nz;
      if (now.nz[0] || m.frame.bz) m.frame.bz = round(now.bz);
    }
    for (const m of v.moments) if (goes && m.rows['4']?.length) {
      await ask(m.m, m.step);
      const now = await p.evaluate(() => [...P.pd.slice(4 * 256 * 4, 5 * 256 * 4)]), told = m.rows['4'];
      // A cloud is four dots; its place is the first two numbers of the first.
      for (let i = 0; i < told.length; i++) if (Math.abs(told[i] - now[i]) > .002) {
        if (i % 16 > 1 || i >= 96 * 4) throw Error(`${v.name} ${JSON.stringify(m.m)}: row 4, number ${i} was ${told[i]}, is ${now[i]}`);
        console.log(v.name, JSON.stringify(m.m), i, told[i], '->', now[i]);
        told[i] = +now[i].toFixed(5);
      }
    }
    console.log(v.name, v.moments.filter(m => m.frame.nz?.[0]).length);
  }
  out.push([at, pack(JSON.stringify(M))]);
  if (GROUND) console.log(grounds, 'grounds anew');
  for (const [f, bytes] of out) { fs.writeFileSync(f, bytes); console.log(path.basename(f), bytes.length); }
  await b.close();
})().catch(e => { console.error(e); process.exit(1); });
