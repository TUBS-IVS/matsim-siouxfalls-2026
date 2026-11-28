"""Compare all seven MATSim input XML files to the blobs of a base revision."""

import argparse
import gzip
import hashlib
import subprocess
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
SCENARIO = "scenarios/siouxfalls-2026"
INPUTS = (
    "config.xml",
    "network.xml.gz",
    "transitSchedule.xml.gz",
    "vehicles.xml",
    "Siouxfalls_vehicles.xml",
    "facilities.xml.gz",
    "population.xml.gz",
)


def xml_digest(name, data):
    if name.endswith(".gz"):
        data = gzip.decompress(data)
    return hashlib.sha256(data.replace(b"\r\n", b"\n")).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="rebuilt scenario directory")
    parser.add_argument("revision", help="Git commit or tag with the reference scenario")
    args = parser.parse_args()
    revision = subprocess.check_output(
        ["git", "rev-parse", "--verify", args.revision + "^{commit}"], cwd=REPO, text=True
    ).strip()
    print(f"Reference commit {revision}")
    matches = True
    for name in INPUTS:
        reference = subprocess.check_output(["git", "show", f"{revision}:{SCENARIO}/{name}"], cwd=REPO)
        expected = xml_digest(name, reference)
        path = args.directory / name
        actual = xml_digest(name, path.read_bytes()) if path.is_file() else "missing"
        if actual == expected:
            print(f"OK {name} {actual}")
        else:
            print(f"FAIL {name} expected {expected}, got {actual}")
            matches = False
    return 0 if matches else 1


if __name__ == "__main__":
    raise SystemExit(main())
