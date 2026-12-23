"""Snow depth now, from automatic mountain gauges near the ski areas (USDA NRCS, mostly SNOTEL).

Also run every hour on its own for the gauges near the ski areas: python gauges.py <out.json> [earlier ones, addresses or files]
The other gauges keep their readings from those, so that the page has every gauge."""
import json
import math
import os
import statistics
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import quote

API = "https://wcc.sc.egov.usda.gov/awdbRestApi/services/v1/"
MILES = 15
deadline = None   # time.time() after which nothing more is asked for
AGENT = "snowstake (github.com/snowstake/snowstake.github.io)"
MARGIN = 1000   # ft a gauge may sit below the base or above the top
FEET = 3.28084


def _get(path, tries=4):
    """Needs nothing outside Python itself, so that the hourly job installs nothing. The service often takes 20 seconds or more"""
    url = API + quote(path, safe="?=&:,*")
    for attempt in range(tries):
        if deadline and time.time() > deadline:
            raise OSError(f"out of time for {url}")
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": AGENT}), timeout=90) as r:
                return json.loads(r.read())
        except urllib.error.HTTPError as e:
            if e.code in (403, 404):
                raise LookupError(f"not available: {url}") from e
            if attempt == tries - 1:
                raise
        except (OSError, ValueError) as e:   # also a reply cut off halfway
            if attempt == tries - 1:
                raise OSError(f"could not read {url}: {e!r}") from e
        time.sleep(2 ** attempt)


def stations():
    return _get("stations?stationTriplets=*:*:SNTL,*:*:SNTLT,*:*:MSNT&elements=SNWD&activeOnly=true")


def miles(place, gauge):
    x = math.radians(gauge["lon"] - place["lon"]) * math.cos(math.radians(place["lat"]))
    return 3959 * math.hypot(x, math.radians(gauge["lat"] - place["lat"]))


def latest(values, offset, now):
    """(inches, time) from hourly readings: the middle of the last six, as single readings can jump."""
    good = [(datetime.strptime(v["date"], "%Y-%m-%d %H:%M").replace(tzinfo=timezone(timedelta(hours=offset))), v["value"])
            for v in values if v.get("value") is not None and 0 <= v["value"] <= 400]
    good = sorted(g for g in good if now - timedelta(hours=48) <= g[0] <= now + timedelta(hours=1))[-6:]
    if len(good) < 3:
        return None
    return round(statistics.median(v for _, v in good)), good[-1][0].isoformat()


def readings(wanted, now):
    """{triplet: (inches, time)}"""
    ids, offset = sorted(wanted), {t: s.get("dataTimeZone") or -8 for t, s in wanted.items()}
    begin, end = ((now + timedelta(hours=h)).strftime("%Y-%m-%d %H:00") for h in (-60, 1))

    def one(batch):
        try:
            return _get(f"data?stationTriplets={','.join(batch)}&elements=SNWD&duration=HOURLY&beginDate={begin}&endDate={end}")
        except (OSError, LookupError) as e:   # go on with the other gauges
            print(f"::warning::{len(batch)} snow gauges could not be read: {e!r}")
            return []
    out = {}
    with ThreadPoolExecutor(3) as pool:
        for part in pool.map(one, [ids[i:i + 40] for i in range(0, len(ids), 40)]):
            for s in part:
                for d in s["data"]:
                    got = latest(d["values"], offset[s["stationTriplet"]], now)
                    if got and d["stationElement"]["storedUnitCode"] == "in":
                        out.setdefault(s["stationTriplet"], got)
    return out


def current(now, places=None):
    """Every gauge with a recent reading, or with places only those that near() can choose for one of them"""
    found = {s["stationTriplet"]: s for s in stations()}
    if places is not None:
        spot = lambda s: {"lat": s["latitude"], "lon": s["longitude"], "ft": s["elevation"]}
        found = {t: s for t, s in found.items() if any(near(p, [spot(s)]) for p in places)}
    got = readings(found, now)
    if found and not got:
        raise RuntimeError("no gauge could be read")
    return [{"name": found[t]["name"], "lat": found[t]["latitude"], "lon": found[t]["longitude"], "ft": round(found[t]["elevation"]),
             "inches": inches, "time": time, "net": found[t].get("networkCode") or ""} for t, (inches, time) in got.items()]


def near(place, found):
    """Up to two gauges close to the place and near its range of heights, nearest first. ski.html does the same."""
    low, high = place["base"] * FEET - MARGIN, place["top"] * FEET + MARGIN
    got = [g | {"miles": round(miles(place, g), 1)} for g in found if low <= g["ft"] <= high and miles(place, g) <= MILES]
    return sorted(got, key=lambda g: g["miles"])[:2]


def last(source):
    """The readings saved last time, or None"""
    try:
        text = urllib.request.urlopen(source, timeout=30).read() if source.startswith("http") else Path(source).read_bytes()
        got = json.loads(text)
        return got if isinstance(got, list) and got else None
    except Exception as e:
        print(f"No earlier readings: {e!r}")
        return None


def keep(found, before, now):
    """The new readings, and the last ones of gauges that could not be read now, while under two days old"""
    key = lambda g: (g.get("name"), g.get("lat"), g.get("lon"))
    def at(g):
        try:
            return datetime.fromisoformat(g["time"])
        except (KeyError, TypeError, ValueError):
            return None
    new, old = {key(g) for g in found}, {}
    for g in before or []:   # the newest of each
        if key(g) not in new and at(g) and now - at(g) < timedelta(hours=48) and (key(g) not in old or at(g) > at(old[key(g)])):
            old[key(g)] = g
    return found + list(old.values())


def earlier():
    """The last readings published, from the hourly job and the last forecast; none outside GitHub's builds"""
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    if "/" not in repo:
        return []
    return [g for source in (f"https://raw.githubusercontent.com/{repo}/status/gauges.json", f"https://{repo.split('/')[1]}/ski/data/gauges.json")
            for g in last(source) or []]


if __name__ == "__main__":
    deadline = time.time() + 300   # so that it never holds up the open terrain
    now = datetime.now(timezone.utc)
    try:
        found = current(now, json.loads(Path(__file__).with_name("resorts.json").read_text("utf8")))
    except Exception as e:   # the page then shows the last readings, each with its time
        print(f"::warning::Snow depth now is missing from this update: {e!r}")
        found = []
    found = keep(found, [g for source in sys.argv[2:] for g in last(source) or []], now)
    if found:
        Path(sys.argv[1]).write_text(json.dumps(found), encoding="utf8")
        print(f"{len(found)} snow gauges")
