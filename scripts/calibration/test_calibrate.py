"""Tests for the project's own logic in calibrate.py (not for matsim-tools itself)."""

import json
import os
from pathlib import Path

import optuna
import pandas as pd
import pytest

import calibrate
from calibrate import (
    CONFIG,
    STUDY_METADATA,
    TARGET,
    adaptive_rate,
    annealing_switch_off,
    calibration_arguments,
    converged,
    innovation_rates,
    make_stop_callback,
    parse_args,
    remaining_trials,
    runner_jar,
    selected_plan_drift,
    switch_off_iteration,
    use_jdk25,
    warm_start_plans,
    within_tolerance,
    write_study_metadata,
)


# --- Targets and tolerance ---------------------------------------------------

def test_targets_are_shares_that_sum_to_one():
    assert sum(TARGET.values()) == pytest.approx(1.0, abs=1e-3)


def test_within_tolerance_requires_every_mode():
    target = {"car": 0.64, "pt": 0.26, "walk": 0.10}
    assert within_tolerance({"car": 0.643, "pt": 0.258, "walk": 0.099}, target, 0.005)
    # a single mode off is enough to keep going
    assert not within_tolerance({"car": 0.64, "pt": 0.27, "walk": 0.09}, target, 0.005)


def test_within_tolerance_boundary_is_inclusive():
    target = {"car": 0.5, "pt": 0.5}
    assert within_tolerance({"car": 0.505, "pt": 0.495}, target, 0.005 + 1e-12)


# --- Innovation switch-off must match the Java side -----------------------------

def test_switch_off_matches_java_math_round():
    # RunSiouxFallsCalibration: first + Math.round(0.9 * (last - first))
    assert switch_off_iteration(400) == 360
    assert switch_off_iteration(200) == 180
    assert switch_off_iteration(2) == 2
    # Java rounds .5 up, Python's round() would round 4 down
    assert switch_off_iteration(5) == 5


# --- Convergence: being in the band is not enough, the system must have settled --

def _modestats(car):
    """Synthetic modestats: car trajectory given, pt/walk split the remainder."""
    car = pd.Series(car, dtype=float)
    return pd.DataFrame({"car": car, "pt": (1 - car) * 0.7, "walk": (1 - car) * 0.3},
                        index=pd.RangeIndex(len(car), name="iteration"))


def test_flat_series_is_converged():
    m = _modestats([0.64] * 401)
    assert converged(m, switch_off=360, window=50, max_drift=0.003)


def test_drifting_series_is_not_converged():
    # 0.5 pp per 10 iterations -> 2.5 pp within the window
    m = _modestats([0.50 + 0.0005 * i for i in range(401)])
    assert not converged(m, switch_off=360, window=50, max_drift=0.003)


def test_run6_passing_through_the_band_is_not_converged():
    # Like run 6 of the first study: close to the target at the end, but still clearly falling
    car = [0.77 - 0.13 * i / 180 for i in range(181)] + [0.64] * 20
    m = _modestats(car)
    assert not converged(m, switch_off=180, window=50, max_drift=0.003)


def test_missing_iterations_are_not_converged():
    m = _modestats([0.64] * 100)  # run aborted, iteration 360 missing
    assert not converged(m, switch_off=360, window=50, max_drift=0.003)


# --- Annealed protocol: the falling innovation rate alone moves the executed shares ----------

# Stand-in for MATSim's annealer in a 500-iteration run: the rate falls until 450, innovation is off from 451
RATES = pd.Series([0.45 - 0.4 * i / 450 if i <= 450 else 0.0 for i in range(501)],
                  index=pd.RangeIndex(501, name="it"), name="globalInnovationRate_person")


def _annealed(selected_car, mutation_effect=-0.2):
    """Executed shares of an annealed run: the selected plans' car share plus rate * mutation_effect."""
    return _modestats([c + r * mutation_effect for c, r in zip(selected_car, RATES)])


