"""ASC calibration of the Sioux Falls scenario to the reference paper's modal split.

Goal: Chakirov & Fourie (2014), "Enriched Sioux Falls Scenario with Dynamic and
Disaggregate Demand", Tab. 10, Case 1 (fixed work hours, matches the
default config), averaged over 5 seeds.

Only the mode-specific constants (ASCs) of car and pt are calibrated; walk
stays fixed at 0. The marginal utilities (betas) remain unchanged -- they
determine how agents respond to changes in the pt network.

Each run starts from the plans of the previous one (chain_runs); the first
one from --warm-start.

Lessons from the first study (asc-case1, 7 runs of 200 iterations each):
  * After a larger ASC change, the system does not settle within 200
    iterations (1 % mode-choice innovation). But the update rule assumes
    convergence and overcorrects on transient values -> oscillation. Hence:
    damping and 400 iterations.
  * Being inside the tolerance band is not enough; a run can just pass
    through the band. So the stop rule additionally requires that the
    shares have come to rest before the innovation switch-off.

Under annealing (Sioux Falls 2026), the executed shares move with the falling
innovation rate even in a settled run, so the stop rule judges the drift of the
selected plans instead (selected_plan_drift).

Adapted for this repository (see PROVENANCE.md): the runner jar of RunSiouxFalls2026 is driven
through custom_cli, and the base parameters switch SwissRailRaptor's capacity learning on.

Invocation (from the repository root; build the jar first: ./mvnw -o -B -Prunner -DskipTests package):
    .venv/Scripts/python.exe scripts/calibration/calibrate.py --name base-case1
    .venv/Scripts/python.exe scripts/calibration/calibrate.py --name base-case1 --warm-start <plans>
    .venv/Scripts/python.exe scripts/calibration/calibrate.py --name dryrun --iterations 2 --trials 1
"""

from __future__ import annotations

import argparse
import glob
import json
import math
import os
import re
import subprocess
import sys
from datetime import datetime
from pathlib import Path
from typing import Callable

import optuna
import pandas as pd
from matsim import calibration

ROOT = Path(__file__).resolve().parents[2]
RUNNER_JAR_GLOB = "matsim-siouxfalls-2026-*-runner.jar"  # in target/, built by ./mvnw -o -B -Prunner -DskipTests package
CONFIG = ROOT / "scenarios" / "siouxfalls-2026" / "config.xml"

# Base parameters of every run besides the mode constants: capacity learning of SwissRailRaptor
BASE_PARAMETERS = "--config:swissRailRaptor.useCapacityConstraints=true"

MODES = ["car", "pt", "walk"]
FIXED_MODE = "walk"

# Chakirov & Fourie (2014), Tab. 10, Case 1, mean over 5 seeds ("Bus" = pt)
TARGET = {"car": 0.6390, "pt": 0.2642, "walk": 0.0968}
TARGET_SOURCE = "Chakirov & Fourie (2014), Tab. 10, Case 1 (mean over 5 seeds)"

# Start constants of study base-case1 (docs/CALIBRATION-RESULTS.md); the calibrated values are in config.xml
CONFIG_ASC = {"car": -0.246, "pt": 0.052, "walk": 0.0}

# Stop once every mode is at most this far from the target (share, not pp) ...
TOLERANCE = 0.005
# ... and has moved by at most this much in the window before the innovation switch-off
DRIFT_WINDOW = 50
MAX_DRIFT = 0.003

# The 2014 protocol of ptopt (Java Math.round) switches innovation off at this fraction of the iterations; it
# is the fallback for a run without annealingRates.txt. MATSim's annealer truncates instead ((int) (0.9 * iterations), ReplanningAnnealer, tag 2026.0), so annealed runs take their
# switch-off from annealingRates.txt (annealing_switch_off); for 500 iterations both give 450.
INNOVATION_FRACTION = 0.9

# Written into the study directory at start: the settings of the study, checked when it is resumed
STUDY_METADATA = "study.json"


# Where a JDK 25 is looked for when JAVA_HOME is not one: Temurin on Windows (winget), the usual Linux and macOS homes
JDK25_CANDIDATES = (r"C:\Program Files\Eclipse Adoptium\jdk-25*", "/usr/lib/jvm/*25*",
                    "/Library/Java/JavaVirtualMachines/*25*/Contents/Home")


