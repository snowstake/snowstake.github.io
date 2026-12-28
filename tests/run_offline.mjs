// Usage: node run_offline.mjs   Checks what offline.js plans on two made-up grids
import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";
for (const f of ["snow.js", "offline.js"]) (0, eval)(await readFile(f, "utf8"));
const lambert = { projection: { lat: 25, lat0: 25, lon0: -95, r: 6371200, x0: 0, y0: 0 }, transform: [2539.703, 0, -3272421.457, 0, -2539.703, 3790842.106], shape: [1597, 2345] };
const every = (tile, [h, w]) => [...Array(Math.ceil(h / tile))].flatMap((_, a) => [...Array(Math.ceil(w / tile))].map((_, b) => a + "-" + b));
const hours = [...Array(49).keys(), ...[...Array(104)].map((_, i) => 51 + 3 * i)];
const one = (dir, base) => ({ dir, any: { ...base, tile: 64, block: 8, tiles: every(64, base.shape), gefs: { grid: [-180.25, 78.25, .5, -.5] } }, air: { tile: 72, tiles: every(72, base.shape) }, between: { ...base, tile: 64, tiles: every(64, base.shape), hours }, at: snowMap.projector(base) });
const box = (w, s, e, n) => [[w, s, e - w, 0, 0, n - s, w - e, 0].map(v => Math.round(v * 1e4))];
const more = { places: [{ id: "0123456789", at: [50, -123] }, { points: [[45, -110], [45.1, -110.1]] }], outlines: { CO: box(-109.05, 37, -102.05, 41), AK: box(-150, 60, -145, 64) }, grids: [one("", lambert)], days: [1, 2, 3] };
const home = "https://example.org/", want = { ...offline.NONE, forecasts: true, maps: true, past: true, depth: true, regions: ["CO"] };
const { sets } = offline.plan(want, home, more), files = name => new Set(sets.find(s => s.name === name).files);
assert.deepEqual(sets.map(s => [s.name, s.wifi, s.hours]), [["page", false, 12], ["forecasts", false, 12], ["maps", true, 24], ["runs", true, 24], ["past", true, 24], ["depth", true, 24], ["photos", true, 720]]);
for (const f of offline.PHOTOS) for (const g of [f, f.replace(".", "w.")]) await readFile(g);   // a photo for phones and a wide one for each
assert.equal(+(await readFile("load.js", "utf8")).match(/PHOTOS = (\d+)/)[1], offline.PHOTOS.length);
for (const s of sets) assert.equal(new Set(s.files).size, s.files.length, s.name);
// every square that any spot of the region needs
for (let lat = 37.01; lat < 41; lat += .07) for (let lon = -109; lon < -102.1; lon += .07) {
  const [r, c] = more.grids[0].at(lat, lon).map(v => Math.floor(v + .5)), t = n => `${Math.floor(r / n)}-${Math.floor(c / n)}`;
  assert(files("maps").has(`${home}ski/data/any/between/${t(64)}.bin`), "map " + [lat, lon]);
  assert(files("forecasts").has(`${home}ski/data/any/${t(64)}.bin`), "spot " + [lat, lon]);
  assert(files("forecasts").has(`${home}ski/data/any/air/${t(72)}.bin`), "weather " + [lat, lon]);
}
assert(files("forecasts").has(home + "ski/data/0123456789.json"));
const small = offline.plan({ ...want, spots: false, maps: false, past: false, depth: false, regions: [] }, home, more).sets.find(s => s.name === "forecasts");
assert(small.files.length < 40 && small.files.some(f => /any\/\d+-\d+\.bin$/.test(f)));   // the custom location
assert.deepEqual(offline.plan(offline.NONE, home, more).sets, []);
assert.deepEqual(offline.few(hours).map(i => hours[i]), [0, 6, 12, 18, 24, 30, 36, 42, 48, 72, 96, 120, 144, 168, 192, 216, 240, 264, 288, 312, 336, 360]);
const c = offline.cost({ sets: [{ name: "maps", hours: 24, files: [home + "a/b.bin", home + "a/none.bin"] }] }, home, { a: { "b.bin": 2e6 } });
assert.deepEqual([c.once, c.month, c.months], [2, 60, { maps: 60 }]);
// The base map: each set is one download within OpenFreeMap's limits, however large the region or long the list
const outlines = JSON.parse(await readFile("site/ski/regions.json", "utf8").catch(() => readFile("regions.json", "utf8")));
const busy = [...Array(300)].map((_, i) => ({ at: [35 + i % 20 * .7, -120 + Math.floor(i / 20) * 3] }));
for (const [what, places] of [...Object.keys(outlines).map(r => [r, []]), ["places", more.places], ["places", busy], ["base", []]]) {
  const got = offline.base(what, "20261220_080001_pt", { outlines, places, library: ["https://cdn.jsdelivr.net/npm/x.js"] });
  for (const s of got) {
    assert(s.files.length > 0 && s.files.length <= 3000 && s.most <= (s.name.includes("terrain") ? 200e6 : 50e6), what + " " + s.name + " " + s.files.length);
    assert(/^map-[a-z-]{1,30}$/.test(s.name) && new Set(s.files).size === s.files.length, s.name);
  }
  assert(offline.weigh(got) > 0);
}
const spot = offline.base("places", "v", { places: [{ at: [44.53, -72.78] }] })[0].files;
assert(spot.includes("https://tiles.openfreemap.org/planet/v/14/4879/5925.pbf") || spot.some(f => f.includes("/14/")));
console.log("ok");
