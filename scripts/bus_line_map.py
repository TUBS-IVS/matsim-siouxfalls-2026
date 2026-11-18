"""Interactive map of the bus lines of scenarios/siouxfalls-2026: every line in both directions, its stops, and the
gap between where one direction ends and the other starts.

Writes one self-contained HTML page (template: bus_line_map.html next to this script) with
  - the road network (links open to bus darker than car-only links),
  - each line X (solid) and its reverse X_r (dashed), drawn 14 m to the right of the travel direction, with arrows,
  - every stop (dot: X, ring: X_r) and, on click, its position, offset and the nearest stop of the other direction,
  - the terminal gaps (last stop of one direction to first stop of the other), green up to 25 m, the limit of
    SiouxFallsInputsTest.everyLineEndsWhereItsReverseLineStarts, red above,
  - with --before REV: every direction whose stops or links differ from REV, drawn as it was at REV.

Usage (Python 3.10 or newer, standard library only), from the repository root:
    python scripts/bus_line_map.py [--before REV] [--out FILE]
Default output: target/bus-line-map.html. Open it in a browser; it needs no server. The script also prints every
direction and terminal gap, and exits with 1 if a gap is over 25 m.
"""
from __future__ import annotations

import argparse
import gzip
import json
import math
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SCENARIO = Path("scenarios/siouxfalls-2026")
TEMPLATE = Path(__file__).with_name("bus_line_map.html")
GAP_MAX_METERS = 25.0   # SiouxFallsInputsTest.TERMINAL_PAIR_MAX_DISTANCE_METERS
OFFSET_METERS = 14.0    # each direction is drawn this far to the right of its travel direction
ARROW_EVERY_METERS = 450.0


# ---- reading ---------------------------------------------------------------------------------------------------

def read_network(data: bytes) -> tuple[dict, dict]:
    root = ET.fromstring(gzip.decompress(data))
    nodes = {n.get("id"): (float(n.get("x")), float(n.get("y"))) for n in root.find("nodes")}
    links = {l.get("id"): dict(frm=l.get("from"), to=l.get("to"), length=float(l.get("length")),
                               modes=set(l.get("modes", "").split(",")))
             for l in root.find("links")}
    return nodes, links


def read_schedule(data: bytes) -> tuple[dict, dict]:
    root = ET.fromstring(gzip.decompress(data))
    stops = {s.get("id"): (float(s.get("x")), float(s.get("y"))) for s in root.find("transitStops")}
    lines = {}
    for line in root.findall("transitLine"):
        routes = line.findall("transitRoute")
        if len(routes) != 1:
            raise ValueError(f"{line.get('id')}: expected one transit route, found {len(routes)}")
        r = routes[0]
        departures = r.find("departures")
        lines[line.get("id")] = dict(
            route=r.get("id"),
            stops=[(s.get("refId"), s.get("departureOffset") or s.get("arrivalOffset") or "")
                   for s in r.find("routeProfile")],
            links=[l.get("refId") for l in r.find("route")],
            departures=0 if departures is None else len(departures),
        )
    return stops, lines


# ---- geometry --------------------------------------------------------------------------------------------------

def path_of(link_ids: list[str], nodes: dict, links: dict) -> list[tuple[float, float]]:
    if not link_ids:
        return []
    pts = [nodes[links[link_ids[0]]["frm"]]]
    for lid in link_ids:
        p = nodes[links[lid]["to"]]
        if p != pts[-1]:
            pts.append(p)
    return pts


def offset_path(pts, d: float):
    """The polyline shifted d metres to the right of its direction (y up), mitred at the joins, mitre capped."""
    if len(pts) < 2:
        return list(pts)
    normals = []
    for (x1, y1), (x2, y2) in zip(pts, pts[1:]):
        length = math.hypot(x2 - x1, y2 - y1) or 1.0
        normals.append(((y2 - y1) / length, -(x2 - x1) / length))
    out = []
    for i, (x, y) in enumerate(pts):
        if i == 0:
            n = normals[0]
        elif i == len(pts) - 1:
            n = normals[-1]
        else:
            a, b = normals[i - 1], normals[i]
            n = (a[0] + b[0], a[1] + b[1])
            ln = math.hypot(*n)
            if ln < 1e-6:
                n = a
            else:
                half = max(ln / 2, 0.35)
                n = (n[0] / ln / half, n[1] / ln / half)
        out.append((x + d * n[0], y + d * n[1]))
    return out


