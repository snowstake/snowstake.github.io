// Which files the Android app keeps for use without a connection (android/src/Keep.java downloads and serves them).
// Works in the page and in Node. plan() turns the reader's choices into sets of addresses; cost() says how much they are.
globalThis.offline = (() => {
  const STATUS = "https://raw.githubusercontent.com/snowstake/snowstake.github.io/status/";
  const PHOTOS = Array.from({ length: 5 }, (_, i) => `loading/${i + 1}.webp`);   // of the loading screen (load.js), as a phone shows them
  const SHELL = ["index.html", "load.js", "point.js", "sync.js", "snow.js", "offline.js", "features.js", "leaflet/leaflet.js", "leaflet/leaflet.css", "regions.json", "borders.json", "passes.json", "manifest.webmanifest", "icon-192.png"];
  const NORTH = ["AK", "YT", "BC", "NT", "AB"];   // where the grid for Alaska and northwestern Canada may be needed
  const NONE = { forecasts: false, forecastsWifi: false, spots: true, maps: false, mapsWifi: true, twice: false, past: false, depth: false, regions: [] };

  // The steps of the running totals that the far view uses offline: every 6 hours for 2 days, then every day. The ones between are evened out
  const few = hours => hours.map((h, i) => [h, i]).filter(([h, i]) => h <= 48 ? h % 6 === 0 : h % 24 === 0 || i === hours.length - 1).map(([, i]) => i);

  // Points in a region, so many degrees apart, and along its border. rings: as in regions.json, steps of 0.0001 degrees
  function points(rings, step = .15) {
    const out = [], lines = rings.map(r => { let x = 0, y = 0; const l = []; for (let i = 0; i < r.length; i += 2) l.push([(x += r[i]) / 1e4, (y += r[i + 1]) / 1e4]); return l });
    for (const l of lines) l.forEach(([x, y], i) => {
      const [p, q] = l[(i + 1) % l.length], n = Math.ceil(Math.max(Math.abs(p - x), Math.abs(q - y)) / step) || 1;
      for (let k = 0; k < n; k++) out.push([y + (q - y) * k / n, x + (p - x) * k / n]);
    });
    const ys = lines.flat().map(p => p[1]), low = Math.min(...ys), high = Math.max(...ys);
    for (let y = Math.ceil(low / step) * step; y <= high; y += step) {
      const cuts = [];
      for (const l of lines) l.forEach(([x, a], i) => { const [p, b] = l[(i + 1) % l.length]; if (a > y !== b > y) cuts.push(x + (y - a) / (b - a) * (p - x)) });
      cuts.sort((a, b) => a - b);
      for (let i = 0; i + 1 < cuts.length; i += 2) for (let x = Math.ceil(cuts[i] / step) * step; x <= cuts[i + 1]; x += step) out.push([y, x]);
    }
    return out;
  }
  // The squares of one forecast grid that points are in, and the blocks of the 15-day runs
  function squares(ix, at, list) {
    const has = new Set(ix.tiles), names = new Set(), blocks = new Set();
    for (const [lat, lon] of list) {
      const [r, c] = at(lat, lon).map(v => Math.floor(v + .5)), name = `${Math.floor(r / ix.tile)}-${Math.floor(c / ix.tile)}`;
      if (r < 0 || c < 0 || r >= ix.shape[0] || c >= ix.shape[1] || !has.has(name)) continue;
      names.add(name);
      if (ix.gefs) { const g = ix.gefs.grid; blocks.add(`gefs-${Math.floor(((lat - g[1]) / g[3] - .5) / ix.block)}-${Math.floor(((lon - g[0]) / g[2] - .5) / ix.block)}`) }
    }
    return [names, blocks];
  }
  // The map squares of a zoom that points are in
  function sheets(list, z) {
    const n = 2 ** z, out = new Set();
    for (const [lat, lon] of list) out.add(`${Math.floor((lon + 180) / 360 * n)}/${Math.floor((1 - Math.asinh(Math.tan(lat * Math.PI / 180)) / Math.PI) / 2 * n)}`);
    return out;
  }

  // want: the choices; home: the address above ski/; more: {places: [{id, at: [lat, lon]} or {points: [[lat, lon]...]}], outlines: regions.json,
  // grids: [{dir, any, air, between, at}] with each index.json of each grid, days: of past snow, projector: from snow.js}
  function plan(want, home, more) {
    const ski = home + "ski/", any = ski + "data/any/", sets = [], area = want.regions.flatMap(r => points(more.outlines[r] ?? []));
    if (!want.forecasts && !want.maps && !want.past && !want.depth) return { sets };
    const add = (name, check, wifi, hours, files) => sets.push({ name, check, wifi, hours, files: [...new Set(files)] });
    add("page", ski + "index.html", false, 12, [...SHELL.map(f => ski + f), home + "info.json"]);
    const north = want.regions.some(r => NORTH.includes(r));
    if (want.forecasts) {
      const own = more.places.filter(p => p.points).flatMap(p => p.points), files = ["list.json", "table.json", "gauges.json"].map(f => ski + "data/" + f);
      files.push(STATUS + "status.json", STATUS + "gauges.json", ...more.places.filter(p => !p.points).map(p => `${ski}data/${p.id}.json`));
      const spots = want.spots ? [...own, ...area] : own;
      for (const g of more.grids) {
        const dir = any + g.dir, [names, blocks] = squares(g.any, g.at, spots);
        files.push(dir + "index.json", dir + "between/index.json", dir + "air/index.json");
        for (const n of names) files.push(`${dir}${n}.bin`);
        for (const b of blocks) files.push(`${dir}${b}.bin`);
        const weather = [...spots, ...more.places.filter(p => p.at).map(p => p.at)];   // for ski areas too, which have only their snow in a file of their own
        for (const n of squares({ ...g.any, ...g.air, gefs: null }, g.at, weather)[0]) files.push(`${dir}air/${n}.bin`);
        for (const b of squares(g.any, g.at, weather)[1]) files.push(`${dir}${b}.bin`);
      }
      if (spots.length) {
        const near = sheets(spots, 7), kinds = [...more.days.map(d => `past-${d}day`), "depth"];
        for (const k of kinds) files.push(`${home}values/${k}/ok`, ...[...near].map(s => `${home}values/${k}/${s}.bin`));
      }
      add("forecasts", any + "index.json", want.forecastsWifi, 12, files);
    }
    if (want.maps) {
      const files = [];
      for (const g of more.grids) {
        const dir = any + g.dir + "between/", ix = g.between, [names] = squares(ix, g.at, area);
        files.push(dir + "index.json");
        if (!g.dir || north) files.push(...few(ix.hours).map(i => `${dir}all-${i}.bin`));
        files.push(...[...names].map(n => `${dir}${n}.bin`));
      }
      add("maps", any + "between/index.json", want.mapsWifi, want.twice ? 12 : 24, files);
    }
    const wide = [...Array(4)].flatMap((_, i) => { const z = i + 3, all = sheets(z < 6 ? grid() : area, z); return [...all].map(s => z + "/" + s) }).concat([...sheets(area, 7)].map(s => "7/" + s));
    const pictures = k => [`${home}values/${k}/ok`, ...wide.map(s => `${home}tiles/${k}/${s}.png`), ...[...sheets(area, 7)].map(s => `${home}values/${k}/${s}.bin`)];
    if (want.maps || want.past || want.depth) {   // ski runs and summits of our own; they are read again only when their list has changed
      const near = [...area, ...more.places.flatMap(p => p.points ?? [p.at])], cells = new Set(near.map(([lat, lon]) => `${Math.floor(lat / .5)}_${Math.floor(lon / .5)}`));
      add("runs", ski + "runs/index.json", want.mapsWifi, 24, [ski + "runs/index.json", ...[...cells].map(c => `${ski}runs/${c}.json`)]);
    }
    if (want.past) add("past", home + "info.json", want.mapsWifi, 24, more.days.flatMap(d => pictures(`past-${d}day`)));
    if (want.depth) add("depth", home + "info.json", want.mapsWifi, 24, pictures("depth"));
    add("photos", ski + "loading/5.webp", want.mapsWifi, 720, PHOTOS.map(f => ski + f));   // read again once a month
    return { sets };
  }
  // Points all over the part of the world the maps cover, for the far view
  const grid = () => { const out = []; for (let y = 24; y <= 72; y += 2) for (let x = -179; x <= -52; x += 3) out.push([y, x]); return out };

  // ---- The base map: what features.js draws, from OpenFreeMap and the Terrain Tiles on AWS. Each set is one download that the reader
  // starts, within OpenFreeMap's limits for apps: at most 3,000 tiles and 50 MB (https://openfreemap.org/tos/). See docs/offline-app-plan.md
  const ROADS = "https://tiles.openfreemap.org/", TERRAIN = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/", MOST = 3000;
  const roads = (version, list) => list.map(s => `${ROADS}planet/${version}/${s}.pbf`), heights = list => list.map(s => `${TERRAIN}${s}.png`);
  const deep = (list, from, to) => { const out = []; for (let z = from; z <= to; z++) out.push(...[...sheets(list, z)].map(s => z + "/" + s)); return out };
  // The deepest zoom at which all the tiles of an area stay within a number
  function fit(list, from, to, most) { let got = []; for (let z = from; z <= to; z++) { const next = got.concat(deep(list, z, z)); if (next.length > most) break; got = next } return got }
  // Everything around a spot, so many km each way
  const around = (list, km) => list.flatMap(([lat, lon]) => { const out = [], y = km / 111, x = y / Math.cos(lat * Math.PI / 180); for (let j = -4; j <= 4; j++) for (let i = -4; i <= 4; i++) out.push([lat + y * j / 4, lon + x * i / 4]); return out });
  // One region's sets, or with "places" the ones close to the reader's places. version: of OpenFreeMap's tiles, from its /planet
  function base(what, version, more) {
    if (what === "base") return [{ name: "map-base", version, most: 50e6, files: [ROADS + "planet", ...more.library, ...["Regular", "Bold", "Italic"].flatMap(f => ["0-255", "256-511", "8192-8447"].map(r => `${ROADS}fonts/Noto%20Sans%20${f}/${r}.pbf`)),
      ...roads(version, deep(grid(), 0, 4)), ...heights(deep(grid(), 0, 4))] }];
    const id = what.toLowerCase();
    if (what === "places") {
      const spots = more.places.map(p => p.at ?? p.points[0]);
      const first = tries => { let l; for (const [a, b, km] of tries) if ((l = deep(around(spots, km), a, b)).length <= MOST) return l; return l.slice(0, MOST) };
      const tiles = first([[12, 14, 7], [12, 14, 4], [12, 13, 4], [12, 12, 3]]), high = first([[11, 12, 7], [11, 12, 4], [11, 11, 4]]);
      return [{ name: "map-roads-" + id, version, most: 50e6, files: roads(version, tiles) }, { name: "map-terrain-" + id, version: "1", most: 200e6, files: heights(high) }];
    }
    const area = points(more.outlines[what] ?? [], .06);
    return [{ name: "map-roads-" + id, version, most: 50e6, files: roads(version, fit(area, 5, 11, MOST)) }, { name: "map-terrain-" + id, version: "1", most: 100e6, files: heights(fit(area, 5, 10, 1000)) }];
  }
  // Megabytes, roughly: from samples in Colorado and Vermont, December 2026
  const WEIGHT = [150e3, 65e3, 130e3, 35e3, 8e3];   // the far view; terrain of a region, and close to places; roads of a region, and close to places
  const weigh = sets => sets.reduce((t, s) => t + Math.min(s.files.length * WEIGHT[s.name === "map-base" ? 0 : (s.name.includes("terrain") ? 1 : 3) + s.name.endsWith("places")], s.most), 0) / 1e6;

  // Megabytes of each set, and per month. sizes: from build.py, {folder: {file: bytes}}
  function cost(plan, home, sizes) {
    const out = {}, months = {}; let month = 0;
    for (const s of plan.sets) {
      let b = 0;
      for (const f of s.files) {
        const path = f.startsWith(home) ? f.slice(home.length) : "", cut = path.lastIndexOf("/");
        b += sizes[path.slice(0, cut)]?.[path.slice(cut + 1)] ?? 0;
      }
      out[s.name] = b / 1e6; month += months[s.name] = b / 1e6 * (s.name === "page" ? 60 : s.name === "runs" ? 1 : 30 * 24 / s.hours);
    }
    return { sets: out, months, once: Object.values(out).reduce((a, b) => a + b, 0), month };
  }
  return { plan, cost, base, weigh, few, points, squares, sheets, NONE, SHELL, PHOTOS };
})();
