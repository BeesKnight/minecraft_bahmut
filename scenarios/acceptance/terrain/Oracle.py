"""Independent C2 reference. Small networks only. All durations use exact fractions."""
from dataclasses import dataclass
from fractions import Fraction
from math import ceil


@dataclass(frozen=True)
class Edge:
    start: str
    end: str
    length: int
    surface: str
    rise: int = 0
    open: bool = True


def paths(edges, start, end, speeds, grade, delays):
    """Enumerate all simple paths. Delays are directed turns or stops at intermediate nodes."""
    def visit(path, ticks):
        current = path[-1]
        if current == end:
            yield ticks, path
            return
        for edge in edges:
            if not edge.open or current not in (edge.start, edge.end):
                continue
            target = edge.end if edge.start == current else edge.start
            if target in path or abs(edge.rise) > grade * edge.length:
                continue
            turn = delays.get((path[-2], current, target), 0) if len(path) >= 2 else 0
            travel = Fraction(20 * edge.length, speeds[edge.surface])
            yield from visit(path + (target,), ticks + turn + travel)

    return sorted(visit((start,), Fraction(0)))


def check(name, edges, ticks, winners, speeds=None, delays=None):
    for start, end in (("A", "B"), ("B", "A")):
        options = paths(edges, start, end, speeds or {"snow": 4, "road": 8},
                        Fraction(1, 2), delays or {})
        best = options[0][0] if options else None
        routes = {"".join(path if start == "A" else path[::-1])
                  for cost, path in options if cost == best}
        if best != ticks or routes != winners:
            raise AssertionError((name, start, options))
        print(name, start, end, "paths", len(options), "min", best,
              "ticks", ceil(best) if best is not None else "-", sorted(routes))


def main():
    direct = Edge("A", "B", 80, "snow")
    for length, ticks, winners in ((120, 300, {"ACB"}), (160, 400, {"AB", "ACB"}),
                                   (200, 400, {"AB"})):
        detour = [Edge("A", "C", length // 2, "road"), Edge("C", "B", length // 2, "road")]
        check(f"detour-{length}", [direct, *detour], ticks, winners)

    check("paved", [Edge("A", "B", 80, "road"), *detour], 200, {"AB"})
    check("unfinished", [direct, *detour], 400, {"AB"})
    check("foot", [direct, *detour], 400, {"AB"}, {"snow": 4, "road": 4})
    check("foot-paved", [Edge("A", "B", 80, "road"), *detour], 400, {"AB"},
          {"snow": 4, "road": 4})
    mixed = [Edge("A", "C", 11, "snow"), Edge("C", "D", 21, "road", rise=3),
             Edge("D", "B", 17, "road"), Edge("A", "B", 40, "snow"),
             Edge("A", "E", 10, "road", rise=6), Edge("E", "B", 32, "road")]
    delays = {("A", "C", "D"): 2, ("C", "D", "B"): 3,
              ("B", "D", "C"): 3, ("D", "C", "A"): 2}
    check("mixed", mixed, 155, {"ACDB"}, delays=delays)
    check("bridge-down", [direct, Edge("A", "C", 60, "road", open=False),
                          Edge("C", "B", 60, "road")], 400, {"AB"})
    check("disconnected", [Edge("A", "B", 80, "road", open=False)], None, set())
    check("fractions", [Edge("A", "C", 1, "road"), Edge("C", "B", 1, "road")], 5, {"ACB"})


if __name__ == "__main__":
    main()