def java_major(home: str) -> int | None:
    """The major version of the java in ``home``/bin (``java -version`` prints it to stderr), or None when there is
    no java there or its output has no version."""
    java = Path(home) / "bin" / ("java.exe" if os.name == "nt" else "java")
    try:
        result = subprocess.run([str(java), "-version"], capture_output=True, text=True, timeout=30)
    except (OSError, subprocess.TimeoutExpired):
        return None
    match = re.search(r'version "(\d+)', result.stderr + result.stdout)
    return int(match.group(1)) if match else None


def use_jdk25() -> None:
    """The subprocesses invoke 'java'; system-wide, Java 21 may be the default.

    Same logic as scripts/env.ps1: only for this process, nothing persistent. A JAVA_HOME whose java reports major
    version 25 is kept, whatever its directory name (Temurin on Linux is e.g. /usr/lib/jvm/temurin-25-jdk-amd64);
    otherwise the newest JDK 25 of JDK25_CANDIDATES is used. Its bin directory is put first on the PATH in any case,
    because the command calls a bare 'java'.
    """
    home = os.environ.get("JAVA_HOME", "")
    if not home or java_major(home) != 25:
        candidates = [c for pattern in JDK25_CANDIDATES for c in sorted(glob.glob(pattern), reverse=True)]
        found = [c for c in candidates if java_major(c) == 25]
        if not found:
            raise SystemExit(f"JDK 25 not found: JAVA_HOME ({home or 'unset'}) is not a JDK 25 and none of "
                             f"{', '.join(JDK25_CANDIDATES)} holds one (Windows: winget install --id "
                             "EclipseAdoptium.Temurin.25.JDK)")
        home = found[0]
        os.environ["JAVA_HOME"] = home
    os.environ["PATH"] = str(Path(home) / "bin") + os.pathsep + os.environ.get("PATH", "")


def runner_jar(target: Path = ROOT / "target") -> Path:
    """The runner jar in target/; exactly one is expected, whatever its version."""
    jars = sorted(target.glob(RUNNER_JAR_GLOB))
    if not jars:
        raise SystemExit(f"No {RUNNER_JAR_GLOB} in {target} -- first run: ./mvnw -o -B -Prunner -DskipTests package")
    if len(jars) > 1:
        raise SystemExit(f"Several runner jars in {target}, remove all but the one to use: "
                         + ", ".join(j.name for j in jars))
    return jars[0]


def switch_off_iteration(iterations: int) -> int:
    """Last iteration with innovation, as in RunSiouxFallsCalibration (Java Math.round)."""
    return int(math.floor(INNOVATION_FRACTION * iterations + 0.5))


def write_study_metadata(study_dir: Path, *, name: str, iterations: int, trials: int, lr: str, lr_base: float,
                         initial: dict[str, float], warm_start: Path | None, threads: int, qsim_threads: int,
                         config: Path) -> None:
    """Record the settings of a study next to its runs, so the dashboard and later readers
    do not have to reconstruct them from the command line.

    matsim-tools resumes a study of the same name. Its earlier runs and its database were made
    with the recorded settings, so a resumption must use them: any setting the file records with
    another value stops the resumption (a key an older file does not record is not compared).
    The file then keeps its start time and gains a resumption entry."""
    now = datetime.now().isoformat(timespec="seconds")
    meta_file = study_dir / STUDY_METADATA
    previous = json.loads(meta_file.read_text(encoding="utf-8")) if meta_file.is_file() else None
    settings = json.loads(json.dumps({
        "name": name,
        "iterations": iterations,
        "switch_off": switch_off_iteration(iterations),
        "trials": trials,
        "target": TARGET,
        "target_source": TARGET_SOURCE,
        "tolerance": TOLERANCE,
        "drift_window": DRIFT_WINDOW,
        "max_drift": MAX_DRIFT,
        "lr": lr,
        "lr_base": lr_base,
        "initial_asc": initial,
        "config": str(config),
        "warm_start": str(warm_start) if warm_start else None,
        "threads": threads,
        "qsim_threads": qsim_threads,
    }))
    if previous:
        changed = [k for k in settings if k in previous and previous[k] != settings[k]]
        if changed:
            raise SystemExit(f"{meta_file} records other settings for this study; resume it with the recorded "
                             "ones or choose a new --name. Differing: "
                             + "; ".join(f"{k}: {previous[k]!r} -> {settings[k]!r}" for k in changed))
    meta = {"name": name, "started": previous["started"] if previous else now,
            "resumed": previous.get("resumed", []) + [now] if previous else [],
            **{k: v for k, v in settings.items() if k != "name"}}
    meta_file.write_text(json.dumps(meta, indent=2), encoding="utf-8")


