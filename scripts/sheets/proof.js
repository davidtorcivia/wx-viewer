/* HOLDS THE PRESS FOR SHEETS OF THE APP AGAINST THE WEB PRESS, WITHOUT A PHONE.
   1. node scripts/sheets/proof.js begin <folder> <library> [shot or land ...]
   2. SHEET_PROOF=<folder> bash ./gradlew :app:testDebugUnitTest --tests '*SheetProofTest*' --rerun
   3. node scripts/sheets/proof.js end <folder> [out]
   <library> a checkout of the art library: its press.js, read.js, packs and days are copied, so that both sides see the same however it moves on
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
/* Each a land, one of its days, the hour, and what is said otherwise of it. P: height of the picture in page units. dress: a day whose dress the library has for it (lands/sheets/days); then every quarter of an hour is reckoned dressed, too. */
const SHOTS = {
  'appalachia-morning': { land: 'appalachia', hour: 10.5 },
  'appalachia-fog': { land: 'appalachia', hour: 6.8 },
  'appalachia-edge': { land: 'appalachia', hour: 14.45 },
  'appalachia-storm': { land: 'appalachia', hour: 15.5 },
  'appalachia-low': { land: 'appalachia', hour: 19.4 },
  'appalachia-night': { land: 'appalachia', hour: 23.5 },
  'appalachia-snow-comes': { land: 'appalachia', day: 'appalachia_winter', hour: 12.3 },
  'appalachia-snow-night': { land: 'appalachia', day: 'appalachia_winter', hour: 3 },
  'appalachia-snow-leaves': { land: 'appalachia', day: 'appalachia_winter', hour: 4.903 },
  'appalachia-snow-half': { land: 'appalachia', day: 'appalachia_winter', hour: 4.945 },
  'lakes-snow-leaves': { land: 'lakes', hour: 4.903 },
  'plains-midday': { land: 'plains', hour: 13.4, state: { month: 11, sun: 35, noon: .1, half: 'pm', cloud: 0 } },
  'plains-snow-october': { land: 'plains', day: 'plains_january', hour: 21, state: { month: 10 } },
  'california-fog-short': { land: 'california', hour: 10, P: 585 },
  'maine-snow-november': { land: 'maine', day: 'maine_winter', hour: 1.5, state: { month: 11 } },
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
  'california-noon-short': { land: 'california', hour: 14, P: 585 },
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
  'plains-fourth-dusk': { land: 'plains', dress: 'fourth', hour: 20.6, state: { dress: 1 } },
  'plains-fourth': { land: 'plains', dress: 'fourth', hour: 22, state: { dress: 1, sun: -12, cloud: 0 } },
  'plains-fourth-short': { land: 'plains', dress: 'fourth', hour: 22, P: 585, state: { dress: 1, sun: -12, cloud: 0 } },
  'plains-fourth-storm': { land: 'plains', dress: 'fourth', hour: 21.5, state: { dress: 1, sun: -5, storm: 1, rain: 1, cloud: 1, since: 1, after: null } },
  'lakes-halloween-before': { land: 'lakes', dress: 'halloween', hour: 12, state: { dress: 0, month: 10, sun: 40 } },
  'lakes-halloween': { land: 'lakes', dress: 'halloween', hour: 20, state: { dress: 1, month: 10, sun: -14, cloud: 0, rain: 0, snow: 0, storm: 0, fog: 0 } },
  'lakes-halloween-after': { land: 'lakes', dress: 'halloween', hour: 3, state: { dress: 0, month: 10, sun: -14, cloud: 0, rain: 0, snow: 0, storm: 0, fog: 0 } },
  'maine-christmas-before': { land: 'maine', dress: 'christmas', hour: 12, state: { dress: 0, month: 12, sun: 40 } },
  'maine-christmas': { land: 'maine', dress: 'christmas', hour: 19, state: { dress: 1, month: 12, sun: -14, cloud: 0, rain: 0, snow: 0, storm: 0, fog: 0 } },
  'maine-christmas-after': { land: 'maine', dress: 'christmas', hour: 3, state: { dress: 0, month: 12, sun: -14, cloud: 0, rain: 0, snow: 0, storm: 0, fog: 0 } },
  'hawaii-newyear-before': { land: 'hawaii', dress: 'newyear', hour: 12, state: { dress: 0, month: 12, sun: 40 } },
  'hawaii-newyear': { land: 'hawaii', dress: 'newyear', hour: 23.5, state: { dress: 1, month: 12, sun: -14, cloud: 0, rain: 0, snow: 0, storm: 0, fog: 0 } },
  'hawaii-newyear-after': { land: 'hawaii', dress: 'newyear', hour: 3, state: { dress: 0, month: 12, sun: -14, cloud: 0, rain: 0, snow: 0, storm: 0, fog: 0 } },
  'plains-fourth-off': { land: 'plains', dress: 'fourth', hour: 22, state: { dress: 0, sun: -12, cloud: 0 } },
};
/* AHEAD OF THE LIBRARY. Five faults were found in the app and in the web press alike and cured here first. Until its press.js has the cures, the copy that is held against the app gets them at the start: each place is looked
   for by its text, and if it is neither as it was nor cured, nothing is proven. The same lines are what the library has to take over.
   1. company and what falls take the light of a front that lies over them, not of the land under it; 2. shadows of morning and evening give way to each other round noon; 3. fog without a light and without banks of its own closes the sky, and weather
   outside the months of its light has that of the nearest month; 4. a front of snow hides neither moon nor stars; 5. above the drawing the sky is turned over within 64 units. */
