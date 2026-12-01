# Calibration of the mode constants

`calibrate.py` calibrates the mode constants of car and pt (walk stays 0) of `scenarios/siouxfalls-2026/config.xml`
to the modal split of Chakirov and Fourie (2014), Tab. 10, Case 1: car 0.6390, pt 0.2642, walk 0.0968. Each run
is a run of `RunSiouxFalls2026` with capacity learning on. Runs are chained: a run starts from the plans of the
previous one. It uses [matsim-tools](https://pypi.org/project/matsim-tools/) (`matsim.calibration`) and Optuna.
`PROVENANCE.md` says where the script comes from and what was changed.

## Set up (once)

From the repository root:

    python -m venv .venv
    .venv/Scripts/pip install -r scripts/calibration/requirements.txt
    ./mvnw -B -Prunner -DskipTests package

The script needs exactly one `target/matsim-siouxfalls-2026-*-runner.jar` and finds a JDK 25 by itself
(`JAVA_HOME` if it names one, else `C:\Program Files\Eclipse Adoptium\jdk-25*`).

On Windows:

- **The path of the repository must not contain spaces.** matsim-tools splits the `java` command at spaces and does
  not quote the paths, so a clone under `C:\Users\First Last\...` fails (an 8.3 short path does not help: the script
  resolves it back to the long one). Clone into a path such as `C:\matsim-runs\matsim-siouxfalls-2026`.
- A JDK installed per user (`%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-25*`) is not found: set `JAVA_HOME` in the
  shell that starts the script.
- If the home folder contains a space, the Maven wrapper needs `MAVEN_USER_HOME` set to a path without one (for
  example the 8.3 short path of `%USERPROFILE%\.m2`); call it as `.\mvnw.cmd`.
- For long runs pass `--jvm-args "-Xmx12g -Djava.awt.headless=true"`: without headless mode a display change
  (docking, sleep of the screen) can end the JVM.

## Test

    .venv/Scripts/python -I -m pytest scripts/calibration -q

## Dry run (a few minutes)

    .venv/Scripts/python scripts/calibration/calibrate.py --name dryrun --iterations 2 --trials 1

It writes `calibration/dryrun/runs/000/000.output_trips.csv.gz` and the constants of the run in
`calibration/dryrun/params/run0.yaml`. `calibration/` is git-ignored.

## A real study

    .venv/Scripts/python scripts/calibration/calibrate.py --name base-case1 --iterations 500 --trials 15 --lr adaptive --threads 8 --warm-start <plans>

Study `base-case1` started with `--warm-start` from the final plans of the ptopt stationarity run `sf26-d13-stationarity`
(SHA-256 and origin in `docs/CALIBRATION-RESULTS.md`, "Plans of run 000"); without them the first run starts from the
population of the config.

The study ends when every mode is within +-0.5 pp of the target and the selected plans have settled (drift at
most 0.3 pp in the 50 iterations before the annealer's switch-off), or after `--trials` runs.

## Options

| Option | Default | Meaning |
|---|---|---|
| `--name <name>` | `base` | Study directory under `calibration/`. A study of the same name is resumed; the settings in its `study.json` must then match, otherwise the script stops. |
| `--config <file>` | `scenarios/siouxfalls-2026/config.xml` | MATSim config of the runs. |
| `--iterations <n>` | 400 | MATSim iterations per run. |
| `--trials <n>` | 15 | Upper bound on the number of runs. |
| `--lr fixed\|adaptive` | `fixed` | Learning rate of the constant updates: constant, or halved on a sign change. |
| `--lr-base <x>` | 0.5 | (Initial) learning rate. |
| `--asc-car <x>` | -0.246 | Start constant of car: the start value of study `base-case1`, **not** the calibrated constant of `config.xml` (-0.22532985280136764). A repeat run passes the calibrated value. |
| `--asc-pt <x>` | 0.052 | Start constant of pt: the start value of study `base-case1`, **not** the calibrated constant of `config.xml` (0.07552996944941118). A repeat run passes the calibrated value. |
| `--threads <n>` | 1 | `global.numberOfThreads` (replanning). |
| `--qsim-threads <n>` | 1 | `qsim.numberOfThreads` (mobsim). |
| `--jvm-args <args>` | `-Xmx8g` | Arguments of the `java` call. |
| `--warm-start <plans>` | none | Plans of the first run (passed as `--plans`); without it, the plans of the config. |

## What one run gets

    java <jvm-args> -jar target/matsim-siouxfalls-2026-<version>-runner.jar run --config <config> --yaml <params/run<n>.yaml>
        --output <runs/<nnn>> --runId <nnn> --iterations <n> --config:global.numberOfThreads=<t>
        --config:qsim.numberOfThreads=<q> --config:swissRailRaptor.useCapacityConstraints=true
        [--plans <warm start>]  (first run only)
        [--config:plans.inputPlansFile=<plans of the previous run>]  (later runs, added by matsim-tools)

## Watching it

- Console: one `[Run nnn]` line per finished run with shares, constants and drift.
- `calibration/<name>/progress.png`: mode shares over all chained iterations and the constants per run, redrawn
  after every run.
- `calibration/<name>/runs/<nnn>/`: the output of run nnn; `calibration/<name>/params/run<n>.yaml`: its constants.
- Dashboard of the study database, in a second terminal:
  `.venv/Scripts/optuna-dashboard sqlite:///calibration/<name>/<name>.db`.
