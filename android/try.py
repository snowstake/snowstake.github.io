"""Tries the app on a running emulator: try.py <debug.apk> <picture folder>"""
import json, pathlib, re, subprocess, sys, time, urllib.request
import websocket

APP = "io.github.surmofficial.snowstake"
out = pathlib.Path(sys.argv[2]); out.mkdir(exist_ok=True)
def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=90)
    return r.stdout if raw else r.stdout.decode(errors="replace")
def shell(c): return adb("shell", c)
n = 0
def look(name):
    global n; n += 1
    (out / f"{n:02d}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p", raw=True))
def front(): return re.search(r"mCurrentFocus=(.*)", shell("dumpsys window")).group(1)
def page(js, gesture=False):
    pid = shell(f"pidof {APP}").strip()
    adb("forward", "tcp:9333", f"localabstract:webview_devtools_remote_{pid}")
    t = [t for t in json.load(urllib.request.urlopen("http://localhost:9333/json", timeout=20)) if t["type"] == "page"][0]
    ws = websocket.create_connection(t["webSocketDebuggerUrl"], suppress_origin=True, timeout=60)
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": js, "awaitPromise": True, "returnByValue": True, "userGesture": gesture}}))
    while True:
        m = json.loads(ws.recv())
        if m.get("id") == 1: ws.close(); return m["result"]["result"].get("value", m["result"].get("exceptionDetails"))
def tap(text):
    shell("uiautomator dump /sdcard/u.xml")
    m = re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(text), shell("cat /sdcard/u.xml"), re.I)
    assert m, f"no {text} on the screen"
    a, b, c, d = map(int, m.groups()); shell(f"input tap {(a+c)//2} {(b+d)//2}")
bad = []
def check(what, ok, more=""):
    print("ok  " if ok else "BAD ", what, more, flush=True)
    if not ok: bad.append(what)

