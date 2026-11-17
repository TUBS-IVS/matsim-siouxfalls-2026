"""Check of the Line 2 south terminal edit (scenarios/siouxfalls-2026/PROVENANCE.md): inputs before against after.

Reads transitSchedule.xml.gz and network.xml.gz of two git revisions (default: 6441092, the last commit before the
edit, against HEAD) and prints
  - the distance between the last stop of one direction and the first stop of the other, for every line,
  - the last stops of Line2_r and whether its departures, its old stops and offsets and all other routes are unchanged,
  - the network links whose attributes changed,
and draws a before/after map of the Line 2 south terminal (docs/img/line2-south-terminal-before-after.png).

Usage, from the repository root:
  python scripts/verify_line2_terminal.py [--before REV] [--after REV] [--png FILE]
"""
import argparse
import gzip
import math
import subprocess
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("--before", default="6441092", help="git revision before the edit (default 6441092)")
parser.add_argument("--after", default="HEAD", help="git revision after the edit (default HEAD)")
parser.add_argument("--png", default="line2-south-terminal-before-after.png", help="map to write")
parser.add_argument("--repo", default=".", help="repository root (default: the working directory)")
args = parser.parse_args()
REPO, PNG, BEFORE, AFTER = args.repo, args.png, args.before, args.after
DIR = "scenarios/siouxfalls-2026/"


def load(ref, name):
    raw = subprocess.run(["git", "-C", REPO, "show", f"{ref}:{DIR}{name}"], capture_output=True, check=True).stdout
    return ET.fromstring(gzip.decompress(raw))


def schedule(ref):
    root = load(ref, "transitSchedule.xml.gz")
    stops = {s.get("id"): s.attrib for s in root.find("transitStops")}
    lines = {}
    for line in root.findall("transitLine"):
        route = line.find("transitRoute")
        lines[line.get("id")] = {
            "stops": [p.attrib for p in route.find("routeProfile")],
            "links": [l.get("refId") for l in route.find("route")],
            "departures": [(d.get("departureTime"), d.get("vehicleRefId")) for d in route.find("departures")],
        }
    return stops, lines


def network(ref):
    root = load(ref, "network.xml.gz")
    nodes = {n.get("id"): (float(n.get("x")), float(n.get("y"))) for n in root.find("nodes")}
    links = {l.get("id"): l.attrib for l in root.find("links")}
    return nodes, links


def dist(stops, a, b):
    return math.hypot(float(stops[a]["x"]) - float(stops[b]["x"]), float(stops[a]["y"]) - float(stops[b]["y"]))


data = {ref: (schedule(ref), network(ref)) for ref in (BEFORE, AFTER)}

print("1) Distance between the terminal stops of the two directions (m)")
print(f"   {'line':6} {'terminal':26} {'before':>8} {'after':>8}")
for k in range(1, 6):
    for end, (a_line, b_line) in (("fwd end / rev start", (f"Line{k}", f"Line{k}_r")),
                                  ("rev end / fwd start", (f"Line{k}_r", f"Line{k}"))):
        row = []
        for ref in (BEFORE, AFTER):
            (stops, lines), _ = data[ref]
            a, b = lines[a_line]["stops"][-1]["refId"], lines[b_line]["stops"][0]["refId"]
            row.append((a, b, dist(stops, a, b)))
        flag = "   <-- fixed" if row[0][2] > 25 and row[1][2] <= 25 else ("   <-- STILL APART" if row[1][2] > 25 else "")
        print(f"   Line{k:<2} {end:20} {row[0][2]:8.0f} {row[1][2]:8.0f}   ({row[0][0]}/{row[0][1]} -> {row[1][0]}/{row[1][1]}){flag}")

print("\n2) Line2_r: last stops and timetable")
for ref in (BEFORE, AFTER):
    (stops, lines), _ = data[ref]
    r = lines["Line2_r"]
    print(f"   {ref:8} {len(r['stops'])} stops, last three: "
          + ", ".join(f"{s['refId']} @ {s['arrivalOffset']}" for s in r["stops"][-3:]))
(sb, lb), _ = data[BEFORE]
(sa, la), _ = data[AFTER]
same_deps = lb["Line2_r"]["departures"] == la["Line2_r"]["departures"]
same_offsets = lb["Line2_r"]["stops"] == la["Line2_r"]["stops"][:-1]
others_same = all(lb[l] == la[l] for l in lb if l != "Line2_r")
print(f"   departures identical (time + vehicle, {len(la['Line2_r']['departures'])}): {same_deps}")
print(f"   the 23 old stops and offsets identical: {same_offsets}")
print(f"   all other 9 routes identical: {others_same}")

print("\n3) Network links whose attributes changed")
(_, (nb, lkb)), (_, (na, lka)) = data[BEFORE], data[AFTER]
changed = [i for i in lka if lka[i] != lkb.get(i)]
for i in changed:
    diff = {k: (lkb[i].get(k), lka[i][k]) for k in lka[i] if lka[i][k] != lkb[i].get(k)}
    print(f"   {i:18} {diff}")
print(f"   {len(changed)} of {len(lka)} links changed; links added/removed: {set(lka) ^ set(lkb) or 'none'}")

# ---- map of the south terminal
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

fig, axes = plt.subplots(1, 2, figsize=(11, 6.5), sharex=True, sharey=True)
for ax, ref, title in zip(axes, (BEFORE, AFTER), (f"Before ({BEFORE})", f"After ({AFTER})")):
    (stops, lines), (nodes, links) = data[ref]
    for line, colour, dx in (("Line2", "tab:blue", 6), ("Line2_r", "tab:red", -6)):
        for lid in lines[line]["links"]:
            a, b = nodes[links[lid]["from"]], nodes[links[lid]["to"]]
            ax.plot([a[0] + dx, b[0] + dx], [a[1], b[1]], color=colour, lw=2.5, alpha=0.8,
                    label=line if lid == lines[line]["links"][0] else None)
        for s in lines[line]["stops"]:
            st = stops[s["refId"]]
            x, y = float(st["x"]), float(st["y"])
            ax.plot(x + dx, y, "o", color=colour, ms=8, mec="black")
            ax.annotate(f"{s['refId']}\n{s['arrivalOffset'][3:]}", (x + dx, y), xytext=(14 if dx > 0 else -14, 0),
                        textcoords="offset points", ha="left" if dx > 0 else "right", va="center", fontsize=8,
                        color=colour)
    end, start = lines["Line2_r"]["stops"][-1]["refId"], lines["Line2"]["stops"][0]["refId"]
    d = dist(stops, end, start)
    ax.set_title(f"{title}\nLine2_r ends at {end}, Line2 starts at {start}: {d:.0f} m apart", fontsize=10)
    ax.set_xlim(683150, 683600)
    ax.set_ylim(4820380, 4821750)
    ax.set_aspect("equal")
    ax.grid(alpha=0.3)
    ax.ticklabel_format(useOffset=False, style="plain")
    ax.set_xlabel("x (m, EPSG:26914)")
axes[0].set_ylabel("y (m, EPSG:26914)")
axes[0].legend(loc="upper left", fontsize=8)
fig.suptitle("Line 2 south terminal (directions drawn 6 m apart for readability; labels: stop id and mm:ss offset)",
             fontsize=10)
fig.tight_layout()
fig.savefig(PNG, dpi=130)
print(f"\nmap written to {PNG}")