const OPEN_FR = "(m.front&&m.front.l.kind==='snow'?[m.fr[0],m.fr[1],0,m.fr[3]]:m.fr)", FALLS = m => `${m}.lit(${m}.front?${m}.front.w:0)`;
const CURES = [
  ['g.uniform4fv(u.nk,m.nkAll);g.uniform2fv(u.shear', 'g.uniform4fv(u.nk,o.nk||m.nkAll);g.uniform2fv(u.shear'],
  ['g.uniform1f(u.night,m.nightAll)', `g.uniform1f(u.night,${FALLS('m')}.night)`], ['g.uniform4fv(u.nk,m.nkAll)', `g.uniform4fv(u.nk,${FALLS('m')}.nk)`],
  ['g.uniform1f(u.night,this.mixed.nightAll)', `g.uniform1f(u.night,${FALLS('this.mixed')}.night)`], ['g.uniform4fv(u.nk,this.mixed.nkAll)', `g.uniform4fv(u.nk,${FALLS('this.mixed')}.nk)`],
  ['turned,stage,NK,nkAll}}', 'turned,stage,NK,nkAll,pm,lit:s=>!front||s<=0?{tint,night:nightAll,nk:nkAll}:{tint:tint.map((v,i)=>v+((front.l.tint?front.l.tint[i]:1)-v)*s),night:nightAll+(front.n-nightAll)*s,nk:nkAll.map((v,i)=>v+(NK(front.l)[i]-v)*s)}}}'],
  [' company(step,v,sh){const m=this.mix();', ` standsIn(c,m){const f=m.front,st=c.step??2;if(!f)return m.lit(0);if(st>2)return m.lit(m.stage===2?1:0);const[x,y,w,h]=c.at,b=Math.max(48,Math.min(120,w/2)),e=(m.fr[0]+m.fr[3]*(y+h-380)-(x+w/2))*m.fr[1]-70*st,k=sm3((e+b)/(2*b));return m.lit(f.out?1-k:k)}
 company(step,v,sh){const m=this.mix();`],
  ['ink:c.tint===0?[1,1,1]:m.tint', 'ink:c.tint===0?[1,1,1]:this.standsIn(c,m).tint'], ['night:c.tint===0?0:m.nightAll}', 'night:c.tint===0?0:this.standsIn(c,m).night,nk:this.standsIn(c,m).nk}'],
  ['if(this.shade)for(const c of this.T.shadows||[]){if(c.half&&c.half!==S.half&&!c.moon||', "const cast=[];if(this.shade)for(const c of this.T.shadows||[]){const half=c.half&&!c.moon?(c.half==='am'?1-m.pm:m.pm):1;if(half<=0||"],
  ['const w=clear*(c.moon?', 'const w=half*clear*(c.moon?'],
  ['if(w<.004)continue;const t=c.turn', 'if(w<=0)continue;const o=c.half&&!c.moon&&cast.find(([e])=>e.half&&e.half!==c.half&&!e.moon&&e.part===c.part&&String(e.at)===String(c.at)&&String(e.ink)===String(c.ink));if(o)o[1]=Math.min(1,o[1]+w);else cast.push([c,w])}for(const[c,w]of cast){if(w<.004)continue;const t=c.turn'],
  ['(kinds[l.kind]??=[]).push(l)}', "(kinds[l.kind]??=[]).push(l)}for(const k of['snow','fog','dust','storm'])if(!kinds[k]){const a=T.lights.filter(l=>l.kind===k&&!l.cuts),far=l=>Math.min(...l.months.map(m=>{const d=Math.abs(m-S.month);return Math.min(d,12-d)})),n=Math.min(...a.map(far));if(a.length)kinds[k]=a.filter(l=>far(l)===n)}if(S.fog>0&&!kinds.fog&&!(T.company||[]).some(c=>c.part!=null&&(c.when||[]).some(q=>Array.isArray(q.fog)&&q.fog[0]>0)))S.cloud=Math.max(S.cloud,Math.min(1,2*S.fog));"],
  ['g.uniform4fv(u.fr,m.fr);g.uniform4fv(u.body,b)', `g.uniform4fv(u.fr,${OPEN_FR});g.uniform4fv(u.body,b)`],
  ['ink:h.sunpath.ink,step:9},v,sh,m)', `ink:h.sunpath.ink,step:9},v,sh,{...m,fr:${OPEN_FR}})`], ['ink:h.path.ink,step:9},v,sh,m)', `ink:h.path.ink,step:9},v,sh,{...m,fr:${OPEN_FR}})`],
  ['void main(){vec2 q=p/sheet;float g=texture(glow,q).r', 'void main(){vec2 q=p/sheet;if(p.y<0.)q.y=(64.-abs(64.-mod(-p.y,128.)))/sheet.y;float g=texture(glow,q).r'],
  ['Math.min(s.h-1,Math.abs(Q)>>3)', 'Math.min(s.h-1,(Q<0?64-Math.abs(64-(-Q)%128):Q)>>3)'],
];
const cured = js => CURES.reduce((s, [was, is]) => {
  if (s.includes(is)) return s;
  if (s.split(was).length !== 2) throw Error('press.js of the library has changed, look at CURES: ' + was);
  return s.replace(was, () => is);
}, js);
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
  /* The dress of a day over a land, as read.js reads it. */
  window.robes = {};
  window.robe = async (name, day) => robes[name + day] ??= PACK.wear(await land(name), await (await fetch(`http://proof/${name}-${day}.dress`)).arrayBuffer(), BASES[name]).load();
  window.live = async (name, P, W, day) => {
    const canvas = document.createElement('canvas'), L = new SHEETPRESS.Live(canvas, { ...await (await land(name)).load(P), edge: 'rim', keep: true });
    L.size(W, Math.round(W * P / 412));
    glass(L, P);
    if (day) L.wear(await robe(name, day));
    return L;
  };
}

