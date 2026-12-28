// The screen while the page loads: one of the reader's photos of snowy mountains, another each time. The page loads beneath it. It goes when the table or the map
// is there, but not within a second, which would be a flicker; after 6 seconds at the latest, or at a touch. Much of it is the same as in High Route
"use strict";
(() => {
const PHOTOS = 5, BRIGHT = [2, 5], LEAST = 1000, MOST = 6000, KEY = "ski-photo"; if (/^#(sync|move)=/.test(location.hash)) return;   // not on the way to a sync code or from the old address
let n = 0; try { n = (Math.abs(parseInt(localStorage.getItem(KEY))) || 0) % PHOTOS; localStorage.setItem(KEY, (n + 1) % PHOTOS) } catch { }
const wide = innerWidth > innerHeight ? "w" : "", file = k => `loading/${k % PHOTOS + 1}${wide}.webp`, box = document.createElement("div"), photo = new Image(), name = document.createElement("b"), bar = document.createElement("i");
box.id = "loading"; box.setAttribute("aria-hidden", "true"); if (BRIGHT.includes(n + 1)) box.className = "bright"; name.textContent = "Snow Stake"; photo.alt = ""; photo.onload = () => photo.classList.add("in"); photo.src = file(n); box.append(photo, name, bar); document.body.append(box);
let over = false; const began = Date.now(), step = v => { bar.style.transform = `scaleX(${v})` };
function done(now) { if (over) return; const left = LEAST - (Date.now() - began); if (now !== true && left > 0) { setTimeout(done, left, true); return } over = true; clearTimeout(most); step(1); box.classList.add("out"); setTimeout(() => box.remove(), 400); if (!navigator.connection?.saveData) setTimeout(() => { new Image().src = file(n + 1) }, 5000) }   // the next one is then there at once
const most = setTimeout(done, MOST); box.onclick = () => done(true); requestAnimationFrame(() => step(.25)); document.addEventListener("DOMContentLoaded", () => step(.6));
// The map is there once the squares of its base are
const hear = map => { const one = l => { if (!(l instanceof L.TileLayer)) return; if (l.isLoading() === false) done(); else l.once("load", done) }; map.eachLayer(one); map.on("layeradd", e => { if (!over) one(e.layer) }) };
globalThis.loading = { done, hear, get on() { return !over } };
})();
