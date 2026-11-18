import gzip
import json
from pathlib import Path

import pytest

from bus_line_map import GAP_MAX_METERS, TEMPLATE, build, main, render

REPO = Path(__file__).resolve().parents[1]
SCENARIO = REPO / "scenarios" / "siouxfalls-2026"

# A straight road of 4 nodes, 100 m apart (west to east), with a link in each direction between neighbours.
NETWORK = """<?xml version="1.0" encoding="UTF-8"?>
<network><nodes>
<node id="a" x="0" y="0"/><node id="b" x="100" y="0"/><node id="c" x="200" y="0"/><node id="d" x="300" y="0"/>
</nodes><links>
<link id="ab" from="a" to="b" length="100" freespeed="10" capacity="600" permlanes="1" oneway="1" modes="bus,car,pt"/>
<link id="bc" from="b" to="c" length="100" freespeed="10" capacity="600" permlanes="1" oneway="1" modes="bus,car,pt"/>
<link id="cd" from="c" to="d" length="100" freespeed="10" capacity="600" permlanes="1" oneway="1" modes="car"/>
<link id="dc" from="d" to="c" length="100" freespeed="10" capacity="600" permlanes="1" oneway="1" modes="car"/>
<link id="cb" from="c" to="b" length="100" freespeed="10" capacity="600" permlanes="1" oneway="1" modes="bus,car,pt"/>
<link id="ba" from="b" to="a" length="100" freespeed="10" capacity="600" permlanes="1" oneway="1" modes="bus,car,pt"/>
</links></network>"""


def schedule(reverse_stops: list[str], reverse_links: list[str], reverse_route: str = "sC_rtosA_r") -> str:
    """Line1 runs a -> c (stops sA, sC); Line1_r runs back with the given stops and links."""
    stop = lambda s: f'<stop refId="{s}" arrivalOffset="00:00:00" departureOffset="00:0{reverse_stops.index(s) if s in reverse_stops else 0}:00"/>'
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<transitSchedule><transitStops>
<stopFacility id="sA" x="0" y="0" linkRefId="ab"/><stopFacility id="sC" x="200" y="0" linkRefId="bc"/>
<stopFacility id="sC_r" x="200" y="5" linkRefId="cb"/><stopFacility id="sB_r" x="100" y="5" linkRefId="ba"/>
<stopFacility id="sA_r" x="0" y="5" linkRefId="ba"/>
</transitStops>
<transitLine id="Line1"><transitRoute id="sAtosC"><transportMode>bus</transportMode><routeProfile>
<stop refId="sA" arrivalOffset="00:00:00" departureOffset="00:00:00"/><stop refId="sC" arrivalOffset="00:02:00" departureOffset="00:02:00"/>
</routeProfile><route><link refId="ab"/><link refId="bc"/></route>
<departures><departure id="1" departureTime="06:00:00"/></departures></transitRoute></transitLine>
<transitLine id="Line1_r"><transitRoute id="{reverse_route}"><transportMode>bus</transportMode><routeProfile>
{''.join(stop(s) for s in reverse_stops)}
</routeProfile><route>{''.join(f'<link refId="{l}"/>' for l in reverse_links)}</route>
<departures><departure id="1" departureTime="06:00:00"/><departure id="2" departureTime="07:00:00"/></departures></transitRoute></transitLine>
</transitSchedule>"""


def gz(text: str) -> bytes:
    return gzip.compress(text.encode())


FIXED = schedule(["sC_r", "sA_r"], ["cb", "ba"])            # the reverse line ends 5 m from where Line1 starts
SHORT = schedule(["sC_r", "sB_r"], ["cb", "ba"], "sC_rtosB_r")   # the reverse line ends 100 m from it


def test_both_directions_their_stops_and_the_terminal_gaps_are_found():
    data = build(gz(NETWORK), gz(FIXED))
    assert [p["line"] for p in data["pairs"]] == ["Line1"]
    fwd, rev = data["pairs"][0]["dirs"]
    assert [s["id"] for s in fwd["stops"]] == ["sA", "sC"]
    assert [s["id"] for s in rev["stops"]] == ["sC_r", "sA_r"]
    assert rev["departures"] == 2 and fwd["lengthKm"] == 0.2
    assert [(g["a"], g["b"], g["m"], g["ok"]) for g in data["pairs"][0]["gaps"]] == [
        ("Line1", "Line1_r", 5.0, True), ("Line1_r", "Line1", 5.0, True)]
    assert rev["stops"][0]["near"] == "sC" and rev["stops"][0]["nearDist"] == 5
    assert data["counts"] == dict(nodes=4, links=6, busLinks=4, stops=5)
    assert data["befores"] == [] and data["unpaired"] == []


def test_a_gap_over_the_limit_is_marked():
    gaps = build(gz(NETWORK), gz(SHORT))["pairs"][0]["gaps"]
    assert gaps[1]["m"] == pytest.approx(100.1, abs=0.05) and gaps[1]["ok"] is False


def test_the_directions_are_drawn_apart():
    fwd, rev = build(gz(NETWORK), gz(FIXED))["pairs"][0]["dirs"]
    # eastwards drawn south of the road (larger SVG y), westwards north of it: right of the travel direction
    assert all(p[1] > 0 for p in fwd["path"]) and all(p[1] < 0 for p in rev["path"])


def test_a_direction_that_changed_since_before_is_drawn_as_it_was():
    data = build(gz(NETWORK), gz(FIXED), before=gz(SHORT), before_rev="abc1234")
    assert [b["dir"] for b in data["befores"]] == ["Line1_r"]
    b = data["befores"][0]
    assert (b["first"], b["last"], b["route"]) == ("sC_r", "sB_r", "sC_rtosB_r")
    assert [(g["end"], g["aStop"], g["ok"]) for g in b["gaps"]] == [("last", "sB_r", False)]


def test_a_route_id_that_names_other_terminals_is_flagged():
    stale = schedule(["sC_r", "sA_r"], ["cb", "ba"], "sC_rtosB_r")   # extended to sA_r, id kept
    _, rev = build(gz(NETWORK), gz(stale))["pairs"][0]["dirs"]
    assert rev["routeIdMismatch"] is True
    _, rev = build(gz(NETWORK), gz(FIXED))["pairs"][0]["dirs"]
    assert rev["routeIdMismatch"] is False


def test_the_page_carries_the_data():
    data = build(gz(NETWORK), gz(FIXED))
    html = render(data, TEMPLATE.read_text(encoding="utf-8"))
    payload = html.split('<script type="application/json" id="data">')[1].split("</script>")[0]
    assert json.loads(payload)["pairs"][0]["line"] == "Line1"


def test_the_lines_of_the_scenario_pair_up_and_meet(tmp_path):
    """The scenario itself: five lines with a reverse line each, every terminal gap within the limit."""
    out = tmp_path / "map.html"
    assert main(["--repo", str(REPO), "--out", str(out)]) == 0
    data = build((SCENARIO / "network.xml.gz").read_bytes(), (SCENARIO / "transitSchedule.xml.gz").read_bytes())
    assert len(data["pairs"]) == 5 and data["unpaired"] == []
    assert all(g["m"] <= GAP_MAX_METERS for p in data["pairs"] for g in p["gaps"])
    assert out.stat().st_size > 100_000