def test_the_falling_innovation_rate_alone_is_not_drift():
    m = _annealed([0.64] * 501)
    assert not converged(m, switch_off=450, window=50, max_drift=0.003)  # the plain rule sees 0.9 pp
    assert converged(m, switch_off=450, window=50, max_drift=0.003, rates=RATES)


def test_a_drift_of_the_selected_plans_still_counts_under_annealing():
    m = _annealed([0.60 + 0.0001 * i for i in range(501)])  # +0.5 pp over the window
    assert not converged(m, switch_off=450, window=50, max_drift=0.003, rates=RATES)


def test_the_selected_plan_drift_removes_exactly_the_schedule_part():
    m = _annealed([0.60 + 0.00002 * min(i, 450) for i in range(501)])  # +0.1 pp over the window
    assert selected_plan_drift(m, RATES, window=50)["car"] == pytest.approx(0.001, abs=1e-12)


def test_the_annealer_switch_off_is_its_last_iteration_with_innovation():
    assert annealing_switch_off(RATES) == 450


def test_a_rate_table_without_innovation_is_rejected():
    with pytest.raises(ValueError, match="no iteration with innovation"):
        annealing_switch_off(pd.Series([0.0, 0.0], index=pd.RangeIndex(2, name="it")))


def test_an_annealed_run_without_the_iteration_after_its_switch_off_is_not_converged():
    m = _annealed([0.64] * 501).loc[:450]  # the jump after the switch-off is missing
    assert not converged(m, switch_off=450, window=50, max_drift=0.003, rates=RATES)


def test_rates_that_end_before_the_switch_off_give_no_drift():
    # without the row that shows innovation off, the last positive rate is no switch-off
    m = _annealed([0.64] * 501)
    assert selected_plan_drift(m, RATES.loc[:430], window=50) is None
    assert not converged(m, switch_off=450, window=50, max_drift=0.003, rates=RATES.loc[:430])


def test_innovation_rates_come_from_exactly_one_global_rate_column():
    table = pd.DataFrame({"globalInnovationRate_person": [0.45, 0.0], "ReRoute_person": [0.15, 0.0]},
                         index=pd.RangeIndex(2, name="it"))
    assert innovation_rates(table).tolist() == [0.45, 0.0]
    table["globalInnovationRate_freight"] = [0.3, 0.0]
    with pytest.raises(ValueError, match="globalInnovationRate"):
        innovation_rates(table)


# --- Adaptive damping -------------------------------------------------------

def test_first_update_uses_the_base_rate():
    assert adaptive_rate(prev_rate=None, prev_step=None, step=0.4, base=0.5) == 0.5


def test_same_sign_keeps_the_rate():
    assert adaptive_rate(prev_rate=0.5, prev_step=0.3, step=0.1, base=0.5) == 0.5


def test_sign_flip_halves_the_rate():
    assert adaptive_rate(prev_rate=0.5, prev_step=0.3, step=-0.2, base=0.5) == 0.25


def test_rate_never_drops_below_the_floor():
    assert adaptive_rate(prev_rate=0.12, prev_step=-0.1, step=0.1, base=0.5, floor=0.1) == 0.1


def test_zero_step_counts_as_no_flip():
    # e.g. the fixed mode walk
    assert adaptive_rate(prev_rate=0.5, prev_step=0.0, step=0.0, base=0.5) == 0.5


# --- Stop callback ---------------------------------------------------------

class _FakeStudy:
    def __init__(self):
        self.stopped = False

    def stop(self):
        self.stopped = True


class _FakeTrial:
    def __init__(self, shares, number=0):
        self.state = optuna.trial.TrialState.COMPLETE
        self.number = number
        self.user_attrs = {f"{m}_share": v for m, v in shares.items()}
        self.params = {}


