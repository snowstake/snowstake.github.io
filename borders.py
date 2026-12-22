"""Make borders.json: the lines between states, provinces and countries that ski.html draws while the terrain map does not show them clearly.

Run by hand, with the two files as arguments; borders hardly ever change.
Source: Natural Earth 1:10m (public domain), ne_10m_admin_1_states_provinces_lines and ne_10m_admin_0_boundary_lines_land.
"""
import json
import sys

STEP = 0.004   # degrees, about 400 m: under a pixel up to zoom 8


def simpler(p):
    """Douglas-Peucker"""
    if len(p) < 3:
        return p
    (ax, ay), (bx, by) = p[0], p[-1]
    dx, dy = bx - ax, by - ay
    size = (dx * dx + dy * dy) ** .5
    far = [abs(dx * (y - ay) - dy * (x - ax)) / size if size else ((x - ax) ** 2 + (y - ay) ** 2) ** .5 for x, y in p]
    k = max(range(len(p)), key=far.__getitem__)
    return [p[0], p[-1]] if far[k] <= STEP else simpler(p[:k + 1])[:-1] + simpler(p[k:])


def lines(file, wanted):
    out = []
    for f in json.load(open(file, encoding="utf8"))["features"]:
        g = f["geometry"]
        if not g or not wanted({k.lower(): v for k, v in f["properties"].items()}):
            continue
        for line in [g["coordinates"]] if g["type"] == "LineString" else g["coordinates"]:
            flat, last = [], (0, 0)
            for x, y in simpler([c[:2] for c in line]):
                now = round(x * 1000), round(y * 1000)
                if now != last:
                    flat += [now[0] - last[0], now[1] - last[1]]
                    last = now
            if len(flat) > 2:
                out.append(flat)
    return out


sys.setrecursionlimit(20000)
states = lines(sys.argv[1], lambda p: p["adm0_a3"] in ("USA", "CAN"))
countries = lines(sys.argv[2], lambda p: {p["adm0_a3_l"], p["adm0_a3_r"]} & {"USA", "CAN"})
json.dump({"states": states, "countries": countries}, open(sys.argv[3], "w"), separators=(",", ":"))
print(len(states), len(countries))
