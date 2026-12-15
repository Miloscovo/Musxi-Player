"""Measure a fresh CEF process and empty browser cache, without cloud startup."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
import wave


def fixture(path, count, restore, seconds=2):
    if restore:
        audio = path.parent / "resume.wav"
        with wave.open(str(audio), "wb") as stream:
            stream.setparams((1, 2, 44100, 0, "NONE", ""))
            stream.writeframes(bytes(44100 * 2 * seconds))
        current = dict(id=f"local:{count}", name=audio.name, duration=seconds * 1000)
        history = dict(version=1, current=current, queue=[current], cache="", recent=[],
                       positionMs=400, mode="sequential", quality="", volume=10)
        (path.parent / "playback-history.json").write_text(json.dumps(history), encoding="utf-8")
    folder = {"id": "local-folder:1", "name": "Fixture", "path": "fixture"}
    with path.open("w", encoding="utf-8") as output:
        output.write('{"version":2,"folders":[' + json.dumps(folder) + '],"tracks":[')
        for i in range(1, count + 1):
            name = f"{i}.flac"
            row = dict(id=f"local:{i}", name=name, path="fixture/" + name, duration=180000,
                       artist="Artist", album="Album", folders=[folder["id"]], cover="", count=0, editable=False)
            if restore and i == count:
                row.update(name=audio.name, path=str(audio), duration=seconds * 1000)
            if i > 1:
                output.write(",")
            output.write(json.dumps(row, separators=(",", ":")))
        output.write("]}")


def run(exe, count, mode, restore):
    with tempfile.TemporaryDirectory(prefix="musxi-catalog-") as work:
        profile = Path(work) / "catalog-fixture"
        profile.mkdir()
        fixture(profile / "local-music.json", count, restore)
        start = time.time_ns() // 1_000_000
        result = subprocess.run([exe, "--cef-smoke", "--test-app", "--cef-catalog-smoke=" + mode],
                                env=dict(os.environ, TEMP=work, TMP=work), capture_output=True, timeout=100)
        if result.returncode or not result.stdout.strip():
            raise RuntimeError((result.returncode, result.stderr[-700:]))
        sample = json.loads(result.stdout.strip().splitlines()[-1])
        if sample["restored"] != restore or sample["count"] != count or sample["interactive"] < start:
            raise ValueError(sample)
        return dict(count=count, mode=mode, restored=restore, interactiveMs=sample["interactive"] - start,
                    catalogObservedMs=sample["observed"] - start)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--exe", type=Path, default=Path("build/cef-msvc/src/cef/Release/MusxiPlayerWeb.exe"))
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--counts", type=int, nargs="+", default=[10000, 50000, 100000])
    parser.add_argument("--restore", action="store_true")
    parser.add_argument("--resource-fixture", type=Path)
    args = parser.parse_args()
    if args.resource_fixture:
        args.resource_fixture.mkdir()
        fixture(args.resource_fixture / "local-music.json", 1, True, seconds=60)
        raise SystemExit
    for size in args.counts:
        for trial in range(args.runs):
            modes = ["serial", "parallel"]
            for variant in modes[::(-1 if trial % 2 else 1)]:
                print(json.dumps(run(args.exe.resolve(), size, variant, args.restore)), flush=True)
