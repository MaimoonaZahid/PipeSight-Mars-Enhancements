# Building and testing

Plain `javac`; no Ant/Maven/Gradle. JDK 11+ (tested on 21).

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

It builds into a temp dir, then runs every `test.pipeline.*Test` and fails on the first error.
`PipelineGroundTruthTest` holds hand-computed cycle counts (loops under every branch policy,
forwarding modes, delay slots, load-use placement, verifier soundness); if you change the
pipeline model, a failure there means the textbook arithmetic changed, not just a number.
