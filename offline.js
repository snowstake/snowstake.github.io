// Which files the Android app keeps for use without a connection (android/src/Keep.java downloads and serves them).
// Works in the page and in Node. plan() turns the reader's choices into sets of addresses; cost() says how much they are.
globalThis.offline = (() => {
  const STATUS = "https://raw.githubusercontent.com/snowstake/snowstake.github.io/status/";
  const SHELL = ["index.html", "point.js", "sync.js", "snow.js", "offline.js", "features.js", "leaflet/leaflet.js", "leaflet/leaflet.css", "regions.json", "passes.json", "manifest.webmanifest", "icon-192.png"];
  const NORTH = ["AK", "YT", "BC", "NT", "AB"];   // where the grid for Alaska and northwestern Canada may be needed
  const NONE = { forecasts: false, forecastsWifi: false, spots: true, maps: false, mapsWifi: true, twice: false, past: false, depth: false, regions: [] };

  // The steps of the running totals that the far view uses offline: every 6 hours for 2 days, then every day. The ones between are evened out
  const few = hours => hours.map((h, i) => [h, i]).filter(([h, i]) => h <= 48 ? h % 6 === 0 : h % 24 === 0 || i === hours.length - 1).map(([, i]) => i);

  // Points about 15 km apart in a region, and along its border. rings: as in regions.json, steps of 0.0001 degrees
  function points(rings) {
    const out = [], lines = rings.map(r => { let x = 0, y = 0; const l = []; for (let i = 0; i < r.length; i += 2) l.push([(x += r[i]) / 1e4, (y += r[i + 1]) / 1e4]); return l });
    for (const l of lines) l.forEach(([x, y], i) => {
      const [p, q] = l[(i + 1) % l.length], n = Math.ceil(Math.max(Math.abs(p - x), Math.abs(q - y)) / .15) || 1;
      for (let k = 0; k < n; k++) out.push([y + (q - y) * k / n, x + (p - x) * k / n]);
    });
    const ys = lines.flat().map(p => p[1]), low = Math.min(...ys), high = Math.max(...ys);
    for (let y = Math.ceil(low / .15) * .15; y <= high; y += .15) {
      const cuts = [];
      for (const l of lines) l.forEach(([x, a], i) => { const [p, b] = l[(i + 1) % l.length]; if (a > y !== b > y) cuts.push(x + (y - a) / (b - a) * (p - x)) });
      cuts.sort((a, b) => a - b);
      for (let i = 0; i + 1 < cuts.length; i += 2) for (let x = Math.ceil(cuts[i] / .15) * .15; x <= cuts[i + 1]; x += .15) out.push([y, x]);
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
    if (want.past) add("past", home + "info.json", want.mapsWifi, 24, more.days.flatMap(d => pictures(`past-${d}day`)));
    if (want.depth) add("depth", home + "info.json", want.mapsWifi, 24, pictures("depth"));
    return { sets };
  }
  // Points all over the part of the world the maps cover, for the far view
  const grid = () => { const out = []; for (let y = 24; y <= 72; y += 2) for (let x = -179; x <= -52; x += 3) out.push([y, x]); return out };

  // Megabytes of each set, and per month. sizes: from build.py, {folder: {file: bytes}}
  function cost(plan, home, sizes) {
    const out = {}; let month = 0;
    for (const s of plan.sets) {
      let b = 0;
      for (const f of s.files) {
        const path = f.startsWith(home) ? f.slice(home.length) : "", cut = path.lastIndexOf("/");
        b += sizes[path.slice(0, cut)]?.[path.slice(cut + 1)] ?? 0;
      }
      out[s.name] = b / 1e6; month += b / 1e6 * (s.name === "page" ? 60 : 30 * 24 / s.hours);
    }
    return { sets: out, once: Object.values(out).reduce((a, b) => a + b, 0), month };
  }
  return { plan, cost, few, points, squares, sheets, NONE };
})();
