#!/usr/bin/env python3
"""Measure a single run. Never pool percentiles across profiles or builds."""
import argparse
import csv
import json
import re
from collections import Counter, defaultdict
from pathlib import Path


def rows(path, header):
    with path.open(encoding="utf-8-sig", newline="") as file:
        reader = csv.reader(file)
        if next(reader, []) != header.split(","):
            raise ValueError(f"{path}: expected {header}")
        for line, row in enumerate(reader, 2):
            if len(row) != len(header.split(",")):
                raise ValueError(f"{path}:{line}: incomplete row")
            yield row


def duration(samples):
    """Samples are (tick, duration in ns). Rank by ceil(n * percentile)."""
    if not samples or any(ns < 0 for _, ns in samples):
        raise ValueError("empty or negative duration sample")
    ordered = sorted(samples, key=lambda pair: pair[1])
    n = len(ordered)

    def percentile(p):
        return ordered[(n * p - 1) // 100][1] / 1e6

    return {
        "n": n, "mean_ms": sum(ns for _, ns in samples) / n / 1e6,
        "p95_ms": percentile(95), "p99_ms": percentile(99),
        "max_ms": ordered[-1][1] / 1e6,
        "worst_ticks_ms": [[tick, ns / 1e6] for tick, ns in reversed(ordered[-5:])],
    }


def ticks(samples):
    if any(tick != i or ns <= 0 for i, (tick, ns) in enumerate(samples, 1)):
        raise ValueError("tick sequence must start at 1, with no gaps or zero durations")
    result = duration(samples)
    slow = sum(ns > 50_000_000 for _, ns in samples)
    result.update(over_50ms=slow, over_50ms_pct=100 * slow / len(samples),
                  p95_within_budget=result["p95_ms"] <= 50)
    return result


def frames(path, last_tick=None):
    points = [(int(ns), int(tick)) for ns, tick in rows(path, "ns,tick")]
    if len(points) < 2 or points[0][0] != 0 or points[0][1] < 0:
        raise ValueError("need two or more frames starting at ns=0")
    intervals = []
    for (before, previous), (after, tick) in zip(points, points[1:]):
        if after <= before or tick < previous:
            raise ValueError("frame timestamps must increase and ticks must not regress")
        intervals.append((tick, after - before))
    if last_tick is not None and points[-1][1] > last_tick:
        raise ValueError("frame beyond last server tick")
    result = duration(intervals)
    result["fps"] = len(intervals) * 1e9 / points[-1][0]
    result["first_tick"], result["last_tick"] = points[0][1], points[-1][1]
    result["first_200_ticks"] = None
    if points[0][1] == 0 and points[-1][1] >= 200:
        early = [(tick, ns) for tick, ns in intervals if tick < 200]
        if early:
            result["first_200_ticks"] = duration(early)
            result["first_200_ticks"]["fps"] = len(early) * 1e9 / sum(ns for _, ns in early)
    return result


def assault(args):
    folder = args.folder
    if (folder / "lb-smoke-result.txt").read_text().strip() != "PASS assault":
        raise ValueError("missing PASS assault")
    log = (folder / "logs/latest.log").read_text(encoding="utf-8")
    devices = re.findall(r"OpenAL initialized on device ([^\r\n]+)", log)
    if not devices or any(device.strip() != "No Output" for device in devices):
        raise ValueError("No Output missing or unexpected audio device")
    output = args.stdout.read_text(encoding="utf-8")
    for marker in ("RAID CLIENT PASS", "RAID EXCHANGE PASS"):
        if output.count(marker) != 1:
            raise ValueError(f"expected exactly one {marker}")
    if "RAID deployed 250 tracked 250" not in output:
        for phase in ("setup", "after warm-up"):
            marker = f"RAID {phase} local=250 tracked=250 missing=0 extra=0 "
            if output.count(marker) != 1:
                raise ValueError(f"missing verified deployment at {phase}")
    ends = re.findall(r"RAID END ticks (\d+) TPS ([\d.]+) seconds ([\d.]+) capture (\d+)", output)
    if len(ends) != 1:
        raise ValueError("expected exactly one RAID END")
    count, tps, seconds, capture = ends[0]
    samples = [(int(tick), int(ns)) for tick, ns in rows(folder / "assault-ticks.csv", "tick,ns")]
    if int(count) != len(samples) or not 0 < int(capture) <= len(samples) or float(seconds) <= 0:
        raise ValueError("RAID END inconsistent with tick series")
    if abs(len(samples) / float(seconds) - float(tps)) > 0.001 + 0.0005 * float(tps) / float(seconds):
        raise ValueError("RAID END TPS inconsistent with wall time")
    roster = [list(map(int, row)) for row in re.findall(
        r"RAID tick=(\d+) live=(\d+)/(\d+) local=(\d+)", output)]
    if not roster or roster[0] != [0, 150, 100, 250]:
        raise ValueError(f"expected initial live roster 150/100, got {roster[:1]}")
    if any(a + b > local or tick > len(samples) for tick, a, b, local in roster):
        raise ValueError("inconsistent live roster")
    return {
        "profile": folder.name, "world_seed": 4107, "blitz_seed": 4108, "army_seed": 4330, "capture_tick": int(capture),
        "reported_tps": float(tps), "wall_s": float(seconds),
        "roster_tick_allies_enemies_local": roster,
        "ticks": ticks(samples), "first_200_ticks": ticks(samples[:200]) if len(samples) >= 200 else None,
        "frames": frames(folder / "assault-frames.csv", len(samples)),
    }


def tick_series(data, first_is_partial=False):
    # elapsed_ns is time from the end of the preceding tick, including server sleep.
    if any(ns > elapsed for _, ns, elapsed in data):
        raise ValueError("work time exceeds wall interval")
    result = ticks([(tick, ns) for tick, ns, _ in data])
    intervals = [(tick, elapsed) for tick, _, elapsed in data]
    if first_is_partial:
        intervals = intervals[1:]
    if not intervals:
        raise ValueError("need at least one full wall interval")
    wall = sum(elapsed for _, elapsed in intervals)
    result["wall_s"] = wall / 1e9
    result["tps"] = len(intervals) * 1e9 / wall
    result["tps_at_least_20"] = len(intervals) * 50_000_000 >= wall
    result["wall_intervals"] = duration(intervals)
    return result


def series(args):
    data = [tuple(map(int, row)) for row in rows(args.ticks, "tick,ns,elapsed_ns")]
    result = tick_series(data)
    if args.frames:
        result["frames"] = frames(args.frames, len(data))
    if args.latency:
        operations = defaultdict(list)
        for tick, kind, ns in rows(args.latency, "tick,operation,ns"):
            if not 1 <= int(tick) <= len(data) or kind not in ("save", "path", "sync", "order"):
                raise ValueError("invalid operation or tick")
            operations[kind].append((int(tick), int(ns)))
        if not operations:
            raise ValueError("no operations")
        result["latency"] = {kind: duration(samples) for kind, samples in operations.items()}
    if args.load:
        columns = "tick,players,allies,enemies,convoys,batteries,works,entities,heap_bytes,queue,replans"
        load = [tuple(map(int, row)) for row in rows(args.load, columns)]
        if not load or any(min(row) < 0 or not 1 <= row[0] <= len(data) for row in load):
            raise ValueError("empty or invalid load sample")
        if any(a[0] >= b[0] for a, b in zip(load, load[1:])):
            raise ValueError("load ticks must increase")
        result["load"] = {
            field: {"min": min(values), "max": max(values), "start": values[0], "end": values[-1]}
            for field, values in zip(columns.split(","), zip(*load))
        }
        result["load_samples"] = len(load)
        result["samples_at_target_6"] = sum(row[1:7] == (6, 100, 150, 5, 2, 3) for row in load)
        result["samples_at_target_12"] = sum(row[1] == 12 for row in load)
    return result


def qa_rows(path, marker, width, limits):
    """Keep the original sequence numbers for locating peaks in the source log."""
    data = []
    first = previous = None
    if limits and limits[0] > limits[1]:
        raise ValueError(f"{marker}: reversed window")
    with path.open(encoding="utf-8-sig") as file:
        for line in file:
            if marker not in line:
                continue
            row = line.split(marker, 1)[1].strip().split(",")
            if len(row) != width:
                raise ValueError(f"{marker}: invalid sample")
            number = int(row[0])
            if first is None:
                first = number
            elif number != previous + 1:
                raise ValueError(f"{marker}: missing, duplicate or interrupted samples")
            previous = number
            if not limits or limits[0] <= number <= limits[1]:
                data.append(row)
    if not data or limits and (limits[0] < first or limits[1] > previous):
        raise ValueError(f"{marker}: window outside captured range")
    return data, int(data[0][0]) == first


def qa(args):
    """Analyze the raw console output of the opt-in QA observers."""
    if args.kind == "ticks":
        rows, first_is_partial = qa_rows(args.stdout, "LB-QA-TICK ", 3, args.window)
        first = int(rows[0][0])
        # The first Post in the JVM has no preceding Post. Preserve its work
        # sample but exclude its synthetic wall interval when calculating TPS.
        data = [(int(tick) - first + 1, int(ns), int(elapsed)) for tick, ns, elapsed in rows]
        result = tick_series(data, first_is_partial)
        for stats in (result, result["wall_intervals"]):
            for peak in stats["worst_ticks_ms"]:
                peak[0] += first - 1
        result["first_tick"], result["last_tick"] = first, int(rows[-1][0])
        return result

    rows, _ = qa_rows(args.stdout, "LB-QA-FRAME ", 6, args.window)
    intervals, render = [], []
    previous = None
    for frame, _, elapsed, work, interval, focus in rows:
        frame, elapsed, work, interval = map(int, (frame, elapsed, work, interval))
        if focus not in ("true", "false") or work <= 0 or elapsed < 0:
            raise ValueError("invalid frame sample")
        if previous is not None:
            if elapsed - previous != interval or interval <= 0:
                raise ValueError("inconsistent frame time")
            intervals.append((frame, interval))
        render.append((frame, work))
        previous = elapsed
    result = duration(intervals)
    result["fps"] = len(intervals) * 1e9 / sum(ns for _, ns in intervals)
    result["render"] = duration(render)
    for stats in (result, result["render"]):
        stats["worst_frames_ms"] = stats.pop("worst_ticks_ms")
    result["first_frame"], result["last_frame"] = int(rows[0][0]), int(rows[-1][0])
    result["unfocused_frames"] = sum(row[5] == "false" for row in rows)
    result["outside_world_frames"] = sum(row[1] == "-1" for row in rows)
    return result


PLAY = re.compile(r"LB-PLAY tick=(\d+) participant=(\d+) role=(\w+) mode=(\w+) "
                  r"event=(\w+) target=([-/\w]+) answer=(\w+) reason=([-\w]+) ms=(\d+)$")


def play(args):
    players = defaultdict(Counter)
    falls = defaultdict(dict)
    modes = set()
    orders = []
    for file in args.logs:
        with file.open(encoding="utf-8-sig") as log:
            for line in log:
                if "LB-PLAY " not in line:
                    continue
                match = PLAY.search(line.rstrip())
                if not match:
                    raise ValueError("unrecognized LB-PLAY format")
                tick, who, role, mode, event, target, answer, reason, ms = match.groups()
                modes.add(mode)
                time = int(ms)
                if event == "interval":
                    players[who][target] += time
                elif event == "return" and re.fullmatch(r"\d+/post", target):
                    key = (who, target.split("/")[0])
                    state = "result" if answer in ("active", "interrupted") else answer
                    row = (answer, time, int(tick))
                    if state not in ("arrived", "result") or falls[key].setdefault(state, row) != row:
                        raise ValueError(f"conflicting return for {key}")
                elif event in ("order", "command", "queue") and answer == "accepted":
                    orders.append((int(tick), time * 1_000_000))
    if len(modes) != 1:
        raise ValueError("expected LB-PLAY from one match and mode")
    menu = {}
    for who, times in players.items():
        total = times["FIELD"] + times["MENU"]
        menu[who] = {"ms": dict(times), "menu_pct": 100 * times["MENU"] / total if total else None,
                     "below_10pct": 10 * times["MENU"] < total if total else None}
    counts = Counter()
    for key, events in falls.items():
        if "arrived" not in events:
            raise ValueError(f"missing arrival for {key}")
        answer, ms, tick = events.get("result", ("pending", 0, 0))
        if answer != "pending" and (ms < events["arrived"][1] or tick < events["arrived"][2]):
            raise ValueError(f"result before arrival for {key}")
        counts[answer] += 1
        if answer == "active":
            counts["under_90"] += ms < 90_000
            counts["exactly_90"] += ms == 90_000
    successes = counts["under_90"] + counts["exactly_90"]
    returns = {"arrivals": len(falls), "active": counts["active"], "interrupted": counts["interrupted"],
               "pending": counts["pending"], "under_90": counts["under_90"], "exactly_90": counts["exactly_90"],
               "within_90_pct": 100 * successes / len(falls) if falls else None}
    return {"mode": modes.pop(), "observed_intervals": menu, "post_arrivals_only": returns,
            "accepted_orders_server_only": duration(orders) if orders else None}


def observations(args):
    """Independent wall-clock observations, including failed attempts before arrival."""
    attempts = set()
    results = Counter()
    for who, fall, status, ms in rows(args.returns, "participant,fall,status,wall_ms"):
        key = (int(who), int(fall))
        if key in attempts or min(key) <= 0 or status not in ("active", "interrupted", "failed", "pending"):
            raise ValueError("invalid or duplicate attempt")
        attempts.add(key)
        if (status != "pending" or ms) and int(ms) < 0:
            raise ValueError("negative elapsed time")
        results[status] += 1
        if status == "active":
            results["within_90"] += int(ms) <= 90_000
    n = len(attempts)
    if not n:
        raise ValueError("no attempts")
    result = {"attempts": n, "counts": dict(results), "within_90_pct": 100 * results["within_90"] / n,
              "meets_target": 10 * results["within_90"] >= 9 * n if n >= 20 and not results["pending"] else None}
    return result


def start(args):
    """Observed time since free control, never inferred from a lobby timestamp."""
    data = {}
    for who, kind, ms in rows(args.start, "participant,event,wall_ms"):
        if int(who) <= 0 or kind not in ("action", "threat") or int(ms) < 0:
            raise ValueError("invalid first action or threat")
        player = data.setdefault(who, {})
        if kind in player:
            raise ValueError("duplicate observation")
        player[kind] = int(ms)
    if not data:
        raise ValueError("no start observations")
    for player in data.values():
        for event, limit in (("action", 30_000), ("threat", 180_000)):
            player[event + "_within_limit"] = player[event] <= limit if event in player else None
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(required=True)
    raid = commands.add_parser("assault")
    raid.add_argument("folder", type=Path)
    raid.add_argument("stdout", type=Path)
    raid.set_defaults(run=assault)
    raw = commands.add_parser("series")
    raw.add_argument("ticks", type=Path)
    raw.add_argument("--frames", type=Path)
    raw.add_argument("--load", type=Path)
    raw.add_argument("--latency", type=Path)
    raw.set_defaults(run=series)
    console = commands.add_parser("qa")
    console.add_argument("kind", choices=("ticks", "frames"))
    console.add_argument("stdout", type=Path)
    console.add_argument("--window", nargs=2, type=int, metavar=("FIRST", "LAST"))
    console.set_defaults(run=qa)
    session = commands.add_parser("play")
    session.add_argument("logs", nargs="+", type=Path)
    session.set_defaults(run=play)
    manual = commands.add_parser("returns")
    manual.add_argument("returns", type=Path)
    manual.set_defaults(run=observations)
    first = commands.add_parser("start")
    first.add_argument("start", type=Path)
    first.set_defaults(run=start)
    args = parser.parse_args()
    try:
        print(json.dumps(args.run(args), indent=2))
    except (OSError, ValueError, csv.Error) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
