/* What the kit's own reader finds in the packs, for CityPackTest: one line a part, with the SHA-256 of all that is in it.
   node scripts/cities/golden.js <folder of the kit's unpack.js> [city] > app/src/test/resources/cities-golden.txt
   Of one city alone only for scripts/places/add, which puts the lines where they belong. */
const fs = require('fs'), path = require('path'), { createHash } = require('crypto');
const { PACK } = require(path.resolve(process.argv[2], 'unpack.js'));
const only = process.argv[3];
const assets = path.join(__dirname, '../../app/src/main/assets/cities');
for (const { city } of JSON.parse(fs.readFileSync(path.join(assets, 'catalogue.json'))).cities) {
  if (only && city !== only) continue;
  const pack = PACK.open(new Uint8Array(fs.readFileSync(path.join(assets, city + '.pack')))), known = new Map();
  for (const part of pack.head.sections) {
    const sha = createHash('sha256');
    if (part.type === 'text') sha.update(PACK.text(pack, part.id));
    else if (part.type === 'sheets') for (const sheet of PACK.sheets(pack, part.id, known)) {
      sha.update(`${sheet.n} ${sheet.w} ${sheet.h}`);
      sheet.rgb.forEach((plane, k) => plane && sha.update(` ${k} `).update(plane));
    } else sha.update(PACK.part(pack, part.id));
    console.log(city, part.id, sha.digest('hex'));
  }
}
