from datetime import datetime, timezone
import json
import os
import shutil
import subprocess

import pytest

import stations

NOW = datetime(2026, 12, 22, 20, tzinfo=timezone.utc)
T = int(NOW.timestamp())
HEAD = "! THESE DATA ARE UNOFFICIAL AND PROVISIONAL\nStation_Id|Name|Latitude|Longitude|Elevation|Physical_Element|DateTime_Report(UTC)|Amount|Units|Zip_Code|\n"


def site(name, lat, ft, inches, at=T):
    return [name, lat, -120, ft, inches, at, "nws"]


def test_reads_the_weather_services_list():
    got = stations.weather_service(HEAD + "ALP44_MADIS|ALPENTAL MID-MOUNTAIN|47.43410|-121.43490|4360 feet|snowdepth|2026-12-22 18|83.499|in|98045|\nX|CUT OFF|47.1|-12\nY|BAD|x|-121|10 feet|snowdepth|2026-12-22 18|1|in||\n")
    assert got == {"ALP44_MADIS": ["Alpental Mid-Mountain", 47.4341, -121.4349, 4360, 83, T - 7200, "nws", "madis"]}


def test_whose_station():
    known = {"SNTL": ("CHOI1", "CHOCOLATE GULCH SNOTEL"), "cocorahs": ("CO-BO-220", "BOULDER 4.7 ENE, CO"), "cdec": ("POSC1", "POISON RIDGE"), "madis": ("C3BKR_MADIS", "UC BAKER"), "airport": ("KSEA", "SEATTLE")}
    assert all(stations.network(*of) == net for net, of in known.items()) and stations.network("CAN-BC-111", "") == "cocorahs"
    assert [stations.network(k, "x") for k in ("CLN", "RICM4", "84602_MADIS")] == ["", "", ""]   # not told by the number



def test_reads_british_columbia_in_inches_without_a_jump():
    places = json.dumps({"features": [{"properties": {"LOCATION_ID": "1A01P", "LOCATION_NAME": "Yellowhead Lake", "LATITUDE": 52.9, "LONGITUDE": -118.5, "ELEVATION": 1860}}]})
    table = "DATE(UTC),1A01P Yellowhead Lake,9Z99P Unknown\n2026-12-22 17:00,100,1\n2026-12-22 18:00,900,1\n2026-12-22 19:00,102,1\n2026-12-22 20:00,,1\n"
    assert stations.british_columbia(table, places) == [["Yellowhead Lake", 52.9, -118.5, 6102, 40, T - 3600, "bc"]]


def test_leaves_out_doubles_old_and_unlikely_readings():
    known = [{"name": "a SNOTEL", "lat": 47, "lon": -120, "ft": 5000, "inches": 40}]
    found = [[site("better", 47.1, 5000, 30)], [site("same as better", 47.101, 5000, 31), site("same as the SNOTEL", 47.001, 5000, 38), site("old", 47.2, 5000, 30, T - 49 * 3600), site("broken", 47.15, 1200, 121), site("valley", 47.3, 1200, 3)]]
    assert [s[0] for s in stations.merged(found, known, NOW)] == ["better", "valley"]


def test_a_lone_station_may_be_deep():
    assert [s[0] for s in stations.merged([[site("lone", 60, 4000, 90), site("too deep", 65, 4000, 160)]], [], NOW)] == ["lone"]


def test_two_broken_stations_do_not_support_each_other():
    others = [site(n, 47 + k / 10, 5000, 20 + k) for k, n in enumerate("abcd", 1)]
    around = stations.Around([*others, site("broken", 47.6, 5000, 175)])
    assert not stations.likely(site("s", 47, 5000, 208), around) and stations.likely(site("s", 47, 5000, 50), around)


def test_compared_with_the_snow_depth_map():
    alone, other = stations.Around([]), stations.Around([site(n, 47 + k / 10, 5000, 5) for k, n in enumerate("abcd", 1)])
    fits = lambda inches, near, around=alone: stations.likely(site("s", 47, 5000, inches), around, lambda s: near)
    assert not fits(62, (0, 0)) and fits(23, (0, 0)) and not fits(0, (40, 60)) and fits(5, (40, 60))
    assert fits(73, (72, 84), other) and not fits(73, None, other)   # the map also has it deep there
    assert fits(140, None)   # not covered


def test_reads_the_squares_of_the_snow_depth_map():
    import tiles
    import numpy as np
    v = np.zeros((258, 258)); x, y = stations.pixel(site("s", 47, 0, 0)); v[y % 256 + 1, x % 256 + 1] = 5025; v[y % 256, x % 256 + 1] = 65535
    asked, square = [], tiles.pack(tiles.corners(v))
    def get(url):
        asked.append(url)
        if url.endswith("info.json"):
            return json.dumps({"depth": "2026-12-22T06:00:00+00:00"}).encode()
        if url.endswith("ok") or f"/{x // 256}/{y // 256}.bin" in url:
            return square
        raise stations.urllib.error.HTTPError(url, 404, "", {}, None)
    now = datetime(2026, 12, 22, 20, tzinfo=timezone.utc)
    near = stations.depth_map([site("s", 47, 0, 0), site("bare", 30, 0, 0), site("far north", 60, 0, 0)], now, get)
    assert stations.unpack(square) == v.astype(int).ravel().tolist()
    assert near(site("s", 47, 0, 0)) == (0, 655.35) and near(site("bare", 30, 0, 0)) == (0, 0) and near(site("n", 60, 0, 0)) is None
    with pytest.raises(ValueError):
        stations.depth_map([], now.replace(day=26), get)


@pytest.mark.skipif(not shutil.which("node") and not os.environ.get("CI"), reason="needs Node; runs on GitHub")
def test_the_week_at_a_station_is_read_without_faults():
    code = """(0,eval)(require("fs").readFileSync("point.js","utf8"));const W=stationWeek,values=[20,21,90,21,null,22].map((value,i)=>({date:`2026-12-22 0${i}:00`,value}));
    const list=[{stationTriplet:"1",latitude:40,longitude:-110},{stationTriplet:"2",latitude:45,longitude:-110,dataTimeZone:-9}],w=W.read([{data:[{stationElement:{elementCode:"SNWD"},values}]}],-8),H=36e5,line=[[0,10],[H*12,14],[H*24,17]];
    console.log(JSON.stringify([W.site(list,{lat:45,lon:-110.01}),W.site([],{lat:1,lon:1}),w.depth.map(p=>p[1]),new Date(w.depth[0][0]).toISOString(),w.water,W.read([],-8).depth,W.change(line,24),W.change(line,162),W.change([],24)]))"""
    got = json.loads(subprocess.run(["node", "-e", code], capture_output=True, text=True, check=True).stdout)
    assert got == [{"id": "2", "zone": -9}, None, [20, 21, 21, 22], "2026-12-22T08:00:00.000Z", None, [], 7, None, None]