def within_tolerance(shares: dict[str, float], target: dict[str, float], tol: float) -> bool:
    """True if every mode is at most tol away from the target."""
    return all(abs(shares[m] - target[m]) <= tol for m in target)


def innovation_rates(annealing_rates: pd.DataFrame) -> pd.Series:
    """The global innovation rate per iteration from MATSim's annealingRates.txt (ReplanningAnnealer, tag
    2026.0: column globalInnovationRate[_<subpopulation>]). Exactly one such column is expected."""
    columns = [c for c in annealing_rates.columns if c.startswith("globalInnovationRate")]
    if len(columns) != 1:
        raise ValueError(f"expected exactly one globalInnovationRate column in annealingRates.txt, found {columns}")
    return annealing_rates[columns[0]]


def load_run_innovation_rates(trial_number: int) -> pd.Series | None:
    """Innovation rate per iteration of a run, relative to the study directory; None if the run did not anneal
    (MATSim writes annealingRates.txt exactly when the annealer is active, e.g. not in the 2014 protocol)."""
    f = Path("runs") / f"{trial_number:03d}" / f"{trial_number:03d}.annealingRates.txt"
    if not f.is_file():
        return None
    return innovation_rates(pd.read_csv(f, sep=";").set_index("it"))


def annealing_switch_off(rates: pd.Series) -> int:
    """Last iteration with innovation: the annealer sets the rate to 0 after its own switch-off."""
    active = rates[rates > 0]
    if active.empty:
        raise ValueError("the annealing rates have no iteration with innovation")
    return int(active.index.max())


def selected_plan_drift(modestats: pd.DataFrame, rates: pd.Series, window: int) -> pd.Series | None:
    """Drift of the selected plans over the window before the annealer's switch-off.

    Under annealing, the executed shares mix the selected plans with the freshly mutated ones, and the share
    of the latter falls with the innovation rate until the switch-off. Model: share(i) = selected(i) +
    rate(i) * k per mode. The jump at the switch-off, where the rate drops to 0, gives
    k = (share(sw) - share(sw + 1)) / rate(sw); the executed drift minus k * (rate(sw) - rate(sw - window))
    is the drift of the selected plans. None if an iteration the estimate needs is missing, including the
    rate row that shows innovation off (without it, the last positive rate is no switch-off).
    """
    sw = annealing_switch_off(rates)
    start = sw - window
    if any(i not in modestats.index for i in (start, sw, sw + 1)) or any(i not in rates.index for i in (start, sw + 1)):
        return None
    k = (modestats.loc[sw] - modestats.loc[sw + 1]) / rates[sw]
    return (modestats.loc[sw] - modestats.loc[start]) - k * (rates[sw] - rates[start])


def converged(modestats: pd.DataFrame | None, switch_off: int, window: int, max_drift: float,
              rates: pd.Series | None = None) -> bool:
    """True if no mode has moved by more than max_drift in the window before the innovation switch-off.

    Measured before the switch-off, because the share jumps abruptly when
    the trial plans drop out -- that is expected and not a lack of
    convergence. With the innovation rates of an annealed run, the window ends
    at the annealer's own switch-off and the drift is that of the selected plans
    (selected_plan_drift); switch_off is then not used.
    """
    if modestats is None:
        return False
    if rates is not None:
        drift = selected_plan_drift(modestats, rates, window)
        return drift is not None and bool((drift.abs() <= max_drift).all())
    start = switch_off - window
    if start not in modestats.index or switch_off not in modestats.index:
        return False
    drift = (modestats.loc[switch_off] - modestats.loc[start]).abs()
    return bool((drift <= max_drift).all())