TGT = {"car": 0.64, "pt": 0.26, "walk": 0.10}
ON_TARGET = {"car": 0.641, "pt": 0.261, "walk": 0.098}


def _callback(modestats, rates=None, iterations=400):
    return make_stop_callback(TGT, 0.005, iterations=iterations, window=50, max_drift=0.003,
                              load_modestats=lambda n: modestats, load_rates=lambda n: rates)


def test_callback_stops_when_on_target_and_converged():
    study = _FakeStudy()
    _callback(_modestats([0.64] * 401))(study, _FakeTrial(ON_TARGET))
    assert study.stopped


def test_callback_keeps_going_when_on_target_but_still_drifting():
    study = _FakeStudy()
    drifting = _modestats([0.80 - 0.0004 * i for i in range(401)])
    _callback(drifting)(study, _FakeTrial(ON_TARGET))
    assert not study.stopped


def test_callback_keeps_going_when_converged_but_off_target():
    study = _FakeStudy()
    _callback(_modestats([0.29] * 401))(study, _FakeTrial({"car": 0.29, "pt": 0.51, "walk": 0.20}))
    assert not study.stopped


def test_callback_keeps_going_without_modestats():
    study = _FakeStudy()
    _callback(None)(study, _FakeTrial(ON_TARGET))
    assert not study.stopped


def test_callback_ignores_trials_without_shares():
    study = _FakeStudy()
    _callback(_modestats([0.64] * 401))(study, _FakeTrial({}))
    assert not study.stopped


def test_callback_stops_an_annealed_run_whose_selected_plans_settled(capsys):
    study = _FakeStudy()
    _callback(_annealed([0.64] * 501), rates=RATES, iterations=500)(study, _FakeTrial(ON_TARGET))
    assert study.stopped
    assert "selected plans" in capsys.readouterr().out


def test_callback_keeps_going_when_the_selected_plans_of_an_annealed_run_drift():
    study = _FakeStudy()
    drifting = _annealed([0.60 + 0.0001 * i for i in range(501)])
    _callback(drifting, rates=RATES, iterations=500)(study, _FakeTrial(ON_TARGET))
    assert not study.stopped


# --- Resuming a study ----------------------------------------------------------

def test_a_resumed_study_runs_only_the_remaining_trials():
    assert remaining_trials(15, completed=0) == 15
    assert remaining_trials(15, completed=3) == 12
    assert remaining_trials(15, completed=17) == 0


def test_resuming_keeps_the_start_time_and_records_the_resumption(tmp_path):
    settings = dict(name="demo", iterations=500, trials=15, lr="adaptive", lr_base=0.5,
                    initial={"car": 0.0, "pt": 0.0, "walk": 0.0}, warm_start=Path("plans.xml.gz"),
                    threads=8, qsim_threads=1, config=Path("config.xml"))
    write_study_metadata(tmp_path, **settings)
    first = json.loads((tmp_path / STUDY_METADATA).read_text(encoding="utf-8"))
    write_study_metadata(tmp_path, **settings)
    second = json.loads((tmp_path / STUDY_METADATA).read_text(encoding="utf-8"))
    assert first["resumed"] == []
    assert second["started"] == first["started"]
    assert len(second["resumed"]) == 1


def test_resuming_with_other_settings_is_refused(tmp_path):
    # the earlier runs and the study database were made with the recorded settings
    settings = dict(name="demo", iterations=500, trials=15, lr="adaptive", lr_base=0.5,
                    initial={"car": 0.0, "pt": 0.0, "walk": 0.0}, warm_start=Path("plans.xml.gz"),
                    threads=8, qsim_threads=1, config=Path("config.xml"))
    write_study_metadata(tmp_path, **settings)
    with pytest.raises(SystemExit, match="iterations: 500 -> 400"):
        write_study_metadata(tmp_path, **{**settings, "iterations": 400})
    assert json.loads((tmp_path / STUDY_METADATA).read_text(encoding="utf-8"))["iterations"] == 500


