from datetime import datetime, timedelta, timezone
import io
import json
import runpy
import sys
import time
import urllib.request

import pytest

import gauges

NOW = datetime(2026, 12, 18, 20, tzinfo=timezone.utc)   # noon at UTC-8
PLACE = {"id": "a", "lat": 39, "lon": -120, "base": 2000, "top": 2500}

def hours(*values):
    return [{"date": f"2026-12-18 {6 + i:02d}:00", "value": v} for i, v in enumerate(values)]

def test_latest_ignores_a_jump_and_gaps():
    depth, time = gauges.latest(hours(40, 41, None, 250, 41, 42, 41), -8, NOW)
    assert depth == 41 and time == "2026-12-18T12:00:00-08:00"

def test_old_or_sparse_readings_are_not_used():
    assert gauges.latest(hours(40, 41), -8, NOW) is None
    assert gauges.latest([{"date": f"2026-12-10 {h:02d}:00", "value": 9} for h in range(8)], -8, NOW) is None

def test_only_gauges_at_a_useful_height_and_distance():
    gauge = lambda name, lat, ft: {"name": name, "lat": lat, "lon": -120, "ft": ft, "inches": 30, "time": "x"}
    found = [gauge("far", 39.5, 7000), gauge("valley", 39.01, 4000), gauge("second", 39.1, 8000), gauge("first", 39.02, 7000), gauge("third", 39.12, 7000)]
    got = gauges.near(PLACE, found)
    assert [g["name"] for g in got] == ["first", "second"] and got[0]["miles"] == 1.4
    assert gauges.near(PLACE | {"lat": 45}, found) == []

def test_current_skips_silent_gauges(monkeypatch):
    station = lambda t, state: {"stationTriplet": t, "name": t, "latitude": 39, "longitude": -120, "elevation": 7000.4, "stateCode": state}
    monkeypatch.setattr(gauges, "stations", lambda: [station("a", "CA"), station("b", "AK"), station("c", "CO")])
    monkeypatch.setattr(gauges, "readings", lambda wanted, now: {t: (30, "x") for t in wanted if t != "c"})
    assert gauges.current(NOW) == [{"name": t, "lat": 39, "lon": -120, "ft": 7000, "inches": 30, "time": "x", "net": ""} for t in "ab"]

def test_one_failed_batch_does_not_lose_the_others(monkeypatch):
    def get(path):
        if "s0," in path:
            raise OSError("500")
        return [{"stationTriplet": "s60", "data": [{"stationElement": {"storedUnitCode": "in"}, "values": hours(5, 5, 5)}]}]
    monkeypatch.setattr(gauges, "_get", get)
    assert gauges.readings({f"s{i}": {"dataTimeZone": -8} for i in range(80)}, NOW)["s60"][0] == 5


def run_alone(tmp_path, monkeypatch, *args):
    monkeypatch.setattr(sys, "argv", ["gauges.py", str(tmp_path / "out.json"), *args])
    runpy.run_path("gauges.py", run_name="__main__")
    out = tmp_path / "out.json"
    return json.loads(out.read_text("utf8")) if out.exists() else None


def recent(*values):   # hourly readings up to an hour ago, at UTC-7
    at = datetime.now(timezone(timedelta(hours=-7))).replace(minute=0, second=0, microsecond=0)
    return [{"date": (at - timedelta(hours=len(values) - i)).strftime("%Y-%m-%d %H:%M"), "value": v} for i, v in enumerate(values)]


def test_hourly_run_writes_the_gauges(tmp_path, monkeypatch):
    monkeypatch.setattr(urllib.request, "urlopen", lambda r, timeout: io.BytesIO(json.dumps(
        [{"stationTriplet": "a:CO:SNTL", "name": "a", "latitude": 39.6, "longitude": -106.36, "elevation": 10000.4, "dataTimeZone": -7}]
        if "stations?" in r.full_url else
        [{"stationTriplet": "a:CO:SNTL", "data": [{"stationElement": {"storedUnitCode": "in"}, "values": recent(30, 31, 31)}]}]).encode()))
    got = run_alone(tmp_path, monkeypatch)
    assert [(g["name"], g["ft"], g["inches"]) for g in got] == [("a", 10000, 31)]