def remaining_trials(total: int, completed: int) -> int:
    """Runs a (resumed) study may still start: --trials bounds the completed runs of the whole study;
    failed or aborted trials do not count."""
    return max(0, total - completed)


def load_run_modestats(trial_number: int) -> pd.DataFrame | None:
    """modestats of the run, relative to the study directory (the working directory)."""
    f = Path("runs") / f"{trial_number:03d}" / f"{trial_number:03d}.modestats.csv"
    if not f.is_file():
        return None
    return pd.read_csv(f, sep=";").set_index("iteration")


def adaptive_rate(prev_rate: float | None, prev_step: float | None, step: float,
                  base: float, floor: float = 0.1) -> float:
    """Rprop-like damping: halve the rate when the step changes sign.

    A sign change means the last step overshot the target. The rate falls
    monotonically and never increases again -- better slow than oscillating.
    """
    if prev_rate is None or prev_step is None:
        return base
    if prev_step * step < 0:
        return max(prev_rate * 0.5, floor)
    return prev_rate


def make_lr(mode: str, base: float) -> Callable:
    """Learning-rate function for ASCCalibrator(lr=...).

    The tool calls it with (run_number, param_name, step, trial, study) and
    computes new = old + rate * step.
    """
    if mode == "fixed":
        return lambda *args, **kwargs: base

    def _adaptive(n, param_name, step, trial, study):
        completed = [t for t in study.trials if t.state == optuna.trial.TrialState.COMPLETE]
        if not completed:
            return base
        last = completed[-1]  # carries the rate/step of the update that produced it
        rate = adaptive_rate(last.user_attrs.get(f"{param_name}_rate"),
                             last.user_attrs.get(f"{param_name}_step"), step, base)
        print(f"  {param_name}: step {step:+.4f}, rate {rate:.3f}", flush=True)
        return rate

    return _adaptive


def make_stop_callback(target: dict[str, float], tol: float, iterations: int,
                       window: int = DRIFT_WINDOW, max_drift: float = MAX_DRIFT,
                       load_modestats: Callable[[int], pd.DataFrame | None] = load_run_modestats,
                       load_rates: Callable[[int], pd.Series | None] = load_run_innovation_rates):
    """Optuna callback for the stop rule: inside the tolerance band AND settled.

    Needed because TerminationCondition is not implemented in matsim-tools
    0.0.22 (base.py: check_termination always sets False, comment "TODO:
    not used yet"). An annealed run (one with innovation rates) is settled when
    its selected plans are (selected_plan_drift); the printed line
    names which rule judged the run.
    """
    configured_switch_off = switch_off_iteration(iterations)

    def callback(study, trial) -> None:
        if trial.state != optuna.trial.TrialState.COMPLETE:
            return
        shares = {m: trial.user_attrs.get(f"{m}_share") for m in target}
        if any(v is None for v in shares.values()):
            return

        m = load_modestats(trial.number)
        rates = load_rates(trial.number)
        is_conv = converged(m, configured_switch_off, window, max_drift, rates=rates)
        # the executed drift over the same window the rule uses: the annealer's own switch-off, if any
        sw = annealing_switch_off(rates) if rates is not None else configured_switch_off
        drift = ""
        if m is not None and sw in m.index and sw - window in m.index:
            d = (m.loc[sw] - m.loc[sw - window]) * 100
            drift = " | Drift it" f"{sw - window}->{sw} " + " ".join(f"{k}={v:+.2f}pp" for k, v in d.items())
        if rates is None:
            drift += " (plain drift: the run wrote no annealingRates.txt)"
        else:
            selected = selected_plan_drift(m, rates, window) if m is not None else None
            drift += " | selected plans (annealing removed) " + (" ".join(
                f"{k}={100 * v:+.2f}pp" for k, v in selected.items()) if selected is not None else "not available")

        ascs = {k: trial.params.get(f"asc-{k}") for k in target}
        print(f"[Run {trial.number:03d}] shares "
              + "  ".join(f"{k}={shares[k]:.4f} (target {target[k]:.4f})" for k in target)
              + " | ASC " + "  ".join(f"{k}={ascs[k]:+.4f}" for k in target if ascs[k] is not None)
              + drift, flush=True)

        if within_tolerance(shares, target, tol) and is_conv:
            print(f"All modes within +-{tol * 100:.1f} pp and settled -- calibration finished.",
                  flush=True)
            study.stop()
        elif within_tolerance(shares, target, tol):
            print("  inside tolerance band, but not yet settled -- continuing.", flush=True)

    return callback


