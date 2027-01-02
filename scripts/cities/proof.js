/* HOLDS THE CITY PRESS OF THE APP AGAINST FINISHED PRINTS, WITHOUT A PHONE.
   1. node scripts/cities/proof.js begin <folder> <golden>
   2. PRESS_PROOF=<folder> bash ./gradlew :app:testDebugUnitTest --tests '*PressProofTest.boston*' --rerun
      (another city: PRESS_CITY=sample PRESS_PACK=<sample.pack>; prints of half the width: PRESS_WIDTH=412)
   3. node scripts/cities/proof.js end <folder> <golden> [out]
   <golden>  a folder of prints of the web press, name.webp, and stock/hairs.webp, the hairs of this city
   <folder>  between the steps: the app's grain and clouds as plain bytes, then every call that the app's own press gave to OpenGL ES 3, in their order
             (calls.jsonl), and the bytes that went with them (bytes.bin); about 60 MB
   [out]     where to put the prints of the app, for the eye
   WebGL 2 is OpenGL ES 3.0, so Chromium does with the calls what a phone does. For every print it says how far it is from the other: mean of all
   dots and the worst square of 24 dots, of 255; and the share of dots further off than 8. Ends with 1 if a mean is above .5 or a square above 6. */
'use strict';
const fs = require('fs'), path = require('path');
let pw;
try { pw = require('playwright'); } catch { pw = require('/opt/node-tools/node_modules/playwright'); }
const [, , step, calls, prints, out] = process.argv;
const ASSETS = path.join(__dirname, '../../app/src/main/assets/press');
const MEAN = .5, SQUARE = 6;
const PIECE = 32 << 20;

/* These two run in the page. A picture as plain bytes, one a dot. */
async function plain(url) {
  const image = new Image();
  image.src = url;
  await image.decode();
  const c = document.createElement('canvas');
  c.width = image.width; c.height = image.height;
  const x = c.getContext('2d', { willReadFrequently: true });
  x.drawImage(image, 0, 0);
  const d = x.getImageData(0, 0, c.width, c.height).data;
  let s = '';
  for (let i = 0; i < d.length; i += 4) s += String.fromCharCode(d[i]);
  return btoa(s);
}

async function play(lines) {
  const G = window.G ??= (() => {
    const c = document.createElement('canvas');
    c.width = c.height = 1;
    return { c, gl: c.getContext('webgl2', { alpha: false, antialias: false, depth: false, stencil: false, preserveDrawingBuffer: true }), held: [null], places: [null] };
  })();
  const { gl, held, places } = G;
  if (!G.bytes) {
    // In pieces: the pipe to the browser breaks at a message above 100 MB, and a full city has more.
    const parts = [];
    for (let r; (r = await fetch('http://proof/bytes.bin?' + parts.length)).ok;) parts.push(await r.arrayBuffer());
    G.bytes = await new Blob(parts).arrayBuffer();
  }
  const made = new Set(['createProgram', 'createShader', 'createTexture', 'createFramebuffer', 'createVertexArray']);
  const objects = { attachShader: [0, 1], bindFramebuffer: [1], bindTexture: [1], bindVertexArray: [0], compileShader: [0], deleteShader: [0], deleteTexture: [0], framebufferTexture2D: [3], linkProgram: [0], shaderSource: [0], useProgram: [0] };
  const size = { width: 1, height: 1 };
  let done = null;
  for (const line of lines) {
    const [name, id, ...w] = JSON.parse(line);
    if (name === 'picture') { done = id; continue; }
    if (made.has(name)) { held[id] = gl[name](...w); continue; }
    if (name === 'getUniformLocation') { places[id] = gl.getUniformLocation(held[w[0]], w[1]); continue; }
    if (name === 'getProgramParameter') {
      if (!gl.getProgramParameter(held[w[0]], w[1])) throw Error(gl.getProgramInfoLog(held[w[0]]) + gl.getAttachedShaders(held[w[0]]).map(s => gl.getShaderInfoLog(s)).join(' '));
      continue;
    }
    if (name === 'getError' || name === 'getParameter') continue;
    if (name.startsWith('uniform')) { gl[name](places[w[0]], ...w.slice(1)); continue; }
    if (name === 'viewport' && G.glass && (G.c.width !== w[2] || G.c.height !== w[3])) { G.c.width = w[2]; G.c.height = w[3]; }
    if (name === 'bindFramebuffer') G.glass = !w[1];
    for (const i of objects[name] ?? []) w[i] = w[i] ? held[w[i]] : null;
    for (let i = 0; i < w.length; i++) if (w[i]?.n) w[i] = w[i].float ? new Float32Array(G.bytes, w[i].at, w[i].n / 4) : new Uint8Array(G.bytes, w[i].at, w[i].n);
    gl[name](...w);
  }
  const wrong = gl.getError();
  if (wrong) throw Error('GL error ' + wrong);
  if (!done) return null;
  const { width: W, height: H } = G.c;
  const dots = image => {
    const c = document.createElement('canvas');
    c.width = W; c.height = H;
    const x = c.getContext('2d', { willReadFrequently: true });
    x.drawImage(image, 0, 0);
    return x.getImageData(0, 0, W, H).data;
  };
  const answer = { name: done, W, H, print: G.c.toDataURL('image/webp', 1).split(',')[1] };
  const image = new Image();
  image.src = `http://proof/print/${done}.webp`;
  try { await image.decode(); } catch { return answer; }
  if (image.width !== W || image.height !== H) throw Error(`${done}: ${W} x ${H} against ${image.width} x ${image.height}`);
  const a = dots(G.c), b = dots(image), S = 24, squares = new Float64Array(Math.ceil(W / S) * Math.ceil(H / S));
  let sum = 0, far = 0, most = 0;
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const i = (y * W + x) * 4, d = (Math.abs(a[i] - b[i]) + Math.abs(a[i + 1] - b[i + 1]) + Math.abs(a[i + 2] - b[i + 2])) / 3;
    sum += d; squares[Math.floor(y / S) * Math.ceil(W / S) + Math.floor(x / S)] += d;
    if (d > 8) far++;
    if (d > most) most = d;
  }
  const worst = squares.indexOf(Math.max(...squares));
  return { ...answer, mean: sum / W / H, square: squares[worst] / S / S, at: [worst % Math.ceil(W / S) * S, Math.floor(worst / Math.ceil(W / S)) * S], far: far / W / H * 100, most };
}

