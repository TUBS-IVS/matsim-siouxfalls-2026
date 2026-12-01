# Provenance: Sioux Falls 2026 inputs

The inputs of this directory went through two copies, and nothing was regenerated (one edit since, see "Edit: Line 2
south terminal" below):

1. `matsim-siouxfalls-ptopt` (TUBS-IVS) built and calibrated the scenario (OSM network, facilities, transit,
   population). Commit `a580ee21af6eee68424e6f3d1a6ad8014f693751` (2026-10-15), directories `scenarios/siouxfalls-osm/`
   and `scenarios/siouxfalls-2014/Siouxfalls_vehicles.xml`.
2. `matsim-cablecar` (TUBS-IVS) copied them to `scenarios/siouxfalls/` and changed the prices (cable car v2, see
   "Price edits" below).
3. This repository copied them from `matsim-cablecar`, commit `d1875a8381de51fab281c8393e643d7b1c8bcc71`
   (branch `feat/v2-phase5`, 2026-10-31). The data files are the same on its `main`,
   `016e25b2be1c48ddd80eea933aff2caf88d5ad2f`.

## Generator sources

The OSM and bus generators and their tests were imported from
[PT-Opt commit b34dad24378bfb140e0421aa258ab56bd5c62667](https://github.com/TUBS-IVS/matsim-siouxfalls-ptopt/tree/b34dad24378bfb140e0421aa258ab56bd5c62667).
They now live in `org.matsim.prepare.osm` and `org.matsim.prepare.transit`. Their default output
directory is `target/siouxfalls-rebuild`. The historical provenance files below record the paths and
generator names at the time of the original build.

- The [2014 source scenario](https://github.com/matsim-org/matsim-libs/tree/2026.0/examples/scenarios/siouxfalls-2014)
  of Chakirov and Fourie is in [`../siouxfalls-2014/`](../siouxfalls-2014/README.txt). Run
  `scripts/fetch-scenario.ps1` to recover missing files and verify the local copies against
  [`SHA256SUMS`](../siouxfalls-2014/SHA256SUMS).
- The input from [Geofabrik](https://download.geofabrik.de/north-america/us/south-dakota.html) is
  `south-dakota-260924.osm.pbf`. Run `scripts/fetch-osm.ps1` to fetch and verify it against
  [`osm-extract.sha256`](osm-extract.sha256). If Geofabrik has retired that dated download, place an
  archived copy under `osm/` in this directory and run the same checksum check. OSM data are
  © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), licensed under ODbL.
- `network-car.xml.gz` is the road-only intermediate from the same PT-Opt commit. It is the input
  to the bus generator and its SHA-256 is recorded as `s1_network_sha256` in
  [`transit.provenance.txt`](transit.provenance.txt). The bus rebuild test checks the network
  and timetable fingerprints recorded there before the Line 2 terminal extension.

## Release v2026.4

The calibrated timetable coordinates Downtown, South and East on the five modeled lines. It contains
134 stops, 10 directional routes and 740 departures. The schedule assigns 740 distinct vehicles from
the 2014 fleet. The source demand, facilities, road topology, car cost and flat bus fare carry over
from v2026.3. The South hub extension adds bus access on existing road links.
The [study archive](../../docs/calibration-data/bustakt-knoten-case1/) records the hub platforms, timetable and mode constants.
The equilibrium plans are the final output of run 008, iteration 500.

## Rebuild the base inputs

Run these commands from the repository root with PowerShell, JDK 25, Git and Python 3.
Choose an empty or new output directory. Both fetch scripts verify the source checksums and reuse
local files. For the dated OSM extract, the archive location is described above.

```powershell
./scripts/fetch-scenario.ps1
./scripts/fetch-osm.ps1
./mvnw.cmd -B -Prunner -DskipTests package
$runner = (Get-Item "target/matsim-siouxfalls-2026-*-runner.jar").FullName
$out = "target/rebuilt-base"
java -Xmx5g "-Dmatsim.preferLocalDtds=true" -cp $runner org.matsim.prepare.RebuildSiouxFalls2026 $out
python scripts/check_rebuilt_inputs.py $out v2026.4
```

The builder writes the OSM road network and the mapped 2014 bus service under
`intermediate/`. It assigns facilities to that generated network, then runs
`ExtendRouteToTerminal` on the intermediate network and schedule. MATSim validates the
historical terminal extension. The builder copies the versioned, optimized timetable, opens its route links to buses
and validates the schedule on the rebuilt road network. The 2014 population supplies the initial
plans. The generated `vehicles.xml` defines the car type for QSim. The 2014 fleet is copied to
`Siouxfalls_vehicles.xml` and supplies the buses referenced by the departures. The builder
copies the versioned `config.xml` with its calibrated parameters. Equilibrium plans from the
calibration run are distributed as a separate release asset.

The comparison reads the seven runtime input files from Git at the supplied revision
(here the v2026.4 tag). It compares SHA-256 over the complete XML after decompression
and CRLF normalization. This covers all link attributes, stop coordinates and link references,
ordered route paths, offsets, departures, vehicle assignments and types, facility activity
options, and every person's plans and activities. A missing or different file gives a nonzero
exit status.

The migration rebuild matched v2026.2 on all seven files. The network had 6,940 nodes and
17,445 links. The schedule contained 134 stops, 10 routes and 2,040 departures, each assigned
its own bus. The terminal validator reported zero errors and zero warnings after extending
`Line2_r` by 306.9 m to `65_1_r`. The demand covered 24,718 facilities and 84,110 persons with
252,330 activities. Comparing the same rebuild to the revision before the terminal edit
(`6441092`) detected differences in exactly the network and schedule.

## Files

SHA-256 of the file content with LF line ends (the git blob). The copies equal the source except `config.xml`,
`network.xml.gz` and `transitSchedule.xml.gz`.

| File | Size in the source (bytes) | SHA-256 (source = copy) |
|---|---|---|
| `network.xml.gz` | 548344 | source `cddd13ecae2fcb9260f08da2e38445e59c2abe4ece39f22c8fe610ef1b590489`, edited, see "Edit: Line 2 south terminal" |
| `population.xml.gz` | 4794937 | `a457578792eb93ea0590d9ceb30df9e253104c8d0e71e5db9efb8dcbddae13bd` |
| `facilities.xml.gz` | 502007 | `40020af4f44123bd9b5d86b48d2f3aa15037dd3d72a54a83b1f80880e462da3a` |
| `transitSchedule.xml.gz` | 18409 | source `1d53da7d1c1a7dcfe61200b8bea921b2f8064c8a745c0401da3edd91637e258e`, edited, see "Edit: Line 2 south terminal" |
| `vehicles.xml` | 602 | `d8b6c8bb6d3d68f35c7c5fbfdd8b2703171d7738fa5a33c62ebc2004ea0c17d5` |
| `Siouxfalls_vehicles.xml` | 109701 | `560bd51466eda41a616cadc3535cebf8faefb6558fdfe6cc3948670c38fd702a` |
| `facilities.provenance.txt` | 1071 | `ddce015dad0e0930a10d645eaae0a24144b4d0783f7403b3ebd978860f481dcf` |
| `network-car.provenance.txt` | 1849 | `64029fc9f0b52366931f46334bcc173372a26793eac038fbb6aa1f2b7a77992c` |
| `population.provenance.txt` | 532 | `ba887cebe0698cd9770578f9a8f446f68374a86ecb07e92a8c6e09e6f302b7ce` |
| `transit.provenance.txt` | 5845 | `374ff6b33907f7919b40eb75869272c31dba831fd1fd99dbfa2ab63b18e56274` |
| `vehicles.provenance.txt` | 410 | `77241a5004cf79000256a8fbecaf27f79f81c98c5cc2cb57c4d0876e5973c88f` |
| `config.xml` | 9682 | source `3147c6425b826f4760fd84ff41e059239d4a9a01b6b83c7b1e3e068ced7c4a07`, edited, see below |

The `*.provenance.txt` files were written by the ptopt generators; the paths in them are paths of the ptopt
repository at generation time. `config-feeder.provenance.txt` of the earlier copies is not copied: it describes the
feeder config of ptopt, which is not part of this base.

## The config: history

### First copy (matsim-cablecar from ptopt)

Module `transit`, `vehiclesFile`: `../siouxfalls-2014/Siouxfalls_vehicles.xml` became `Siouxfalls_vehicles.xml`.

The calibrated mode constants of ptopt (study `sf26-d13-case1`, run 007, without any pt fare and with the car price
0.40 USD per km):

| Mode | Constant |
|---|---|
| car | -0.19211930109292855 |
| pt | -0.04074454530231969 |
| walk | 0 |

### Price edits (matsim-cablecar, cable car v2)

| Setting | Calibrated state | v2 |
|---|---|---|
| car `monetaryDistanceRate` | -0.0004 (0.40 USD per km) | -0.00015 (0.15 USD per km) |
| pt fare | none | 1.50 USD per pt trip, whatever the number of transfers (module `cablecar`, parameter set `fare`) |
| car `constant` | -0.19211930109292855 | -0.246 (start value of a recalibration) |
| pt `constant` | -0.04074454530231969 | 0.052 (start value of a recalibration) |
| controller `writeEventsInterval`, `writePlansInterval` | 1000 | 50 |

### This copy

| Setting | matsim-cablecar | here |
|---|---|---|
| module `cablecar` (cable car file and pt fare) | present | removed: this base has no cable car |
| pt fare | `cablecar` > `fare` 1.5 | module `ptFare` of the MATSim contrib vsp (`org.matsim.contrib.vsp.pt.fare.PtFareModule`): one parameter set `ptFareCalculationDistanceBased` with `minFare` 1.5 and one `distanceClassLinearFare` (`fareSlope` 0, `fareIntercept` 1.5, `maxDistance` Infinity); `applyUpperBound` false (no daily cap) |
| controller `compressionType`, `overwriteFiles` | set by the cable car runner: `gzip`, `deleteDirectoryIfExists` | in the file, same values |
| transit `routingAlgorithmType` | set by the cable car runner: `SwissRailRaptor` | in the file, same value (also the MATSim default) |
| controller `outputDirectory` | `output/siouxfalls-osm` | `output/siouxfalls-2026` |
| global `randomSeed` | not in the file (MATSim default 4711) | `4711` written explicitly, same behaviour; `--sample` keys its draw on it, so changing it changes the persons kept |
| comments | named design documents and files of other repositories | rewritten without them |

Everything else is unchanged except the mode constants, which are calibrated (next section). `qsim` flow and storage capacity factors 1.00 (100 %
population), 1 QSim thread, time step 1 s.

The two fares are charged at different moments: the cable car module charged at the first boarding of a pt trip, the
vsp module charges when the person starts the activity after the trip. A pt trip that does not end before the end of
the simulation therefore paid before and does not pay now. `scripts/check_pt_fare.py` compares the two in a run (see
the README).

### Calibrated mode constants (2026-10-31)

| Setting | Start value | Calibrated |
|---|---|---|
| car `constant` | -0.246 | -0.22240436289719825 |
| pt `constant` | 0.052 | 0.05097606377624597 |
| walk `constant` | 0 | 0 (fixed) |

From the study `base-case1` (matsim-cablecar, branch `feat/v2-phase1`, commit
`2d04cb057fc3f0dbdd06b3e2bb39197df92391f5`, its run 004; run 000 warm-started from the ptopt plans named in the
calibration document) with the cablecar pt fare module; a repeat run with the same protocol (study
`base-case1-stationarity`) in this repository with the vsp pt fare (config of commit `d5e5c90`) ended at the same
shares within 0.04 pp.
Details and numbers: [`docs/CALIBRATION-RESULTS.md`](../../docs/CALIBRATION-RESULTS.md).

## Edit: Line 2 south terminal (2026-11-17)

**Problem.** The two directions of every line end and start at one place: the last stop of one direction and the first stop
of the other are 0 to 20 m apart, on the two sides of the road. Line 2 at its south end was the exception: `Line2_r`
ended at stop `69_2`, 334 m north of `65_1`, where `Line2` starts. The 334 m come from the 2014 schedule, where the stop
coordinates are 334 m apart as well. There, however, the last link of `Line2_r` (`69_2`) ended at node 21, where the first
link of `Line2` (`65_1`) begins, and MATSim serves a stop at the end of its link: in 2014 both directions met at node 21.
The OSM mapping of ptopt placed each stop on a link near its coordinate, so `Line2_r` stopped 307 m (path length) before
the start of `Line2`.

**Change.** `org.matsim.prepare.ExtendRouteToTerminal` (extension `LINE2_SOUTH`) extends the route `2_1to69_2` of
`Line2_r` (the id is kept) over 8 links, 306.9 m southwards on the same primary road (the carriageway opposite the first
links of `Line2`), to a new stop `65_1_r` at the coordinate of `65_1`, on link `13885082090002r`, the reverse of the link
of `65_1` (`13885082090002f`).

- Timetable: the 204 departures, their vehicles and the offsets of the 23 existing stops are unchanged. The new stop has
  the offset 00:23:01 (`69_2`: 00:22:30), by the rule of the generator: offset of the first stop plus path distance at
  10 m/s, rounded to whole seconds. Before changing anything, the tool checks that all 23 existing offsets follow this rule.
- Network: the 8 links allowed `car` only; they now allow `bus,car,pt`, as the generator did for every link a bus uses.
  Nothing else changed.
- `transit.provenance.txt` describes the output of the generator and is left as it is (it counts 133 stop facilities;
  the schedule now has 134).

To reproduce (the inputs of commit `6441092`; the outputs equal the files here byte for byte):

    ./mvnw -B -Prunner -DskipTests package
    git show 6441092:scenarios/siouxfalls-2026/network.xml.gz > network-in.xml.gz
    git show 6441092:scenarios/siouxfalls-2026/transitSchedule.xml.gz > schedule-in.xml.gz
    java -cp target/matsim-siouxfalls-2026-*-runner.jar org.matsim.prepare.ExtendRouteToTerminal \
      network-in.xml.gz schedule-in.xml.gz network.xml.gz transitSchedule.xml.gz

| File | Before: bytes, SHA-256 | After: bytes, SHA-256 |
|---|---|---|
| `network.xml.gz` | 548344, `cddd13ecae2fcb9260f08da2e38445e59c2abe4ece39f22c8fe610ef1b590489` | 548323, `88787c080db5fb6ae1c4d3135bf891b40c354475e05990d3bb27a8c306bc699a` |
| `transitSchedule.xml.gz` | 18409, `1d53da7d1c1a7dcfe61200b8bea921b2f8064c8a745c0401da3edd91637e258e` | 18468, `5f3789c6686829cfaab4345e697f000f898d9b09868b6eb5fac4497c4dc37f51` |

Checks:

- A MATSim read and write of the unchanged files reproduces them exactly (decompressed), so the decompressed diff of the
  edit is the edit alone: 8 `modes` attributes in the network; 1 stop facility, 1 route stop and 8 route links in the
  schedule.
- `TransitScheduleValidator.validateAll`: no errors, no warnings.
- `SiouxFallsInputsTest.everyLineEndsWhereItsReverseLineStarts` failed before the edit (`Line2_r ends at 69_2, Line2
  starts at 65_1`) and passes after it.
- `python scripts/verify_line2_terminal.py` compares the inputs of `6441092` with the current ones: the terminal
  distance of every line, the departures and old stops of `Line2_r`, the other routes and the changed links. It draws
  [`docs/img/line2-south-terminal-before-after.png`](../../docs/img/line2-south-terminal-before-after.png).
- A 1-iteration run of a 5 % sample: all 204 buses of `Line2_r` arrive at `65_1_r`; most arrive 228 s early there and
  227 s early at `69_2` (all terminals run early, by 90 to 228 s, as before the edit).

**Effect on results.** The mode constants were calibrated before this edit. A check run with the edited inputs and
the same constants (500 iterations, 100 %, one seed) ends inside the stop rule of the calibration: car +0.27, pt
-0.28, walk +0.01 pp from the target; pt is 0.18 pp higher than in the repeat run with the inputs before the edit
(one seed each and different start plans: the effect of the edit and the variation between runs are not separated).
In its last iteration 812 pt legs end at `65_1_r`. Details: "Check run with the Line 2 edit" in
[`docs/CALIBRATION-RESULTS.md`](../../docs/CALIBRATION-RESULTS.md).

**Not changed.**

- Line 3, stops `27_1` / `32_5` (145 m apart), `48_4` / `29_1` (145 m) and `48_2` / `29_3` (76 m): they were 10 m apart
  in 2014. In the OSM network the two directions run there on one-way streets: the links of all six stops have no
  reverse link, and no link of the opposite direction lies within 40 m of any of them. The stops cannot be paired
  without moving a stop off the street its bus drives on.
- Line 2, southern section: the stops of the two directions are 266 m apart (`28_2`, `28_3`, `46_1`, `46_2`, `69_2`
  against the nearest stop of `Line2`). The same holds in the 2014 schedule; it is not an artefact of the conversion.

## Verified counts

`transitSchedule.xml.gz` has 10 transit routes, 2 040 departures and 134 stop facilities. The 2 040 departures reference 2 040 distinct
vehicle ids, and `Siouxfalls_vehicles.xml` defines exactly these 2 040 vehicles. `population.xml.gz` has 84 110
persons. Checked by `SiouxFallsInputsTest` and `RunSiouxFalls2026Test`.