# Chart tokens from the dataviz reference palette (light mode). Categorical slots in fixed
# order: car = slot 1, pt = slot 2, walk = slot 3 (validated: worst adjacent CVD dE 9.2).
MODE_COLORS = {"car": "#2a78d6", "pt": "#eb6834", "walk": "#1baf7a"}
SURFACE, INK, INK_SECONDARY, INK_MUTED = "#fcfcfb", "#0b0b0b", "#52514e", "#898781"
GRIDLINE, BASELINE = "#e1e0d9", "#c3c2b7"


def collect_trace(trial_numbers, load_modestats: Callable[[int], pd.DataFrame | None]):
    """Concatenate the mode shares of chained runs into one continuous trace.

    Run k warm-starts from the final plans of run k-1, so iteration 0 of run k is placed at
    the last iteration of run k-1. Returns (trace, missing_run_numbers); runs without a
    modestats file are reported rather than silently dropped.
    """
    parts, missing, offset = [], [], 0
    for n in trial_numbers:
        m = load_modestats(n)
        if m is None:
            missing.append(n)
            continue
        part = m.reset_index().rename(columns={"iteration": "run_iteration"})
        part["cumulative_iteration"] = part["run_iteration"] + offset
        part["run"] = n
        parts.append(part)
        offset += int(m.index.max())
    trace = pd.concat(parts, ignore_index=True) if parts else pd.DataFrame(
        columns=["run_iteration", "cumulative_iteration", "run", *MODE_COLORS])
    return trace, missing


def plot_progress(trace: pd.DataFrame, ascs: pd.DataFrame, target: dict[str, float], tol: float,
                  path: Path, title: str) -> None:
    """Two panels: mode shares over all chained iterations (with target and tolerance band),
    and the constants each run used. Separate panels, never a second y-axis."""
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    fig, (top, bottom) = plt.subplots(2, 1, figsize=(11, 8), height_ratios=[3, 2], facecolor=SURFACE)
    for ax in (top, bottom):
        ax.set_facecolor(SURFACE)
        ax.grid(color=GRIDLINE, linewidth=0.6)
        ax.set_axisbelow(True)
        for side in ("top", "right"):
            ax.spines[side].set_visible(False)
        for side in ("left", "bottom"):
            ax.spines[side].set_color(BASELINE)
        ax.tick_params(colors=INK_MUTED, labelsize=9)

    x_end = trace["cumulative_iteration"].max() if len(trace) else 1
    for mode, color in MODE_COLORS.items():
        t = target[mode] * 100
        top.axhspan(t - tol * 100, t + tol * 100, color=color, alpha=0.12, linewidth=0)
        top.axhline(t, color=color, linewidth=1, linestyle=(0, (4, 3)))
        if len(trace):
            top.plot(trace["cumulative_iteration"], trace[mode] * 100, color=color, linewidth=2, label=mode)
            last = trace[mode].iloc[-1] * 100
            top.annotate(f"{mode} {last:.1f} % (target {t:.1f})", xy=(x_end, last), xytext=(6, 0),
                         textcoords="offset points", va="center", fontsize=9, color=INK_SECONDARY)
    for run, start in trace.groupby("run")["cumulative_iteration"].min().items():
        top.axvline(start, color=BASELINE, linewidth=0.8)
        top.text(start, 1.01, f"R{run}", transform=top.get_xaxis_transform(), fontsize=8, color=INK_MUTED)
    top.set_xlim(0, x_end * 1.02 if x_end else 1)
    top.set_ylabel("mode share [%]", color=INK_SECONDARY)
    top.set_xlabel("iteration (cumulative over chained runs)", color=INK_SECONDARY)
    top.legend(loc="upper left", frameon=False, fontsize=9, labelcolor=INK_SECONDARY)
    top.set_title(f"Calibration progress: {title}  (dashed = target, band = ±{tol * 100:.1f} pp)",
                  loc="left", color=INK, fontsize=11, pad=16)

    bottom.axhline(0, color=MODE_COLORS["walk"], linewidth=1)
    bottom.annotate("walk (fixed at 0)", xy=(0, 0), xytext=(0, 4), textcoords="offset points",
                    fontsize=9, color=INK_SECONDARY)
    for mode in ("car", "pt"):
        if len(ascs):
            bottom.plot(ascs["run"], ascs[mode], color=MODE_COLORS[mode], linewidth=2,
                        marker="o", markersize=6, markeredgecolor=SURFACE, markeredgewidth=1.5, label=mode)
            bottom.annotate(f"{mode} {ascs[mode].iloc[-1]:+.3f}", xy=(ascs["run"].iloc[-1], ascs[mode].iloc[-1]),
                            xytext=(8, 0), textcoords="offset points", va="center", fontsize=9, color=INK_SECONDARY)
    bottom.set_xlabel("run", color=INK_SECONDARY)
    bottom.set_ylabel("ASC [utils]", color=INK_SECONDARY)
    bottom.legend(loc="upper left", frameon=False, fontsize=9, labelcolor=INK_SECONDARY)
    if len(ascs):
        bottom.set_xticks(ascs["run"].tolist())

    fig.tight_layout()
    fig.savefig(path, dpi=130, facecolor=SURFACE)
    plt.close(fig)


