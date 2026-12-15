"""Summarize desktop-resources.ps1 JSONL. 100% CPU represents one logical core."""
import argparse
import json
from pathlib import Path
from statistics import median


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
        print(json.dumps({m["state"]: {"tree": summarize(trial, m, False),
                                      "main": summarize(trial, m, True)}
                          for m in trial["measurements"]}))