(async () => {
  if (!prints || !['begin', 'end'].includes(step)) throw Error('proof.js begin|end <folder> <golden> [out]');
  const b = await pw.chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const p = await b.newPage();
  p.setDefaultTimeout(9e5);
  const files = u => u === '/bytes.bin' ? path.join(calls, 'bytes.bin') : u.startsWith('/asset/') ? path.join(ASSETS, path.basename(u)) : path.join(prints, u.replace(/^\/print\//, ''));
  await p.route('http://proof/**', r => {
    const { pathname: u, search } = new URL(r.request().url()), f = files(u);
    if (u === '/bytes.bin') {
      const all = fs.statSync(f).size, at = Number(search.slice(1)) * PIECE, part = Buffer.alloc(Math.max(0, Math.min(PIECE, all - at)));
      if (!part.length) return r.fulfill({ status: 404 });
      const file = fs.openSync(f);
      fs.readSync(file, part, 0, part.length, at);
      fs.closeSync(file);
      return r.fulfill({ body: part, headers: { 'access-control-allow-origin': '*' } });
    }
    if (u === '/') return r.fulfill({ contentType: 'text/html', body: '<!doctype html>' });
    return fs.existsSync(f) ? r.fulfill({ body: fs.readFileSync(f), headers: { 'access-control-allow-origin': '*' } }) : r.fulfill({ status: 404 });
  });
  await p.goto('http://proof/');
  if (step === 'begin') {
    fs.mkdirSync(path.join(calls, 'stock'), { recursive: true });
    for (const n of ['arcs', 'breaks', 'pricks', 'clouds', 'cover']) fs.writeFileSync(path.join(calls, 'stock', n + '.grey'), Buffer.from(await p.evaluate(plain, `http://proof/asset/${n}.webp`), 'base64'));
    fs.writeFileSync(path.join(calls, 'stock/hairs.grey'), Buffer.from(await p.evaluate(plain, 'http://proof/print/stock/hairs.webp'), 'base64'));
    fs.writeFileSync(path.join(calls, 'names.txt'), fs.readdirSync(prints).filter(f => f.endsWith('.webp')).map(f => f.slice(0, -5) + '\n').join(''));
    return b.close();
  }
  if (out) fs.mkdirSync(out, { recursive: true });
  const lines = fs.readFileSync(path.join(calls, 'calls.jsonl'), 'utf8').trim().split('\n');
  const named = fs.readFileSync(path.join(calls, 'names.txt'), 'utf8').trim().split('\n'), seen = new Set();
  let bad = 0, from = 0;
  const flush = async to => {
    const R = await p.evaluate(play, lines.slice(from, to));
    from = to;
    if (!R) return;
    seen.add(R.name);
    if (out) fs.writeFileSync(path.join(out, R.name + '.webp'), Buffer.from(R.print, 'base64'));
    if (R.mean === undefined) return console.log(R.name.padEnd(12), `${R.W} x ${R.H}, nothing to hold it against`);
    const fails = R.mean > MEAN || R.square > SQUARE;
    if (fails) bad++;
    console.log(R.name.padEnd(12), `mean ${R.mean.toFixed(4)}  worst square ${R.square.toFixed(2)} at ${R.at.join(',')}  further than 8: ${R.far.toFixed(3)} %  most ${R.most.toFixed(0)}`, fails ? '  TOO FAR' : '');
  };
  for (let i = 0; i < lines.length; i++) if (lines[i].startsWith('["picture"')) await flush(i + 1);
  if (from < lines.length) await flush(lines.length);
  await b.close();
  // A print that never came is not a good one.
  const missing = named.filter(n => !seen.has(n));
  if (missing.length) { console.log('never printed: ' + missing.join(' ')); process.exit(1); }
  if (bad) { console.log(`${bad} are too far`); process.exit(1); }
})().catch(e => { console.error(e.message); process.exit(1); });
