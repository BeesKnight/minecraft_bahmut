#!/usr/bin/env python3
"""Compare the two isolated company runs for one build and one copied world."""
import argparse
import json
from pathlib import Path
import re


def records(path, expected):
    found = []
    for line in path.read_text(encoding="utf-8").splitlines():
        marker = "LB-COMPANY "
        if marker in line:
            found.append(line.split(marker, 1)[1].strip())
    if [row.partition(" ")[0] for row in found] != expected:
        raise ValueError(f"{path}: expected exactly {' → '.join(expected)}")
    if not found[-1].removeprefix("METRICS").strip():
        raise ValueError(f"{path}: empty metrics")
    return [row.partition(" ")[2] for row in found]


def state(row, restored=False):
    pattern = r"tick=(\d+) reserve=(\d+) trips=(\d+) jobs=(\d+) battery=(.+)"
    if not restored:
        pattern += r" stragglersMax=(\d+)"
    match = re.fullmatch(pattern, row)
    if not match:
        raise ValueError("Incomplete company state")
    tick, reserve, trips, jobs, battery = match.groups()[:5]
    return dict(tick=int(tick), reserve=int(reserve), trips=int(trips),
                jobs=int(jobs), battery=battery.strip())


def compare(first, second):
    if first.samefile(second):
        raise ValueError("The two runs must have separate logs")
    ready, checkpoint, before_metrics = records(first, ["READY", "CHECKPOINT", "METRICS"])
    restored, resumed, after_metrics = records(second, ["RESTORED", "RESUMED", "METRICS"])
    start = re.fullmatch(r"(\d+) players=12", ready)
    if not start:
        raise ValueError("Expected 12 simulated participants")
    a, b, c = state(checkpoint), state(restored, restored=True), state(resumed)
    if a["tick"] - int(start[1]) != 140 or c["tick"] - b["tick"] != 1200:
        raise ValueError("Expected 140 ticks before and 1200 after restore")
    if a["trips"] < 2 or a["jobs"] < 1 or not a["battery"]:
        raise ValueError("Missing simultaneous trips, construction or battery")
    if a != b:
        changed = [key for key in a if a[key] != b[key]]
        raise ValueError(f"Checkpoint mismatch: {', '.join(changed)}")
    return {"checkpoint": a, "restored": b, "resumed": c,
            "metrics_before": before_metrics, "metrics_after": after_metrics}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path, help="first runServer stdout")
    parser.add_argument("second", type=Path, help="second runServer stdout")
    args = parser.parse_args()
    try:
        result = compare(args.first, args.second)
    except (ValueError, OSError) as exc:
        parser.error(str(exc))
    print(json.dumps(result, ensure_ascii=False, indent=2))
