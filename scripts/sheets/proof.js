/* HOLDS THE PRESS FOR SHEETS OF THE APP AGAINST THE WEB PRESS, WITHOUT A PHONE.
   1. node scripts/sheets/proof.js begin <folder> <library> [shot or land ...]
   2. SHEET_PROOF=<folder> bash ./gradlew :app:testDebugUnitTest --tests '*SheetProofTest*' --rerun
   3. node scripts/sheets/proof.js end <folder> [out]
   <library> a checkout of wx-city-library: its press.js, read.js, packs and days are copied, so that both sides see the same however it moves on
   <folder>  between the steps: the pictures of the packs as plain bytes, what is to be printed (shots.json), what the web press reckons for every quarter
             of an hour (hours.json), then every call that the app's own press gave to OpenGL ES 3, in their order (calls.jsonl), and the bytes that went
             with them (bytes.bin); some 250 MB for a land, so ask for one at a time where the disk is small
   [out]     where to put both prints of every shot and their difference, for the eye
   WebGL 2 is OpenGL ES 3.0, so Chromium does with the calls what a phone does. Every shot is printed at the marked moment and at three later ones. For each
   it says how far the two are from each other: mean of all dots and the worst square of 24 dots, of 255; the share of dots further off than 8. "still" is the
   picture that the app prints without a chip, against the web press at the marked moment: it has nothing that falls, so it is told and never judged.
   Ends with 1 if a mean is above .5 or a square above 6. */