def make_progress_callback(target: dict[str, float], tol: float,
                           load_modestats: Callable[[int], pd.DataFrame | None] = load_run_modestats,
                           path: Path = Path("progress.png"), title: str = ""):
    """Optuna callback that redraws progress.png after every completed run.

    A plotting failure must never stop a calibration that has been running for hours, but it
    must not pass silently either: it is printed as a warning.
    """
    def callback(study, trial) -> None:
        try:
            done = [t for t in study.trials if t.state == optuna.trial.TrialState.COMPLETE]
            trace, missing = collect_trace([t.number for t in done], load_modestats)
            if missing:
                print(f"  progress plot: no modestats for run(s) {missing}", flush=True)
            ascs = pd.DataFrame({"run": [t.number for t in done],
                                 "car": [t.params.get("asc-car") for t in done],
                                 "pt": [t.params.get("asc-pt") for t in done]})
            plot_progress(trace, ascs, target, tol, path, title)
        except Exception as e:  # noqa: BLE001 -- deliberately broad, see docstring
            print(f"  WARNING: progress plot failed: {e!r}", flush=True)

    return callback


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    """Command line of main(); paths are resolved here, because main() changes into the study directory."""
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--name", default="base", help="Study name (directory under calibration/)")
    ap.add_argument("--config", type=Path, default=CONFIG,
                    help="MATSim scenario config (default: scenarios/siouxfalls-2026/config.xml)")
    ap.add_argument("--iterations", type=int, default=400, help="MATSim iterations per calibration run")
    ap.add_argument("--trials", type=int, default=15, help="Upper bound on the number of runs")
    ap.add_argument("--lr", choices=["fixed", "adaptive"], default="fixed",
                    help="fixed: constant rate; adaptive: halves on sign change")
    ap.add_argument("--lr-base", type=float, default=0.5, help="(Initial) rate for the ASC updates")
    ap.add_argument("--asc-car", type=float, default=CONFIG_ASC["car"], help="Initial ASC car")
    ap.add_argument("--asc-pt", type=float, default=CONFIG_ASC["pt"], help="Initial ASC pt")
    ap.add_argument("--threads", type=int, default=1, help="global.numberOfThreads (replanning)")
    ap.add_argument("--qsim-threads", type=int, default=1, help="qsim.numberOfThreads (mobsim)")
    ap.add_argument("--jvm-args", default="-Xmx8g")
    ap.add_argument("--warm-start", type=Path, default=None,
                    help="Initial plans for the first run, passed as --plans (default: the plans of the config)")
    a = ap.parse_args(argv)
    a.config = a.config.resolve()
    return a


