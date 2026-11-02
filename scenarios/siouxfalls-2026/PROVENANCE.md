# Provenance: Sioux Falls 2026 inputs

The inputs of this directory went through two copies, and nothing was regenerated:

1. `matsim-siouxfalls-ptopt` (TUBS-IVS) built and calibrated the scenario (OSM network, facilities, transit,
   population). Commit `a580ee21af6eee68424e6f3d1a6ad8014f693751` (2026-10-15), directories `scenarios/siouxfalls-osm/`
   and `scenarios/siouxfalls-2014/Siouxfalls_vehicles.xml`.
2. `matsim-cablecar` (TUBS-IVS) copied them to `scenarios/siouxfalls/` and changed the prices (cable car v2, see
   "Price edits" below).
3. This repository copied them from `matsim-cablecar`, commit `d1875a8381de51fab281c8393e643d7b1c8bcc71`
   (branch `feat/v2-phase5`, 2026-10-31). The data files are the same on its `main`,
   `016e25b2be1c48ddd80eea933aff2caf88d5ad2f`.

## Files

SHA-256 of the file content with LF line ends (the git blob). The copies equal the source except `config.xml`.

| File | Size in the source (bytes) | SHA-256 (source = copy) |
|---|---|---|
| `network.xml.gz` | 548344 | `cddd13ecae2fcb9260f08da2e38445e59c2abe4ece39f22c8fe610ef1b590489` |
| `population.xml.gz` | 4794937 | `a457578792eb93ea0590d9ceb30df9e253104c8d0e71e5db9efb8dcbddae13bd` |
| `facilities.xml.gz` | 502007 | `40020af4f44123bd9b5d86b48d2f3aa15037dd3d72a54a83b1f80880e462da3a` |
| `transitSchedule.xml.gz` | 18409 | `1d53da7d1c1a7dcfe61200b8bea921b2f8064c8a745c0401da3edd91637e258e` |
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

## Verified counts

`transitSchedule.xml.gz` has 10 transit routes and 2 040 departures. The 2 040 departures reference 2 040 distinct
vehicle ids, and `Siouxfalls_vehicles.xml` defines exactly these 2 040 vehicles. `population.xml.gz` has 84 110
persons. Checked by `SiouxFallsInputsTest` and `RunSiouxFalls2026Test`.