'use strict';
const fs = require('fs'), path = require('path');
let pw;
try { pw = require('playwright'); } catch { pw = require('/opt/node-tools/node_modules/playwright'); }
const [, , step, folder, third, ...only] = process.argv;
const MEAN = .5, SQUARE = 6;
const TIMES = [10, 11.37, 21.9, 47.3];
/* Each a land, one of its days, the hour, and what is said otherwise of it. P: height of the picture in page units. */
const SHOTS = {
  'plains-noon': { land: 'plains', hour: 12 },
  'plains-low': { land: 'plains', hour: 19.9 },
  'plains-night': { land: 'plains', hour: 23.5 },
  'plains-edge': { land: 'plains', hour: 14.8 },
  'plains-gust': { land: 'plains', hour: 15.02 },
  'plains-storm': { land: 'plains', hour: 16.5 },
  'plains-storm-short': { land: 'plains', hour: 16.5, P: 585 },
  'plains-goes': { land: 'plains', hour: 18.1 },
  'plains-moon': { land: 'plains', hour: 22, state: { moon: { t: .5, lit: .9 } } },
  'plains-hail': { land: 'plains', hour: 16.5, state: { hail: .7 } },
  'plains-grey': { land: 'plains', day: 'plains_january', hour: 9, state: { cloud: 1 } },
  'plains-snow-before': { land: 'plains', day: 'plains_january', hour: 13.7 },
  'plains-snow-behind': { land: 'plains', day: 'plains_january', hour: 14.3 },
  'plains-snow-night': { land: 'plains', day: 'plains_january', hour: 21 },
  'southwest-dust': { land: 'southwest', hour: 13.6 },
  'southwest-storm': { land: 'southwest', hour: 16.6 },
  'california-fog': { land: 'california', hour: 7 },
  'california-low': { land: 'california', hour: 20 },
  'florida-storm': { land: 'florida', hour: 15.7 },
  'florida-gale': { land: 'florida', day: 'florida_gale', hour: 1 },
  'florida-fog': { land: 'florida', hour: 6 },
  'maine-storm': { land: 'maine', hour: 16.8 },
  'maine-moon': { land: 'maine', hour: 22, state: { moon: { t: .55, lit: 1 } } },
  'maine-snow': { land: 'maine', day: 'maine_winter', hour: 1.5 },
  'marsh-storm': { land: 'marsh', hour: 11.5 },
  'marsh-snow': { land: 'marsh', day: 'marsh_winter', hour: 12.5 },
  'lakes-snow': { land: 'lakes', hour: 20.7 },
  'lakes-storm': { land: 'lakes', hour: 15.2 },
  'lakes-moon': { land: 'lakes', hour: 23.5, state: { moon: { t: .5, lit: .6 }, cloud: 0, snow: 0 } },
  'rockies-storm': { land: 'rockies', hour: 15.4 },
  'rockies-snow-comes': { land: 'rockies', day: 'rockies_winter', hour: 15.3 },
  'rockies-snow': { land: 'rockies', day: 'rockies_winter', hour: 17.5 },
  'northwest-rain': { land: 'northwest', hour: 16 },
  'south-storm': { land: 'south', hour: 15.5 },
};
const sleepless = ['--use-angle=swiftshader-webgl', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'];

/* These run in the page. */
function ready() {
  window.lands = {};
  window.land = async name => lands[name] ??= PACK.open(await (await fetch(`http://proof/${name}.sheets`)).arrayBuffer());
  /* The words lie where a page of 412 has them; the fourth box is nowhere. */
  window.glass = (L, P) => {
    L.frame(P, null);
    const [x, y, w, h] = L.view, z = w * 412;
    L.boxes = [[24, 78, 390, 176], [24, 229, 300, 342], [24, 700 * P / 752, 390, 730 * P / 752]].flatMap(b => [x + b[0] / z, y + b[1] / z, x + b[2] / z, y + b[3] / z]).concat([-999, -999, -998, -998]);
  };
  window.live = async (name, P, W) => {
    const canvas = document.createElement('canvas'), L = new SHEETPRESS.Live(canvas, { ...await (await land(name)).load(P), edge: 'rim', keep: true });
    L.size(W, Math.round(W * P / 412));
    glass(L, P);
    return L;
  };
}

/* A picture as red, green, blue, alpha, not multiplied: as the web press gives it to its chip. */
async function plain([name, i]) {
  const pics = (await (window.loaded ??= {})[name] ?? await (loaded[name] = (await land(name)).load(752))).pics, image = pics[i];
  if (!image) return null;
  const gl = window.reader ??= document.createElement('canvas').getContext('webgl2'), t = gl.createTexture(), f = gl.createFramebuffer(), { width: w, height: h } = image;
  gl.bindTexture(gl.TEXTURE_2D, t);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, image);
  gl.bindFramebuffer(gl.FRAMEBUFFER, f);
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
  const d = new Uint8Array(w * h * 4);
  gl.readPixels(0, 0, w, h, gl.RGBA, gl.UNSIGNED_BYTE, d);
  gl.deleteTexture(t); gl.deleteFramebuffer(f);
  await fetch(`http://proof/part/${name}/${i}`, { method: 'POST', body: d });
  return [w, h];
}

/* What the web press reckons: lights and their shares, who is there, the edge, the inks. */
async function hours([name, day, P]) {
  const L = await live(name, P, 8), out = [];
  for (let q = 0; q < 96; q++) {
    const S = PACK.stateAt(day, q / 4 + .06);
    L.state(S, true);
    L.inkwas = {};
    const m = L.mix(), box = i => { const [x, y, w] = L.view, z = w * 412, b = L.boxes; return [(b[i * 4] - x) * z, (b[i * 4 + 1] - y) * z, (b[i * 4 + 2] - x) * z, (b[i * 4 + 3] - y) * z]; }, n = box(1), INKS = ['#faf3de', '#3a342b'];
    out.push({
      state: S, lights: m.W.map(v => [v[0].id, v[1], v[2]]), front: m.front && [m.front.l.id, m.front.w, m.front.n, m.front.out ? 1 : 0], fr: m.fr, stage: m.stage, main: m.main, og: m.og, open: m.open ?? -1, pair: m.pair, night: m.nightAll, nk: m.nkAll, tint: m.tint,
      who: Object.values(L.wants()).sort(), inks: [L.inkFor('a', box(0), INKS), L.inkFor('b', n, INKS)], behind: m.front ? [L.inkFor('c', box(0), INKS, true), L.inkFor('d', n, INKS, true)] : null,
      edge: m.front ? [0, .25, .5, .75, 1].map(k => { const e = L.edgeAt(n[1] + (n[3] - n[1]) * k, n[0] - 4, n[2] + 4); return [L.view[0] + e.x / L.z, e.left ? 1 : 0]; }) : null,
    });
  }
  for (const [i, s] of Object.entries(L.sm ?? {})) {
    const b = new Uint8Array(8 + s.d.length);
    new Uint32Array(b.buffer, 0, 2).set([s.w, s.h]);
    b.set(s.d, 8);
    await fetch(`http://proof/part/${name}/${i}.small`, { method: 'POST', body: b });
  }
  const answer = { hours: out, view: Array.from(L.view), boxes: L.boxes, foot: L.foot };
  L.end();
  return answer;
}

