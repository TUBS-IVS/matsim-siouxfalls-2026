"""Pt fare check of a MATSim run: the "pt fare" money events against the pt trips.

Reads the output directory of a run and prints
  - the pt trips: rows of *output_trips.csv.gz with main_mode pt,
  - the "pt fare" PersonMoneyEvents of *output_events.xml.gz: their number and the sum of their amounts,
  - the ratios fare events per pt trip and fare per pt trip.

Both files describe the last iteration. With the flat fare of 1.50 USD per trip, a run should show about one fare
event per pt trip and -1.50 USD per pt trip. The same numbers from a run of an older fare handler (same purpose
"pt fare") make the two comparable.

Usage (Python 3.10 or newer, standard library only):
    python scripts/check_pt_fare.py <output-directory> [--require]

--require exits with 1 unless there is at least one pt trip and at least one "pt fare" event (the CI smoke check).
"""

from __future__ import annotations

import argparse
import csv
import gzip
import io
import re
import sys
from pathlib import Path

PURPOSE = "pt fare"
_ATTRIBUTE = re.compile(r'(\w+)="([^"]*)"')


def single_file(output: Path, pattern: str) -> Path:
    """The one file of the pattern directly in the output directory (the run id, if any, is its prefix)."""
    files = sorted(output.glob(pattern))
    if len(files) != 1:
        raise SystemExit(f"expected exactly one {pattern} in {output}, found {[f.name for f in files]}")
    return files[0]


def count_pt_trips(trips_csv: Path) -> int:
    """Rows with main_mode pt in an output_trips.csv.gz (separator ';')."""
    with gzip.open(trips_csv, "rt", encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f, delimiter=";")
        if reader.fieldnames is None or "main_mode" not in reader.fieldnames:
            raise SystemExit(f"{trips_csv} has no main_mode column")
        return sum(1 for row in reader if row["main_mode"] == "pt")


def pt_fare_events(events_xml: Path, purpose: str = PURPOSE) -> tuple[int, float]:
    """Number and sum of the amounts of the personMoney events with the purpose; MATSim writes one event per line."""
    count = 0
    total = 0.0
    with gzip.open(events_xml, "rb") as raw:
        for line in io.TextIOWrapper(raw, encoding="utf-8"):
            if 'type="personMoney"' not in line:
                continue
            attributes = dict(_ATTRIBUTE.findall(line))
            if attributes.get("purpose") == purpose:
                count += 1
                total += float(attributes["amount"])
    return count, total


def summarize(output: Path) -> dict:
    trips = count_pt_trips(single_file(output, "*output_trips.csv.gz"))
    events, total = pt_fare_events(single_file(output, "*output_events.xml.gz"))
    return {
        "pt_trips": trips,
        "fare_events": events,
        "fare_sum": total,
        "fare_events_per_pt_trip": events / trips if trips else float("nan"),
        "fare_per_pt_trip": total / trips if trips else float("nan"),
    }


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("output", type=Path, help="output directory of a run")
    ap.add_argument("--require", action="store_true", help="fail unless pt trips > 0 and fare events > 0")
    a = ap.parse_args(argv)

    s = summarize(a.output)
    print(f"pt trips (main_mode pt):   {s['pt_trips']}")
    print(f"'{PURPOSE}' money events:   {s['fare_events']}")
    print(f"sum of their amounts:      {s['fare_sum']:.2f}")
    print(f"fare events per pt trip:   {s['fare_events_per_pt_trip']:.4f}")
    print(f"amount per pt trip:        {s['fare_per_pt_trip']:.4f}")
    if a.require and (s["pt_trips"] == 0 or s["fare_events"] == 0):
        print("FAILED: expected pt trips > 0 and 'pt fare' money events > 0", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
