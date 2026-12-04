# Building and testing

Plain `javac`; no Ant/Maven/Gradle. JDK 11+ (developed and tested here on JDK 21; CI covers 11, 17 and 21). A JDK, not just a JRE, is required.

## Build and run (Linux / macOS)

```bash
./run_mars.sh          # compiles into build/classes on first use, then starts the GUI
```

## Build and run (Windows)

```powershell
.\run_mars.bat
```

`MARS-MIPS/sources.txt` now holds **relative** paths and `run_mars.bat` compiles with
`-encoding UTF-8` and stages `images/`, `help/`, the pipeline `samples/` and the
`*.properties`/`*.xml` runtime files into `classes/`. Regenerate the list after adding files:

```bash
cd MARS-MIPS && find mars Mars.java -name '*.java' | sort > sources.txt
```

## Test (any OS)

```bash
./run_tests.sh
```

It builds into a temp dir, runs every `test.pipeline.*Test`, prints PASS/FAIL per class and a summary,
and **exits non-zero if any class fails** (crashes, or exits 0 without printing PASS), so it is CI-safe.
`./run_tests.sh Oracle` runs only matching classes; `ORACLE_PROGRAMS` / `FUZZ_PROGRAMS` scale the
randomised tests. `./run_eval.sh` regenerates the tables in `EVALUATION.md`.
GitHub Actions (`.github/workflows/ci.yml`) runs the suite on JDK 11, 17 and 21.
`PipelineGroundTruthTest` holds hand-computed cycle counts (loops under every branch policy,
forwarding modes, delay slots, load-use placement, verifier soundness); if you change the
pipeline model, a failure there means the textbook arithmetic changed, not just a number.