def dist(a, b) -> float:
    return math.hypot(a[0] - b[0], a[1] - b[1])


def seconds(hms: str) -> int:
    h, m, s = (int(v) for v in hms.split(":"))
    return h * 3600 + m * 60 + s


# ---- the page data ---------------------------------------------------------------------------------------------

def build(network: bytes, schedule: bytes, before: bytes | None = None, before_rev: str | None = None,
          source: str = "") -> dict:
    """Everything the page draws, in SVG coordinates (metres, x from the west edge, y down from the north edge)."""
    nodes, links = read_network(network)
    stops, lines = read_schedule(schedule)
    xs = [p[0] for p in nodes.values()]
    ys = [p[1] for p in nodes.values()]
    x0, y1 = min(xs), max(ys)

    def sv(p):
        return [round(p[0] - x0, 1), round(y1 - p[1], 1)]

    def arrows(pts):
        out, acc = [], ARROW_EVERY_METERS / 2
        for (xa, ya), (xb, yb) in zip(pts, pts[1:]):
            seg = math.hypot(xb - xa, yb - ya)
            while seg > 0 and acc <= seg:
                t = acc / seg
                out.append([*sv((xa + t * (xb - xa), ya + t * (yb - ya))), round(math.degrees(math.atan2(-(yb - ya), xb - xa)))])
                acc += ARROW_EVERY_METERS
            acc -= seg
        return out

    # the network: one segment per node pair, "bus" if a link in either direction allows bus
    segments: dict[tuple[str, str], bool] = {}
    for l in links.values():
        key = tuple(sorted((l["frm"], l["to"])))
        segments[key] = segments.get(key, False) or "bus" in l["modes"]
    car, bus = [], []
    for (a, b), is_bus in segments.items():
        pa, pb = sv(nodes[a]), sv(nodes[b])
        (bus if is_bus else car).append(f"M{pa[0]:.0f} {pa[1]:.0f}L{pb[0]:.0f} {pb[1]:.0f}")

    def direction(lid, other):
        line = lines[lid]
        pts = offset_path(path_of(line["links"], nodes, links), OFFSET_METERS)
        other_ids = [s for s, _ in lines[other]["stops"]]
        rows = []
        for i, (sid, off) in enumerate(line["stops"]):
            near = min(other_ids, key=lambda o: dist(stops[sid], stops[o]))
            rows.append(dict(id=sid, seq=i + 1, offset=off, xy=sv(stops[sid]), near=near,
                             nearDist=round(dist(stops[sid], stops[near]))))
        m = re.fullmatch(r"(.+)to(.+)", line["route"])
        named = None if not m else dict(first=m.group(1), last=m.group(2))
        return dict(id=lid, route=line["route"], departures=line["departures"],
                    lengthKm=round(sum(links[l]["length"] for l in line["links"]) / 1000, 2),
                    minutes=round(seconds(line["stops"][-1][1]) / 60, 1) if line["stops"][-1][1] else None,
                    path=[sv(p) for p in pts], arrows=arrows(pts), stops=rows,
                    routeIdMismatch=bool(named and (named["first"] != rows[0]["id"] or named["last"] != rows[-1]["id"])))

    def gap(a, b, lines_, stops_):
        end, start = lines_[a]["stops"][-1][0], lines_[b]["stops"][0][0]
        m = round(dist(stops_[end], stops_[start]), 1)
        return dict(a=a, aStop=end, b=b, bStop=start, m=m, ok=m <= GAP_MAX_METERS, xy=[sv(stops_[end]), sv(stops_[start])])

    pairs = []
    for lid in sorted(l for l in lines if not l.endswith("_r") and l + "_r" in lines):
        rid = lid + "_r"
        pairs.append(dict(line=lid, dirs=[direction(lid, rid), direction(rid, lid)],
                          gaps=[gap(lid, rid, lines, stops), gap(rid, lid, lines, stops)]))
    unpaired = sorted(set(lines) - {d["id"] for p in pairs for d in p["dirs"]})

    befores = []
    if before is not None:
        old_stops, old_lines = read_schedule(before)
        for p in pairs:
            for d in p["dirs"]:
                lid, old = d["id"], old_lines.get(d["id"])
                new = lines[lid]
                if old is None or (old["links"] == new["links"] and [s for s, _ in old["stops"]] == [s for s, _ in new["stops"]]):
                    continue
                other = lid[:-2] if lid.endswith("_r") else lid + "_r"
                if not all(l in links for l in old["links"]) or other not in old_lines:
                    continue
                pts = offset_path(path_of(old["links"], nodes, links), OFFSET_METERS)
                b = dict(dir=lid, line=p["line"], route=old["route"], nStops=len(old["stops"]), path=[sv(q) for q in pts],
                         first=old["stops"][0][0], last=old["stops"][-1][0], gaps=[])
                if old["stops"][-1][0] != new["stops"][-1][0]:
                    b["gaps"].append(dict(gap(lid, other, old_lines, old_stops), end="last"))
                if old["stops"][0][0] != new["stops"][0][0]:
                    b["gaps"].append(dict(gap(other, lid, old_lines, old_stops), end="first"))
                befores.append(b)

    return dict(source=source, beforeRev=before_rev, width=round(max(xs) - x0), height=round(y1 - min(ys)),
                crs="EPSG:26914", gapMax=GAP_MAX_METERS, offset=OFFSET_METERS,
                counts=dict(nodes=len(nodes), links=len(links), busLinks=sum("bus" in l["modes"] for l in links.values()),
                            stops=len(stops)),
                car=" ".join(car), bus=" ".join(bus), pairs=pairs, unpaired=unpaired, befores=befores)