async function play(lines) {
  const G = window.G ??= (() => {
    const c = document.createElement('canvas');
    c.width = c.height = 1;
    return { c, gl: c.getContext('webgl2', { alpha: false, antialias: false, depth: false, stencil: false, preserveDrawingBuffer: true }), held: [null], places: [null] };
  })();
  const { gl, held, places } = G;
  const made = new Set(['createProgram', 'createShader', 'createTexture', 'createFramebuffer', 'createVertexArray', 'createBuffer']);
  const objects = { attachShader: [0, 1], bindBuffer: [1], bindFramebuffer: [1], bindTexture: [1], bindVertexArray: [0], compileShader: [0], deleteBuffer: [0], deleteShader: [0], deleteTexture: [0], deleteVertexArray: [0], framebufferTexture2D: [3], linkProgram: [0], shaderSource: [0], useProgram: [0] };
  for (const line of lines) {
    const [name, id, ...w] = JSON.parse(line);
    if (name === 'picture' || name === 'getError' || name === 'getParameter') continue;
    if (name === 'lose') { for (const o of held) if (o instanceof WebGLTexture) gl.deleteTexture(o); else if (o instanceof WebGLBuffer) gl.deleteBuffer(o); continue; }
    if (made.has(name)) { held[id] = gl[name](...w); continue; }
    if (name === 'getUniformLocation') { places[id] = gl.getUniformLocation(held[w[0]], w[1]); continue; }
    if (name === 'getProgramParameter') {
      if (!gl.getProgramParameter(held[w[0]], w[1])) throw Error(gl.getProgramInfoLog(held[w[0]]) + gl.getAttachedShaders(held[w[0]]).map(s => gl.getShaderInfoLog(s)).join(' '));
      continue;
    }
    if (name.startsWith('uniform')) { gl[name](places[w[0]], ...w.slice(1)); continue; }
    if (name === 'bindFramebuffer') G.glass = !w[1];
    if (name === 'viewport' && G.glass && (G.c.width !== w[2] || G.c.height !== w[3])) { G.c.width = w[2]; G.c.height = w[3]; }
    for (const i of objects[name] ?? []) w[i] = w[i] ? held[w[i]] : null;
    for (let i = 0; i < w.length; i++) if (w[i]?.n) { const b = await (await fetch(`http://proof/bytes/${w[i].at}/${w[i].n}`)).arrayBuffer(); w[i] = w[i].float ? new Float32Array(b) : new Uint8Array(b); }
    if (name === 'bufferData') gl.bufferData(w[0], w[3], w[2]);
    else gl[name](...w);
  }
  const wrong = gl.getError();
  if (wrong) throw Error('GL error ' + wrong);
}

