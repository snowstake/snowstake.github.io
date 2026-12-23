"""Snow depth at the stations that gauges.py does not have, for the map: python stations.py <out.json> <gauges.json> [earlier output, addresses or files]

One file of the National Weather Service's snow analysis (NOHRSC) has the reports of most networks: California's sensors, avalanche centers, ski areas, and
observers of the Weather Service and CoCoRaHS. British Columbia publishes its automatic stations itself, every hour. Nobody checks these readings, so
those far above everything around them, or far from the snow depth map, are left out. Each station: [name, lat, lon, ft, inches, time in seconds, source, network where it is known]"""
import csv
import gzip
import io
import json
import math
import re
import sys
import urllib.error
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path

import gauges

NWS = "https://www.nohrsc.noaa.gov/nsa/discussions_text/National/snowdepth/{0:%Y%m}/snowdepth_{0:%Y%m%d%H}_e.txt"
BC = "https://www.env.gov.bc.ca/wsd/data_searches/snow/asws/data/SD.csv"
BC_PLACES = ("https://openmaps.gov.bc.ca/geo/pub/WHSE_WATER_MANAGEMENT.SSL_SNOW_ASWS_STNS_SP/ows?service=WFS&version=2.0.0&request=GetFeature"
             "&typeName=WHSE_WATER_MANAGEMENT.SSL_SNOW_ASWS_STNS_SP&outputFormat=json&srsName=EPSG:4326")
# In the Weather Service's file: California's sensors by their number there, of the list of its Department of Water Resources (CDEC, sensor 18, December 2026; without the USDA's)
CALIFORNIA = set("""POSC1 HRKC1 BLCC1 FOIC1 TMRC1 KSPC1 CVMC1 STMC1 SILC1 HRSC1 GNLC1 SLMC1 DDMC1 SFTC1 TIOC1 CRLC1 CXSC1 RELC1 WWRC1 BCBC1 SRAC1 TUMC1 CHMC1 GRMC1 TLUC1
SDFC1 CWDC1 HNTC1 BLSC1 GVYC1 MAMC1 SHMC1 RCKC1 ERYC1 KIBC1 HIGC1 MDBC1 SLTC1 HYSC1""".split())
SITE, SIDE = "https://snowstake.github.io/", 258   # our snow depth map as numbers: tiles.write_values
OLD, SAME = timedelta(hours=48), .7   # miles within which two are one station