def render(data: dict, template: str) -> str:
    payload = json.dumps(data, separators=(",", ":")).replace("</", "<\\/")
    if template.count("/*DATA*/") != 1:
        raise ValueError("the template needs exactly one /*DATA*/ placeholder")
    return template.replace("/*DATA*/", payload)


# ---- command line ----------------------------------------------------------------------------------------------

def git(repo: Path, *args: str) -> bytes:
    return subprocess.run(["git", "-C", str(repo), *args], capture_output=True, check=True).stdout


def describe_source(repo: Path) -> str:
    try:
        sha = git(repo, "rev-parse", "--short", "HEAD").decode().strip()
        branch = git(repo, "rev-parse", "--abbrev-ref", "HEAD").decode().strip()
        dirty = git(repo, "status", "--porcelain", "--", str(SCENARIO)).decode().strip()
        return f"{branch} at {sha}" + (", with uncommitted changes to the inputs" if dirty else "")
    except (OSError, subprocess.CalledProcessError):
        return "working tree"


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", type=Path, default=Path("."), help="repository root (default: the working directory)")
    ap.add_argument("--before", metavar="REV", help="git revision to compare with: changed directions are drawn as they were")
    ap.add_argument("--out", type=Path, default=Path("target/bus-line-map.html"), help="page to write")
    a = ap.parse_args(argv)

    scenario = a.repo / SCENARIO
    before = git(a.repo, "show", f"{a.before}:{SCENARIO.as_posix()}/transitSchedule.xml.gz") if a.before else None
    data = build((scenario / "network.xml.gz").read_bytes(), (scenario / "transitSchedule.xml.gz").read_bytes(),
                 before, a.before, describe_source(a.repo))
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(render(data, TEMPLATE.read_text(encoding="utf-8")), encoding="utf-8")

    print(f"{a.out}: {a.out.stat().st_size / 1e6:.2f} MB, inputs {data['source']}")
    for p in data["pairs"]:
        for d in p["dirs"]:
            print(f"  {d['id']:8} {d['route']:12} {len(d['stops']):3} stops {d['lengthKm']:6.2f} km  "
                  f"{d['stops'][0]['id']} -> {d['stops'][-1]['id']}" + ("  (route id names other stops)" if d["routeIdMismatch"] else ""))
        for g in p["gaps"]:
            print(f"    {g['a']} ends at {g['aStop']}, {g['b']} starts at {g['bStop']}: {g['m']} m"
                  + ("" if g["ok"] else f"  OVER {GAP_MAX_METERS:.0f} m"))
    if data["unpaired"]:
        print("  lines without a reverse line: " + ", ".join(data["unpaired"]))
    for b in data["befores"]:
        print(f"  changed since {a.before}: {b['dir']} (was {b['first']} -> {b['last']}, {b['nStops']} stops)"
              + "".join(f"; then {g['a']} ended {g['m']} m from the start of {g['b']}" for g in b["gaps"] if g["end"] == "last"))
    bad = [g for p in data["pairs"] for g in p["gaps"] if not g["ok"]]
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