/* The print on the app's chip, or the picture without one, against the web press at the same moment. */
async function held([name, shot, time, wantsPrints, still]) {
  if (window.at !== name) {
    window.web?.end();
    window.web = await live(shot.land, shot.P, shot.W);
    window.at = name;
    web.state(shot.state, true);
  }
  if (!still) web.draw(time);
  const wrong = web.g.getError();
  if (wrong) throw Error('GL error of the web press ' + wrong);
  const W = web.cv.width, H = web.cv.height;
  const dots = image => {
    const c = document.createElement('canvas');
    c.width = W; c.height = H;
    const x = c.getContext('2d', { willReadFrequently: true });
    x.drawImage(image, 0, 0);
    return x.getImageData(0, 0, W, H).data;
  };
  if (!still && (G.c.width !== W || G.c.height !== H)) throw Error(`${W} x ${H} against ${G.c.width} x ${G.c.height}`);
  const a = still ? new Uint8Array(await (await fetch(`http://proof/still/${name}`)).arrayBuffer()) : dots(G.c), b = dots(web.cv), S = 24, squares = new Float64Array(Math.ceil(W / S) * Math.ceil(H / S)), off = new ImageData(W, H);
  let sum = 0, far = 0, most = 0;
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const i = (y * W + x) * 4, d = (Math.abs(a[i] - b[i]) + Math.abs(a[i + 1] - b[i + 1]) + Math.abs(a[i + 2] - b[i + 2])) / 3;
    sum += d; squares[Math.floor(y / S) * Math.ceil(W / S) + Math.floor(x / S)] += d;
    off.data.set([d * 8, d * 8, d * 8, 255], i);
    if (d > 8) far++;
    if (d > most) most = d;
  }
  const worst = squares.indexOf(Math.max(...squares)), prints = [];
  if (wantsPrints) for (const d of [new ImageData(new Uint8ClampedArray(a), W, H), new ImageData(b, W, H), off]) {
    const c = document.createElement('canvas');
    c.width = W; c.height = H;
    c.getContext('2d').putImageData(d, 0, 0);
    prints.push(c.toDataURL('image/webp', .9).split(',')[1]);
  }
  return { W, H, prints, mean: sum / W / H, square: squares[worst] / S / S, at: [worst % Math.ceil(W / S) * S, Math.floor(worst / Math.ceil(W / S)) * S], far: far / W / H * 100, most };
}