def test_callback_names_the_plain_rule_for_a_run_without_annealing(capsys):
    _callback(_modestats([0.64] * 401))(_FakeStudy(), _FakeTrial(ON_TARGET))
    assert "plain drift" in capsys.readouterr().out


# --- Progress plot ----------------------------------------------------------

def _run_stats(car_start, car_end, n=10):
    return _modestats([car_start + (car_end - car_start) * i / n for i in range(n + 1)])


def test_trace_concatenates_chained_runs_end_to_start():
    from calibrate import collect_trace
    runs = {0: _run_stats(0.30, 0.50), 1: _run_stats(0.50, 0.62)}
    trace, missing = collect_trace([0, 1], runs.get)
    assert missing == []
    # run 1 starts where run 0 ended: its iteration 0 sits at cumulative iteration 10
    assert trace[trace.run == 0].cumulative_iteration.tolist() == list(range(0, 11))
    assert trace[trace.run == 1].cumulative_iteration.tolist() == list(range(10, 21))
    assert trace[trace.run == 1].car.iloc[0] == pytest.approx(0.50)


def test_trace_reports_runs_without_modestats():
    from calibrate import collect_trace
    runs = {0: _run_stats(0.30, 0.50), 2: _run_stats(0.50, 0.60)}
    trace, missing = collect_trace([0, 1, 2], runs.get)
    assert missing == [1]
    assert sorted(trace.run.unique()) == [0, 2]


def test_plot_progress_writes_a_png(tmp_path):
    from calibrate import collect_trace, plot_progress
    trace, _ = collect_trace([0, 1], {0: _run_stats(0.30, 0.50), 1: _run_stats(0.50, 0.62)}.get)
    ascs = pd.DataFrame({"run": [0, 1], "car": [-0.56, 0.98], "pt": [-0.12, -0.06]})
    out = tmp_path / "progress.png"
    plot_progress(trace, ascs, TGT, 0.005, out, title="test study")
    assert out.is_file() and out.stat().st_size > 10_000


class _StudyWithTrials(_FakeStudy):
    def __init__(self, trials):
        super().__init__()
        self.trials = trials


def _trial_with_params(number, car_asc, pt_asc):
    t = _FakeTrial(ON_TARGET, number=number)
    t.params = {"asc-car": car_asc, "asc-pt": pt_asc, "asc-walk": 0.0}
    return t


def test_progress_callback_writes_the_plot(tmp_path):
    from calibrate import make_progress_callback
    study = _StudyWithTrials([_trial_with_params(0, -0.56, -0.12), _trial_with_params(1, 0.98, -0.06)])
    runs = {0: _run_stats(0.30, 0.50), 1: _run_stats(0.50, 0.62)}
    out = tmp_path / "progress.png"
    make_progress_callback(TGT, 0.005, runs.get, out, "test")(study, study.trials[-1])
    assert out.is_file()


def test_progress_callback_failure_is_reported_not_raised(tmp_path, capsys):
    from calibrate import make_progress_callback

    def broken(_):
        raise OSError("disk full")

    study = _StudyWithTrials([_trial_with_params(0, -0.56, -0.12)])
    make_progress_callback(TGT, 0.005, broken, tmp_path / "p.png", "test")(study, study.trials[-1])
    assert "progress plot failed" in capsys.readouterr().out


FAKE_JAR = Path("target/matsim-siouxfalls-2026-9.9-runner.jar")


# --- Java and the runner jar -------------------------------------------------------

def test_a_jdk25_in_java_home_is_put_first_on_the_path(monkeypatch):
    monkeypatch.setenv("JAVA_HOME", "C:/jdks/jdk-25.0.4")
    monkeypatch.setenv("PATH", "C:/other")
    monkeypatch.setattr(calibrate, "java_major", lambda home: 25)
    use_jdk25()
    # the whole PATH, not split(os.pathsep): on Linux the separator ":" also occurs in the drive letter
    assert os.environ["PATH"] == str(Path("C:/jdks/jdk-25.0.4") / "bin") + os.pathsep + "C:/other"
    assert os.environ["JAVA_HOME"] == "C:/jdks/jdk-25.0.4"


