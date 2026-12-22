from datetime import datetime, timezone
import json

import stations

NOW = datetime(2026, 12, 22, 20, tzinfo=timezone.utc)
T = int(NOW.timestamp())
HEAD = "! THESE DATA ARE UNOFFICIAL AND PROVISIONAL\nStation_Id|Name|Latitude|Longitude|Elevation|Physical_Element|DateTime_Report(UTC)|Amount|Units|Zip_Code|\n"


def site(name, lat, ft, inches, at=T):
    return [name, lat, -120, ft, inches, at, "nws"]


def test_reads_the_weather_services_list():
    got = stations.weather_service(HEAD + "ALP44_MADIS|ALPENTAL MID-MOUNTAIN|47.43410|-121.43490|4360 feet|snowdepth|2026-12-22 18|83.499|in|98045|\nX|CUT OFF|47.1|-12\nY|BAD|x|-121|10 feet|snowdepth|2026-12-22 18|1|in||\n")
    assert got == {"ALP44_MADIS": ["Alpental Mid-Mountain", 47.4341, -121.4349, 4360, 83, T - 7200, "nws"]}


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
