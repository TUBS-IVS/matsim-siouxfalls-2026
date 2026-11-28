# Sioux Falls 2026 — MATSim base scenario

[![Geographic map of the five Sioux Falls bus lines and their scheduled stops over the simulated road network, with a 1 km scale](docs/img/siouxfalls-bus-network.png)](#open-the-interactive-bus-map)

This MATSim scenario models **84,110 people** in Sioux Falls, South Dakota, with home, work and secondary
activities and trips by car, bus or on foot. Its five bus lines run in both directions. The scenario combines
demand from Chakirov & Fourie (2014), an OpenStreetMap road network, the VSP defaults of MATSim 2026.0 and
replanning from matsim-berlin v7.1. The modeled car cost is USD 0.15/km, and the bus fare is USD 1.50 per trip.

[Open the interactive bus map](#open-the-interactive-bus-map) · [Run the scenario](#run-it) ·
[Calibration results](#calibration-status) · [Pin the base in another project](#use-it-in-another-project)

## Open the interactive bus map

From the repository root, run this command with **Python 3.10 or later**.

```sh
python scripts/bus_line_map.py
```

Open the generated `target/bus-line-map.html` from your file manager or browser. The page runs offline and
requires only Python's standard library to generate. Select a line and direction, zoom or pan, and click a stop
for its ID, scheduled time offset and nearest stop in the other direction. The table lists departures and
terminal gaps. Gaps over 25 m are marked and cause the generator to exit with status 1 after writing the page.

The README preview shows the road network and schedule shared with [v2026.2](https://github.com/TUBS-IVS/matsim-siouxfalls-2026/releases/tag/v2026.2).
The interactive map reads the network and schedule in your checkout and displays the branch and commit, including
a note if the scenario directory has local changes. To overlay the pre-edit Line 2 terminal, generate the map
with `python scripts/bus_line_map.py --before 6441092`. That comparison needs the earlier commit in your clone.
The [input provenance](scenarios/siouxfalls-2026/PROVENANCE.md) identifies the network and schedule sources and
explains how to rebuild the inputs and verify them against a release.

## Run it

Use **JDK 25** and run the commands from the repository root. This smoke run uses 5% of the population and runs
iterations 0 and 1. It writes the results to `output/readme-smoke`.

**macOS or Linux**

```sh
./mvnw -B -Prunner -DskipTests clean package
java -Dmatsim.preferLocalDtds=true -Xmx6g -jar target/matsim-siouxfalls-2026-*-runner.jar run --output output/readme-smoke --iterations 1 --sample 0.05
```

**Windows PowerShell**

```powershell
. .\scripts\env.ps1
.\mvnw.cmd -B -Prunner -DskipTests clean package
$runner = (Get-Item target/matsim-siouxfalls-2026-*-runner.jar).FullName
java '-Dmatsim.preferLocalDtds=true' -Xmx6g -jar $runner run --output output/readme-smoke --iterations 1 --sample 0.05
```

For a full run, omit `--sample` and `--iterations` to use the configuration defaults (100% and last iteration 500),
use `-Xmx8g`, and choose a separate `--output` directory. From an IDE, run
`org.matsim.run.RunSiouxFalls2026` with the same scenario arguments.

### Options

| Option | Meaning |
|---|---|
| `run` | Run the scenario (the other commands: `help`, `gui`). |
| `--config <file>` | MATSim config. Default `scenarios/siouxfalls-2026/config.xml`. |
| `--output <dir>` | Output directory. An existing one is replaced (`controller.overwriteFiles` in the config). |
| `--iterations <n>` | Last iteration. Default: the config (500). |
| `--runId <id>` | Run id, the prefix of the output files. |
| `--yaml <file>` | Config values in yaml, applied after the config file, e.g. the mode constants of a calibration run (`scoring: scoringParameters: - modeParams: - mode: car constant: -0.2`). |
| `--config:<module>.<param>=<value>` | Set one config value, applied after `--yaml`. Example: `--config:global.numberOfThreads=8`. |
| `--sample <f>` | Run a sample f in [0.001, 1] of the persons. Each person is kept by a draw keyed on `global.randomSeed` (4711 in `config.xml`) and its id, so the same persons are kept in every run. Sets the flow and storage capacity factors to f, scales seats and standing room of the buses by f and, below 1, switches SwissRailRaptor's capacity learning off. |
| `--plans <file>` | Input plans, e.g. the plans of an earlier run. A `--config:plans.inputPlansFile=` wins over it. |
| `--help` | Print all options. |

Order: config file, then `--plans` and `--sample`, then `--yaml`, then `--config:`, then `--iterations`,
`--output`, `--runId`. Paths in `--config:` values are relative to the config file, the others to the working
directory. The word `run` may be left out.

Nothing is silently ignored: the run stops with an error (non-zero exit code) on an unknown argument, on a
`--yaml` key that MATSim does not know, and on a `--config:controller.lastIteration`, `outputDirectory` or `runId`
together with `--iterations`, `--output` or `--runId` (the option would win; give only one). The log lists the mode
constants the run uses (`Mode constants of the run`).

### The pt fare

The fare comes from the MATSim contrib vsp (`PtFareModule`, config module `ptFare`): one distance class with
slope 0 and intercept 1.50 USD, so every pt trip costs 1.50 USD, charged once when the trip ends, as a
`PersonMoneyEvent` with the purpose `pt fare`. There is no daily cap (`applyUpperBound` false).

To check a run, count the fare events against the pt trips:

    python scripts/check_pt_fare.py output/readme-smoke

It prints the pt trips (`output_trips.csv.gz`, `main_mode` pt), the number and sum of the `pt fare` money events
(`output_events.xml.gz`) and the ratios. A run should show about 1.0 fare events per pt trip (trips the router answered with a direct walk pay nothing) and -1.50 USD per fare event. The same
script reads the output of a run with the older fare of the cable car module (same purpose), so the two can be
compared. Note that the cable car module charged at the first boarding and the vsp module charges at the end of the
trip: a trip still running at the end of the simulation paid before and does not pay now.

## Calibration status

The v2026.2 check run ended at **64.17% car, 26.14% bus and 9.69% walk** after 500 iterations with one seed.
All three differences from the Chakirov & Fourie (2014) Table 10, Case 1 targets are within **±0.50 percentage
points**, the shaded range in the chart.

![Mode shares compared with the Case 1 targets: car +0.27, bus −0.28 and walk +0.01 percentage points. All are inside the ±0.50 percentage point tolerance.](docs/img/siouxfalls-calibration-check.png)

The original calibration study ran in `matsim-cablecar`. A repeat run in this repository used the VSP fare.
A subsequent check after the Line 2 south terminal edit kept the same calibrated constants in `config.xml`.
See the [calibration method and results](docs/CALIBRATION-RESULTS.md) and the
[archived v2026.2 check data](docs/calibration-data/base-case1-v2026.2-check/).
To regenerate both README figures, install Matplotlib and run `python scripts/readme_figures.py` from the repository root.

## Calibrate it

[`scripts/calibration/`](scripts/calibration/README.md) calibrates the mode constants of car and pt with
matsim-tools and Optuna. The path of the repository must not contain spaces for these scripts (matsim-tools splits
the `java` command at spaces); see the Windows notes there.

## Use it in another project

The shared stable base for PT-Opt and Sioux Falls Cable Car is tag `v2026.2`
(`0badf159c7f749d7cb7e4c8c930585dc52abc50c`). Release 2026.2 is the calibrated state of 2026-10-31 plus the Line 2 south terminal edit of 2026-11-17 (see
"Edit: Line 2 south terminal" in [`PROVENANCE.md`](scenarios/siouxfalls-2026/PROVENANCE.md)). The mode constants
are those of 2026.1; a check run with the edited inputs keeps them inside the stop rule (car +0.27, pt -0.28, walk
+0.01 pp). Release 2026.1 has the inputs before the edit. Include this repository as a **git submodule pinned at the
tag `v2026.2`**. The pin is the gitlink that `git add` stages after the checkout:

    git submodule add https://github.com/TUBS-IVS/matsim-siouxfalls-2026.git scenarios/siouxfalls-2026
    git -C scenarios/siouxfalls-2026 checkout v2026.2
    git add scenarios/siouxfalls-2026
    git commit -m "Pin matsim-siouxfalls-2026 at v2026.2"

A project pinned at `v2026.1` moves to 2026.2 with:

    git -C scenarios/siouxfalls-2026 fetch --tags
    git -C scenarios/siouxfalls-2026 checkout v2026.2
    git add scenarios/siouxfalls-2026
    git commit -m "Pin matsim-siouxfalls-2026 at v2026.2"

The scenario inputs and the config are then at `scenarios/siouxfalls-2026/scenarios/siouxfalls-2026/`, seen from
your project. Your own runner passes that config with
`--config scenarios/siouxfalls-2026/scenarios/siouxfalls-2026/config.xml`; MATSim resolves the input files relative
to the config file.

The pt fare of the config (`ptFare`, 1.50 USD per pt trip) is charged only by `PtFareModule` of MATSim contrib vsp.
A consuming runner must register `PtFareConfigGroup` and install `PtFareModule`, as `prepareConfig` and
`prepareControler` of `RunSiouxFalls2026` do. Or it replaces the fare by a module of its own and removes `ptFare`
from the config, as matsim-siouxfalls-cablecar does with the fare of the cable car contrib. Without one of the two,
every pt trip is free and the calibrated modal split does not hold.

Release v2026.2 has the equilibrium plans of its inputs as an **asset**, to start runs from (`--plans`). It is too
large for the repository.

| Asset of v2026.2 | What | Bytes | SHA-256 |
|---|---|---|---|
| `siouxfalls-2026-equilibrium-plans.xml.gz` | Run 000 of the check run `base-case1-v2026.2-check`: the end point with the inputs of 2026.2 and the calibrated constants. Use it as `--plans` for the runs of a study. | 72 777 861 | `a37ac9a8541a3f5a330eaf87bd1da828b3963b79fc61fd20e0c436beb9df1e82` |
| `SHA256SUMS` | Its sum. | | |

The assets of v2026.1 belong to the inputs before the Line 2 edit; they stay on the release page of v2026.1. Its
`siouxfalls-2026-equilibrium-plans.xml.gz` (72 847 461 bytes, SHA-256
`c293c35454dbd898499801070a3279eee578806fa76c550413906418d58650eb`) is the warm start of the check run, and its
`siouxfalls-2026-warm-start-plans.xml.gz` (72 933 178 bytes, SHA-256
`ab61ca306fe51d7ea3c4041388faf9b7ff4d122d25d796a101ea19ade2062df9`) the warm start of the calibration study. A
project that pins v2026.2 uses the equilibrium plans of v2026.2.

Download the two files from the release page of v2026.2 into `scenarios/siouxfalls-2026/`, check them, and run this
repository's own runner from inside the submodule directory, starting from the equilibrium plans:

    cd scenarios/siouxfalls-2026
    sha256sum -c SHA256SUMS
    ./mvnw -B -Prunner -DskipTests package
    java -Xmx8g -jar target/matsim-siouxfalls-2026-*-runner.jar run --output output/run1 --iterations 500 --plans siouxfalls-2026-equilibrium-plans.xml.gz

### Stable release contract

A stable base release is published on GitHub, uses a tag of the form `v<year>.<number>`, and points
to one Git commit. The year has four digits and the release number has no leading zeroes.
Publish `siouxfalls-2026-equilibrium-plans.xml.gz` together with `SHA256SUMS` for that exact tag.
Before publishing, resolve the tag to a commit and verify the release assets with `sha256sum -c SHA256SUMS`.
Keep published tags and their assets unchanged and available so older study runs can be reproduced. Development
versions, drafts and prereleases are excluded from consumer updates.

The [consumer update workflow](.github/workflows/update-consumers.yml) handles stable base releases
for PT-Opt and Sioux Falls Cable Car. No jobs run unless the base repository variable
`CONSUMER_UPDATE_MODE` is set to `review` or `merge`. Once enabled, publishing a stable release with
the workflow in the tagged revision triggers it. To start it manually or retry, dispatch it from the
base repository's default branch with the latest stable tag. The workflow orders stable releases
by year and release number, rejects superseded tags, resolves the Git tag to its commit and checks
the downloaded equilibrium plans against `SHA256SUMS`. Both preparation jobs receive the same tag,
commit, plan SHA-256 and release URL.

The preparation jobs target `TUBS-IVS/matsim-siouxfalls-ptopt/master` and
`TUBS-IVS/matsim-siouxfalls-cablecar/main`. Each job stages only the `scenarios/siouxfalls-2026`
gitlink and uploads its proposal as `base-update-<repository>`. The jobs fail if
`CONSUMER_READ_TOKEN` is missing. This token needs read access to both private consumer
repositories for preparation and final verification. The coordinator uses a GitHub App
installation token configured through `CONSUMER_APP_ID` and `CONSUMER_APP_PRIVATE_KEY` in the base
repository. Check existing access before activation, reuse access that meets the documented
requirements, and arrange any missing access before enabling updates.

The shared JSON output is named `jobs.resolve.outputs.revision`. Each proposal contains `target.json` with
`base_commit` (the checked-out consumer tip), `previous_commit` (its existing gitlink), `changed`, and the
shared `revision` field (`tag`, `commit`, `asset_sha256` and `release_url`). `gitlink.patch` is a staged Git diff
for `base_commit` and is empty when `changed` is false.

In `review` mode, the coordinator opens or reuses a PR wherever the gitlink needs updating and
checks the required CI jobs for the exact PR head commit. If a consumer already points to the
release commit, it checks the successful push CI for that consumer's current default-branch commit.
`review` leaves the merge and release confirmation pending. In `merge` mode, the coordinator
rechecks both consumers and the release, waits for the required approvals and mergeability, then
requests each merge with the checked PR head SHA. After verifying both landed gitlinks, the
confirmation job records the exact pair of consumer commits, the base tag and commit, and the
plans' SHA-256 on the base release. See [Consumer updates](docs/CONSUMER-UPDATES.md) for activation,
permissions, required checks and retries.

A publishing workflow must use credentials that trigger release events or explicitly dispatch the
consumer update workflow with the published tag. GitHub suppresses release-triggered runs when
the default `GITHUB_TOKEN` publishes the release. [GitHub workflow triggers](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/trigger-a-workflow#triggering-a-workflow-from-a-workflow)

## Four projects

| Repository | Content |
|---|---|
| `matsim-siouxfalls-2026` (this one) | The base scenario: inputs, config, runner, calibration. No extensions. |
| `matsim-cablecar` | The MATSim cable car module and a grid example. |
| `matsim-siouxfalls-cablecar` | A cable car in Sioux Falls: this base plus `matsim-cablecar`. |
| `matsim-siouxfalls-ptopt` | Optimisation of the Sioux Falls pt network with feeders; it will build on this base. |

## Tests

    ./mvnw -B verify                                   # Java tests, among them a 1 % run of one iteration
    python -m pytest scripts -q                        # calibration, fare check and bus line map scripts

CI runs both and a 2-iteration run of a 5 % sample that must have pt trips and `pt fare` money events.

## License

GPL-2.0-or-later, see [`LICENSE`](LICENSE).

## Reference

Chakirov, A. and Fourie, P. J. (2014). Enriched Sioux Falls Scenario with Dynamic and Disaggregate Demand.
Working paper, Future Cities Laboratory, Singapore-ETH Centre.