def test_another_java_home_is_replaced_by_the_installed_jdk25(monkeypatch):
    monkeypatch.setenv("JAVA_HOME", "C:/jdks/jdk-21")
    monkeypatch.setenv("PATH", "C:/other")
    monkeypatch.setattr(calibrate.glob, "glob",
                        lambda pattern: ["C:/a/jdk-25.0.1", "C:/a/jdk-25.0.4"] if "Adoptium" in pattern else [])
    monkeypatch.setattr(calibrate, "java_major", lambda home: 21 if "jdk-21" in home else 25)
    use_jdk25()
    assert os.environ["JAVA_HOME"] == "C:/a/jdk-25.0.4"
    assert os.environ["PATH"].startswith(str(Path("C:/a/jdk-25.0.4") / "bin"))


def test_a_jdk25_is_recognised_by_its_version_not_by_its_directory_name(monkeypatch):
    # Temurin 25 on Linux has no "jdk-25" in its path; it must be kept, not replaced or refused (Claude review
    # finding on PR #1)
    monkeypatch.setenv("JAVA_HOME", "/usr/lib/jvm/temurin-25-jdk-amd64")
    monkeypatch.setenv("PATH", "/usr/bin")
    monkeypatch.setattr(calibrate, "java_major", lambda home: 25 if home == "/usr/lib/jvm/temurin-25-jdk-amd64" else None)
    use_jdk25()
    assert os.environ["JAVA_HOME"] == "/usr/lib/jvm/temurin-25-jdk-amd64"
    # ... and a JAVA_HOME named jdk-25 whose java is not 25 is not trusted
    monkeypatch.setenv("JAVA_HOME", "/opt/jdk-25-broken")
    monkeypatch.setattr(calibrate.glob, "glob", lambda pattern: [])
    with pytest.raises(SystemExit, match="JDK 25 not found"):
        use_jdk25()


def test_java_major_reads_the_version_line(monkeypatch):
    class Result:
        stdout = ""
        stderr = 'openjdk version "25.0.1" 2025-10-21 LTS\nOpenJDK Runtime Environment Temurin-25.0.1+8\n'
    monkeypatch.setattr(calibrate.subprocess, "run", lambda *a, **k: Result())
    assert calibrate.java_major("/any") == 25
    Result.stderr = 'java version "21.0.4" 2024-07-16 LTS\n'
    assert calibrate.java_major("/any") == 21
    monkeypatch.setattr(calibrate.subprocess, "run", lambda *a, **k: (_ for _ in ()).throw(OSError("no java")))
    assert calibrate.java_major("/nowhere") is None


def test_the_runner_jar_is_found_whatever_its_version(tmp_path):
    (tmp_path / "matsim-siouxfalls-2026-2026.1-runner.jar").write_text("")
    (tmp_path / "matsim-siouxfalls-2026-2026.1.jar").write_text("")
    assert runner_jar(tmp_path).name == "matsim-siouxfalls-2026-2026.1-runner.jar"


def test_no_runner_jar_is_reported(tmp_path):
    with pytest.raises(SystemExit, match="No matsim-siouxfalls-2026-"):
        runner_jar(tmp_path)


def test_several_runner_jars_are_refused(tmp_path):
    (tmp_path / "matsim-siouxfalls-2026-2026.1-runner.jar").write_text("")
    (tmp_path / "matsim-siouxfalls-2026-2026.2-runner.jar").write_text("")
    with pytest.raises(SystemExit, match="Several runner jars"):
        runner_jar(tmp_path)


# --- Command line and study metadata ------------------------------------------

