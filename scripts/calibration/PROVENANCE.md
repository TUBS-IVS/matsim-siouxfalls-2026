# Provenance of the calibration scripts

`calibrate.py`, `test_calibrate.py` and `requirements.txt` are copies of `scripts/calibration/` of the TUBS-IVS
repository `matsim-cablecar`, commit `d1875a8381de51fab281c8393e643d7b1c8bcc71` (branch `feat/v2-phase5`; the
scripts are the same on `main`, `016e25b2be1c48ddd80eea933aff2caf88d5ad2f`). They were copies of
`python/calibrate.py` and `python/test_calibrate.py` of `matsim-siouxfalls-ptopt`, commit `a580ee21af6e`.

## Changes in matsim-cablecar (kept)

- `ROOT` is two levels up (`scripts/calibration/`).
- The runner is called through matsim-tools' `custom_cli` (`runner_command`). `--yaml` and `--output` are made
  absolute, because `--config:` overrides are resolved relative to the config file.
- Every run gets `--config:swissRailRaptor.useCapacityConstraints=true`.
- `--warm-start` is passed to the first run as `--plans`; later runs chain the output plans of the previous run
  with `--config:plans.inputPlansFile=<absolute path>`, which wins over `--plans`.
- `use_jdk25` keeps a JAVA_HOME that already names a JDK 25 and puts its `bin` first on the PATH.
- Start constants car -0.246 and pt +0.052, the values of the config. `TARGET` unchanged: car 0.6390,
  pt 0.2642, walk 0.0968.

## Changes here

- `CONFIG` is `scenarios/siouxfalls-2026/config.xml`.
- The runner jar is `target/matsim-siouxfalls-2026-*-runner.jar` (`RUNNER_JAR_GLOB`; none or several stop the
  script).
- The command has no `--no-cablecar`: `RunSiouxFalls2026` has no cable car. The pt fare (1.50 USD per trip) comes
  from the config (module `ptFare`), as it came from the cable car module before.
- Comments that named design documents of other repositories were removed.
- Tests: the jar names, config paths and the expected command follow these changes.
- `test_a_jdk25_in_java_home_is_put_first_on_the_path` compares the whole PATH instead of splitting it at
  `os.pathsep`, which failed on Linux (`:` is also in the test's drive letter).
- Not changed: the stop rule, the drift estimate, the damping, the progress plot and the study files.