def warm_start_plans(a: argparse.Namespace) -> Path | None:
    """Initial plans of the first run: --warm-start, absolute; None means the plans of the config."""
    return a.warm_start.resolve() if a.warm_start is not None else None


def runner_command(jvm_args: str, jar: str, config: str, params: str, run_dir: str, number: int,
                   run_args: str) -> str:
    """The command line of one run (matsim-tools' custom_cli): the runner jar, RunSiouxFalls2026.

    The paths are made absolute: the runner resolves --config: overrides relative to the config file."""
    return (f"java {jvm_args} -jar {jar} run --config {config} --yaml {Path(params).resolve()} "
            f"--output {Path(run_dir).resolve()} --runId {number:03d} {run_args}")


def calibration_arguments(a: argparse.Namespace, warm: Path | None, jar: Path) -> dict:
    """Everything main() hands to matsim-tools' create_calibration besides the study name and the calibrator."""
    threads = f" --config:global.numberOfThreads={a.threads} --config:qsim.numberOfThreads={a.qsim_threads}"

    def run_args(completed) -> str:
        args = f"--iterations {a.iterations}{threads} {BASE_PARAMETERS}"
        if not completed and warm is not None:  # chain_runs itself appends the plans for later runs
            args += f" --plans {warm}"
        return args

    return {"jar": str(jar), "config": str(a.config), "args": run_args, "jvm_args": a.jvm_args,
            "custom_cli": runner_command, "chain_runs": True, "clean_iters": True}


def main() -> int:
    a = parse_args()

    jar = runner_jar()
    if not a.config.is_file():
        raise SystemExit(f"Config {a.config} not found")
    use_jdk25()
    warm = warm_start_plans(a)
    initial = {"car": a.asc_car, "pt": a.asc_pt, "walk": 0.0}

    study_dir = ROOT / "calibration" / a.name
    study_dir.mkdir(parents=True, exist_ok=True)
    os.chdir(study_dir)  # the tool creates params/, runs/ and the study DB in the working directory
    write_study_metadata(study_dir, name=a.name, iterations=a.iterations, trials=a.trials, lr=a.lr,
                         lr_base=a.lr_base, initial=initial, warm_start=warm, threads=a.threads,
                         qsim_threads=a.qsim_threads, config=a.config)

    print(f"Study {a.name}: {a.iterations} iterations/run (innovation until {switch_off_iteration(a.iterations)}), "
          f"max. {a.trials} runs, learning rate {a.lr} {a.lr_base}, threads {a.threads}/{a.qsim_threads}")
    print(f"Config {a.config}")
    print(f"Target {TARGET} | initial ASCs {initial} | warm start from {warm or 'the plans of the config'}")
    print(f"Stop: all modes +-{TOLERANCE * 100:.1f} pp and drift <= {MAX_DRIFT * 100:.1f} pp "
          f"over {DRIFT_WINDOW} iterations before the innovation switch-off (annealed runs: drift of the "
          "selected plans, without the part the falling innovation rate causes)", flush=True)

    study, objective = calibration.create_calibration(
        a.name,
        calibration.ASCCalibrator(MODES, initial, TARGET, fixed_mode=FIXED_MODE, lr=make_lr(a.lr, a.lr_base)),
        **calibration_arguments(a, warm, jar),
    )
    completed = [t for t in study.trials if t.state == optuna.trial.TrialState.COMPLETE]
    n_trials = remaining_trials(a.trials, len(completed))
    if completed:
        print(f"Resuming {a.name}: {len(completed)} completed runs, {n_trials} of at most {a.trials} remain",
              flush=True)
    study.optimize(objective, n_trials,
                   callbacks=[make_progress_callback(TARGET, TOLERANCE, title=a.name),
                              make_stop_callback(TARGET, TOLERANCE, a.iterations)])

    print("\nHistory:")
    print(calibration.study_as_df(study).to_string())
    return 0


if __name__ == "__main__":
    sys.exit(main())
