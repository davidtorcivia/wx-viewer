// The check values of the city press for the JVM tests: app/src/test/resources/press-<city>.bin.gz
//   node scripts/cities/press_golden.js <folder with golden/ and door.pack> <the kit, for its reader of packs>
// Nothing is left out: the numbers of both packs, `values.json` as it is, and the inks of all 122 moments. The inks are only laid in another
// order, each number through all moments as steps from one to the next, first all low bytes and then all high ones, for then
// they pack to a third.
const fs = require('fs'), path = require('path'), zlib = require('zlib');
const [engine, kit] = process.argv.slice(2);
global.self = global;
const { HOLZ } = require(path.resolve(kit, 'pack/codec.js'));
global.HOLZ = HOLZ;
const { PACK } = require(path.resolve(kit, 'pack/unpack.js'));
for (const [name, pack, golden] of [['door', 'door.pack', 'golden'], ['sample', 'golden/sample/sample.pack', 'golden/sample']]) {
  const numbers = Buffer.from(PACK.text(PACK.open(new Uint8Array(fs.readFileSync(path.join(engine, pack)))), 'numbers'));
  const values = Buffer.from(JSON.stringify(JSON.parse(fs.readFileSync(path.join(engine, golden, 'values.json')))));
  const raw = zlib.gunzipSync(fs.readFileSync(path.join(engine, golden, 'inks.bin.gz')));
  const moments = JSON.parse(values).moments.length, each = raw.length / 2 / moments;
  if (!Number.isInteger(each)) throw Error('inks do not fit');
  const low = Buffer.alloc(raw.length / 2), high = Buffer.alloc(raw.length / 2);
  for (let i = 0, at = 0; i < each; i++) for (let m = 0, last = 0; m < moments; m++, at++) {
    const v = raw.readInt16LE((m * each + i) * 2), d = (v - last) & 65535;
    last = v; low[at] = d & 255; high[at] = d >> 8;
  }
  const out = [numbers, values, Buffer.concat([low, high])];
  const heads = Buffer.alloc(12);
  out.forEach((b, i) => heads.writeInt32BE(b.length, i * 4));
  const file = path.join(__dirname, `../../app/src/test/resources/press-${name}.bin.gz`), packed = zlib.gzipSync(Buffer.concat([heads, ...out]), { level: 9 });
  packed[9] = 255; // no operating system: the same bytes everywhere
  fs.writeFileSync(file, packed);
  console.log(path.basename(file), packed.length, 'bytes,', moments, 'moments of', each, 'inks and sky');
}