def test_hourly_run_keeps_the_last_readings_when_the_service_fails(tmp_path, monkeypatch, capsys):
    def down(r, timeout):
        raise OSError("timed out")
    monkeypatch.setattr(urllib.request, "urlopen", down)
    monkeypatch.setattr(time, "sleep", lambda s: None)
    before = tmp_path / "before.json"
    old = {"name": "old", "lat": 39, "lon": -106, "inches": 20, "time": datetime.now(timezone.utc).isoformat()}
    before.write_text(json.dumps([old, old | {"name": "stale", "time": "2026-01-01T00:00:00-07:00"}]), "utf8")
    assert run_alone(tmp_path, monkeypatch, str(before)) == [old]
    assert "::warning::Snow depth now is missing" in capsys.readouterr().out
    assert run_alone(tmp_path / "x", monkeypatch, str(tmp_path / "none.json")) is None   # nothing at all: no file, so the page uses the forecast's


def test_a_slow_reply_is_asked_for_again(monkeypatch):
    calls = []
    def flaky(r, timeout):
        calls.append(timeout)
        if len(calls) < 3:
            raise TimeoutError("The read operation timed out")
        return io.BytesIO(b"[1]")
    monkeypatch.setattr(urllib.request, "urlopen", flaky)
    monkeypatch.setattr(time, "sleep", lambda s: None)
    assert gauges._get("stations") == [1] and calls == [90, 90, 90]


def test_gauges_not_read_now_keep_their_last_reading():
    g = lambda name, inches, time: {"name": name, "lat": 39, "lon": -106, "inches": inches, "time": time}
    now = datetime(2026, 12, 20, 12, tzinfo=timezone.utc)
    got = gauges.keep([g("a", 31, "2026-12-20T04:00:00-07:00")], [g("a", 30, "2026-12-20T03:00:00-07:00"), g("b", 12, "2026-12-19T20:00:00-07:00"),
                                                                g("c", 5, "2026-12-17T20:00:00-07:00"), {"broken": 1}], now)
    assert [(x["name"], x["inches"]) for x in got] == [("a", 31), ("b", 12)]


def test_nothing_more_is_asked_for_after_the_deadline(monkeypatch):
    monkeypatch.setattr(urllib.request, "urlopen", lambda r, timeout: pytest.fail("asked"))
    monkeypatch.setattr(gauges, "deadline", time.time() - 1)
    with pytest.raises(OSError, match="out of time"):
        gauges._get("stations")


def test_hourly_reads_only_gauges_a_ski_area_can_use(monkeypatch):
    station = lambda t, lat, ft: {"stationTriplet": t, "name": t, "latitude": lat, "longitude": -120, "elevation": ft}
    monkeypatch.setattr(gauges, "stations", lambda: [station("near", 39.02, 7000), station("far", 41, 7000), station("low", 39.01, 3000)])
    asked = []
    monkeypatch.setattr(gauges, "readings", lambda wanted, now: asked.extend(wanted) or {t: (30, "x") for t in wanted})
    assert [g["name"] for g in gauges.current(NOW, [PLACE])] == ["near"] and asked == ["near"]


def test_the_newest_earlier_reading_is_kept():
    g = lambda inches, time: {"name": "b", "lat": 39, "lon": -106, "inches": inches, "time": time}
    now = datetime(2026, 12, 20, 12, tzinfo=timezone.utc)
    assert gauges.keep([], [g(10, "2026-12-20T01:00:00-07:00"), g(12, "2026-12-20T03:00:00-07:00"), g(11, "2026-12-20T02:00:00-07:00")], now) == [g(12, "2026-12-20T03:00:00-07:00")]



def test_earlier_readings_come_from_the_hourly_job_and_the_last_forecast(monkeypatch):
    asked = []
    monkeypatch.setattr(gauges, "last", lambda source: asked.append(source) or [{"name": source}])
    monkeypatch.delenv("GITHUB_REPOSITORY", raising=False)
    assert gauges.earlier() == [] and asked == []
    monkeypatch.setenv("GITHUB_REPOSITORY", "snowstake/snowstake.github.io")
    assert len(gauges.earlier()) == 2
    assert asked == ["https://raw.githubusercontent.com/snowstake/snowstake.github.io/status/gauges.json", "https://snowstake.github.io/ski/data/gauges.json"]
