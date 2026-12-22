import json
import subprocess

import build


def test_plan():
    r = subprocess.run(["node", "tests/run_offline.mjs"], capture_output=True, text=True)
    assert r.returncode == 0, r.stderr


def test_sizes(tmp_path, monkeypatch):
    monkeypatch.setattr(build, "SITE", tmp_path)
    build.offline_sizes()   # nothing to do without the ski page
    for name, size in {"ski/data/a.json": 3, "ski/data/any/between/1-2.bin": 5, "values/depth/7/8.bin": 7, "values/mix-7day/7/8.bin": 9, "info.json": 2}.items():
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).write_bytes(b"x" * size)
    build.offline_sizes()
    got = json.loads((tmp_path / "ski/data/sizes.json").read_text())
    assert got == {"": {"info.json": 2}, "ski/data": {"a.json": 3}, "ski/data/any/between": {"1-2.bin": 5}, "values/depth/7": {"8.bin": 7}}
