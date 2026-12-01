# Calibration results: Sioux Falls 2026 base scenario

## v2026.4 coordinated bus timetable

The full-population calibration used one seed and the five-line timetable with 740 daily departures.
Run 008 met the Case 1 tolerance at iteration 500 and the stability criterion before innovation stopped at iteration 450.
The release distributes the final plan population from that run.

| Mode | Case 1 target | Iteration 500 | Difference (pp) | Mode constant |
|---|---:|---:|---:|---:|
| Car | 63.90% | 63.46% | −0.44 | −0.22532985280136764 |
| Public transport | 26.42% | 26.82% | +0.40 | 0.07552996944941118 |
| Walk | 9.68% | 9.73% | +0.05 | 0 |

The [calibration archive](calibration-data/bustakt-knoten-case1/) contains per-run shares, parameter files,
the study settings, hub platforms, scheduled times at the hubs and the transfer comparison.

## Earlier releases

Calibrated on 2026-10-31. Short version: the two mode constants in `scenarios/siouxfalls-2026/config.xml` were tuned
until the simulated modal split matches the published one of the Sioux Falls scenario to within half a percentage
point. A repeat run in this repository, with the final constants and the same protocol, ended at the same
shares (within 0.04 pp). A check run with the inputs of release 2026.2 (Line 2 south terminal edit, 2026-11-17)
passes the same stop rule with the same constants (largest error -0.28 pp, pt).

## What was calibrated, and why

MATSim simulates which mode (car, public transport, walking) each person uses. The utility of a mode contains a
mode-specific constant, which absorbs everything the model does not describe explicitly (comfort, habit, parking
effort, ...). With the prices of this scenario the modal split of the simulation did not match the reference, so the
constants were adjusted.

| Item | Value |
|---|---|
| Target | Chakirov & Fourie (2014), Tab. 10, Case 1, mean over 5 seeds: car 63.9 %, pt 26.42 %, walk 9.68 % (share of trips by main mode) |
| Calibrated | the constants of **car** and **pt** only; walk is fixed at 0 (the shares sum to 1, so two constants are enough) |
| Prices | car 0.15 USD per km (`monetaryDistanceRate` -0.00015 per m); pt 1.50 USD per trip, whatever the transfers |
| Marginal utility of money | 0.062 per USD |
| Travel-time utility | 0 for all modes (VSP convention) |
| pt routing | SwissRailRaptor with capacity learning (`swissRailRaptor.useCapacityConstraints` true, in `config.xml`; every run of the study had it on) |
| Population and run | 84 110 persons (100 %), 500 iterations per run, replanning of matsim-berlin v7.1, innovation switched off at iteration 450 |

The 2014 scenario had other prices and other constants; the values here are a new calibration, not a reproduction.

## Method

Each calibration run is a full MATSim run of 500 iterations. After a run, the mode shares of the last iteration are
compared with the target and the two constants are updated (Optuna, adaptive learning rate: 0.5 at the start,
reduced when a step overshoots). The next run starts from the plans of the previous one (warm start). The tool is
`scripts/calibration/` (matsim-tools and Optuna). The study ran in the `matsim-cablecar` repository with the same
inputs (see "The fare switch and its check").

