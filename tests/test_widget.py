"""The Android widget's sums (android/src/Amounts.java) against the page's own"""
import json
import random
import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).parents[1]
TRY = """package io.github.surmofficial.snowstake;
public class Try { public static void main(String[] a) { java.util.Scanner in = new java.util.Scanner(System.in).useLocale(java.util.Locale.ROOT); int rows = in.nextInt(); while (rows-- > 0) {
long start = in.nextLong(), now = in.nextLong(); double[] past = row(in), best = row(in); int[][] c = new int[in.nextInt()][]; for (int i = 0; i < c.length; i++) { int n = in.nextInt(); if (n > 0) { c[i] = new int[n]; for (int k = 0; k < n; k++) c[i][k] = in.nextInt(); } }
double[] v = {Amounts.last(past, best, start, c, now, 24), Amounts.next(best, start, c, now, 24), Amounts.next(best, start, c, now, 72), Amounts.next(best, start, c, now, 168)};
for (double x : v) System.out.println(Double.isNaN(x) ? "none" : x + " " + Amounts.text(x, false) + " " + Amounts.text(x, true)); } }
static double[] row(java.util.Scanner in) { double[] v = new double[in.nextInt()]; for (int i = 0; i < v.length; i++) v[i] = in.nextDouble(); return v; } }"""


@pytest.mark.skipif(not shutil.which("javac") or not shutil.which("node"), reason="needs Java and Node")
def test_the_widget_adds_up_like_the_page(tmp_path):
    page, rnd, hour = (ROOT / "ski.html").read_text(encoding="utf8"), random.Random(5), 3600_000
    def cut(a, b):
        i = page.index(a)
        return page[i:page.index(b, i)]
    code = "\n".join([cut("const per=", "const amt="), cut("const at=(a", "// Times with data"), cut("const total=", "function between"), cut("function between", "// The running total of one model"), cut("function series", "const depthOf"), cut("function fell(", "const amount=")])
    cases = []
    for k in range(60):
        best = [0]
        for _ in range(63):
            best.append(round(best[-1] + rnd.choice([0, 0, .1, .7, 2.3]), 1))
        start = 1797962400000
        cases.append({"start": start, "now": start + int((rnd.random() * 40 if k % 6 else 300) * hour), "past": [rnd.choice([0, .4, 3]) for _ in range(12)], "best": best,
                      "curves": [rnd.choice([0, sorted(rnd.randrange(101) for _ in range(5))]) for _ in range(63)]})
    js = "let snowUnit='in',now=0,lineKey='best',lineFiles={};const HOUR=3600e3;" + code + "\nconst out=[];for(const c of " + json.dumps(cases) + """){now=c.now;
      const d={start:new Date(c.start).toISOString(),past:{in:c.past},levels:{base:{best:c.best,low:c.best,high:c.best,timing:{best:c.curves}}}};
      for(const v of [fell(d,24,'base')[0],...[24,72,168].map(h=>now+h*HOUR>c.start+(c.best.length*6+24)*HOUR?undefined:total(d,'base',h)[0])]){   // past the end of an old forecast the widget shows nothing
      if(v===undefined){out.push('none');continue}snowUnit='in';const a=snowy(v);snowUnit='cm';out.push(v+' '+a+' '+inches(v))}}console.log(out.join('\\n'))"""
    (tmp_path / "a.js").write_text(js, encoding="utf8")
    want = subprocess.run(["node", str(tmp_path / "a.js")], capture_output=True, check=True).stdout.decode().split("\n")
    (tmp_path / "Try.java").write_text(TRY)
    subprocess.run(["javac", "-d", str(tmp_path), str(ROOT / "android/src/Amounts.java"), str(tmp_path / "Try.java")], check=True)
    row = lambda v: f"{len(v)} " + " ".join(map(str, v))
    given = f"{len(cases)}\n" + "\n".join(f"{c['start']} {c['now']} {row(c['past'])} {row(c['best'])} {len(c['curves'])} " + " ".join(row(x) if x else "0" for x in c["curves"]) for c in cases)
    got = subprocess.run(["java", "-cp", str(tmp_path), "io.github.surmofficial.snowstake.Try"], input=given.encode(), capture_output=True, check=True).stdout.decode().split("\n")
    assert sum(w != "none" and float(w.split()[0]) > 0 for w in want if w) > 150
    for g, w in zip([x.strip() for x in got if x.strip()], [x.strip() for x in want if x.strip()], strict=True):
        assert g.split()[1:] == w.split()[1:] and (w == "none" or abs(float(g.split()[0]) - float(w.split()[0])) < 1e-6), (g, w)