/* A picture as red, green, blue, alpha, not multiplied: as the web press gives it to its chip. */
async function plain([name, i, day]) {
  const pics = (day ? await robe(name, day) : await (window.loaded ??= {})[name] ?? await (loaded[name] = (await land(name)).load(752))).pics, image = pics[i];
  if (!image) return null;
  const gl = window.reader ??= document.createElement('canvas').getContext('webgl2'), t = gl.createTexture(), f = gl.createFramebuffer(), { width: w, height: h } = image;
  gl.bindTexture(gl.TEXTURE_2D, t);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, image);
  gl.bindFramebuffer(gl.FRAMEBUFFER, f);
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
  const d = new Uint8Array(w * h * 4);
  gl.readPixels(0, 0, w, h, gl.RGBA, gl.UNSIGNED_BYTE, d);
  gl.deleteTexture(t); gl.deleteFramebuffer(f);
  await fetch(`http://proof/part/${name}${day ? '-' + day : ''}/${i}`, { method: 'POST', body: d });
  return [w, h];
}

/* What the web press reckons: lights and their shares, who is there, the edge, the inks. */
async function hours([name, day, P, dress]) {
  const L = await live(name, P, 8, dress), out = [];
  for (let q = 0; q < 96; q++) {
    const S = PACK.stateAt({ ...day, dress: !!dress }, q / 4 + .06);
    L.state(S, true);
    L.inkwas = {};
    const m = L.mix(), box = i => { const [x, y, w] = L.view, z = w * 412, b = L.boxes; return [(b[i * 4] - x) * z, (b[i * 4 + 1] - y) * z, (b[i * 4 + 2] - x) * z, (b[i * 4 + 3] - y) * z]; }, n = box(1), INKS = ['#faf3de', '#3a342b'];
    out.push({
      state: S, lights: m.W.map(v => [v[0].id, v[1], v[2]]), front: m.front && [m.front.l.id, m.front.w, m.front.n, m.front.out ? 1 : 0], fr: m.fr, stage: m.stage, main: m.main, og: m.og, open: m.open ?? -1, pair: m.pair, night: m.nightAll, nk: m.nkAll, tint: m.tint,
      lit: Object.fromEntries(L.all().filter(c => c.part != null).map(c => [c.id, (k => [...k.tint, ...k.nk, k.night])(L.standsIn(c, m))])),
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
    window.web = await live(shot.land, shot.P, shot.W, shot.dress);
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
    fs.copyFileSync(path.join(from, 'read.js'), file('read.js'));
    fs.writeFileSync(file('press.js'), cured(fs.readFileSync(path.join(from, 'press.js'), 'utf8')));
    for (const l of new Set(Object.keys(SHOTS).filter(n => !only.length || only.includes(n) || only.includes(SHOTS[n].land)).map(n => SHOTS[n].land))) fs.copyFileSync(path.join(third, 'lands/sheets', l + '.sheets'), file(l + '.sheets'));
    for (const s of Object.keys(SHOTS).filter(n => SHOTS[n].dress && (!only.length || only.includes(n) || only.includes(SHOTS[n].land))).map(n => SHOTS[n])) fs.copyFileSync(path.join(third, 'lands/sheets/days', `${s.land}-${s.dress}.dress`), file(`${s.land}-${s.dress}.dress`));
  }
  await page.goto('http://proof/');
  const prepare = async () => {
    for (const f of ['press.js', 'read.js']) await page.addScriptTag({ content: fs.readFileSync(file(f), 'utf8') });
    await page.evaluate(b => { window.BASES = b; }, Object.fromEntries(fs.readdirSync(folder).filter(f => f.endsWith('.sheets')).map(f => [f.slice(0, -7), require('crypto').createHash('sha256').update(fs.readFileSync(file(f))).digest('hex')])));
    await page.evaluate(ready);
  };
  await prepare();
  if (step === 'begin') {
    const names = Object.keys(SHOTS).filter(n => !only.length || only.includes(n) || only.includes(SHOTS[n].land)), days = {}, day = n => days[n] ??= JSON.parse(fs.readFileSync(path.join(third, 'lands/gallery/sheet/lands', n + '.day.json'), 'utf8'));
    const shots = [], reckoned = [];
    for (const l of new Set(names.map(n => SHOTS[n].land))) {
      const b = fs.readFileSync(file(l + '.sheets')), table = JSON.parse(b.subarray(16, 16 + b.readUInt32LE(12)));
      for (let i = 0; i < table.parts.length; i++) if (table.parts[i].as !== 'deflate') await page.evaluate(plain, [l, i]);
      for (const P of [752, 585]) for (const d of new Set([l, ...names.filter(n => SHOTS[n].land === l && SHOTS[n].day).map(n => SHOTS[n].day)])) reckoned.push({ land: l, day: d, ...await page.evaluate(hours, [l, day(d), P]) });
      for (const dress of new Set(names.filter(n => SHOTS[n].land === l && SHOTS[n].dress).map(n => SHOTS[n].dress))) {
        const d = fs.readFileSync(file(`${l}-${dress}.dress`)), own = JSON.parse(d.subarray(16, 16 + d.readUInt32LE(12)));
        for (let i = 0; i < own.parts.length; i++) await page.evaluate(plain, [l, table.parts.length + i, dress]);
        for (const P of [752, 585]) reckoned.push({ land: l, day: l, dress, ...await page.evaluate(hours, [l, day(l), P, dress]) });
      }
      await page.reload();
      await prepare();
    }
    for (const name of names) {
      const s = SHOTS[name], P = s.P ?? 752, W = 824;
      const state = { ...await page.evaluate(([d, h]) => PACK.stateAt(d, h), [day(s.day ?? s.land), s.hour]), ...s.state }, seat = reckoned.find(r => r.land === s.land && Math.abs(412 / P - r.view[3] / r.view[2]) < 1e-6);
      shots.push({ name, land: s.land, dress: s.dress, P, W, H: Math.round(W * P / 412), state, view: seat.view, boxes: seat.boxes, foot: seat.foot, times: TIMES });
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
