"""Summarize desktop-resources.ps1 JSONL. 100% CPU represents one logical core."""
import argparse
import json
from pathlib import Path
from statistics import median


def paint_summary(trial, state):
    start = trial["times"][state]
    frames = [p for p in trial["paint"] if 2000 <= int(p["timeMs"]) - start < 9500]
    if state == "playing" and not frames:
        raise ValueError("No foreground playback paints")
    totals = {key: 0 for key in ("copied", "boundsBytes", "uploaded", "copyNs", "submitNs")}
    frame_bytes = partial = outside = 0
    for frame in frames:
        values = {key: int(frame[key]) for key in totals}
        size = int(frame.get("frameBytes", values["copied"]))
        frame_bytes += size
        if (min(values.values()) < 0 or not 0 < values["boundsBytes"] <= values["copied"] <= size
                or (values["copied"] < size and values["copied"] != values["boundsBytes"])):
            raise ValueError("Invalid paint counters")
        missed = int(frame.get("outside", 0))
        if missed not in (0, 1) or (missed and values["copied"] != size):
            raise ValueError("Invalid paint fallback")
        partial += values["copied"] < size
        outside += missed
        for key, value in values.items():
            totals[key] += value
    result = dict(
        frames=len(frames), fps=round(len(frames) / 7.5, 2),
        boundsPercent=round(100 * totals["boundsBytes"] / frame_bytes, 2) if frames else None,
        copyMiBps=round(totals["copied"] / 2**20 / 7.5, 2),
        uploadMiBps=round(totals["uploaded"] / 2**20 / 7.5, 2),
        copyMsPerSecond=round(totals["copyNs"] / 7.5e6, 3),
        submitMsPerSecond=round(totals["submitNs"] / 7.5e6, 3))
    if "paintMode" in trial:
        result.update(mode=trial["paintMode"], partialFrames=partial, outsideFrames=outside)
    return result


def summarize(trial, measurement, main_only):
    # Hidden Chromium timers may fire late. Compare the same window in each phase.
    start = trial["times"][measurement["state"]]
    points = [p for p in measurement["samples"] if 2000 <= p["time"] - start < 9500]
    if len(points) < 10:
        raise ValueError("Incomplete measurement")
    rows = [{p["id"]: p for p in point["processes"]
             if not main_only or p["id"] == trial["main"]} for point in points]
    elapsed = cpu = skipped = 0
    for i, (a, b) in enumerate(zip(rows, rows[1:])):
        dt = points[i + 1]["time"] - points[i]["time"]
        if dt <= 0 or trial["main"] not in a or trial["main"] not in b:
            raise ValueError("Invalid desktop sample")
        if a.keys() != b.keys():
            skipped += 1
            continue
        elapsed += dt
        cpu += sum(b[pid]["cpuMs"] - a[pid]["cpuMs"] for pid in a)
    if elapsed < 4500 or cpu < 0:
        raise ValueError("Insufficient stable process samples")

    def typical(key):
        return median(sum(p[key] for p in row.values()) for row in rows)

    counts = list(map(len, rows))
    return dict(cpuPercent=round(100 * cpu / elapsed, 2),
                privateMiB=round(typical("privateBytes") / 2**20, 1),
                threads=typical("threads"), handles=typical("handles"),
                processes=[min(counts), max(counts)], skipped=skipped, elapsedMs=elapsed)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    report = parser.parse_args().report
    for line in report.read_text(encoding="utf-8-sig").splitlines():
        trial = json.loads(line)
        result = {}
        for measurement in trial["measurements"]:
            state = measurement["state"]
            result[state] = {"tree": summarize(trial, measurement, False),
                             "main": summarize(trial, measurement, True)}
            if "paint" in trial:
                result[state]["paint"] = paint_summary(trial, state)
        print(json.dumps(result))