def fetch(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": gauges.AGENT}), timeout=60) as r:
        return r.read().decode("utf-8", "replace")


def tidy(name):
    name = re.sub(r"\s+", " ", name).strip()
    return name if re.search("[a-z]", name) else re.sub(r"(^|[\s/(.-])([a-z])", lambda m: m[1] + m[2].upper(), re.sub(r", ?[A-Z]{2}$", "", name).lower())


def network(key, name):
    """Whose station it is, by its number in the Weather Service's file: "" where that does not tell"""
    if "SNOTEL" in name.upper():
        return "SNTL"
    if re.fullmatch(r"[A-Z]{2,3}-[A-Z]{2,3}-\d+", key):
        return "cocorahs"
    if key.removesuffix("_MADIS") in CALIFORNIA:
        return "cdec"
    if re.fullmatch(r"\w*[A-Z]\w*_MADIS", key):
        return "madis"
    return "airport" if re.fullmatch("[KP][A-Z]{3}", key) else ""


def weather_service(text):
    """{id: station}"""
    out = {}
    if not text.startswith("!"):
        raise ValueError("not a list of reports")
    for line in text.splitlines()[2:]:
        c = line.split("|")
        try:
            ft, unit = c[4].split()
            if c[5] != "snowdepth" or c[8] != "in" or unit != "feet":
                continue
            at = datetime.strptime(c[6], "%Y-%m-%d %H").replace(tzinfo=timezone.utc)
            out[c[0]] = [tidy(c[1]), round(float(c[2]), 4), round(float(c[3]), 4), round(float(ft)), round(float(c[7])), int(at.timestamp()), "nws", *filter(None, [network(c[0], c[1])])]
        except (IndexError, ValueError):   # a cut off or odd line
            continue
    return out


def british_columbia(table, places):
    rows, where, out = list(csv.reader(io.StringIO(table))), {f["properties"]["LOCATION_ID"]: f["properties"] for f in json.loads(places)["features"]}, []
    for i, name in enumerate(rows[0]):
        p = where.get(name.split(" ")[0])
        if not i or not p or p["ELEVATION"] is None:
            continue
        got = [(r[0], float(r[i])) for r in rows[1:][-24:] if len(r) > i and r[i]]
        if got:
            at = datetime.strptime(got[-1][0], "%Y-%m-%d %H:%M").replace(tzinfo=timezone.utc)
            middle = sorted(v for _, v in got[-6:])[len(got[-6:]) // 2]   # single readings can jump
            out.append([tidy(p["LOCATION_NAME"]), round(p["LATITUDE"], 4), round(p["LONGITUDE"], 4), round(p["ELEVATION"] * gauges.FEET), max(0, round(middle / 2.54)), int(at.timestamp()), "bc"])
    return out


def apart(a, b):
    return 69.1 * math.hypot((a[2] - b[2]) * math.cos(math.radians(a[1])), a[1] - b[1])


class Around:
    """The stations by square of one degree"""
    def __init__(self, found):
        self.squares = defaultdict(list)
        for s in found:
            self.add(s)

    def add(self, s):
        self.squares[math.floor(s[1]), math.floor(s[2])].append(s)

    def near(self, s, far):
        y, x = math.floor(s[1]), math.floor(s[2])
        return sorted(((d, o) for a in (-1, 0, 1) for b in (-1, 0, 1) for o in self.squares.get((y + a, x + b), []) if o is not s and (d := apart(s, o)) < far), key=lambda g: g[0])


def unpack(raw):
    """The numbers of one square of the map, in hundredths of an inch: the other way around from tiles.corners and tiles.pack"""
    b, n = gzip.decompress(raw), SIDE * SIDE
    if len(b) != 2 * n:
        raise ValueError("not a square of the map")
    v = [b[i] | b[n + i] << 8 for i in range(n)]
    for i in range(n):
        if i % SIDE:
            v[i] = (v[i] + v[i - 1]) & 65535
    for i in range(SIDE, n):
        v[i] = (v[i] + v[i - SIDE]) & 65535
    return v


def pixel(s):
    """Column and row in the whole world at zoom 7"""
    y = math.radians(s[1])
    return int((s[2] + 180) / 360 * 32768), int((1 - math.log(math.tan(y) + 1 / math.cos(y)) / math.pi) / 2 * 32768)


def depth_map(found, now, get=None):
    """A function that gives the least and the most inches of the daily snow depth map (SNODAS) within about a mile of a station, or None where it does not tell"""
    def read(url):
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": gauges.AGENT}), timeout=30) as r:
            return r.read()
    get = get or read
    at = json.loads(get(SITE + "info.json")).get("depth")
    if not at or now - datetime.fromisoformat(at) > timedelta(days=3):
        raise ValueError(f"the map is from {at}")
    get(SITE + "values/depth/ok")   # with this, a missing square means no snow

    def square(k):
        try:
            return k, unpack(get(f"{SITE}values/depth/{k[0]}/{k[1]}.bin"))
        except urllib.error.HTTPError as e:
            return k, [0] * SIDE * SIDE if e.code == 404 else None
        except (OSError, ValueError, EOFError):
            return k, None
    covered = lambda s: 24.1 <= s[1] <= 53.96 and -126.2 <= s[2] <= -62.3
    with ThreadPoolExecutor(8) as pool:
        squares = dict(pool.map(square, {(x // 256, y // 256) for x, y in (pixel(s) for s in found if covered(s))}))

    def around(s):
        x, y = pixel(s)
        v = squares.get((x // 256, y // 256)) if covered(s) else None
        near = v and [v[(y % 256 + 1 + j) * SIDE + x % 256 + 1 + i] / 100 for j in (-1, 0, 1) for i in (-1, 0, 1)]
        return (min(near), max(near)) if near else None
    return around


def likely(s, around, mapped=lambda s: None):
    """Not far above the deepest of the closest stations that are as high or higher, nor of the second deepest, as two broken ones can be near each other. With fewer than two of them, only what can hardly be"""
    if not 0 <= s[4] <= 400:
        return False
    near = mapped(s)
    if near:   # a day old, and an estimate itself: of 871 stations of the USDA in December 2026, none was outside these margins
        if not .25 * near[0] - 6 <= s[4] <= 2 * near[1] + 24:
            return False
        if s[4] <= 1.25 * near[1] + 6:   # deeper than its neighbors, but so is the map there
            return True
    if s[4] < 24:
        return True
    there = sorted((o[4] for _, o in [g for g in around.near(s, 50) if g[1][3] > s[3] - 1000][:8]), reverse=True)
    if len(there) < 2:
        return s[4] <= 150
    return s[4] <= 1.5 * there[0] + 12 and (len(there) < 4 or s[4] <= 2 * there[1] + 12)


def merged(found, known, now, mapped=lambda s: None):
    """The recent and likely ones, each once, without those of gauges.py. found: lists, the preferred first"""
    least, seen, out = (now - OLD).timestamp(), Around([[g["name"], g["lat"], g["lon"], g["ft"], g["inches"], 0, ""] for g in known]), []
    for s in (s for part in found for s in part):
        if s[5] >= least and s[5] <= now.timestamp() + 7200 and not seen.near(s, SAME):
            seen.add(s)
            out.append(s)
    return [s for s in out if likely(s, seen, mapped)]


def collect(now):
    last = now.replace(minute=0, second=0, microsecond=0) - timedelta(hours=now.hour % 6)
    with ThreadPoolExecutor(4) as pool:
        us = [pool.submit(fetch, NWS.format(last - timedelta(hours=6 * k))) for k in range(3)]   # the latest often still lacks some
        ca = [pool.submit(fetch, u) for u in (BC, BC_PLACES)]
    reports, west = {}, []
    for f in reversed(us):
        try:
            reports |= weather_service(f.result())
        except Exception as e:
            print(f"One file of the Weather Service could not be read: {e!r}")
    try:
        west = british_columbia(*(f.result() for f in ca))
    except Exception as e:
        print(f"::warning::British Columbia's snow stations could not be read: {e!r}")
    return [west, list(reports.values())]


if __name__ == "__main__":
    now = datetime.now(timezone.utc)
    try:   # the map then keeps the last ones, each with its time
        before = [s for source in sys.argv[3:] for s in gauges.last(source) or []]
        parts, mapped = [*collect(now), before], lambda s: None
        try:
            mapped = depth_map([s for part in parts for s in part], now)
        except Exception as e:   # then only the stations are compared with each other
            print(f"The snow depth map could not be read: {e!r}")
        found = merged(parts, gauges.last(sys.argv[2]) or [], now, mapped)
        if found:
            Path(sys.argv[1]).write_text(json.dumps(found, separators=(",", ":"), ensure_ascii=False), encoding="utf8")
            print(f"{len(found)} more snow stations")
    except Exception as e:
        print(f"::warning::The other snow stations are missing from this update: {e!r}")