(async () => {
  if (!folder || !(step === 'begin' && third || step === 'end')) throw Error('proof.js begin <folder> <library> [shot ...] | end <folder> [out]');
  const file = (...p) => path.join(folder, ...p);
  const browser = await pw.chromium.launch({ args: sleepless });
  const page = await browser.newPage();
  page.setDefaultTimeout(9e5);
  const blob = step === 'end' ? fs.openSync(file('bytes.bin')) : null;
  await page.route('http://proof/**', r => {
    const u = new URL(r.request().url()).pathname.slice(1).split('/');
    if (u[0] === '') return r.fulfill({ contentType: 'text/html', body: '<!doctype html>' });
    if (u[0] === 'part') { fs.mkdirSync(file(u[1]), { recursive: true }); fs.writeFileSync(file(u[1], u[2] + (u[2].includes('.') ? '' : '.rgba')), r.request().postDataBuffer()); return r.fulfill({ body: '' }); }
    if (u[0] === 'bytes') { const b = Buffer.alloc(+u[2]); fs.readSync(blob, b, 0, b.length, +u[1]); return r.fulfill({ body: b }); }
    if (u[0] === 'still') return r.fulfill({ body: fs.readFileSync(file(u[1] + '.still')) });
    return r.fulfill({ body: fs.readFileSync(file(u[0])) });
  });
  if (step === 'begin') {
    fs.mkdirSync(folder, { recursive: true });
    const from = path.join(third, 'lands/gallery/sheet');
    for (const f of ['press.js', 'read.js']) fs.copyFileSync(path.join(from, f), file(f));
    for (const l of new Set(Object.keys(SHOTS).filter(n => !only.length || only.includes(n) || only.includes(SHOTS[n].land)).map(n => SHOTS[n].land))) fs.copyFileSync(path.join(third, 'lands/sheets', l + '.sheets'), file(l + '.sheets'));
  }
  await page.goto('http://proof/');
  for (const f of ['press.js', 'read.js']) await page.addScriptTag({ content: fs.readFileSync(file(f), 'utf8') });
  await page.evaluate(ready);
  if (step === 'begin') {
    const names = Object.keys(SHOTS).filter(n => !only.length || only.includes(n) || only.includes(SHOTS[n].land)), days = {}, day = n => days[n] ??= JSON.parse(fs.readFileSync(path.join(third, 'lands/gallery/sheet/lands', n + '.day.json'), 'utf8'));
    const shots = [], reckoned = [];
    for (const l of new Set(names.map(n => SHOTS[n].land))) {
      const b = fs.readFileSync(file(l + '.sheets')), table = JSON.parse(b.subarray(16, 16 + b.readUInt32LE(12)));
      for (let i = 0; i < table.parts.length; i++) if (table.parts[i].as !== 'deflate') await page.evaluate(plain, [l, i]);
      for (const P of [752, 585]) for (const d of new Set([l, ...names.filter(n => SHOTS[n].land === l && SHOTS[n].day).map(n => SHOTS[n].day)])) reckoned.push({ land: l, day: d, ...await page.evaluate(hours, [l, day(d), P]) });
      await page.reload();
      for (const f of ['press.js', 'read.js']) await page.addScriptTag({ content: fs.readFileSync(file(f), 'utf8') });
      await page.evaluate(ready);
    }
    for (const name of names) {
      const s = SHOTS[name], P = s.P ?? 752, W = 824;
      const state = { ...await page.evaluate(([d, h]) => PACK.stateAt(d, h), [day(s.day ?? s.land), s.hour]), ...s.state }, seat = reckoned.find(r => r.land === s.land && Math.abs(412 / P - r.view[3] / r.view[2]) < 1e-6);
      shots.push({ name, land: s.land, P, W, H: Math.round(W * P / 412), state, view: seat.view, boxes: seat.boxes, foot: seat.foot, times: TIMES });
    }
    fs.writeFileSync(file('shots.json'), JSON.stringify(shots));
    fs.writeFileSync(file('hours.json'), JSON.stringify(reckoned));
    console.log(`${shots.length} shots, ${reckoned.length * 96} hours`);
    return browser.close();
  }
  if (third) fs.mkdirSync(third, { recursive: true });
  const shots = JSON.parse(fs.readFileSync(file('shots.json'), 'utf8')), wanted = new Set(shots.flatMap(s => s.times.map(t => `${s.name}+${t}`)));
  let bad = 0, from = [];
  const say = (name, R, isJudged) => {
    if (third) R.prints.forEach((p, i) => fs.writeFileSync(path.join(third, `${name}.${['app', 'web', 'off'][i]}.webp`), Buffer.from(p, 'base64')));
    const fails = isJudged && (R.mean > MEAN || R.square > SQUARE);
    if (fails) bad++;
    console.log(name.padEnd(26), `mean ${R.mean.toFixed(4)}  worst square ${R.square.toFixed(2)} at ${R.at.join(',')}  further than 8: ${R.far.toFixed(3)} %  most ${R.most.toFixed(0)}`, fails ? '  TOO FAR' : '');
  };
  const lines = require('readline').createInterface({ input: fs.createReadStream(file('calls.jsonl')) });
  for await (const line of lines) {
    from.push(line);
    if (!line.startsWith('["picture"')) continue;
    await page.evaluate(play, from);
    from = [];
    const name = JSON.parse(line)[1], [shot, time] = name.split('+'), s = shots.find(s => s.name === shot);
    say(name, await page.evaluate(held, [shot, s, +time, !!third, false]), true);
    wanted.delete(name);
    if (+time === 10) say(shot + ' still', await page.evaluate(held, [shot, s, 10, !!third, true]), false);
  }
  await browser.close();
  // A print that never came is not a good one.
  if (wanted.size) { console.log('never printed: ' + [...wanted].join(' ')); process.exit(1); }
  if (bad) { console.log(`${bad} are too far`); process.exit(1); }
})().catch(e => { console.error(e.message); process.exit(1); });