print(adb("install", "-r", sys.argv[1])); shell("input keyevent 82")
print(shell("cmd overlay enable-exclusive --category com.android.internal.display.cutout.emulation.hole")); time.sleep(6)   # a camera in the screen
shell(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")   # its question would cover the page
shell(f"am start -W -n {APP}/.Main"); time.sleep(40); look("start")
tall = int(re.search(r"x(\d+)", shell("wm size")).group(1))
def filled(): return abs(page("innerHeight*devicePixelRatio") - tall) < 4
def room(): return str(page("[innerHeight*devicePixelRatio,SnowStakeApp.top()]")) + f" of {tall}"
check("the table keeps the bars", not filled() and page("SnowStakeApp.top()") == 0, room())
check("page is open", page("document.querySelectorAll('#compare tbody tr, .spot').length") > 5, page("navigator.userAgent + ' ' + innerWidth + 'x' + innerHeight"))
check("the app tells its version", page("SnowStakeApp.version()") > 100, str(page("SnowStakeApp.version()")))
check("offline copy is kept", page("navigator.serviceWorker.ready.then(r=>!!r.active)") is True)
page("mode='map';show();SnowStakeApp.full(true)"); time.sleep(15); look("map")   # full() too, for when the live page is older than the app
check("the map fills the screen", filled() and page("SnowStakeApp.top()") > 10, room())
size = list(map(int, re.search(r"(\d+)x(\d+)", shell("wm size")).groups()))
x, y = size[0] // 2, size[1] * 6 // 10
shell(f"input swipe {x} {y} {x} {y} 1200"); time.sleep(12); look("held")
shell(f"input swipe {x} 2 {x} {size[1] // 3} 300"); time.sleep(1); look("swiped"); time.sleep(6)
check("the bars leave again after a swipe", filled(), room())
check("press and hold opens a forecast", page("!!document.querySelector('.leaflet-popup')"))
shell("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(8); look("sideways")
check("the map fills the screen sideways", abs(page("innerWidth*devicePixelRatio") - tall) < 4 and page("SnowStakeApp.left()+SnowStakeApp.right()") > 10, str(page("[innerWidth*devicePixelRatio,SnowStakeApp.left(),SnowStakeApp.right(),SnowStakeApp.top()]")))
shell("settings put system user_rotation 0"); time.sleep(6)
check("and again upright", filled() and page("SnowStakeApp.left()+SnowStakeApp.right()") == 0, room())
page("big.closePopup();mode='table';show();SnowStakeApp.full(false);openPlace(mine[0])"); time.sleep(8); look("place")
check("the bars are back away from the map", not filled() and page("SnowStakeApp.top()") == 0, room()); usual = page("innerHeight")
page("$('about').showModal()"); shell("input keyevent 4"); time.sleep(2)
check("Back closes a window first", page("[$('about').open,!!chosen]") == [False, True])
shell("input keyevent 4"); time.sleep(3)
page("$('q').scrollIntoView()"); at = page("(()=>{const b=$('q').getBoundingClientRect();return [(b.x+60)*devicePixelRatio,(b.y+b.height/2)*devicePixelRatio]})()")
shell(f"input tap {int(at[0])} {int(at[1])}"); time.sleep(4); look("keyboard"); print("with the keyboard:", page("innerHeight*devicePixelRatio"))
if page("innerHeight") < usual - 40: shell("input keyevent 4"); time.sleep(3)
check("the same size again after the keyboard", page("innerHeight") == usual, room())
check("Back returns from a place", page("!!chosen") is False)
page("SnowStakeApp.save('trip.geojson','application/geo+json','{\"features\":[]}')"); time.sleep(5); look("save")
tap("SAVE"); time.sleep(4)
got = shell("cat /sdcard/Download/trip.geojson /sdcard/Documents/trip.geojson /sdcard/trip.geojson 2>/dev/null")
check("a file is saved", '{"features":[]}' in got, got)
page("(()=>{const i=document.createElement('input');i.type='file';document.body.append(i);i.click()})()", True); time.sleep(4); look("choose")
check("choosing a file opens the file list", APP not in front(), front()); shell("input keyevent 4"); time.sleep(2)
page("(()=>{const a=document.createElement('a');a.href='https://www.example.com/';a.target='_blank';document.body.append(a);a.click()})()", True); time.sleep(8); look("link")
check("links open outside the app", APP not in front(), front())
shell(f"am start -n {APP}/.Main"); time.sleep(3); check("the page is still there", page("location.pathname") == "/ski/")
page("location.reload()"); time.sleep(20)   # a second visit, as the live page may not keep its first one yet
# Offline use: the files that offline.js picks are downloaded, and are there without a connection
page(pathlib.Path(__file__).parent.parent.joinpath("offline.js").read_text(encoding="utf8"))
page(pathlib.Path(__file__).parent.parent.joinpath("snow.js").read_text(encoding="utf8"))
made = page("""(async()=>{const home='https://snowstake.github.io/',get=u=>fetch(home+u).then(r=>r.json());
  const grids=await Promise.all(['','ak/'].map(async dir=>{const [any,air,between]=await Promise.all(['','air/','between/'].map(d=>get(`ski/data/any/${dir}${d}index.json`)));return {dir,any,air,between,at:snowMap.projector(any)}}));
  const list=await get('ski/data/list.json'),places=list.areas.slice(0,5).map(a=>({id:a.id,at:[a.lat,a.lon]}));
  const plan=offline.plan({...offline.NONE,forecasts:true,maps:true,mapsWifi:false,past:true,depth:true,regions:['VT']},home,{places,outlines:await get('ski/regions.json'),grids,days:[1,2,3]});
  globalThis.planned=plan;localStorage.setItem('try-start',grids[0].any.start);localStorage.setItem('try-file',plan.sets.find(s=>s.name==='forecasts').files.find(f=>/any\\/\\d+-\\d+\\.bin$/.test(f)));
  return [SnowStakeApp.keep(JSON.stringify(plan)),plan.sets.map(s=>s.files.length).join()]})()""")
check("the app takes the plan", isinstance(made, list) and made[0] is True, str(made))
check("it takes no other addresses", page("""SnowStakeApp.keep('{"sets":[{"name":"x","check":"https://www.example.com/a","files":[]}]}')""") is False)
begun = time.time()
while time.time() - begun < 240:
    state = json.loads(page("SnowStakeApp.kept()"))
    if state["doing"] is None and all("at" in s for s in state["sets"].values()): break
    time.sleep(3)
check("all sets are downloaded", len(state["sets"]) == 6 and all("at" in s and "trouble" not in s for s in state["sets"].values()), f"{time.time()-begun:.0f} s {state}")
check("a job is planned", APP in shell("dumpsys jobscheduler") and "KeepJob" in shell("dumpsys jobscheduler"))
page("caches.keys().then(k=>Promise.all(k.map(c=>caches.delete(c))))")   # so that only the app's own copies are left
made = page("""(async()=>{const home='https://snowstake.github.io/',t=await fetch('https://tiles.openfreemap.org/planet').then(r=>r.json()),version=/planet\\/([^/]+)\\//.exec(t.tiles[0])[1];
  const more={outlines:await fetch(home+'ski/regions.json').then(r=>r.json()),places:[{at:[44.53,-72.78]}],library:['https://cdn.jsdelivr.net/npm/maplibre-contour@0.2.0/dist/index.min.js']},sets=['base','RI','places'].flatMap(w=>offline.base(w,version,more));
  localStorage.setItem('try-road',sets.find(s=>s.name==='map-roads-ri').files.at(-1).replace(version,'another'));localStorage.setItem('try-height',sets.find(s=>s.name==='map-terrain-places').files.at(-1));
  return [SnowStakeApp.keepMap(JSON.stringify(sets)),sets.map(s=>s.files.length).join()]})()""")
check("the app takes the base map", isinstance(made, list) and made[0] is True, str(made))
begun = time.time()
while time.time() - begun < 240:
    state = json.loads(page("SnowStakeApp.kept()"))
    if state["doing"] is None and not any("waiting" in s for s in state["sets"].values()): break
    time.sleep(3)
maps = {k: v for k, v in state["sets"].items() if k.startswith("map-")}
check("the base map is downloaded", len(maps) == 5 and all("at" in s and "trouble" not in s for s in maps.values()), f"{time.time()-begun:.0f} s {maps}")
# A download that the reader waits for goes on with the screen off, in Android's deep sleep, and after the connection was gone
def there(): return int(shell(f"run-as {APP} find no_backup/keep/map-terrain-ut no_backup/keep/map-roads-ut -type f 2>/dev/null | wc -l") or 0)
def service(): return shell(f"dumpsys activity services {APP}/.KeepService")
made = page("""(async()=>{const home='https://snowstake.github.io/',t=await fetch('https://tiles.openfreemap.org/planet').then(r=>r.json()),version=/planet\\/([^/]+)\\//.exec(t.tiles[0])[1];
  const more={outlines:await fetch(home+'ski/regions.json').then(r=>r.json()),places:[],library:[]},sets=offline.base('UT',version,more);return [SnowStakeApp.keepMap(JSON.stringify(sets)),sets.reduce((n,s)=>n+s.files.length,0)]})()""")
shell("dumpsys battery unplug; input keyevent 223; dumpsys deviceidle force-idle"); first = then = there(); begun = time.time()
while then <= first + 20 and time.time() - begun < 20: time.sleep(1); then = there()
print("asleep:", shell("dumpsys deviceidle get deep").strip(), re.search(r"mWakefulness=\w+", shell("dumpsys power")).group(0), made); kept = service()
shell("cmd connectivity airplane-mode enable; svc wifi disable; svc data disable"); time.sleep(20); gone = there()
check("it goes on with the screen off", isinstance(made, list) and made[0] is True and then > first + 20, f"{first} to {then} files")
check("a service keeps it going, with a notification", "isForeground=true" in kept and APP in shell("dumpsys notification --noredact"))
check("it waits without a connection", "isForeground=true" in service() and gone < made[1], f"{gone} files")
shell("cmd connectivity airplane-mode disable; svc wifi enable; svc data enable"); begun = time.time()
while time.time() - begun < 240 and "isForeground=true" in service(): time.sleep(3)
check("it goes on when the connection is back, and the service ends", there() > gone and time.time() - begun < 240, f"{gone} to {there()} files, {time.time()-begun:.0f} s")
shell("dumpsys deviceidle unforce; dumpsys battery reset; input keyevent 224; input keyevent 82"); time.sleep(3); shell(f"am start -n {APP}/.Main"); time.sleep(3)
state = json.loads(page("SnowStakeApp.kept()"))["sets"]
check("all of it is there", all("at" in state.get(f"map-{k}-ut", {}) for k in ("roads", "terrain")), str({k: v for k, v in state.items() if k.endswith("-ut")}))
page("SnowStakeApp.dropMap('map-roads-ut');SnowStakeApp.dropMap('map-terrain-ut')"); time.sleep(3)
shell("cmd connectivity airplane-mode enable; svc wifi disable; svc data disable"); time.sleep(4)
shell(f"am force-stop {APP}"); shell(f"am start -W -n {APP}/.Main"); time.sleep(15); look("offline")
check("opens without a connection", page("document.querySelectorAll('#compare tbody tr').length") > 5)
got = page("""(async()=>{const start=localStorage.getItem('try-start'),file=localStorage.getItem('try-file'),ask=u=>fetch(u).then(async r=>[r.status,(await r.arrayBuffer()).byteLength],()=>'fails');
  return {right:await ask(file+'?v='+encodeURIComponent(start)),old:await ask(file+'?v=2020'),absent:await ask('../values/depth/7/7/7.bin'),state:JSON.parse(SnowStakeApp.kept()).online}})()""")
check("a kept file opens without a connection", isinstance(got, dict) and got["state"] is False and got["right"][0] == 200 and got["right"][1] > 1000, str(got))
check("a file of another forecast does not", isinstance(got, dict) and got["old"] == "fails" and got["absent"] == "fails")
got = page("""(async()=>{const work=`onmessage=async e=>postMessage(await Promise.all(e.data.map(u=>fetch(u).then(async r=>[r.status,(await r.arrayBuffer()).byteLength],()=>'fails'))))`;
  const w=new Worker(URL.createObjectURL(new Blob([work]))),urls=[localStorage.getItem('try-road'),localStorage.getItem('try-height'),'https://tiles.openfreemap.org/planet','https://tiles.openfreemap.org/fonts/Noto Sans Bold/0-255.pbf','https://cdn.jsdelivr.net/npm/maplibre-contour@0.2.0/dist/index.min.js','https://tiles.openfreemap.org/planet/another/14/1/1.pbf'];
  const inWorker=await new Promise((done,fail)=>{w.onmessage=e=>done(e.data);w.onerror=()=>fail(Error('worker'));w.postMessage(urls)});
  const inPage=await Promise.all(urls.map(u=>fetch(u).then(async r=>[r.status,(await r.arrayBuffer()).byteLength],()=>'fails')));return {inWorker,inPage}})()""")
for where in ("inWorker", "inPage"):
    g = got.get(where) if isinstance(got, dict) else None
    check(f"the base map opens without a connection ({where})", bool(g) and all(v != "fails" and v[0] == 200 and v[1] > 50 for v in g[:5]) and g[5] != "fails" and g[5][0] == 504, str(got))
shell("cmd connectivity airplane-mode disable; svc wifi enable; svc data enable"); time.sleep(15)
page("""SnowStakeApp.keep('{"sets":[]}')"""); time.sleep(3)
check("the base map stays when the forecasts go", sorted(json.loads(page("SnowStakeApp.kept()"))["sets"]) == sorted(maps))
page("SnowStakeApp.dropMap('map-')"); time.sleep(4)
check("offline data can be deleted", json.loads(page("SnowStakeApp.kept()"))["sets"] == {} and shell(f"run-as {APP} ls no_backup/keep").split() == ["asked.json", "plan.json"] and shell(f"run-as {APP} cat no_backup/keep/asked.json").strip() == "[]", shell(f"run-as {APP} ls no_backup/keep") + shell(f"run-as {APP} cat no_backup/keep/asked.json"))   # nothing is asked for any more
# The widget. The live page may be older than the app, so the lists are handed over here
shell(f"am start -n {APP}/.Main"); time.sleep(4)
some = page("areas.filter(a=>['Crystal Mountain Resort','Stevens Pass','The Summit at Snoqualmie','Mt. Baker','Alta','Snowbird'].some(n=>a.name.includes(n))).slice(0,6).map(a=>[a.id,a.name])")
page("SnowStakeApp.lists(JSON.stringify({cm:false,lists:[{key:'',name:'My list',places:%s},{key:'abc123',name:'Second',places:%s}]}))" % (json.dumps(some), json.dumps(some[:2])))
def screen(): shell("uiautomator dump /sdcard/u.xml"); return shell("cat /sdcard/u.xml")
def texts(): return [t.replace("&#10;", " ").replace("&quot;", '"').replace("&lt;", "<") for t in (a or b for a, b in re.findall(r""" text=(?:"([^"]+)"|'([^']+)')""", screen()))]
check("the home screen can be asked for a widget", page("SnowStakeApp.tryWidget()") is True); time.sleep(6); look("widget-offer")
tap(next(t for t in texts() if re.match(r"add (to home|automatically)", t, re.I))); time.sleep(5)
ids = re.findall(r"id=(\d+)", (re.search(r"Widgets:(.*?)\n\s*\nHosts", shell("dumpsys appwidget"), re.S) or [""])[0]) or re.findall(r"\[\d+\] id=(\d+)", shell("dumpsys appwidget"))
check("a widget is there", bool(ids), str(ids))
shell(f"am start -n {APP}/.WidgetSetup -a android.appwidget.action.APPWIDGET_CONFIGURE --ei appWidgetId {ids[-1]}"); time.sleep(4); look("widget-setup")
check("its window lists the places", all(n in texts() for _, n in some[:2]), str(texts()))
tap(some[0][1]); tap(some[1][1]); tap("Middle"); look("widget-chosen"); tap("Save"); time.sleep(12)
shell("input keyevent 3"); time.sleep(4); look("widget-wide"); got = texts()
check("the widget shows both places and four amounts", all(n in got for _, n in some[:2]) and all(h in got for h in ("Last 24 h", "Next 24 h", "Next 72 h", "Next 7 days", "Middle")) and sum(bool(re.fullmatch(r'<?\d+"', t)) for t in got) >= 8, str(got))
def bounds(text): return list(map(int, re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(text), screen()).groups()))
a = bounds("My list"); b = bounds(some[1][1]); root = re.search(r'android:id/background"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen()); l, t, r, d = map(int, root.groups())
for go in range(3):   # the first touch only closes the tip about the settings
    shell(f"input swipe {(l+r)//2} {(t+d)//2} {(l+r)//2} {(t+d)//2} 1200"); time.sleep(2); look("widget-frame")
    shell(f"input swipe {r} {(t+d)//2} {l + (r-l)*45//100} {(t+d)//2} 1500"); time.sleep(2)
    shell(f"input tap {(l+r)//2} {size[1]*62//100}"); time.sleep(5); got = texts()
    if "72 h" in got: break
look("widget-narrow")
check("narrower, it keeps only 72 hours", "72 h" in got and not any(t.startswith(("Last", "Next")) for t in got) and some[0][1] in got, str(got))
shell("cmd uimode night yes"); time.sleep(5); look("widget-night"); shell("cmd uimode night no"); time.sleep(3)
tap(some[1][1]); time.sleep(6); look("widget-tapped")
check("a tap opens the app", APP in front(), front())
if page("!!globalThis.fromWidget"): check("at the place that was tapped", page("chosen") == some[1][0], str(page("chosen")))
else: to = page("SnowStakeApp.going()"); check("it says which place was tapped", bool(to) and json.loads(to) == {"list": "", "place": some[1][0]}, str(to))
shell("input keyevent 3"); time.sleep(2); look("home")
print("problems:", bad); sys.exit(bool(bad))
