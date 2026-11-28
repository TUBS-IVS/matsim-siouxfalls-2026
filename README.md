# Sioux Falls 2026: MATSim base scenario

The Sioux Falls 2026 scenario is a MATSim scenario of Sioux Falls, South Dakota (USA). It is the enriched Sioux Falls
scenario of Chakirov & Fourie (2014): 84 110 persons with home, work and secondary activities, the modes car, pt
(buses on 10 transit routes) and walk. Here it runs on a road network from OpenStreetMap, with the VSP defaults of MATSim 2026.0 and
the replanning of matsim-berlin v7.1.

- Prices: car 0.15 USD per km; pt 1.50 USD per trip, whatever the number of transfers.
- Calibration target: the modal split of Chakirov & Fourie (2014), Tab. 10, Case 1 (car 63.9 %, pt 26.4 %,
  walk 9.7 %).
- Where the inputs come from and what was changed: [`scenarios/siouxfalls-2026/PROVENANCE.md`](scenarios/siouxfalls-2026/PROVENANCE.md).
- [Rebuild the base inputs and compare them to a release](scenarios/siouxfalls-2026/PROVENANCE.md#rebuild-the-base-inputs).

## Calibration status

The scenario is **calibrated** (2026-10-31): with the constants car -0.22240436289719825, pt 0.05097606377624597 and
walk 0 in `config.xml`, the simulated modal split is car 64.3 %, pt 26.0 %, walk 9.8 %, each within 0.5 pp of the
target. Method, runs, repeat run and limits: [`docs/CALIBRATION-RESULTS.md`](docs/CALIBRATION-RESULTS.md).

The network and the transit schedule changed after the calibration: Line 2 got a shared south terminal (2026-11-17,
see "Edit: Line 2 south terminal" in [`PROVENANCE.md`](scenarios/siouxfalls-2026/PROVENANCE.md)). A check run with
the edited inputs and the same constants (2026-11-17, one seed) ends at car 64.2 %, pt 26.1 %, walk 9.7 %, each
within 0.5 pp of the target (largest error pt -0.28 pp), so the constants were kept; see "Check run with the Line 2
edit" in the calibration results.

## Four projects

| Repository | Content |
|---|---|
| `matsim-siouxfalls-2026` (this one) | The base scenario: inputs, config, runner, calibration. No extensions. |
| `matsim-cablecar` | The MATSim cable car module and a grid example. |
| `matsim-siouxfalls-cablecar` | A cable car in Sioux Falls: this base plus `matsim-cablecar`. |
| `matsim-siouxfalls-ptopt` | Optimisation of the Sioux Falls pt network with feeders; it will build on this base. |

## Run it

You need JDK 25 (on Windows, `. .\scripts\env.ps1` selects it for the current PowerShell session).

    ./mvnw -B -Prunner -DskipTests package
    java -Xmx8g -jar target/matsim-siouxfalls-2026-*-runner.jar run --output output/run1 --iterations 500

A quick test run (5 % of the persons, 2 iterations, under a minute):

    java -Xmx6g -jar target/matsim-siouxfalls-2026-*-runner.jar run --output output/test --iterations 1 --sample 0.05

From an IDE, run the main class `org.matsim.run.RunSiouxFalls2026` with the same arguments.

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

    python scripts/check_pt_fare.py output/test

It prints the pt trips (`output_trips.csv.gz`, `main_mode` pt), the number and sum of the `pt fare` money events
(`output_events.xml.gz`) and the ratios. A run should show about 1.0 fare events per pt trip (trips the router answered with a direct walk pay nothing) and -1.50 USD per fare event. The same
script reads the output of a run with the older fare of the cable car module (same purpose), so the two can be
compared. Note that the cable car module charged at the first boarding and the vsp module charges at the end of the
trip: a trip still running at the end of the simulation paid before and does not pay now.

## See the bus lines

    python scripts/bus_line_map.py                     # writes target/bus-line-map.html
    python scripts/bus_line_map.py --before 6441092    # also draws the directions that changed since that commit

The page (open it in a browser) draws every bus line in both directions on the network, with its stops and the gap
between the last stop of one direction and the first stop of the other, and marks a gap over 25 m (the limit of
`SiouxFallsInputsTest`). With `--before REV` it overlays each direction as it was at `REV` where its stops or links
differ, for example the Line 2 south terminal before the edit of 2026-11-17. Look at it after every change of the
network or the schedule.

## Calibrate it

[`scripts/calibration/`](scripts/calibration/README.md) calibrates the mode constants of car and pt with
matsim-tools and Optuna. The path of the repository must not contain spaces for these scripts (matsim-tools splits
the `java` command at spaces); see the Windows notes there.

## Use it in another project

Release 2026.2 is the calibrated state of 2026-10-31 plus the Line 2 south terminal edit of 2026-11-17 (see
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

## Tests

    ./mvnw -B verify                                   # Java tests, among them a 1 % run of one iteration
    python -m pytest scripts -q                        # calibration, fare check and bus line map scripts

CI runs both and a 2-iteration run of a 5 % sample that must have pt trips and `pt fare` money events.

## License

GPL-2.0-or-later, see [`LICENSE`](LICENSE).

## Reference

Chakirov, A. and Fourie, P. J. (2014). Enriched Sioux Falls Scenario with Dynamic and Disaggregate Demand.
Working paper, Future Cities Laboratory, Singapore-ETH Centre.