def test_the_config_defaults_to_the_sioux_falls_base():
    assert parse_args([]).config == CONFIG
    assert CONFIG.parts[-2:] == ("siouxfalls-2026", "config.xml")


def test_a_relative_config_is_resolved_before_the_study_changes_directory():
    # main() changes into the study directory, where a relative path would no longer resolve
    args = parse_args(["--config", "scenarios/siouxfalls-2026/config.xml"])
    assert args.config == Path("scenarios/siouxfalls-2026/config.xml").resolve()


def test_the_study_metadata_records_the_config(tmp_path):
    config = Path("C:/study/scenarios/siouxfalls-2026/config.xml")
    write_study_metadata(tmp_path, name="demo", iterations=400, trials=15, lr="adaptive", lr_base=0.5,
                         initial={"car": 0.0, "pt": 0.0, "walk": 0.0}, warm_start=Path("plans.xml.gz"),
                         threads=8, qsim_threads=1, config=config)
    meta = json.loads((tmp_path / STUDY_METADATA).read_text(encoding="utf-8"))
    assert meta["config"] == str(config)


def test_the_study_metadata_records_a_start_without_warm_start(tmp_path):
    write_study_metadata(tmp_path, name="demo", iterations=2, trials=1, lr="fixed", lr_base=0.5,
                         initial={"car": 0.0, "pt": 0.0, "walk": 0.0}, warm_start=None,
                         threads=1, qsim_threads=1, config=CONFIG)
    assert json.loads((tmp_path / STUDY_METADATA).read_text(encoding="utf-8"))["warm_start"] is None


def test_the_start_constants_are_those_of_the_config():
    a = parse_args([])
    assert (a.asc_car, a.asc_pt) == (-0.246, 0.052)


def test_the_calibration_runs_the_parsed_config():
    a = parse_args(["--config", "scenarios/siouxfalls-2026/config.xml", "--warm-start", "warm.xml.gz"])
    args = calibration_arguments(a, warm_start_plans(a), FAKE_JAR)
    assert args["config"] == str(Path("scenarios/siouxfalls-2026/config.xml").resolve())
    assert args["jar"] == str(FAKE_JAR)


def test_the_warm_start_is_passed_as_plans_to_the_first_run_only():
    a = parse_args(["--warm-start", "warm.xml.gz", "--iterations", "400", "--threads", "8"])
    run_args = calibration_arguments(a, warm_start_plans(a), FAKE_JAR)["args"]
    first = run_args([])
    assert f"--plans {Path('warm.xml.gz').resolve()}" in first
    assert "--iterations 400" in first and "--config:global.numberOfThreads=8" in first
    assert "--plans" not in run_args(["a completed trial"])
    assert "inputPlansFile" not in first


def test_every_run_switches_capacity_learning_on():
    a = parse_args([])
    run_args = calibration_arguments(a, warm_start_plans(a), FAKE_JAR)["args"]
    for completed in ([], ["a completed trial"]):
        assert "--config:swissRailRaptor.useCapacityConstraints=true" in run_args(completed)


def test_without_warm_start_the_first_run_keeps_the_plans_of_the_config():
    a = parse_args([])
    assert warm_start_plans(a) is None
    assert "--plans" not in calibration_arguments(a, None, FAKE_JAR)["args"]([])


def test_the_command_is_the_base_run_of_the_runner_with_absolute_paths():
    cli = calibration_arguments(parse_args([]), None, FAKE_JAR)["custom_cli"]
    cmd = cli("-Xmx8g", "target/r.jar", "c.xml", "params/run0.yaml", "runs/000", 0, "--iterations 2")
    assert cmd.startswith("java -Xmx8g -jar target/r.jar run --config c.xml --yaml ")
    assert f"--yaml {Path('params/run0.yaml').resolve()}" in cmd
    assert f"--output {Path('runs/000').resolve()} --runId 000 --iterations 2" in cmd