**Plans of run 000.** Run 000 did not start from `population.xml.gz` but, with `--warm-start`, from the final plans
of an earlier equilibrium on the same persons and network: the stationarity run of the ptopt calibration
(TUBS-IVS/matsim-siouxfalls-ptopt, study `sf26-d13-stationarity`, run 000, commit `714a57c`; constants car
-0.19211930 and pt -0.04074455, car 0.40 USD per km, no pt fare). File `000.output_plans.xml.gz`. That is why
iteration 0 of run 000 already shows car 63.82 / pt 26.60 / walk 9.58 % (the end point of that run) and not the shares
of the initial population. The file is not committed (73 MB); it is published as the asset
`siouxfalls-2026-warm-start-plans.xml.gz` of release v2026.1 (size and SHA-256 in the
[README](../README.md#use-it-in-another-project)). Without it, a rerun of the study (`scripts/calibration/README.md`)
starts from the population of the config and need not follow the same chain of runs.

### Stop rule

The calibration is finished when both hold:

1. every mode share is within **+-0.5 percentage points (pp)** of the target, and
2. the **drift** is at most **0.3 pp** over the 50 iterations before the innovation switch-off (iterations 400 to
   450). The drift tells whether the system is still moving. For runs with annealing, the drift is measured on the
   selected plans, without the part that the falling innovation rate causes by itself (the plain share change
   between iteration 400 and 450 is larger for that reason, up to 0.6 pp).

## Runs

Shares are of the last iteration (500). "Error" is simulation minus target in pp. Drift is the selected-plans drift
used by the stop rule. "Next step" is the raw step the run caused, before the learning rate (in brackets) is
applied: the constants of the next run differ by step x rate (run 000 to 001: car +0.1220 x 0.5 = +0.0610).

| Run | car const. | pt const. | car / pt / walk share | Error car / pt / walk (pp) | Drift car / pt / walk (pp) | Next step car / pt (rate) | Run time |
|---|---|---|---|---|---|---|---|
| 000 | -0.246 | 0.052 | 0.6162 / 0.2783 / 0.1055 | -2.28 / +1.41 / +0.87 | -0.03 / +0.14 / -0.11 | +0.1220 / +0.0338 (0.5) | 4 h 58 min |
| 001 | -0.18498136 | 0.06890590 | 0.6580 / 0.2573 / 0.0847 | +1.90 / -0.69 / -1.21 | +0.12 / +0.04 / -0.16 | -0.1626 / -0.1069 (0.25) | 9 h 15 min |
| 002 | -0.22563005 | 0.04217598 | 0.6448 / 0.2550 / 0.1002 | +0.58 / -0.92 / +0.34 | -0.02 / +0.06 / -0.03 | +0.0258 / +0.0704 (0.125) | 5 h 18 min |
| 003 | -0.22240436 | 0.05097606 | killed at iteration 351 of 500 | | | | 2 h 49 min (lost) |
| 004 | -0.22240436 | 0.05097606 | **0.6425 / 0.2600 / 0.0975** | **+0.35 / -0.42 / +0.07** | +0.09 / +0.06 / -0.15 | stop rule met | 6 h 41 min |

Run 003 was killed at iteration 351 because the session that held its shell ended. It is not a result (its output is
incomplete and its trial was marked failed). Its constants were run again, unchanged, as run 004 (trial 3 in the study
history; the directory numbers 000 to 004 count the attempts). Run 004 is the first run that meets the stop rule. Its
raw share change between iteration 400 and 450 is car +0.54, pt 0.00, walk -0.54 pp; most of it is the effect of the
falling innovation rate, which is why the rule uses the selected plans.

Runs 000 and 001 end on opposite sides of the target, and the learning rate was halved after each overshoot. Table
constants are rounded to 8 decimals; the full values are below.

![Mode shares and constants per run](img/calibration-progress.png)

The data of the study is committed in `docs/calibration-data/`: for `base-case1` and `base-case1-stationarity`
the study settings (`study.json`), the Optuna study (`<study>.db`), the parameters of every run (`params/run*.yaml`)
and, per run, the mode shares of every iteration (`runs/<nnn>/<nnn>.modestats.csv`) and the innovation rates
(`<nnn>.annealingRates.txt`), from which the shares, errors and drifts of the tables are computed; plus the console
log of the calibration (`base-case1/base-case1.console.log`). The study itself ran in the `matsim-cablecar`
repository (worktree `v2-phase1`, branch `feat/v2-phase1`, directory `calibration/base-case1/`); the paths in
`study.json` point there. Plans, events and figures of the runs are not committed (gigabytes).

## Repeat run (study `base-case1-stationarity`)

A calibration run shows the shares at the end of one 500-iteration run. The **repeat run** asks: started from the
plans of run 004, with the final constants and the same protocol, does the run end at the same shares? It is not a
run without innovation: like every calibration run it restarts innovation at 45 % of the persons and switches it
off at iteration 450 (the innovation rates are identical, `000.annealingRates.txt`). While innovation is on, the
shares of the executed plans are far from the target, because many persons try a new plan: iteration 1 car 56.07 /
pt 26.73 / walk 17.20 %, iteration 450 car 63.20 / pt 26.02 / walk 10.78 %; at the switch-off (iteration 451) they
return to car 64.26 / pt 25.95 / walk 9.79 %. The same pattern holds for the calibration runs (run 000, iteration 1:
car 55.68 / pt 27.50 / walk 16.83 %). Only the shares after the switch-off are compared with the target.

It ran in this repository (study name `base-case1-stationarity`), warm-started from the plans of run 004, with the
final constants, 500 iterations, 6 h 15 min. Its data: `docs/calibration-data/base-case1-stationarity/`.
Its run-000 plans are the asset
`siouxfalls-2026-equilibrium-plans.xml.gz` of release v2026.1.

| | car | pt | walk |
|---|---|---|---|
| Target | 0.6390 | 0.2642 | 0.0968 |
| Run 004 (calibration) | 0.6425 | 0.2600 | 0.0975 |
| Repeat run | **0.6427** | **0.2596** | **0.0977** |
| Error (pp) | +0.37 | -0.46 | +0.09 |
| Drift, selected plans (pp) | +0.04 | -0.06 | +0.02 |
| Raw change it. 400 to 450 (pp) | +0.51 | -0.10 | -0.42 |

It passes the stop rule: all shares within +-0.5 pp, drift far below 0.3 pp. Its end point differs from run 004 by
0.04 pp at most: the protocol reproduces the calibrated end point from the calibrated plans. It does not show that the
shares stay put while innovation is on (they do not, see above), and the drift rows cover only iterations 400 to
450. The pt share is the one closest to the limit (-0.46 pp).

## Check run with the Line 2 edit (study `base-case1-v2026.2-check`)

The Line 2 south terminal edit (2026-11-17, "Edit: Line 2 south terminal" in
[`PROVENANCE.md`](../scenarios/siouxfalls-2026/PROVENANCE.md)) changed the network and the transit schedule after the
calibration. The check run asks: with the edited inputs and the final constants, does the protocol still end inside
the stop rule? It is the protocol of the repeat run: 500 iterations of the 100 % population, the final constants,
innovation switched off at iteration 450, 8 threads and 1 QSim thread. Inputs: commit `0c58b6d` (the release 2026.2
has the same inputs and config). It started from the run-000 plans of the repeat run, i.e. the asset
`siouxfalls-2026-equilibrium-plans.xml.gz` of release v2026.1 (SHA-256 `c293c354...650eb`): plans of the inputs
before the edit, in which no agent uses the new stop `65_1_r`.

Command (in a clone at `C:\matsim-runs\matsim-siouxfalls-2026`, see the Windows notes of
[`scripts/calibration/README.md`](../scripts/calibration/README.md)):

    .venv\Scripts\python scripts/calibration/calibrate.py --name base-case1-v2026.2-check --iterations 500 --trials 1 --lr adaptive --threads 8 --qsim-threads 1 --asc-car -0.22240436289719825 --asc-pt 0.05097606377624597 --jvm-args "-Xmx12g -Djava.awt.headless=true" --warm-start <v2026.1 equilibrium plans>

It ran on a laptop (Intel Core Ultra 7 255U, 63.5 GB RAM) on 2026-11-17, 6 h 37 min. Its data:
`docs/calibration-data/base-case1-v2026.2-check/`. Its run-000 plans are the asset
`siouxfalls-2026-equilibrium-plans.xml.gz` of release v2026.2.

| | car | pt | walk |
|---|---|---|---|
| Target | 0.6390 | 0.2642 | 0.0968 |
| Repeat run (inputs before the edit) | 0.6427 | 0.2596 | 0.0977 |
| Check run (inputs of 2026.2) | **0.6417** | **0.2614** | **0.0969** |
| Error (pp) | +0.27 | -0.28 | +0.01 |
| Change against the repeat run (pp) | -0.10 | +0.18 | -0.08 |
| Drift, selected plans (pp) | +0.03 | +0.00 | -0.03 |
| Raw change it. 400 to 450 (pp) | +0.50 | -0.04 | -0.46 |

The executed shares follow the pattern of the repeat run: iteration 1 car 56.08 / pt 26.68 / walk 17.24 %,
iteration 450 car 63.10 / pt 26.22 / walk 10.69 %, iteration 451 (innovation off) car 64.16 / pt 26.12 / walk
9.72 %, iteration 500 car 64.17 / pt 26.14 / walk 9.69 % (`000.modestats.csv`).

It passes the stop rule: all shares within +-0.5 pp, drift of the selected plans at most 0.03 pp. The constants are
kept. The pt share is 0.18 pp higher than in the repeat run, and its error fell from -0.46 to -0.28 pp. The edit is
used: in the last iteration 812 pt legs end at the new stop `65_1_r` (none start there, it is the last stop of
`Line2_r`; 6 428 legs ride `Line2_r`). `python scripts/check_pt_fare.py` on the output gives 43 978 pt trips and
43 978 `pt fare` events, -65 967.00 USD, 1.0000 events and -1.5000 USD per pt trip.

Not shown: how much of the change against the repeat run comes from the edit and how much from the run itself (one
seed each, different start plans: run 004 for the repeat run, the end of the repeat run here). The two are not
separated; both are small against the tolerance.

## The fare switch and its check

The study ran in `matsim-cablecar`, which charges the pt fare with its own module: 1.50 USD per pt trip, **at the
first boarding**. This repository uses the fare module of the MATSim contrib vsp (`PtFareModule`): the same 1.50 USD
per trip, charged **when the trip ends**. The two differ only for a trip that is still running at the end of the
simulation: before it paid at the start, now it does not pay.

The repeat run is the check of the switch: it used the vsp fare and ended at the shares that were calibrated with
the old one (differences of 0.04 pp or less, see above). `python scripts/check_pt_fare.py` on its output
(`calibration/base-case1-stationarity/runs/000`, last iteration) gives:

| | |
|---|---|
| pt trips (main mode pt) | 43 674 |
| `pt fare` money events | 43 674 |
| sum of the fare events | -65 511.00 USD |
| fare events per pt trip | 1.0000 |
| amount per pt trip | -1.5000 USD |

The ratio is exactly one: every pt trip of the last iteration paid once, and 43 674 x 1.50 = 65 511. A ratio below 1
would mean pt trips that paid nothing (for example trips the router answered with a direct walk, or trips unfinished
at the end of the simulation); above 1 would mean double charging.

## Final constants

Set in `scenarios/siouxfalls-2026/config.xml`:

| Mode | Constant (full precision) | Start value |
|---|---|---|
| car | -0.22240436289719825 | -0.246 |
| pt | 0.05097606377624597 | 0.052 |
| walk | 0.0 (fixed) | 0.0 |

For comparison, the earlier calibration of the ptopt project (car price 0.40 USD per km, no pt fare) gave car
-0.19211930 and pt -0.04074455.

## Run times

Each 500-iteration run of the 100 % population took 5 to 9 hours (8 threads, 1 QSim thread): 4 h 58 min, 9 h 15 min,
5 h 18 min and 6 h 41 min for runs 000, 001, 002, 004, and 6 h 15 min for the repeat run, plus 2 h 49 min lost
with the killed run 003. The check run with the Line 2 edit took 6 h 37 min on a laptop (Intel Core Ultra 7 255U).
The times depend on the machine and on what else ran on it.

## What is not claimed

- Only the **mode shares** were calibrated, and only against the **mean of five seeds** of one published case. The
  spread between seeds in the reference is not used; +-0.5 pp is a pragmatic tolerance, not a statistical test.
- No claim about **traffic volumes, speeds, travel times, pt loads or distance distributions**. They were not
  compared with counts or other data.
- Each constant set was run once (random seed 4711). Another seed would give slightly different shares. The
  repeat run shows that the protocol reproduces its end point from the calibrated plans, not independence of the
  seed, and not that the shares stay put while innovation is on.
- The constants are valid for **these prices, this fare and this input data**. Other prices or another network need
  a new calibration.
- The input data changed after the calibration: Line 2 got a shared south terminal (2026-11-17, one more stop at the
  end of `Line2_r` and 8 links opened to bus; see "Edit: Line 2 south terminal" in
  [`PROVENANCE.md`](../scenarios/siouxfalls-2026/PROVENANCE.md)). The calibration and the repeat run used the inputs
  before that edit. The constants were not recalibrated for the edited inputs; the check run (above) shows that they
  still meet the stop rule with them (car +0.27, pt -0.28, walk +0.01 pp), with one seed.
