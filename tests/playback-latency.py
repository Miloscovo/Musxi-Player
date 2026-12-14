"""Validate a playback-latency JSON report and print medians in milliseconds."""
import json
import math
import sys
from collections import defaultdict
from pathlib import Path
from statistics import median


def summarize(rows):
    groups = defaultdict(list)
    expected = {(mode, depth, fmt, trial)
                for mode, small in (("fresh", 1), ("switch", 3))
                for depth in (small, 100000)
                for fmt in ("wav", "flac", "mp3") for trial in range(1, 6)}
    expected.update((mode, 1, "flac", trial) for mode in ("cached", "delayed", "rejected")
                    for trial in range(1, 6))
    expected.update((mode, 2, "wav", trial) for mode in ("missing", "recovery")
                    for trial in range(1, 6))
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
    print("scenario depth count", *columns)
    for (mode, depth), samples in groups.items():
        print(mode, depth, len(samples),
              *(f"{median(s[k] for s in samples):.3f}" if k in samples[0] else "-" for k in columns))


if __name__ == "__main__":
    summarize(json.loads(Path(sys.argv[1]).read_bytes()))
