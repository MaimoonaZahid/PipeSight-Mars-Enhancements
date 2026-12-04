<p align="center">
  <img src="assets/pipesight-banner.jpg" width="100%" alt="PipeSight">
</p>

# PipeSight — a pipeline hazard analyzer for MARS

**See the pipeline. Understand the stalls.** PipeSight extends the [MARS](http://courses.missouristate.edu/kenvollmar/mars/)
MIPS simulator with a trace-driven five-stage pipeline analyzer built for teaching computer
architecture: it runs a student's program in MARS, replays the executed instructions through a
configurable pipeline model, and then explains *why* every lost cycle was lost.

![PipeSight Pipeline Analyzer](assets/analyzer.jpeg)

![PipeSight demo](assets/analyzer-demo.gif)

## What it does

| Capability | What you get |
|---|---|
| **Cycle-by-cycle pipeline diagram** | IF/ID/EX/MEM/WB for the instructions that actually executed, with stalls and flushes labelled by cause. |
| **Exact cycle attribution** | Every cycle beyond N+4 is charged to one cause (load-use, RAW without forwarding, branch operand, control flush) and to a source line and producer. The counts always sum to the total. |
| **Hazard explanations ("Why?")** | Plain-language account of each stall: which instruction, which register, which producer, and what would remove it. |
| **Configurable machine** | Forwarding (full / EX/MEM-only / none), register-file write timing, branch resolution in ID/EX/MEM, stall / predict-not-taken / 1-bit / 2-bit prediction, delay slot. |
| **Design-space sweep** | All 36 forwarding × resolution × policy combinations for the recorded trace, exportable as CSV. |
| **Counterfactual attribution** | For each stall, would removing a specific piece of hardware remove it? |
| **Predict-first exercises with misconception diagnosis** | Students predict stall counts before seeing the answer; mismatches are matched against single-assumption "misconception" models (e.g. *assumes forwarding removes every stall*). |
| **Reordering advisor** | Finds a legal instruction reordering within a basic block that removes stalls, and verifies it by executing both versions in MARS and comparing final state. |
| **Opt-in local study logging** | Anonymous, local-only JSONL export for classroom studies (`STUDY.md`). |

PipeSight is a *timing analyzer over a recorded trace*, not a cycle-stepped processor: MARS still
executes the program, and results describe the one dynamic path that run took.

## Quick start

Requires a **JDK 11+** (a JRE is not enough) and, for the GUI, a desktop session.

```bash
git clone https://github.com/MaimoonaZahid/PipeSight-Mars-Enhancements.git
cd PipeSight-Mars-Enhancements
./run_mars.sh            # Linux / macOS      (Windows: run_mars.bat)
```

In MARS: write or open a program → **Assemble** → **Run ▸ Pipeline Analyzer** (Ctrl/Cmd+Shift+P) →
**Analyze**, or pick a bundled program from **Samples**. Details: [`MARS-MIPS/README-PIPELINE.md`](MARS-MIPS/README-PIPELINE.md).

## How it works

```mermaid
flowchart LR
    A["MIPS program<br/>(MARS assembles & executes)"] --> B["DynamicTraceRecorder<br/>executed instructions,<br/>branch outcomes, addresses"]
    B --> C["InstructionInfo<br/>register / HI-LO / FP-flag<br/>reads & writes"]
    C --> D["PipelineSchedule<br/>exact IF/ID/EX/MEM/WB<br/>cycles for a PipelineConfig"]
    D --> E["Analyses<br/>attribution · explanations ·<br/>design space · predict-first ·<br/>reordering advisor"]
    E --> F["Swing UI in MARS"]
```

The model is specified precisely in [`docs/TIMING_MODEL.md`](docs/TIMING_MODEL.md): three recurrences for
the IF/ID/EX cycle of each instruction, a table of data-hazard rules, and the control-hazard rules.

## Validation

The timing model is checked against a second, independently written reference on 216,000 random
program × configuration pairs with zero mismatches; the reordering advisor's 927 proposals on random
aliasing-heavy blocks were all state-equivalent when executed in MARS; seeded bugs in the engine are
caught 5 times out of 5. The process also found and fixed eight defects, listed with their effects in
[`EVALUATION.md`](EVALUATION.md), which also states what has *not* been evaluated (notably, no
learning-outcome study yet).

```bash
./run_tests.sh      # builds, runs 18 test classes, exits non-zero on any failure
./run_eval.sh       # regenerates the evaluation tables
```

## Repository layout

```text
MARS-MIPS/                  MARS 4.5 sources plus the pipeline package
  mars/simulator/pipeline/    recorder, instruction semantics, model, analyses, UI
  test/pipeline/              tests (plain Java mains; no framework needed)
docs/TIMING_MODEL.md        specification of the model
EVALUATION.md               validation methodology and results
STUDY.md                    local study-logging schema and privacy behaviour
BUILDING.md  CHANGELOG.md   build instructions, change history
run_mars.sh / run_mars.bat  launchers      run_tests.sh / run_eval.sh   tests and tables
```

## Limitations

A teaching model, by design: no caches, structural hazards, exceptions or multi-cycle multiply/divide;
one dynamic path per run; wrong-path fetches are not simulated; branch outcomes are inferred from the
next fetched PC. The full list is in `docs/TIMING_MODEL.md` §5.

## Authors

**Maimoona Zahid** and **Tehreem Saeed**.

## License

The original MARS software is MIT-licensed by its authors; see
[`MARS-MIPS/license.txt`](MARS-MIPS/license.txt). PipeSight's additions are released under the MIT License
([`LICENSE`](LICENSE)). If you use PipeSight in academic work, please cite it via [`CITATION.cff`](CITATION.cff).
