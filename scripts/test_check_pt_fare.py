import gzip
from pathlib import Path

import pytest

from check_pt_fare import main, summarize

EVENTS = """<?xml version="1.0" encoding="utf-8"?>
<events version="1.0">
\t<event time="100.0" type="actstart" person="a" link="1" actType="pt interaction"  />
\t<event time="200.0" type="personMoney" person="a" amount="-1.5" purpose="pt fare" transactionPartner="pt operator"  />
\t<event time="300.0" type="personMoney" person="b" amount="-2.0" purpose="toll"  />
\t<event time="400.0" type="personMoney" person="b" amount="-1.5" purpose="pt fare" transactionPartner="pt operator"  />
</events>
"""

TRIPS = "person;trip_number;trip_id;main_mode;longest_distance_mode\na;1;a_1;pt;pt\nb;1;b_1;pt;pt\nb;2;b_2;car;car\n"


def write_run(directory: Path, events: str = EVENTS, trips: str = TRIPS, run_id: str = "007") -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    with gzip.open(directory / f"{run_id}.output_events.xml.gz", "wt", encoding="utf-8") as f:
        f.write(events)
    with gzip.open(directory / f"{run_id}.output_trips.csv.gz", "wt", encoding="utf-8") as f:
        f.write(trips)
    return directory


def test_the_fare_events_and_the_pt_trips_are_counted(tmp_path):
    s = summarize(write_run(tmp_path / "run"))

    assert s["pt_trips"] == 2
    assert s["fare_events"] == 2
    assert s["fare_sum"] == pytest.approx(-3.0)
    assert s["fare_events_per_pt_trip"] == pytest.approx(1.0)
    assert s["fare_per_pt_trip"] == pytest.approx(-1.5)


def test_require_fails_without_fare_events(tmp_path, capsys):
    run = write_run(tmp_path / "run", events='<events version="1.0">\n</events>\n')

    assert main([str(run)]) == 0
    assert main([str(run), "--require"]) == 1


def test_require_passes_with_trips_and_fares(tmp_path):
    assert main([str(write_run(tmp_path / "run")), "--require"]) == 0


def test_a_missing_file_stops_the_check(tmp_path):
    (tmp_path / "empty").mkdir()
    with pytest.raises(SystemExit, match="output_trips"):
        summarize(tmp_path / "empty")
