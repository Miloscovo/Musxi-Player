"""Validate a playback-latency JSON report and print medians in milliseconds."""
import json
import math
import argparse
from collections import Counter, defaultdict
from pathlib import Path
from statistics import median


DECISIONS = {"no_client", "ineligible", "stopped", "changed", "residual", "device_error", "reused"}


def summarize_soak(report):
    if set(report) != {"decisions", "samples", "afterShutdown"}:
        raise ValueError("Unexpected resource fields")
    decisions = report["decisions"]
    if (not set(decisions) <= DECISIONS or any(type(n) is not int or n <= 0 for n in decisions.values())
            or sum(decisions.values()) != 1200):
        raise ValueError("Invalid decision counts")
    samples = report["samples"]
    if len(samples) != 11:
        raise ValueError("Incomplete resource series")
    for i, row in enumerate([*samples, report["afterShutdown"]]):
        if (set(row) != {"switches", "handles", "privateBytes"} or row["switches"] != min(i, 10)*120
                or any(type(n) is not int or n < 0 for n in row.values())):
            raise ValueError("Invalid resource sample")
    print("Decisions", decisions)
    for field in ("handles", "privateBytes"):
        series = [row[field] for row in samples]
        print(field, "start", series[0], "peak", max(series), "end", series[-1],
              "after shutdown", report["afterShutdown"][field])


def summarize(rows, experiment=False):
    groups = defaultdict(list)
    expected = {(mode, depth, fmt, trial)
                for mode, small in (("fresh", 1), ("switch", 3))
                for depth in (small, 100000)
                for fmt in ("wav", "flac", "mp3") for trial in range(1, 6)}
    expected.update((mode, 1, "flac", trial) for mode in ("cached", "delayed", "rejected")
                    for trial in range(1, 6))
    expected.update((mode, 2, "wav", trial) for mode in ("missing", "recovery")
                    for trial in range(1, 6))
    if experiment:
        expected = {(mode, depth, fmt, trial) for mode in ("control", "reuse")
                    for depth in (3, 100000) for fmt in ("wav", "flac", "mp3") for trial in range(1, 6)}
    for row in rows:
        key = tuple(row[k] for k in ("scenario", "queueDepth", "format", "trial"))
        if key not in expected:
            raise ValueError("Unexpected or duplicate sample")
        expected.remove(key)
        mode, depth = key[:2]
        result = {"missing": "open_error", "rejected": "service_error"}.get(mode, "ok")
        service = ["serviceResponseMs", "serviceAppliedMs"] if mode in ("cached", "delayed", "rejected") else []
        output = ["deviceBeginMs", "deviceReadyMs", "decoderOpenMs"]
        if mode == "rejected":
            output = []
        elif mode == "missing":
            output.append("failedMs")
        else:
            output.extend(["firstReadMs", "firstPcmMs", "submitMs", "startMs", "clockMs", "observedMs"])
        fields = {"scenario", "queueDepth", "format", "trial", "result", "returnMs", *service, *output}
        if experiment:
            fields.update(("reused", "decision"))
            decision = row.get("decision")
            if (decision not in (DECISIONS if mode == "reuse" else {"disabled"})
                    or row.get("reused") != (decision == "reused")):
                raise ValueError("Unexpected reuse decision")
            if type(row.get("reused")) is not bool or (mode == "control" and row["reused"]):
                raise ValueError("Invalid reuse flag")
        if set(row) != fields or row["result"] != result:
            raise ValueError("Unexpected fields or result")
        for field in ["returnMs", *service, *output]:
            value = row[field]
            if type(value) not in (float, int) or not math.isfinite(value) or value < 0:
                raise ValueError("Invalid timing")
        # The output thread may start before the command or cloudTick returns.
        for chain in (["returnMs"] + service, service[:1] + output):
            if any(row[a] > row[b] for a, b in zip(chain, chain[1:])):
                raise ValueError("Out-of-order timing")
        if mode == "delayed" and row["serviceResponseMs"] < 50:
            raise ValueError("Missing simulated delay")
        sample = dict(row)
        if output:
            sample["deviceMs"] = row["deviceReadyMs"] - row["deviceBeginMs"]
        if result == "ok":
            sample["devicePercent"] = sample["deviceMs"] * 100 / row["clockMs"]
        groups[mode, depth].append(sample)
    if expected:
        raise ValueError("Incomplete sample set")
    columns = ("returnMs", "serviceResponseMs", "serviceAppliedMs", "deviceBeginMs", "deviceMs",
               "firstPcmMs", "submitMs", "clockMs", "observedMs", "failedMs", "devicePercent")
    if experiment:
        for mode in ("control", "reuse"):
            times = [s["clockMs"] for depth in (3, 100000) for s in groups[mode, depth]]
            print(f"{mode} clock median {median(times):.3f} ms, max {max(times):.3f} ms")
        for depth in (3, 100000):
            samples = groups["reuse", depth]
            hits = [s for s in samples if s["reused"]]
            print(f"Queue {depth}: {len(hits)}/{len(samples)} reused", Counter(s["decision"] for s in samples))
            if hits:
                print(f"Median clock on hit: {median(s['clockMs'] for s in hits):.3f} ms")
    print("scenario depth count", *columns)
    for (mode, depth), samples in groups.items():
        print(mode, depth, len(samples),
              *(f"{median(s[k] for s in samples):.3f}" if k in samples[0] else "-" for k in columns))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--reuse", action="store_true")
    mode.add_argument("--soak", action="store_true")
    args = parser.parse_args()
    report = json.loads(args.report.read_bytes())
    if args.soak:
        summarize_soak(report)
    else:
        summarize(report, args.reuse)
